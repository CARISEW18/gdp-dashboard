package com.eljefe.mini

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager
import android.os.StatFs
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread

/**
 * Lädt das KI-Modell selbst herunter (statt mit dem Android-Download-Manager, der große
 * Dateien auf Samsung-Handys gern still in die Warteschlange „wartet auf WLAN“ stellt).
 * Läuft als Vordergrund-Dienst mit Fortschritt in der Benachrichtigung, setzt nach einem
 * Abbruch an derselben Stelle fort (.part-Datei) und meldet Fehler im Klartext.
 */
class ModelDownloadService : Service() {

    /** Zustand, den die App jede Sekunde anzeigt. */
    object State {
        @Volatile var running = false
        @Volatile var file = ""
        @Volatile var done = 0L
        @Volatile var total = 0L
        @Volatile var bytesPerSec = 0L
        @Volatile var error: String? = null
        @Volatile var finished = false
        @Volatile var cancel = false
        /** Nach dem Laden wird die Datei geprüft (Prüfsumme). */
        @Volatile var checking = false
    }

    private var worker: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            State.cancel = true
            return START_NOT_STICKY
        }
        val url = intent?.getStringExtra(EXTRA_URL) ?: return START_NOT_STICKY.also { stopSelf() }
        val name = intent.getStringExtra(EXTRA_FILE) ?: return START_NOT_STICKY.also { stopSelf() }
        val size = intent.getLongExtra(EXTRA_SIZE, 0L)
        val sha = intent.getStringExtra(EXTRA_SHA).orEmpty()
        if (State.running) return START_NOT_STICKY

        createChannel()
        val n = notification("Starte Download …", 0, 0)
        startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)

        State.running = true; State.file = name; State.error = null; State.finished = false
        State.cancel = false; State.total = size; State.bytesPerSec = 0; State.checking = false
        worker = thread(name = "model-download") { runDownload(url, name, size, sha) }
        return START_NOT_STICKY
    }

    private fun runDownload(url: String, name: String, expected: Long, sha: String) {
        val dir = ModelStore.dir(this)
        val part = File(dir, "$name.part")
        val target = File(dir, name)
        val wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "eljefe:download")
        @Suppress("DEPRECATION")
        val wifi = getSystemService(WifiManager::class.java).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "eljefe:download")
        wake.acquire(3 * 60 * 60 * 1000L)
        wifi.acquire()
        try {
            val free = StatFs(dir.absolutePath).availableBytes
            val need = expected - part.length()
            if (expected > 0 && free < need + 200_000_000) {
                throw IOException("Zu wenig Speicher: frei ${PhoneTools.size(free)}, gebraucht ${PhoneTools.size(need)}.")
            }
            var lastNotify = 0L
            ResumableDownload(
                userAgent = Crawler.USER_AGENT,
                isCancelled = { State.cancel },
                onProgress = { done, total, speed ->
                    State.done = done; State.total = total; State.bytesPerSec = speed
                    val now = System.currentTimeMillis()
                    if (now - lastNotify > 1500) { lastNotify = now; notifyProgress(null) }
                },
                onRetry = { n, max, why -> Log.add("Download: $why, neuer Versuch $n/$max"); notifyProgress("Verbindung weg, neuer Versuch $n/$max …") },
            ).run(url, part, expected)
            if (expected > 0 && part.length() != expected) {
                throw IOException("Datei unvollständig (${PhoneTools.size(part.length())} von ${PhoneTools.size(expected)}). Tipp „Weiter“.")
            }
            if (sha.isNotBlank()) {
                State.checking = true
                notifyProgress("Prüfe die Datei …")
                val actual = ModelStore.sha256(part) { State.done = it; if (State.cancel) throw IOException("Angehalten") }
                State.checking = false
                if (!actual.equals(sha, ignoreCase = true)) {
                    part.delete()
                    Prefs(this).pendingFile = ""
                    throw IOException("Die Datei kam beschädigt an (Prüfsumme falsch) und wurde gelöscht. Bitte noch einmal „Herunterladen“.")
                }
                Log.add("Prüfsumme stimmt: ${sha.take(12)}…")
            }
            target.delete()
            if (!part.renameTo(target)) throw IOException("Konnte die Datei nicht fertigstellen.")
            Prefs(this).apply { modelName = name; pendingFile = "" }
            // Andere Modelle (auch die alten .task-Dateien von 1.0/1.1) brauchen nur Platz.
            dir.listFiles()?.filter { it.name != name && !it.name.endsWith(".part") }?.forEach { it.delete() }
            LocalAi.get(this).resetBackends()
            State.finished = true
            finalNotification("KI-Modell ist bereit", "El Jefe kann jetzt richtig antworten.")
        } catch (e: Exception) {
            State.checking = false
            State.error = if (State.cancel) "Angehalten. „Weiter“ setzt an derselben Stelle fort." else (e.message ?: e.javaClass.simpleName)
            Log.add("Modell-Download: ${State.error}")
            if (!State.cancel) finalNotification("KI-Download angehalten", State.error ?: "")
        } finally {
            runCatching { wake.release() }
            runCatching { wifi.release() }
            State.running = false
            stopForeground(if (State.finished || State.cancel) STOP_FOREGROUND_REMOVE else STOP_FOREGROUND_DETACH)
            stopSelf()
        }
    }

    // ---------- Benachrichtigung ----------

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "KI-Download", NotificationManager.IMPORTANCE_LOW))
    }

    private fun openApp() = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
    )

    private fun notification(text: String, done: Long, total: Long): Notification {
        val cancel = PendingIntent.getService(
            this, 1, Intent(this, ModelDownloadService::class.java).setAction(ACTION_CANCEL), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("El Jefe lädt die KI")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp())
            .setProgress(1000, if (total > 0) (done * 1000 / total).toInt() else 0, total <= 0)
            .addAction(Notification.Action.Builder(null, "Anhalten", cancel).build())
            .build()
    }

    private fun notifyProgress(msg: String?) {
        val text = msg ?: progressText()
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification(text, State.done, State.total))
    }

    private fun finalNotification(title: String, text: String) {
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(openApp())
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID + 1, n)
    }

    companion object {
        private const val CHANNEL = "download"
        private const val NOTIF_ID = 7
        private const val ACTION_CANCEL = "cancel"
        private const val EXTRA_URL = "url"
        private const val EXTRA_FILE = "file"
        private const val EXTRA_SIZE = "size"
        private const val EXTRA_SHA = "sha"

        fun start(context: Context, c: ModelStore.Candidate) {
            context.startForegroundService(
                Intent(context, ModelDownloadService::class.java)
                    .putExtra(EXTRA_URL, c.url).putExtra(EXTRA_FILE, c.file).putExtra(EXTRA_SIZE, c.size)
                    .putExtra(EXTRA_SHA, c.sha256),
            )
            Prefs(context).apply { pendingRepo = c.repo; pendingFile = c.file; pendingSize = c.size; pendingSha = c.sha256 }
        }

        fun cancel(context: Context) {
            State.cancel = true
            context.startService(Intent(context, ModelDownloadService::class.java).setAction(ACTION_CANCEL))
        }

        fun progressText(): String {
            val s = State
            if (s.checking) return "Prüfe die Datei … ${if (s.total > 0) s.done * 100 / s.total else 0} %"
            val pct = if (s.total > 0) " (${s.done * 100 / s.total} %)" else ""
            val speed = if (s.bytesPerSec > 0) " · ${PhoneTools.size(s.bytesPerSec)}/s" else ""
            val eta = if (s.bytesPerSec > 0 && s.total > s.done) " · noch ca. ${PhoneTools.duration(((s.total - s.done) / s.bytesPerSec).toInt().coerceAtLeast(1))}" else ""
            return "${PhoneTools.size(s.done)} von ${if (s.total > 0) PhoneTools.size(s.total) else "?"}$pct$speed$eta"
        }
    }
}
