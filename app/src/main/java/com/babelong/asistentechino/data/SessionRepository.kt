package com.babelong.asistentechino.data

import android.content.Context
import java.io.File
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Persistencia de sesiones como ficheros .txt en
 * <almacenamiento-externo-app>/clases/. Sin base de datos: así el export y el
 * "compartir" son triviales y el usuario puede leer los ficheros directamente.
 *
 * Formato de un fichero de sesión:
 * ```
 * # AsistenteChino v1
 * # inicio=2026-11-06 18:30:12
 * # idioma=zh-CN
 * 00:12	老师很好
 * 01:05	★我们开始上课
 * 01:20	≈这个句子
 * # motor-cambio=offline 19:31:40
 * # audio=2 61:28
 * # fin=2026-11-06 19:30:00
 * ```
 * Los marcadores van por delante del texto, primero ★ (importante) y luego ≈
 * (dudosa: el reconocedor no llegó a confirmarla). "# audio=<n> <mm:ss>" dice
 * en qué minuto de la clase empieza el segmento de audio `<id>.pN.m4a`.
 */
class SessionRepository(context: Context) {

    private val dir: File =
        File(context.getExternalFilesDir(null), "clases").apply { mkdirs() }

    /** Crea el fichero de una sesión nueva (con marca horaria única) y escribe su cabecera. */
    fun newSession(language: String, motor: String = "online"): File {
        val stamp = SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.US).format(Date())
        var candidate = File(dir, "$stamp.txt")
        var i = 1
        while (candidate.exists()) {
            candidate = File(dir, "${stamp}_$i.txt")
            i++
        }
        candidate.writeText(
            buildString {
                appendLine("# AsistenteChino v1")
                appendLine("# inicio=${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
                appendLine("# idioma=$language")
                appendLine("# motor=$motor")
            },
        )
        return candidate
    }

    /** Añade una línea al fichero de la sesión en curso (autoguardado). */
    fun appendLine(file: File, line: TranscriptLine) {
        file.appendText("${line.clockLabel()}\t${fileBody(line)}\n")
    }

    /** Cierra la sesión escribiendo la hora de fin. */
    fun finalize(file: File) {
        file.appendText("# fin=${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}\n")
    }

    /** Todas las sesiones guardadas, la más reciente primero. */
    fun listSessions(): List<Session> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".txt") }
            ?.sortedByDescending { it.lastModified() }
            ?.map { load(it) }
            .orEmpty()

    fun load(id: String): Session = load(File(dir, "$id.txt"))

    fun fileOf(id: String): File = File(dir, "$id.txt")

    /** Audio de la clase grabado junto a la transcripción (m4a), si existe. */
    fun audioFileOf(id: String): File = File(dir, "$id.m4a")

    /**
     * Segmento de audio N (N ≥ 2) — se crea cuando se cambia de motor a mitad
     * de clase y la grabación se traspasa al motor nuevo.
     */
    fun audioSegmentOf(id: String, index: Int): File =
        if (index <= 1) audioFileOf(id) else File(dir, "$id.p$index.m4a")

    /** Todos los segmentos de audio de una sesión, en orden. */
    fun audioSegmentsOf(id: String): List<File> {
        val main = audioFileOf(id)
        val extras = dir.listFiles { f -> f.name.startsWith("$id.p") && f.name.endsWith(".m4a") }
            ?.sortedBy { f -> Regex("""\.p(\d+)\.m4a$""").find(f.name)?.groupValues?.get(1)?.toIntOrNull() ?: 0 }
            .orEmpty()
        return (listOf(main).filter { it.exists() } + extras)
    }

    /** Añade una línea "# motor-cambio=<id>" con la hora actual. */
    fun appendMotorChange(file: File, engineId: String) {
        appendComment(file, "# motor-cambio=$engineId ${SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())}")
    }

    /**
     * Deja constancia del minuto de la clase en que empieza un segmento de
     * audio (línea "# audio=<n> <mm:ss>"): el reproductor la usa para saber a
     * qué parte pertenece cada línea de la transcripción.
     */
    fun appendAudioStart(file: File, segmentIndex: Int, offsetMs: Long) {
        appendComment(file, "# audio=$segmentIndex ${TranscriptLine(offsetMs.coerceAtLeast(0L), "").clockLabel()}")
    }

    /** Añade una línea de comentario; si la sesión ya se cerró, va antes del pie. */
    private fun appendComment(file: File, line: String) {
        val text = file.readText()
        file.writeText(
            if (text.contains("# fin=")) {
                // insertar antes del pie
                text.replace(Regex("""# fin=.*\n?$"""), "$line\n")
            } else {
                text.trimEnd('\n') + "\n" + line + "\n"
            },
        )
    }

    fun delete(id: String) {
        File(dir, "$id.txt").delete()
        dir.listFiles { f -> f.name == "$id.m4a" || (f.name.startsWith("$id.p") && f.name.endsWith(".m4a")) }
            ?.forEach { it.delete() }
    }

    /**
     * Borra el AUDIO de las sesiones más antiguas de [keepDays] días
     * (la transcripción .txt se conserva siempre). 0 = no borrar nunca.
     */
    fun cleanOldAudio(keepDays: Int) {
        if (keepDays <= 0) return
        val cutoff = System.currentTimeMillis() - keepDays.toLong() * 24 * 60 * 60 * 1000
        dir.listFiles { f -> f.isFile && f.name.endsWith(".txt") }
            ?.filter { it.lastModified() < cutoff }
            ?.forEach { txt ->
                val id = txt.nameWithoutExtension
                dir.listFiles { f -> f.name == "$id.m4a" || (f.name.startsWith("$id.p") && f.name.endsWith(".m4a")) }
                    ?.forEach { it.delete() }
            }
    }

    /** Cambia (o añade) el título de una sesión en su cabecera. */
    fun setTitle(id: String, title: String) {
        val file = File(dir, "$id.txt")
        if (!file.exists()) return
        val clean = title.trim().take(80)
        val lines = file.readLines().toMutableList()
        val idx = lines.indexOfFirst { it.startsWith("# titulo=") }
        if (clean.isEmpty()) {
            if (idx >= 0) lines.removeAt(idx)
        } else if (idx >= 0) {
            lines[idx] = "# titulo=$clean"
        } else {
            lines.add(1, "# titulo=$clean")
        }
        file.writeText(lines.joinToString("\n") + "\n")
    }

    /** Texto completo listo para copiar/exportar; ★ las importantes, ≈ las dudosas. */
    fun fullText(session: Session): String =
        session.lines.joinToString("\n") { exportLine(it) }

    /**
     * Marca/desmarca una línea por su offset y texto, reescribiendo el fichero
     * con cabecera y pie intactos (los ficheros son pequeños: reescribir es
     * trivial y evita ficheros de marcadores paralelos).
     */
    fun setImportant(file: File, offsetMs: Long, text: String, important: Boolean) {
        if (!file.exists()) return
        file.writeText(applyImportantMark(file.readText(), offsetMs, text, important))
    }

    private fun load(file: File): Session {
        val parsed = parse(file.readText())
        val startedAt = parsed.startedAt?.let {
            try {
                SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).parse(it)?.time
            } catch (_: ParseException) {
                null
            }
        } ?: file.lastModified()
        val files = audioSegmentsOf(file.nameWithoutExtension)
        return Session(
            id = file.nameWithoutExtension,
            startedAtMs = startedAt,
            language = parsed.language,
            title = parsed.title,
            lines = parsed.lines,
            audioFiles = files,
            audioStartMs = audioStartsMs(files.size, parsed.audioStarts, parsed.motorChanges, parsed.startedAt),
        )
    }

    data class ParsedSession(
        val startedAt: String?,
        val language: String,
        val title: String?,
        val lines: List<TranscriptLine>,
        /** Minuto ("mm:ss") en que empieza cada segmento, por número: 2 → "61:28". */
        val audioStarts: Map<Int, String> = emptyMap(),
        /** Hora ("HH:mm:ss") de cada cambio de motor, en orden. */
        val motorChanges: List<String> = emptyList(),
    )

    companion object {
        private val AUDIO_MARK = Regex("""^# audio=(\d+)\s+(\S+)""")

        /** Marcadores que van por delante del texto en el fichero: primero ★, luego ≈. */
        internal fun markersOf(line: TranscriptLine): String =
            (if (line.important) TranscriptLine.IMPORTANT_MARKER else "") +
                (if (line.uncertain) TranscriptLine.UNCERTAIN_MARKER else "")

        /** Lo que va tras el tabulador en el fichero: marcadores + texto. */
        internal fun fileBody(line: TranscriptLine): String = markersOf(line) + line.text

        /** Separa "★≈texto" en texto limpio y sus marcadores. */
        internal data class MarkedBody(val text: String, val important: Boolean, val uncertain: Boolean)

        internal fun splitMarkers(body: String): MarkedBody {
            var rest = body
            var important = false
            var uncertain = false
            if (rest.startsWith(TranscriptLine.IMPORTANT_MARKER)) {
                important = true
                rest = rest.removePrefix(TranscriptLine.IMPORTANT_MARKER).trimStart()
            }
            if (rest.startsWith(TranscriptLine.UNCERTAIN_MARKER)) {
                uncertain = true
                rest = rest.removePrefix(TranscriptLine.UNCERTAIN_MARKER).trimStart()
            }
            return MarkedBody(rest, important, uncertain)
        }

        /** Una línea tal y como sale al copiar/exportar (función pura, testeable). */
        fun exportLine(line: TranscriptLine): String {
            val marks = markersOf(line)
            val prefix = if (marks.isEmpty()) "" else "$marks "
            return "$prefix${line.clockLabel()}  ${line.text}"
        }

        /**
         * Offset (ms dentro de la clase) en que empieza cada segmento de audio.
         * El primero empieza en 0; los demás, por su línea "# audio=<n> <mm:ss>".
         * En sesiones antiguas sin esa línea se usa la hora del cambio de motor
         * que creó el segmento (el cambio n-ésimo abre el segmento n); si no se
         * puede saber, 0. Función pura, testeable.
         */
        fun audioStartsMs(
            parts: Int,
            audioMarks: Map<Int, String>,
            motorChanges: List<String>,
            startedAt: String?,
        ): List<Long> {
            // Hora del cambio menos hora de inicio → tiempo de clase transcurrido.
            // (Solo para sesiones antiguas; una clase que cruzara la medianoche
            // daría un negativo y esa parte se queda sin dato.)
            fun offsetDelCambio(hora: String): Long? {
                val inicio = startedAt?.substringAfter(' ')?.takeIf { it.contains(':') } ?: return null
                val delta = TranscriptLine.parseClock(hora) / 1000 - TranscriptLine.parseClock(inicio) / 1000
                return if (delta < 0) null else delta * 1000L
            }
            return (0 until parts).map { i ->
                when {
                    i == 0 -> 0L
                    audioMarks[i + 1] != null -> TranscriptLine.parseClock(audioMarks.getValue(i + 1))
                    else -> motorChanges.getOrNull(i - 1)?.let { offsetDelCambio(it) } ?: 0L
                }
            }
        }

        /**
         * Marca/desmarca en el texto del fichero la línea cuyo (offset, texto)
         * coincide, sin tocar cabeceras ni pie. Función pura, testeable.
         */
        fun applyImportantMark(
            fileText: String,
            offsetMs: Long,
            text: String,
            important: Boolean,
        ): String {
            val endsWithNewline = fileText.endsWith("\n")
            // OJO: lineSequence() emite una cadena vacía tras el \n final; se
            // recorta para no duplicar saltos de línea al reescribir.
            val out = fileText.trimEnd('\n').lineSequence().map { raw ->
                val line = raw.trimEnd()
                if (line.isEmpty() || line.startsWith("#")) return@map raw
                val tab = line.indexOf('\t')
                if (tab <= 0) return@map raw
                val clock = line.substring(0, tab)
                // El marcador ≈ (dudosa) se conserva tal cual: solo cambia la ★.
                val marked = splitMarkers(line.substring(tab + 1).trim())
                // El reloj del fichero es de SEGUNDOS; el offset en memoria puede
                // tener milisegundos (p. ej. 13.847 ms ⇔ "00:13" = 13.000 ms).
                // Se compara a precisión de segundo o nunca cuadraría en vivo.
                if (TranscriptLine.parseClock(clock) == offsetMs / 1000 * 1000 && marked.text == text) {
                    val markers = (if (important) TranscriptLine.IMPORTANT_MARKER else "") +
                        (if (marked.uncertain) TranscriptLine.UNCERTAIN_MARKER else "")
                    "${clock}\t$markers${marked.text}"
                } else {
                    raw
                }
            }.joinToString("\n")
            return if (endsWithNewline) "$out\n" else out
        }

        /** Parser puro (testeable en JVM sin Android). */
        fun parse(text: String): ParsedSession {
            var startedAt: String? = null
            var language = "zh-CN"
            var title: String? = null
            val lines = mutableListOf<TranscriptLine>()
            val audioStarts = mutableMapOf<Int, String>()
            val motorChanges = mutableListOf<String>()
            text.lineSequence().forEach { raw ->
                val line = raw.trimEnd()
                when {
                    line.startsWith("# inicio=") -> startedAt = line.removePrefix("# inicio=")
                    line.startsWith("# idioma=") -> language = line.removePrefix("# idioma=")
                    line.startsWith("# titulo=") -> title = line.removePrefix("# titulo=").trim().ifEmpty { null }
                    line.startsWith("# audio=") -> AUDIO_MARK.find(line)?.let { m ->
                        m.groupValues[1].toIntOrNull()?.let { n -> audioStarts[n] = m.groupValues[2] }
                    }
                    line.startsWith("# motor-cambio=") ->
                        line.substringAfterLast(' ').takeIf { it.contains(':') }?.let { motorChanges += it }
                    line.isEmpty() || line.startsWith("#") -> Unit
                    else -> {
                        val tab = line.indexOf('\t')
                        if (tab > 0) {
                            val body = line.substring(tab + 1).trim()
                            if (body.isNotEmpty()) {
                                val marked = splitMarkers(body)
                                lines += TranscriptLine(
                                    TranscriptLine.parseClock(line.substring(0, tab)),
                                    marked.text,
                                    marked.important,
                                    marked.uncertain,
                                )
                            }
                        } else if (line.isNotBlank()) {
                            lines += TranscriptLine(0L, line.trim())
                        }
                    }
                }
            }
            return ParsedSession(startedAt, language, title, lines, audioStarts, motorChanges)
        }
    }
}
