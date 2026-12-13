package com.dynamicinsel.app

import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Empfängt die Antwort auf die Test-Nachricht aus den Einstellungen und zeigt sie kurz in der Insel. */
class ReplyTestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY)?.toString() ?: return
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            IslandHub.postTransient(Content.Toast("„$text“", R.drawable.ic_check, IslandView.GREEN))
        }, 1900)
    }

    companion object {
        const val KEY = "test_reply"
    }
}
