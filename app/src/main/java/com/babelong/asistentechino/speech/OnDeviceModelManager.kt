package com.babelong.asistentechino.speech

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import java.util.concurrent.Executors

/**
 * Consulta el soporte on-device de Google para un idioma y PROVOCA la descarga
 * del modelo si está pendiente (comportamiento documentado de
 * checkRecognitionSupport: la consulta pone en marcha la descarga de los
 * idiomas "pending").
 *
 * El modelo de Google en el móvil es intermitente para zh-CN (Google lo elimina
 * bajo presión de almacenamiento); esta utilidad permite recuperarlo antes de
 * clase con una pulsación.
 */
object OnDeviceModelManager {

    private const val TAG = "ModelManager"

    /**
     * Llama a [onResult] en el HILO PRINCIPAL con un estado legible para el
     * usuario. No requiere sesión activa (de hecho, conviene parar la escucha
     * antes de comprobar).
     */
    fun checkSupport(context: Context, languageTag: String, onResult: (String) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        fun result(msg: String) = main.post { onResult(msg) }

        if (Build.VERSION.SDK_INT < 33) {
            result("La comprobación de modelo requiere Android 13+.")
            return
        }
        val recognizer = try {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        } catch (e: Exception) {
            result("No he podido crear el reconocedor en el dispositivo: ${e.message ?: "error"}")
            return
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, queryTag(languageTag))
        }

        // Red de seguridad: si el servicio no responde en 15 s, avisamos.
        val timeout = Runnable {
            result("El servicio de Google no responde al comprobar el modelo. " +
                "Prueba de nuevo con conexión a internet.")
        }
        main.postDelayed(timeout, 15_000)

        val executor = Executors.newSingleThreadExecutor()
        Log.d(TAG, "checkSupport: llamando a checkRecognitionSupport lang=$languageTag")
        recognizer.checkRecognitionSupport(intent, executor, object : RecognitionSupportCallback {
            override fun onSupportResult(support: RecognitionSupport) {
                Log.d(TAG, "onSupportResult: instalados=${support.installedOnDeviceLanguages} " +
                    "pendientes=${support.pendingOnDeviceLanguages} " +
                    "soportados=${support.supportedOnDeviceLanguages} online=${support.onlineLanguages}")
                main.removeCallbacks(timeout)
                recognizer.destroy()
                result(formatVerdict(languageTag, queryTag(languageTag), support))
            }

            override fun onError(error: Int) {
                Log.d(TAG, "onError comprobando soporte: $error")
                main.removeCallbacks(timeout)
                recognizer.destroy()
                result("Error comprobando el modelo (código $error). Prueba de nuevo.")
            }
        })
    }

    /**
     * Etiqueta que el servicio de Google usa para el modelo on-device. OJO:
     * para el chino NO es zh-CN/zh-TW sino cmn-Hans-CN / cmn-Hant-TW (etiqueta
     * ISO antigua) — consultando con zh-CN el servicio no matchea y nunca
     * dispara la descarga (bug de integración descubierto en pruebas).
     */
    /**
     * Etiqueta que el servicio de Google usa para el modelo on-device. OJO:
     * para el chino NO es zh-CN/zh-TW sino cmn-Hans-CN / cmn-Hant-TW — el
     * reconocedor on-device NO hace el alias y da code=12 con zh-CN
     * (descubierto en pruebas: modelo instalado y aún así code=12).
     */
    fun queryTag(languageTag: String): String = when (languageTag) {
        "zh-CN" -> "cmn-Hans-CN"
        "zh-TW" -> "cmn-Hant-TW"
        else -> languageTag
    }

    /**
     * DISPARA la descarga del modelo on-device para [languageTag].
     * checkRecognitionSupport solo INFORMA; la descarga exige
     * triggerModelDownload (API 34+). Estados vía [onStatus] (hilo principal).
     */
    fun triggerDownload(context: Context, languageTag: String, onStatus: (String) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        if (Build.VERSION.SDK_INT < 34) {
            // API 33: sin triggerModelDownload; la descarga se hace desde
            // Ajustes → Idiomas y entrada → Entrada de voz (sin conexión).
            onStatus("La descarga automática requiere Android 14+. " +
                "Descarga el modelo desde Ajustes → Idiomas y entrada → Entrada de voz (sin conexión).")
            return
        }
        val recognizer = try {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        } catch (e: Exception) {
            onStatus("No he podido crear el reconocedor en el dispositivo: ${e.message ?: "error"}")
            return
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, queryTag(languageTag))
        }
        val executor = Executors.newSingleThreadExecutor()
        Log.d(TAG, "triggerDownload lang=$languageTag query=${queryTag(languageTag)}")
        recognizer.triggerModelDownload(intent, executor, object : android.speech.ModelDownloadListener {
            override fun onScheduled() {
                Log.d(TAG, "descarga programada")
                main.post { onStatus("⬇ Descarga programada por el servicio de Google…") }
            }

            override fun onProgress(progress: Int) {
                main.post { onStatus("⬇ Descargando modelo… $progress%") }
            }

            override fun onSuccess() {
                Log.d(TAG, "descarga completada")
                main.post {
                    recognizer.destroy()
                    onStatus("✓ Modelo descargado. «Google en el móvil» ya debería funcionar.")
                }
            }

            override fun onError(error: Int) {
                Log.w(TAG, "error en la descarga: $error")
                main.post {
                    recognizer.destroy()
                    onStatus("✗ La descarga falló (código $error). Revisa la conexión y prueba de nuevo.")
                }
            }
        })
    }

    private fun formatVerdict(languageTag: String, query: String, support: RecognitionSupport): String {
        val instalados = support.installedOnDeviceLanguages
        val pendientes = support.pendingOnDeviceLanguages
        val soportados = support.supportedOnDeviceLanguages
        return when {
            query in instalados ->
                "✓ El modelo para $languageTag ($query) está instalado. " +
                    "Ya puedes usar «Google en el móvil»."
            query in pendientes ->
                "⬇ He disparado la descarga para $languageTag ($query). " +
                    "Necesita red; espera unos minutos y vuelve a comprobar."
            query in soportados ->
                "⬇ $languageTag ($query) está soportado pero no descargado. " +
                    "Pulsa de nuevo para provocar la descarga, o revisa la conexión."
            else ->
                "Sin modelo en el dispositivo para $languageTag. " +
                    "Instalados: ${instalados.ifEmpty { "ninguno" }}."
        }
    }
}
