package com.dynamicinsel.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.MediaRecorder
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ln
import kotlin.math.max

/**
 * Nimmt eine Idee als Sprachnotiz auf (Vordergrund-Dienst mit Mikrofon). Die Datei landet in
 * „Recordings/Ideen“ (in „Eigene Dateien“ und jeder Musik-App zu finden). Solange die Aufnahme
 * läuft, steht sie als Live-Aktivität in der Insel – mit Wellenform, Zeit, Pause und Fertig.
 */
class RecorderService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var recorder: MediaRecorder? = null
    private var pfd: ParcelFileDescriptor? = null
    private var uri: Uri? = null
    private var segmentStart = 0L
    private var recordedBefore = 0L
    private var paused = false

    private val poll = object : Runnable {
        override fun run() {
            val r = recorder ?: return
            if (!paused) {
                val amp = try { r.maxAmplitude } catch (_: Exception) { 0 }
                // Logarithmisch, damit auch leises Sprechen sichtbar ausschlägt.
                val v = if (amp <= 0) 0f else (ln(amp.toFloat()) / ln(32767f)).coerceIn(0f, 1f)
                IslandHub.pushLevel(max(0f, (v - 0.35f) / 0.65f))
            }
            handler.postDelayed(this, LEVEL_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> start(intent.getBooleanExtra(EXTRA_FROM_ACTIVITY, false))
            ACTION_STOP -> finish(save = true)
            else -> if (recorder == null) stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (recorder != null) finish(save = true)
        if (instance === this) instance = null
        super.onDestroy()
    }

    // ---------------------------------------------------------------- Steuerung

    val elapsedMs: Long
        get() = recordedBefore + if (paused || recorder == null) 0L else System.currentTimeMillis() - segmentStart

    fun togglePause() {
        val r = recorder ?: return
        try {
            if (paused) {
                r.resume(); paused = false; segmentStart = System.currentTimeMillis()
            } else {
                recordedBefore = elapsedMs; r.pause(); paused = true
            }
        } catch (e: Exception) {
            Log.w(TAG, "Pause/Weiter fehlgeschlagen", e)
        }
        publish()
    }

    private fun start(fromActivity: Boolean) {
        if (recorder != null) return
        try {
            startForeground(NOTIF_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } catch (e: Exception) {
            // Android lässt das Mikrofon nur zu, wenn die App gerade "sichtbar" ist → über eine
            // unsichtbare Aktivität noch einmal starten.
            Log.w(TAG, "Vordergrund-Dienst nicht erlaubt", e)
            stopSelf()
            if (!fromActivity) RecordActivity.launch(this) else fail("Mikrofon nicht verfügbar")
            return
        }
        if (!hasMic(this)) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            fail("Mikrofon nicht erlaubt")
            return
        }
        val name = "Idee " + SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.GERMANY).format(Date()) + ".m4a"
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, name)
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
            put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_RECORDINGS + "/" + FOLDER)
            put(MediaStore.Audio.Media.TITLE, name.removeSuffix(".m4a"))
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        try {
            val u = contentResolver.insert(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
                ?: throw IllegalStateException("Kein Speicherplatz")
            uri = u
            val fd = contentResolver.openFileDescriptor(u, "w") ?: throw IllegalStateException("Datei nicht beschreibbar")
            pfd = fd
            val r = MediaRecorder(this)
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(128_000)
            r.setAudioSamplingRate(44_100)
            r.setAudioChannels(1)
            r.setOutputFile(fd.fileDescriptor)
            r.prepare()
            r.start()
            recorder = r
        } catch (e: Exception) {
            Log.w(TAG, "Aufnahme konnte nicht starten", e)
            recorder = null
            cleanup(delete = true)
            fail("Aufnahme konnte nicht starten")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        recordedBefore = 0L
        paused = false
        segmentStart = System.currentTimeMillis()
        IslandHub.clearLevels()
        handler.post(poll)
        publish()
    }

    /** Beendet die Aufnahme; bei [save] bleibt die Datei, sonst wird sie gelöscht. */
    fun finish(save: Boolean) {
        val r = recorder ?: return
        val duration = elapsedMs
        recorder = null
        handler.removeCallbacks(poll)
        var ok = save
        try {
            r.stop()
        } catch (e: Exception) {
            // Zu kurz (unter ~1 s) → MediaRecorder hat nichts geschrieben.
            ok = false
        }
        r.release()
        val u = uri
        cleanup(delete = !ok)
        IslandHub.removeLive(KEY)
        if (ok && u != null) {
            Prefs(this).putLastRecording(u.toString(), duration, System.currentTimeMillis())
            IslandHub.postNotice(
                NoticeInfo(
                    key = "rec:saved:$u",
                    pkg = packageName,
                    appLabel = "Sprachaufnahme",
                    icon = getDrawable(R.drawable.ic_mic_badge),
                    iconIsPerson = false,
                    title = "Idee gespeichert · ${fmt(duration)}",
                    text = "In „Recordings/$FOLDER“. Antippen zum Anhören.",
                    contentIntent = null,
                    autoCancel = false,
                    launch = listenIntent(u),
                )
            )
        } else if (save) {
            fail("Aufnahme war zu kurz")
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun cleanup(delete: Boolean) {
        runCatching { pfd?.close() }
        pfd = null
        val u = uri ?: return
        uri = null
        try {
            if (delete) contentResolver.delete(u, null, null)
            else contentResolver.update(u, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            Log.w(TAG, "MediaStore", e)
        }
    }

    private fun fail(msg: String) {
        IslandHub.removeLive(KEY)
        IslandHub.postNotice(
            NoticeInfo(
                key = "rec:fail:${System.currentTimeMillis()}", pkg = packageName, appLabel = "Sprachaufnahme",
                icon = getDrawable(R.drawable.ic_mic_badge), iconIsPerson = false, title = msg,
                text = "Bitte in der Insel-App das Mikrofon erlauben.", contentIntent = null, autoCancel = false,
            )
        )
    }

    private fun publish() {
        val elapsed = elapsedMs
        IslandHub.putLive(
            LiveInfo(
                key = KEY,
                pkg = packageName,
                kind = LiveKind.RECORDING,
                appLabel = "Sprachaufnahme",
                appIcon = null,
                smallIcon = getDrawable(R.drawable.ic_mic),
                bigIcon = null,
                title = if (paused) "Aufnahme pausiert" else "Idee wird aufgenommen",
                text = "Speichert in „Recordings/$FOLDER“",
                shortText = if (paused) fmt(elapsed) else null,
                color = NotifListener.RED,
                chrono = !paused,
                chronoBase = System.currentTimeMillis() - elapsed,
                countDown = false,
                progress = 0,
                progressMax = 0,
                indeterminate = false,
                actions = listOf(
                    ActionInfo(if (paused) "Weiter" else "Pause", ActionInfo.NEUTRAL, null) { instance?.togglePause() },
                    ActionInfo("Fertig", ActionInfo.NEGATIVE, null) { instance?.finish(save = true) },
                ),
                contentIntent = null,
                priority = LivePolicy.priority(LiveKind.RECORDING, true),
            )
        )
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Sprachaufnahme", NotificationManager.IMPORTANCE_LOW))
        }
        val stop = PendingIntent.getService(
            this, 1, Intent(this, RecorderService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("Idee wird aufgenommen")
            .setContentText("Tippe in der Insel auf „Fertig“, um zu speichern.")
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Fertig", stop).build())
            .build()
    }

    companion object {
        private const val TAG = "Insel"
        const val KEY = "rec:idee"
        const val FOLDER = "Ideen"
        private const val CHANNEL = "recording"
        private const val NOTIF_ID = 42
        private const val LEVEL_MS = 60L
        const val ACTION_START = "com.dynamicinsel.app.REC_START"
        const val ACTION_STOP = "com.dynamicinsel.app.REC_STOP"
        const val EXTRA_FROM_ACTIVITY = "from_activity"

        var instance: RecorderService? = null
            private set

        val isRecording get() = instance?.recorder != null

        fun hasMic(ctx: Context) =
            ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        /**
         * Startet eine Aufnahme – immer über die unsichtbare [RecordActivity], damit Android das
         * Mikrofon freigibt (und beim ersten Mal nach der Erlaubnis fragt).
         */
        fun start(ctx: Context) {
            if (isRecording) return
            RecordActivity.launch(ctx)
        }

        fun listenIntent(u: Uri): Intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(u, "audio/mp4")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)

        fun fmt(ms: Long): String {
            val s = ms / 1000
            return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
        }
    }
}
