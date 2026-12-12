package com.eljefe.mini

import android.content.Context
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.google.mediapipe.tasks.genai.llminference.LlmInferenceSession
import java.io.File

/**
 * Die lokale KI: ein kleines Sprachmodell (MediaPipe, .task-Datei), das komplett
 * auf dem Handy läuft. Ohne Modell-Datei gibt es nur die Kurzfassung ohne KI.
 */
class LocalAi private constructor(private val context: Context) {

    private var engine: LlmInference? = null
    private var loadedPath: String? = null
    var backend: String = ""
        private set

    val modelFile: File? get() = ModelStore.current(context)

    val maxTokens: Int get() = modelFile?.let { ModelStore.contextTokens(it.name) } ?: 1280

    /** Lädt das Modell (dauert beim ersten Mal ein paar Sekunden). Erst GPU, sonst CPU. */
    @Synchronized
    fun ensureLoaded(): Boolean {
        val f = modelFile ?: return false
        if (engine != null && loadedPath == f.absolutePath) return true
        close()
        for (b in listOf(LlmInference.Backend.GPU, LlmInference.Backend.CPU)) {
            try {
                val options = LlmInference.LlmInferenceOptions.builder()
                    .setModelPath(f.absolutePath)
                    .setMaxTokens(maxTokens)
                    .setMaxTopK(40)
                    .setPreferredBackend(b)
                    .build()
                engine = LlmInference.createFromOptions(context, options)
                loadedPath = f.absolutePath
                backend = if (b == LlmInference.Backend.GPU) "Grafikchip" else "Prozessor"
                return true
            } catch (e: Throwable) {
                Log.add("KI-Start mit $b fehlgeschlagen: ${e.message}")
            }
        }
        return false
    }

    fun countTokens(text: String): Int = try {
        engine?.sizeInTokens(text) ?: (text.length / 3)
    } catch (_: Throwable) {
        text.length / 3
    }

    /** Antwort Stück für Stück; [onPartial] bekommt jeweils den bisherigen Gesamttext. */
    @Synchronized
    fun generate(prompt: String, onPartial: (String) -> Unit): String {
        val e = engine ?: error("Modell nicht geladen")
        val session = LlmInferenceSession.createFromOptions(
            e,
            LlmInferenceSession.LlmInferenceSessionOptions.builder()
                .setTopK(40).setTopP(0.9f).setTemperature(0.4f).build(),
        )
        try {
            session.addQueryChunk(prompt)
            val sb = StringBuilder()
            val result = session.generateResponseAsync { partial, _ ->
                if (partial != null) {
                    sb.append(partial)
                    onPartial(clean(sb.toString()))
                }
            }.get()
            val text = if (sb.isNotEmpty()) sb.toString() else (result ?: "")
            return clean(text)
        } finally {
            session.close()
        }
    }

    @Synchronized
    fun close() {
        try { engine?.close() } catch (_: Throwable) {}
        engine = null
        loadedPath = null
    }

    companion object {
        @Volatile private var shared: LocalAi? = null

        /** Eine gemeinsame KI für App und Bedienungshilfe (das Modell braucht viel Speicher). */
        fun get(context: Context): LocalAi =
            shared ?: synchronized(this) { shared ?: LocalAi(context.applicationContext).also { shared = it } }

        /** Denk-Abschnitte (Qwen3 u. a.) und Steuerzeichen entfernen. */
        fun clean(s: String): String =
            s.replace(Regex("(?s)<think>.*?(</think>|$)"), "")
                .replace(Regex("<\\|[^|>]*\\|>"), "")
                .trim()
    }
}

/** Kleines Protokoll für die Anzeige „Was ist passiert?“. */
object Log {
    private val lines = ArrayDeque<String>()
    @Synchronized fun add(s: String) { lines.addLast(s); while (lines.size > 200) lines.removeFirst() }
    @Synchronized fun all(): String = lines.joinToString("\n")
}
