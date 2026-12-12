package com.eljefe.mini

import android.app.ActivityManager
import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Welche KI aufs Handy kommt, wo sie liegt und wie sie geladen wird.
 *
 * Seit 1.2: Googles Gemma 4 im LiteRT-LM-Format (.litertlm). Für das Galaxy S26 Ultra
 * gibt es offizielle Messwerte (Modellkarte bei Hugging Face): E4B schreibt auf dem
 * Grafikchip ca. 22 Token/s, E2B ca. 52 Token/s. Beide frei ladbar, ohne Anmeldung.
 */
object ModelStore {

    /** Ein Modell zur Auswahl. Größe und Prüfsumme stammen von Hugging Face (Stand 12.12.2026). */
    data class Choice(
        val key: String,
        val title: String,
        val repo: String,
        val file: String,
        val size: Long,
        val sha256: String,
        val blurb: String,
        val minRamGb: Int,
    )

    val STRONG = Choice(
        key = "e4b",
        title = "Gemma 4 E4B",
        repo = "litert-community/gemma-4-E4B-it-litert-lm",
        file = "gemma-4-E4B-it.litertlm",
        size = 3_659_530_240L,
        sha256 = "0b2a8980ce155fd97673d8e820b4d29d9c7d99b8fa6806f425d969b145bd52e0",
        blurb = "Das klügste Modell, das auf dem Handy flüssig läuft. Versteht Deutsch gut.",
        minRamGb = 8,
    )

    val FAST = Choice(
        key = "e2b",
        title = "Gemma 4 E2B",
        repo = "litert-community/gemma-4-E2B-it-litert-lm",
        file = "gemma-4-E2B-it.litertlm",
        size = 2_588_147_712L,
        sha256 = "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c",
        blurb = "Doppelt so schnell und kleiner, aber etwas weniger schlau.",
        minRamGb = 6,
    )

    val CHOICES = listOf(STRONG, FAST)

    const val EXT = ".litertlm"

    data class Candidate(val repo: String, val file: String, val size: Long, val sha256: String = "") {
        val url get() = "https://huggingface.co/$repo/resolve/main/$file?download=true"
    }

    fun Choice.candidate() = Candidate(repo, file, size, sha256)

    fun dir(context: Context): File =
        File(context.getExternalFilesDir(null) ?: context.filesDir, "modelle").apply { mkdirs() }

    /** Arbeitsspeicher des Handys in GB (das S26 Ultra hat 12 oder 16). */
    fun ramGb(context: Context): Double {
        val mi = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(mi)
        return mi.totalMem / 1_000_000_000.0
    }

    /** Das beste Modell, das in den Speicher passt (0 = unbekannt). Android meldet etwas weniger als auf der Packung steht. */
    fun recommended(ramGb: Double): Choice = if (ramGb <= 0.5 || ramGb >= STRONG.minRamGb - 1.0) STRONG else FAST

    fun choiceFor(fileName: String): Choice? = CHOICES.firstOrNull { it.file == fileName }

    /** Das geladene, vollständige Modell (halbe Downloads heißen „….part“ und zählen nicht). */
    fun current(context: Context): File? {
        val chosen = Prefs(context).modelName
        val files = dir(context).listFiles { f -> f.isFile && f.name.endsWith(EXT) && f.length() > 50_000_000 }
            ?.toList().orEmpty()
        return files.firstOrNull { it.name == chosen } ?: files.maxByOrNull { it.lastModified() }
    }

    /** Modelle der Version 1.0/1.1 (MediaPipe, .task). Die neue Laufzeit braucht sie nicht mehr. */
    fun legacy(context: Context): List<File> =
        dir(context).listFiles { f -> f.isFile && (f.name.endsWith(".task") || f.name.endsWith(".task.part")) }?.toList().orEmpty()

    /** Ein angefangener Download, der fortgesetzt werden kann. */
    fun partial(context: Context): Pair<Candidate, Long>? {
        val p = Prefs(context)
        if (p.pendingFile.isBlank() || !p.pendingFile.endsWith(EXT)) return null
        val part = File(dir(context), p.pendingFile + ".part")
        if (!part.exists()) return null
        return Candidate(p.pendingRepo, p.pendingFile, p.pendingSize, p.pendingSha) to part.length()
    }

    /** Gedächtnis (Kontext) in Token. Gemma 4 kann mehr, aber 4096 reicht für 14 Auszüge und bleibt sparsam. */
    fun contextTokens(ramGb: Double): Int = if (ramGb <= 0.5 || ramGb >= 7.0) 4096 else 2048

    /**
     * Fragt Hugging Face nach der aktuellen Größe und Prüfsumme. Ist die Seite nicht erreichbar,
     * gelten die eingebauten Werte – der Download prüft die Datei am Ende ohnehin.
     */
    fun findCandidate(choice: Choice, log: (String) -> Unit): Candidate {
        try {
            val conn = URL("https://huggingface.co/api/models/${choice.repo}?blobs=true").openConnection() as HttpURLConnection
            conn.connectTimeout = 15_000; conn.readTimeout = 20_000
            conn.setRequestProperty("User-Agent", Crawler.USER_AGENT)
            if (conn.responseCode == 200) {
                candidateFrom(choice, conn.inputStream.bufferedReader().readText(), log)?.let { return it }
            } else {
                log("${choice.repo}: HTTP ${conn.responseCode}, nehme die eingebauten Angaben")
            }
        } catch (e: Exception) {
            log("Hugging Face: ${e.javaClass.simpleName} ${e.message ?: ""}".trim())
        }
        return choice.candidate()
    }

    /** Antwort der Hugging-Face-Schnittstelle → Datei mit Größe und Prüfsumme (oder null mit Grund im Protokoll). */
    fun candidateFrom(choice: Choice, jsonText: String, log: (String) -> Unit = {}): Candidate? {
        val json = JSONObject(jsonText)
        val gated = json.opt("gated")
        if (gated != null && gated != false && gated.toString() != "false") {
            log("${choice.repo}: braucht jetzt eine Anmeldung"); return null
        }
        val sib = json.getJSONArray("siblings")
        val files = (0 until sib.length()).map { sib.getJSONObject(it) }
        val f = files.firstOrNull { it.getString("rfilename") == choice.file }
            ?: run { log("${choice.repo}: ${choice.file} fehlt"); return null }
        val size = f.optLong("size", 0L).takeIf { it > 0 } ?: choice.size
        val sha = f.optJSONObject("lfs")?.optString("sha256").orEmpty().ifBlank { choice.sha256 }
        return Candidate(choice.repo, choice.file, size, sha)
    }

    /** SHA-256 einer Datei als Hex-Text (für 3,6 GB braucht das Handy etwa 10–20 Sekunden). */
    fun sha256(file: File, onProgress: (Long) -> Unit = {}): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(1 shl 20)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
                total += n
                onProgress(total)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Räumt einen hängenden Download der Version 1.0 (Android-Download-Manager) weg. */
    fun cleanupLegacy(context: Context) {
        val p = Prefs(context)
        if (p.downloadId < 0) return
        runCatching {
            val dm = context.getSystemService(DownloadManager::class.java)
            dm.query(DownloadManager.Query().setFilterById(p.downloadId)).use { c ->
                val ok = c.moveToFirst() && c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) == DownloadManager.STATUS_SUCCESSFUL
                if (!ok) dm.remove(p.downloadId) // löscht auch die halbe Datei
            }
        }
        p.downloadId = -1
    }

    /** Löscht die alten MediaPipe-Modelle (nur nachdem das neue Modell vollständig da ist). */
    fun deleteLegacy(context: Context): Long {
        var freed = 0L
        legacy(context).forEach { freed += it.length(); it.delete() }
        if (Prefs(context).pendingFile.endsWith(".task")) Prefs(context).pendingFile = ""
        return freed
    }

    /** Eine .litertlm-Datei, die der Nutzer ausgewählt hat, in den App-Ordner kopieren. */
    fun import(context: Context, uri: Uri, name: String, onProgress: (Long) -> Unit): File {
        val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_").let { if (it.endsWith(EXT)) it else "$it$EXT" }
        val target = File(dir(context), safe)
        val tmp = File(dir(context), "$safe.import")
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
        Prefs(context).apply { modelName = ""; pendingFile = ""; pendingRepo = ""; pendingSize = 0; pendingSha = "" }
    }
}
