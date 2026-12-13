package com.babelong.asistentechino

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import com.babelong.asistentechino.data.TranscriptLine
import com.babelong.asistentechino.speech.EngineState
import com.babelong.asistentechino.speech.GoogleSpeechEngine
import com.babelong.asistentechino.speech.RecognitionConfig
import com.babelong.asistentechino.speech.DiagnosableEngine
import com.babelong.asistentechino.speech.OfflineSpeechEngine
import com.babelong.asistentechino.speech.SpeechEngine
import com.babelong.asistentechino.speech.SpeechEngineFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Cerebro de la sesión de clase, independiente de la Activity.
 *
 * Vive en el proceso (singleton) y lo comparten el ViewModel y el servicio en
 * primer plano: así la clase sigue transcribiéndose y grabándose aunque la
 * pantalla se apague, la app pase a segundo plano o la UI se destruya. Las
 * líneas se autoguardan en el fichero de sesión a medida que llegan.
 *
 * Todas las llamadas desde el hilo principal.
 */
object ClassController {

    private const val TAG = "ClassController"

    private lateinit var appContext: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val sessions get() = AppGraph.sessions

    /** Motores disponibles (se crean al primer uso). Solo uno está activo por sesión. */
    private val engines = mutableMapOf<String, SpeechEngine>()

    private fun engineFor(prefValue: String): SpeechEngine = engines.getOrPut(prefValue) {
        SpeechEngineFactory.create(
            SpeechEngineFactory.fromPrefValue(prefValue),
            appContext,
            scope,
        )
    }

    @Volatile
    private var activeEngineRef: SpeechEngine? = null

    @Volatile
    private var activeEngineId: String = "online"

    /** Motor en uso durante la sesión actual (null si no hay sesión). */
    fun activeEngine(): SpeechEngine? = activeEngineRef

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _partial = MutableStateFlow("")
    val partial: StateFlow<String> = _partial.asStateFlow()

    private val _lines = MutableStateFlow<List<TranscriptLine>>(emptyList())
    val lines: StateFlow<List<TranscriptLine>> = _lines.asStateFlow()

    private val _elapsedMs = MutableStateFlow(0L)
    val elapsedMs: StateFlow<Long> = _elapsedMs.asStateFlow()

    private val _recording = MutableStateFlow(false)
    val recording: StateFlow<Boolean> = _recording.asStateFlow()

    /** Aviso no fatal para el usuario (p. ej. grabación soltada por conflicto de micro). */
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    // Solo el motor activo emite; el merge permite cambiar de motor entre sesiones.
    // perezosos: engineFor necesita appContext, que se fija en init().
    val state: Flow<EngineState> by lazy {
        merge(engineFor("online").state, engineFor("ondevice").state, engineFor("offline").state)
    }
    val restartCount: Flow<Int> by lazy {
        merge(engineFor("online").restartCount, engineFor("ondevice").restartCount, engineFor("offline").restartCount)
    }

    private var sessionFile: File? = null
    private var sessionId: String? = null
    private var startedAtMs = 0L
    private var recorder: MediaRecorder? = null
    private var timerJob: Job? = null
    private var collecting = false
    private var currentLanguage = "zh-CN"
    private var currentMuteBeep = true
    private var lastEngineActivityMs = 0L
    private var starvationJob: Job? = null
    private var debugLogJob: Job? = null
    private var debugLogFile: File? = null
    /** Índice del segmento de audio actual (1 = <id>.m4a, 2 = <id>.p2.m4a…). */
    private var segmentIndex = 1
    /** true si la grabación actual la lleva el MediaRecorder del controlador. */
    private var mediaRecorderActive = false
    /** Límite de duración en minutos (0 = sin límite); se lee al arrancar la sesión. */
    private var autoStopMinutes = 120

    fun init(context: Context) {
        if (::appContext.isInitialized) return
        appContext = context.applicationContext
        // Si un proceso anterior murió a mitad de clase, el silencio anti-pitidos
        // pudo quedar pegado al sistema: lo deshacemos al arrancar.
        GoogleSpeechEngine.restoreLatchedMute(appContext)
    }

    fun currentSessionId(): String? = sessionId

    /** Marca/desmarca la última frase confirmada (botón ★ de la pantalla en vivo). */
    fun toggleImportantLast() {
        val last = _lines.value.lastOrNull() ?: return
        setImportant(last.offsetMs, last.text, !last.important)
    }

    /** Marca/desmarca una línea concreta y lo persiste en el fichero de sesión. */
    fun setImportant(offsetMs: Long, text: String, important: Boolean) {
        _lines.update { list ->
            list.map {
                if (it.offsetMs == offsetMs && it.text == text) {
                    it.copy(important = important)
                } else {
                    it
                }
            }
        }
        sessionFile?.let { file -> sessions.setImportant(file, offsetMs, text, important) }
    }

    /**
     * Empieza una clase nueva (fichero de transcripción + audio si procede).
     * Devuelve true si la grabación de audio se inició (o no se pidió).
     */
    fun start(language: String, muteBeep: Boolean, recordAudio: Boolean, engineId: String): Boolean {
        if (_isListening.value) return true
        val file = sessions.newSession(language, engineId)
        startedAtMs = System.currentTimeMillis()
        sessionId = file.nameWithoutExtension
        sessionFile = file
        currentLanguage = language
        currentMuteBeep = muteBeep
        autoStopMinutes = AppGraph.settings.autoStopMinutes
        _lines.value = emptyList()
        _partial.value = ""
        _elapsedMs.value = 0L
        _notice.value = null
        _isListening.value = true
        lastEngineActivityMs = System.currentTimeMillis()

        // Orden probado en Xiaomi/MIUI: el reconocedor toma el micro PRIMERO y
        // la grabadora después (así el reconocedor no se queda sin audio).
        // Excepción: el motor offline es el ÚNICO dueño del micro y graba él
        // mismo el mismo PCM que reconoce (config.recordToFile).
        val engine = engineFor(engineId)
        activeEngineRef = engine
        activeEngineId = engineId
        segmentIndex = 1
        val recordFile = if (recordAudio && engineId == "offline") {
            sessions.audioFileOf(file.nameWithoutExtension)
        } else {
            null
        }
        engine.start(RecognitionConfig(languageTag = language, muteBeep = muteBeep, recordToFile = recordFile))
        val recorded = when {
            engineId == "offline" -> recordAudio
            recordAudio -> startRecorder(sessions.audioFileOf(file.nameWithoutExtension))
            else -> true
        }
        mediaRecorderActive = engineId != "offline" && recorded
        _recording.value = recordAudio && recorded

        observeEngineIfNeeded()
        startTimer()
        startStarvationMonitor()
        startDebugLog()
        debugLog("sesión iniciada motor=$engineId grabando=${_recording.value}")
        return recorded
    }

    /** Registro de diagnóstico por sesión (classes/<id>.log) — clave para
     *  diagnosticar fallos en clase real sin conexión al ordenador. */
    private fun debugLog(line: String) {
        try {
            debugLogFile?.appendText(
                "${SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())} $line\n",
            )
        } catch (_: Exception) {
        }
    }

    private fun startDebugLog() {
        val file = sessionFile ?: return
        debugLogFile = File(file.parentFile, file.nameWithoutExtension + ".log")
        debugLogJob?.cancel()
        debugLogJob = scope.launch {
            var lastProcessed = 0L
            var lastDropped = 0L
            while (_isListening.value) {
                delay(30_000)
                val diagLine = when (val eng = activeEngineRef) {
                    is OfflineSpeechEngine -> {
                        val d = eng.diag.value
                        val processedDelta = d.procesados - lastProcessed
                        lastProcessed = d.procesados
                        val droppedDelta = d.descartados - lastDropped
                        lastDropped = d.descartados
                        "procesados=+$processedDelta cola=${d.cola} " +
                            "descartes=+$droppedDelta hilo=${d.hiloVivo} parcial=${d.ultimoParcialLen}ch"
                    }
                    is DiagnosableEngine -> eng.diagLine.value
                    else -> ""
                }
                debugLog(
                    "motor=$activeEngineId $diagLine " +
                        "reinicios=${activeEngineRef?.restartCount?.value ?: 0} parcialesUI='${_partial.value.take(20)}'",
                )
            }
        }
    }

    fun stop() {
        if (!_isListening.value) return
        flushPendingPartial()
        activeEngineRef?.stop()
        stopRecorder()
        sessionFile?.let { sessions.finalize(it) }
        sessionFile = null
        sessionId = null
        timerJob?.cancel()
        starvationJob?.cancel()
        debugLogJob?.cancel()
        debugLogJob = null
        debugLog("sesión parada")
        debugLogFile = null
        segmentIndex = 1
        mediaRecorderActive = false
        activeEngineRef = null
        _isListening.value = false
        _partial.value = ""
        _recording.value = false
    }

    /**
     * Reanuda la sesión actual con OTRO motor. El traspaso es completo y VERAZ:
     *  - actualiza activeEngineId (la cabecera # motor= del arranque puede quedar
     *    antigua; el cambio queda registrado como línea "# motor-cambio="),
     *  - la grabación se traspasa por SEGMENTOS: el segmento del motor saliente
     *    se finaliza y el entrante graba en uno nuevo (<id>.pN.m4a) — nunca se
     *    pierde el audio ni se mezclan mecanismos de grabación.
     */
    fun restartWithEngine(engineId: String) {
        if (!_isListening.value) return
        val wasRecording = _recording.value
        // 1) finalizar el segmento actual (MediaRecorder propio, o el del motor
        //    offline, que se cierra con su stop()).
        flushPendingPartial()
        activeEngineRef?.stop()
        stopRecorder()
        val handoverAtMs = System.currentTimeMillis()
        // 2) motor nuevo
        val engine = engineFor(engineId)
        activeEngineRef = engine
        activeEngineId = engineId
        // 3) traspaso de grabación en un segmento nuevo
        var recFile: File? = null
        if (wasRecording) {
            segmentIndex += 1
            recFile = sessions.audioSegmentOf(sessionId ?: "sesion", segmentIndex)
        }
        if (engineId == "offline") {
            engine.start(RecognitionConfig(languageTag = currentLanguage, muteBeep = currentMuteBeep, recordToFile = recFile))
            mediaRecorderActive = false
            _recording.value = recFile != null
        } else {
            val recorded = recFile?.let { startRecorder(it) } ?: false
            mediaRecorderActive = recorded
            _recording.value = recorded
            engine.start(RecognitionConfig(languageTag = currentLanguage, muteBeep = currentMuteBeep))
        }
        // 4) registro veraz del cambio
        sessionFile?.let { file ->
            sessions.appendMotorChange(file, engineId)
            if (_recording.value) {
                // En qué minuto de la clase arranca el segmento nuevo: el
                // reproductor lo necesita para saltar a una línea de esta parte.
                sessions.appendAudioStart(file, segmentIndex, handoverAtMs - startedAtMs)
            }
        }
        debugLog("cambio de motor → $engineId (segmento de audio $segmentIndex)")
        lastEngineActivityMs = System.currentTimeMillis()
    }

    /**
     * Lo que está en pantalla no se tira nunca: si la sesión (o el motor)
     * termina con una frase a medias, esa frase se guarda como DUDOSA (≈).
     * Debe llamarse ANTES de parar el motor — el motor borra su parcial al
     * parar, y por el flujo `finals` llegaría cuando el fichero ya está cerrado.
     */
    private fun flushPendingPartial() {
        val text = activeEngineRef?.partial?.value ?: return
        if (text.isEmpty()) return
        val line = TranscriptLine(
            offsetMs = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L),
            text = text,
            uncertain = true,
        )
        _lines.update { it + line }
        sessionFile?.let { file -> sessions.appendLine(file, line) }
        _partial.value = ""
        debugLog("parcial sin confirmar (${text.length} car.) guardado como dudoso al parar")
    }

    private fun observeEngineIfNeeded() {
        if (collecting) return
        collecting = true
        scope.launch {
            merge(engineFor("online").finals, engineFor("ondevice").finals, engineFor("offline").finals)
                .collect { segment ->
                lastEngineActivityMs = System.currentTimeMillis()
                    // El offset respecto al inicio de la clase lo calcula el
                    // controlador: así los reinicios o cambios de motor no
                    // descolocan la línea temporal (ni el sincronizado con audio).
                    val offset = (segment.timestampMs - startedAtMs).coerceAtLeast(0L)
                    val line = TranscriptLine(offsetMs = offset, text = segment.text, uncertain = segment.uncertain)
                    _lines.update { it + line }
                    sessionFile?.let { file -> sessions.appendLine(file, line) }
            }
        }
        scope.launch {
            merge(engineFor("online").partial, engineFor("ondevice").partial, engineFor("offline").partial)
                .collect { text ->
                if (text.isNotEmpty()) lastEngineActivityMs = System.currentTimeMillis()
                _partial.value = text
            }
        }
        scope.launch {
            state.collect {
                if (it is EngineState.Listening) lastEngineActivityMs = System.currentTimeMillis()
            }
        }
    }

    /**
     * Monitor de inanición: en silencio normal el servicio responde con
     * NO_MATCH en unos segundos, así que si lleva 45 s sin NINGUNA respuesta
     * es que se ha quedado sin micro. En algunos Xiaomi (MIUI) pasa cuando
     * nuestra grabación de audio le roba el micrófono al reconocedor de Google:
     * en ese caso soltamos la grabación, recreamos el reconocedor y avisamos —
     * la transcripción nunca se queda muerta.
     */
    private fun startStarvationMonitor() {
        starvationJob?.cancel()
        starvationJob = scope.launch {
            while (_isListening.value) {
                delay(15_000)
                // El monitor es un parche del motor de Google (que puede quedarse
                // sin micro en MIUI): el motor offline nunca se queda mudo porque
                // él mismo dueño del micro, así que no aplica.
                if (activeEngineId == "offline") continue
                if (!_isListening.value) break
                val ahora = System.currentTimeMillis()
                if (ahora - lastEngineActivityMs <= STARVATION_TIMEOUT_MS) continue
                // Lleva 45 s sin texto. ¿Está sordo o solo es SILENCIO?
                //  - Con NUESTRA grabación puesta: conflicto de micro, como
                //    siempre (ahogado puede seguir "respondiendo", así que aquí
                //    no se puede fiar uno de sus respuestas).
                //  - Sin ella, solo si además lleva 45 s sin responder NADA.
                // Un reconocedor que sigue respondiendo (en silencio: NO_MATCH
                // cada pocos segundos) está SANO. Antes cualquier pausa de 45 s
                // contaba como inanición y lo reiniciábamos sin necesidad
                // (clase del 10/12: dos reinicios al final, en silencio).
                val engine = activeEngineRef ?: break
                val sinRespuesta = ahora - engine.lastCallbackMs() > STARVATION_TIMEOUT_MS
                if (!_recording.value && !sinRespuesta) continue
                Log.w(TAG, "reconocedor sin texto en ${ahora - lastEngineActivityMs}ms")
                debugLog(
                    "inanición: ${(ahora - lastEngineActivityMs) / 1000} s sin texto " +
                        "(grabación=${_recording.value}, sinRespuesta=$sinRespuesta)",
                )
                if (_recording.value) {
                    Log.w(TAG, "soltando la grabación para devolver el micro al reconocedor")
                    stopRecorder()
                    _recording.value = false
                    _notice.value =
                        "He dejado de grabar el audio: este móvil no permite grabar y " +
                            "transcribir a la vez con el servicio de Google. La transcripción sigue."
                }
                flushPendingPartial()
                engine.stop()
                delay(400)
                if (_isListening.value) {
                    engine.start(RecognitionConfig(languageTag = currentLanguage, muteBeep = currentMuteBeep))
                    lastEngineActivityMs = System.currentTimeMillis()
                }
            }
        }
    }

    private fun startTimer() {
        timerJob?.cancel()
        timerJob = scope.launch {
            while (_isListening.value) {
                delay(500)
                val elapsed = System.currentTimeMillis() - startedAtMs
                _elapsedMs.value = elapsed
                if (autoStopMinutes > 0 && elapsed >= autoStopMinutes * 60_000L) {
                    autoStopPorLimite()
                    break
                }
            }
        }
    }

    /**
     * Límite de duración alcanzado: notificar y parar la sesión sola (queda
     * guardada con su pie # fin=). La notificación sobrevive al servicio.
     */
    private fun autoStopPorLimite() {
        debugLog("auto-parada: límite de $autoStopMinutes min alcanzado")
        _notice.value = "He parado automáticamente tras ${autoStopMinutes / 60} h " +
            "${autoStopMinutes % 60} min de clase. La sesión está guardada."
        postStopNotification()
        stop()
        ClassService.stop(appContext)
    }

    /** Notificación "clase guardada" independiente del servicio en primer plano. */
    private fun postStopNotification() {
        try {
            val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager
                ?: return
            // canal con sonido propio (el "clase" es silencioso, para la FGS)
            manager.createNotificationChannel(
                android.app.NotificationChannel(
                    AVISO_CHANNEL,
                    "Fin de clase",
                    android.app.NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
            val openApp = android.app.PendingIntent.getActivity(
                appContext,
                0,
                android.content.Intent(appContext, MainActivity::class.java),
                android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val minutos = autoStopMinutes
            val notification = androidx.core.app.NotificationCompat.Builder(appContext, AVISO_CHANNEL)
                .setSmallIcon(com.babelong.asistentechino.R.drawable.ic_stat_mic)
                .setContentTitle("Clase guardada")
                .setContentText(
                    "Se paró automáticamente tras ${minutos / 60} h ${minutos % 60} min. " +
                        "La transcripción está en el historial.",
                )
                .setContentIntent(openApp)
                .setAutoCancel(true)
                .build()
            manager.notify(AVISO_NOTIFICATION_ID, notification)
        } catch (e: Exception) {
            Log.w(TAG, "no pude publicar la notificación de auto-parada: ${e.message}")
        }
    }

    // ----- Grabación de audio (AAC 96 kbps mono, ~43 MB/h) -----

    private fun startRecorder(audio: File): Boolean = try {
        recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(appContext)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        recorder?.apply {
            // VOICE_RECOGNITION (y no MIC): misma fuente que usa el reconocedor
            // de Google, sin procesado agresivo del fabricante y capaz de
            // compartir el micrófono con él en MIUI (MIC se lo queda en exclusiva).
            setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            setAudioSamplingRate(48_000)
            setAudioEncodingBitRate(96_000)
            setAudioChannels(1)
            setOutputFile(audio.absolutePath)
            prepare()
            start()
        }
        mediaRecorderActive = true
        Log.d(TAG, "grabación iniciada: ${audio.name}")
        true
    } catch (e: Exception) {
        Log.w(TAG, "no se pudo iniciar la grabación: ${e.message}")
        try {
            recorder?.release()
        } catch (_: Exception) {
        }
        recorder = null
        false
    }

    private fun stopRecorder() {
        mediaRecorderActive = false
        try {
            recorder?.stop()
        } catch (_: Exception) {
        }
        try {
            recorder?.release()
        } catch (_: Exception) {
        }
        recorder = null
    }

    private const val AVISO_CHANNEL = "avisos"
    private const val AVISO_NOTIFICATION_ID = 3

    /** Sin texto del reconocedor durante esto = posible conflicto de micro (ver el monitor). */
    private const val STARVATION_TIMEOUT_MS = 45_000L
}
