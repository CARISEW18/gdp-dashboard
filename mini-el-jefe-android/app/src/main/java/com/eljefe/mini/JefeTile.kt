package com.eljefe.mini

import android.app.PendingIntent
import android.content.Intent
import android.service.quicksettings.TileService

/** Kachel in den Schnelleinstellungen: öffnet El Jefe und hört sofort auf den Geheimcode. */
class JefeTile : TileService() {
    override fun onClick() {
        super.onClick()
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(MainActivity.EXTRA_LISTEN, true)
        val pi = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        startActivityAndCollapse(pi)
    }
}
