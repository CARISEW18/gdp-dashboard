package com.eljefe.mini

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import com.google.ai.edge.litertlm.SamplerConfig
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Die lokale KI: Gemma 4 über Googles LiteRT-LM, komplett auf dem Handy.
 * Ohne Modell-Datei gibt es nur die Kurzfassung ohne KI.
 *
 * Startschutz: Bevor ein Rechenweg (Grafikchip/Prozessor) gestartet wird, merkt sich die App das.
 * Stürzt sie dabei ab, nimmt sie beim nächsten Mal von selbst den anderen Weg.
 */
class LocalAi private constructor(private val context: Context) {

    private var engine: Engine? = null
    private var loadedPath: String? = null
    @Volatile private var running: Conversation? = null

    var backend: String = ""
        private set
    var loadSeconds: Int = 0
        private set

    val modelFile: File? get() = ModelStore.current(context)

    val maxTokens: Int get() = ModelStore.contextTokens(ModelStore.ramGb(context))

    /** Lädt das Modell (beim ersten Mal 10–30 Sekunden). Erst Grafikchip, sonst Prozessor. */
    @Synchronized
    fun ensureLoaded(): Boolean {
        val f = modelFile ?: return false
        if (engine != null && loadedPath == f.absolutePath) return true
        close()
        val prefs = Prefs(context)
        prefs.aiStarting.takeIf { it.isNotBlank() }?.let { crashed ->
            prefs.aiBroken = prefs.aiBroken + crashed
            Log.add("Der letzte KI-Start (${name(crashed)}) hat die App beendet. Nehme jetzt den anderen Weg.")
        }
        prefs.aiStarting = ""
        val order = listOf("gpu", "cpu").filter { it !in prefs.aiBroken }.ifEmpty { listOf("cpu") }
        for (b in order) {
            val started = System.currentTimeMillis()
            prefs.aiStarting = b
            try {
                val config = EngineConfig(
                    modelPath = f.absolutePath,
                    backend = if (b == "gpu") Backend.GPU() else Backend.CPU(),
                    maxNumTokens = maxTokens,
                    cacheDir = context.cacheDir.path,
                )
                val e = Engine(config)
                e.initialize()
                engine = e
                loadedPath = f.absolutePath
                backend = name(b)
                loadSeconds = ((System.currentTimeMillis() - started) / 1000).toInt()
                Log.add("KI ${f.name} läuft auf dem $backend (Start ${loadSeconds}s)")
                return true
            } catch (t: Throwable) {
                Log.add("KI-Start auf ${name(b)} fehlgeschlagen: ${t.message ?: t.javaClass.simpleName}")
            } finally {
                prefs.aiStarting = ""
            }
        }
        return false
    }

    /** Grobe Schätzung (Gemma-Token sind im Deutschen meist 3–4 Zeichen lang). */
    fun countTokens(text: String): Int = text.length / 3

    /**
     * Antwort Stück für Stück; [onPartial] bekommt jeweils den bisherigen Gesamttext.
     * Jede Anfrage ist ein eigenes, frisches Gespräch (nichts bleibt hängen).
     */
    @Synchronized
    fun generate(prompt: String, system: String? = null, onPartial: (String) -> Unit): String {
        val e = engine ?: error("Modell nicht geladen")
        val config = ConversationConfig(
            systemInstruction = system?.let { Contents.of(it) },
            samplerConfig = SamplerConfig(topK = 40, topP = 0.9, temperature = 0.4),
        )
        e.createConversation(config).use { conv ->
            running = conv
            val sb = StringBuilder()
            val done = CountDownLatch(1)
            var failure: Throwable? = null
            try {
                conv.sendMessageAsync(prompt, object : MessageCallback {
                    override fun onMessage(message: Message) {
                        merge(sb, textOf(message))
                        onPartial(clean(sb.toString()))
                    }
                    override fun onDone() = done.countDown()
                    override fun onError(throwable: Throwable) {
                        failure = throwable
                        done.countDown()
                    }
                })
                if (!done.await(8, TimeUnit.MINUTES)) {
                    conv.cancelProcess()
                    Log.add("KI hat nach 8 Minuten abgebrochen")
                }
            } finally {
                running = null
            }
            failure?.let { if (sb.isEmpty()) throw it else Log.add("KI unterbrochen: ${it.message}") }
            return clean(sb.toString())
        }
    }

    /** Bricht eine laufende Antwort ab (z. B. „Stopp“). */
    fun cancel() {
        runCatching { running?.cancelProcess() }
    }

    @Synchronized
    fun close() {
        try { engine?.close() } catch (_: Throwable) {}
        engine = null
        loadedPath = null
        backend = ""
    }

    /** Nach einem neuen Modell oder auf Wunsch: auch den Grafikchip wieder versuchen. */
    fun resetBackends() {
        Prefs(context).apply { aiBroken = emptySet(); aiStarting = "" }
        close()
    }

    companion object {
        @Volatile private var shared: LocalAi? = null

        /** Eine gemeinsame KI für App und Bedienungshilfe (das Modell braucht viel Speicher). */
        fun get(context: Context): LocalAi =
            shared ?: synchronized(this) { shared ?: LocalAi(context.applicationContext).also { shared = it } }

        fun name(backend: String) = if (backend == "gpu") "Grafikchip" else "Prozessor"

        fun textOf(message: Message): String =
            message.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }

        /** Hängt ein Stück an. Liefert die Laufzeit statt eines Stücks den ganzen Text, wird er ersetzt. */
        fun merge(sb: StringBuilder, piece: String) {
            if (piece.isEmpty()) return
            if (sb.length > 8 && piece.length > sb.length && piece.startsWith(sb)) {
                sb.setLength(0)
            }
            sb.append(piece)
        }

        /** Denk-Abschnitte und Steuerzeichen entfernen. */
        fun clean(s: String): String =
            s.replace(Regex("(?s)<think>.*?(</think>|$)"), "")
                .replace(Regex("<\\|[^|>]*\\|>"), "")
                .replace(Regex("</?(start_of_turn|end_of_turn|eos|bos)>"), "")
                .trim()
    }
}

/** Kleines Protokoll für die Anzeige „Was ist passiert?“. */
object Log {
    private val lines = ArrayDeque<String>()
    @Synchronized fun add(s: String) { lines.addLast(s); while (lines.size > 200) lines.removeFirst() }
    @Synchronized fun all(): String = lines.joinToString("\n")
}
