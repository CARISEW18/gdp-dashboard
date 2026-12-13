package com.dynamicinsel.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle

/**
 * Unsichtbare Hilfs-Aktivität: fragt (einmalig) nach dem Mikrofon und startet die Aufnahme
 * aus dem Vordergrund. Android gibt einem Dienst das Mikrofon nur, wenn die App beim Start
 * sichtbar ist – aus der Insel heraus (Hintergrund) würde sonst nur Stille aufgenommen.
 */
class RecordActivity : Activity() {

    private var started = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!RecorderService.hasMic(this)) {
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), REQ)
        }
    }

    override fun onResume() {
        super.onResume()
        // Erst hier ist die App wirklich im Vordergrund.
        if (!started && RecorderService.hasMic(this)) {
            started = true
            go()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        // Erlaubt → onResume startet gleich die Aufnahme.
        if (!RecorderService.hasMic(this)) close()
    }

    private fun go() {
        try {
            startForegroundService(
                Intent(this, RecorderService::class.java)
                    .setAction(RecorderService.ACTION_START)
                    .putExtra(RecorderService.EXTRA_FROM_ACTIVITY, true)
            )
        } catch (_: Exception) {
        }
        close()
    }

    private fun close() {
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    companion object {
        private const val REQ = 7

        fun launch(ctx: Context) {
            try {
                ctx.startActivity(
                    Intent(ctx, RecordActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                )
            } catch (_: Exception) {
            }
        }
    }
}
