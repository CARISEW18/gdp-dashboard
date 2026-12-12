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
 * Android-Download-Manager geladen (läuft weiter, auch wenn die App zu ist).
 * Alternativ kann man eine .task-Datei vom Handy auswählen.
 */
object ModelStore {

    /** Reihenfolge = Vorliebe. Alle laufen mit MediaPipe auf dem Handy. */
    val CANDIDATES = listOf(
        "litert-community/Qwen2.5-1.5B-Instruct",
        "litert-community/Qwen2.5-3B-Instruct",
        "litert-community/Qwen2.5-0.5B-Instruct",
        "litert-community/DeepSeek-R1-Distill-Qwen-1.5B",
    )

    data class Candidate(val repo: String, val file: String, val size: Long) {
        val url get() = "https://huggingface.co/$repo/resolve/main/$file?download=true"
    }

    fun dir(context: Context): File =
        File(context.getExternalFilesDir(null) ?: context.filesDir, "modelle").apply { mkdirs() }

    /** Das zuletzt geladene, vollständige Modell. */
    fun current(context: Context): File? {
        val chosen = Prefs(context).modelName
        val files = dir(context).listFiles { f -> f.isFile && f.name.endsWith(".task") && f.length() > 50_000_000 }
            ?.toList().orEmpty()
        // Eine Datei, die gerade noch geladen wird, ist noch nicht benutzbar.
        val loading = progress(context)?.takeIf { it.third != DownloadManager.STATUS_SUCCESSFUL }
        val ready = files.filterNot { loading != null && it.name == chosen }
        return ready.firstOrNull { it.name == chosen } ?: ready.maxByOrNull { it.lastModified() }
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
            quant * 10_000 + ekv
        }

    /** Sucht online das erste frei ladbare Modell. Läuft im Hintergrund-Thread. */
    fun findCandidate(log: (String) -> Unit): Candidate? {
        for (repo in CANDIDATES) {
            try {
                val conn = URL("https://huggingface.co/api/models/$repo?blobs=true").openConnection() as HttpURLConnection
                conn.connectTimeout = 10_000; conn.readTimeout = 15_000
                conn.setRequestProperty("User-Agent", Crawler.USER_AGENT)
                if (conn.responseCode != 200) { log("$repo: nicht verfügbar (${conn.responseCode})"); continue }
                val json = JSONObject(conn.inputStream.bufferedReader().readText())
                val gated = json.opt("gated")
                if (gated != null && gated != false && gated.toString() != "false") {
                    log("$repo: braucht Anmeldung, übersprungen"); continue
                }
                val sib = json.getJSONArray("siblings")
                val files = (0 until sib.length()).map {
                    val o = sib.getJSONObject(it)
                    o.getString("rfilename") to o.optLong("size", 0L)
                }
                val best = pickFile(files) ?: run { log("$repo: keine passende Datei"); null } ?: continue
                return Candidate(repo, best.first, best.second)
            } catch (e: Exception) {
                log("$repo: ${e.javaClass.simpleName}")
            }
        }
        return null
    }

    fun startDownload(context: Context, c: Candidate): Long {
        val dm = context.getSystemService(DownloadManager::class.java)
        val target = File(dir(context), c.file)
        target.delete()
        val req = DownloadManager.Request(Uri.parse(c.url))
            .setTitle("El Jefe: KI-Modell")
            .setDescription(c.file)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalFilesDir(context, null, "modelle/${c.file}")
            .setAllowedOverMetered(true)
            .addRequestHeader("User-Agent", Crawler.USER_AGENT)
        val id = dm.enqueue(req)
        Prefs(context).apply { downloadId = id; modelName = c.file }
        return id
    }

    /** (geladen, gesamt, Status) oder null, wenn kein Download läuft. */
    fun progress(context: Context): Triple<Long, Long, Int>? {
        val id = Prefs(context).downloadId
        if (id < 0) return null
        val dm = context.getSystemService(DownloadManager::class.java)
        dm.query(DownloadManager.Query().setFilterById(id)).use { c ->
            if (!c.moveToFirst()) return null
            val done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
            val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
            val status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            return Triple(done, total, status)
        }
    }

    fun cancelDownload(context: Context) {
        val p = Prefs(context)
        if (p.downloadId >= 0) context.getSystemService(DownloadManager::class.java).remove(p.downloadId)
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
        cancelDownload(context)
        dir(context).listFiles()?.forEach { it.delete() }
        Prefs(context).modelName = ""
    }
}
