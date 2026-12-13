package com.babelong.asistentechino.speech

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** Estado del motor de reconocimiento. */
sealed interface EngineState {
    data object Idle : EngineState
    data object Listening : EngineState

    /** Error fatal: el motor se ha detenido y no reintenta solo (p. ej. sin permiso). */
    data class Error(val code: Int, val message: String) : EngineState
}

/**
 * Un fragmento de transcripción, con su instante (reloj del sistema).
 *
 * [uncertain] = frase DUDOSA: el reconocedor la enseñó como parcial pero el
 * turno terminó sin confirmarla (p. ej. «sin coincidencia»). Se entrega igual
 * para no perder texto que el usuario ya leyó en pantalla; se guarda marcada.
 */
data class FinalSegment(
    val text: String,
    val timestampMs: Long,
    val uncertain: Boolean = false,
)

/** Parámetros de una sesión de reconocimiento. */
data class RecognitionConfig(
    /** Etiqueta BCP-47: "zh-CN" (simplificado) o "zh-TW" (tradicional). */
    val languageTag: String = "zh-CN",
    /** Silencia el pitido que el servicio de Google emite al empezar a escuchar. */
    val muteBeep: Boolean = true,
    /**
     * Solo motor offline: dónde escribir la grabación de la sesión (m4a) —
     * el motor codifica el MISMO PCM que reconoce. El motor en línea lo ignora.
     */
    val recordToFile: java.io.File? = null,
)

/**
 * Abstracción del motor de reconocimiento de voz.
 *
 * v1 usa [GoogleSpeechEngine] (SpeechRecognizer nativo de Android, gratuito).
 * El diseño está preparado para añadir en v2 otros motores — p. ej. Vosk (offline)
 * o una API en la nube — implementando esta interfaz y registrándolos en
 * [SpeechEngineFactory], sin tocar UI ni ViewModel.
 */
interface SpeechEngine {
    /** Hipótesis parcial en curso: texto que aún puede cambiar. */
    val partial: StateFlow<String>

    /** Fragmentos finales confirmados, en orden de llegada. */
    val finals: Flow<FinalSegment>

    /** Estado del motor. */
    val state: StateFlow<EngineState>

    /** Número de reinicios internos (por resultado final o error) de la sesión actual. */
    val restartCount: StateFlow<Int>

    /** Empieza a escuchar. No hace nada si ya está escuchando. */
    fun start(config: RecognitionConfig)

    /** Deja de escuchar y libera el micrófono. Idempotente. */
    fun stop()

    /**
     * Instante (reloj del sistema) del último callback del reconocedor, sea
     * cual sea (listo para escuchar, error, parcial, final). Es la señal de
     * VIDA del motor: uno SANO responde siempre, también en silencio; uno
     * ahogado no responde nada. Por defecto "ahora mismo": los motores que no
     * lo implementan nunca se dan por muertos.
     */
    fun lastCallbackMs(): Long = System.currentTimeMillis()
}

/**
 * Los motores que implementan esta interfaz exponen una línea de diagnóstico
 * (errores, señales de vida…) para el registro por sesión de ClassController.
 */
interface DiagnosableEngine {
    val diagLine: StateFlow<String>
}
