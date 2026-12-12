package com.eljefe.mini

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Wo das KI-Modell liegt und wie es aufs Handy kommt.
 *
 * Download: über die öffentliche Hugging-Face-Schnittstelle wird in einer Liste frei
 * zugänglicher Modelle (ohne Anmeldung) die passende .task-Datei gesucht und mit dem
 * eigenen [ModelDownloadService] geladen. Alternativ kann man eine .task-Datei vom Handy auswählen.
 */
object ModelStore {

    /** Reihenfolge = Vorliebe. Alle laufen mit MediaPipe auf dem Handy (geprüft: frei ladbar, ohne Anmeldung). */
    val CANDIDATES = listOf(
        "litert-community/Qwen2.5-1.5B-Instruct",
        "litert-community/Qwen2.5-0.5B-Instruct",
        "litert-community/DeepSeek-R1-Distill-Qwen-1.5B",
    )
    const val SMALL = "litert-community/Qwen2.5-0.5B-Instruct"

    data class Candidate(val repo: String, val file: String, val size: Long) {
        val url get() = "https://huggingface.co/$repo/resolve/main/$file?download=true"
    }

    fun dir(context: Context): File =
        File(context.getExternalFilesDir(null) ?: context.filesDir, "modelle").apply { mkdirs() }

    /** Das zuletzt geladene, vollständige Modell (halbe Downloads heißen „….task.part“ und zählen nicht). */
    fun current(context: Context): File? {
        val chosen = Prefs(context).modelName
        val files = dir(context).listFiles { f -> f.isFile && f.name.endsWith(".task") && f.length() > 50_000_000 }
            ?.toList().orEmpty()
        return files.firstOrNull { it.name == chosen } ?: files.maxByOrNull { it.lastModified() }
    }

    /** Ein angefangener Download, der fortgesetzt werden kann. */
    fun partial(context: Context): Pair<Candidate, Long>? {
        val p = Prefs(context)
        if (p.pendingFile.isBlank()) return null
        val part = File(dir(context), p.pendingFile + ".part")
        if (!part.exists()) return null
        return Candidate(p.pendingRepo, p.pendingFile, p.pendingSize) to part.length()
    }

    /** Kontextlänge aus dem Dateinamen ("…_ekv4096.task" → 4096). */
    fun contextTokens(fileName: String): Int =
        Regex("""ekv(\d{3,5})""").find(fileName)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(512, 4096) ?: 1280

    /** Wählt aus der Dateiliste eines Modells die beste .task-Datei fürs Handy. */
    fun pickFile(files: List<Pair<String, Long>>): Pair<String, Long>? =
        files.filter { (n, _) ->
            n.endsWith(".task") && !n.contains("web", true) && !n.contains("f32", true) && !n.contains("/")
        }.maxByOrNull { (n, _) ->
            val ekv = contextTokens(n).coerceAtMost(4096)
            val quant = when {
                n.contains("q8", true) -> 3
                n.contains("q4", true) -> 2
                else -> 1
            }
            quant * 10_000 + ekv + (if (n.contains("multi-prefill", true)) 1 else 0)
        }

    /** Sucht online das erste frei ladbare Modell. Läuft im Hintergrund-Thread. */
    fun findCandidate(small: Boolean, log: (String) -> Unit): Candidate? {
        val order = if (small) listOf(SMALL) + CANDIDATES.filter { it != SMALL } else CANDIDATES
        for (repo in order) {
            try {
                val conn = URL("https://huggingface.co/api/models/$repo?blobs=true").openConnection() as HttpURLConnection
                conn.connectTimeout = 15_000; conn.readTimeout = 20_000
                conn.setRequestProperty("User-Agent", Crawler.USER_AGENT)
                if (conn.responseCode != 200) { log("$repo: nicht verfügbar (HTTP ${conn.responseCode})"); continue }
                val c = candidateFrom(repo, conn.inputStream.bufferedReader().readText(), log) ?: continue
                return c
            } catch (e: Exception) {
                log("$repo: ${e.javaClass.simpleName} ${e.message ?: ""}".trim())
            }
        }
        return null
    }

    /** Antwort der Hugging-Face-Schnittstelle → beste Datei (oder null mit Grund im Protokoll). */
    fun candidateFrom(repo: String, jsonText: String, log: (String) -> Unit = {}): Candidate? {
        val json = JSONObject(jsonText)
        val gated = json.opt("gated")
        if (gated != null && gated != false && gated.toString() != "false") {
            log("$repo: braucht Anmeldung, übersprungen"); return null
        }
        val sib = json.getJSONArray("siblings")
        val files = (0 until sib.length()).map {
            val o = sib.getJSONObject(it)
            o.getString("rfilename") to o.optLong("size", 0L)
        }
        val best = pickFile(files) ?: run { log("$repo: keine passende Datei"); return null }
        return Candidate(repo, best.first, best.second)
    }

    /** Räumt einen hängenden Download der Version 1.0 (Android-Download-Manager) weg. */
    fun cleanupLegacy(context: Context) {
        val p = Prefs(context)
        if (p.downloadId < 0) return
        runCatching {
            val dm = context.getSystemService(DownloadManager::class.java)
            dm.query(DownloadManager.Query().setFilterById(p.downloadId)).use { c ->
                val ok = c.moveToFirst() && c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) == DownloadManager.STATUS_SUCCESSFUL
                if (!ok) {
                    dm.remove(p.downloadId) // löscht auch die halbe Datei
                    if (p.modelName.isNotBlank()) File(dir(context), p.modelName).delete()
                }
            }
        }
        p.downloadId = -1
    }

    /** Eine .task-Datei, die der Nutzer ausgewählt hat, in den App-Ordner kopieren. */
    fun import(context: Context, uri: Uri, name: String, onProgress: (Long) -> Unit): File {
        val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_").let { if (it.endsWith(".task")) it else "$it.task" }
        val target = File(dir(context), safe)
        val tmp = File(dir(context), "$safe.part")
        context.contentResolver.openInputStream(uri)!!.use { input ->
            tmp.outputStream().use { out ->
                val buf = ByteArray(1 shl 20)
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    total += n
                    onProgress(total)
                }
            }
        }
        target.delete()
        tmp.renameTo(target)
        Prefs(context).modelName = target.name
        return target
    }

    fun delete(context: Context) {
        ModelDownloadService.cancel(context)
        dir(context).listFiles()?.forEach { it.delete() }
        Prefs(context).apply { modelName = ""; pendingFile = ""; pendingRepo = ""; pendingSize = 0 }
    }
}
