package com.dynamicinsel.app

import android.app.Activity
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private var diagView: TextView? = null
    private val diagLoop = object : Runnable {
        override fun run() {
            diagView?.text = if (IslandHub.islandRunning && IslandHub.diagnostics.isNotEmpty())
                "Messwerte: ${IslandHub.diagnostics}" else "Messwerte erscheinen, sobald die Bedienungshilfe läuft."
            handler.postDelayed(this, 1000)
        }
    }
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)

        findViewById<Button>(R.id.btnListener).setOnClickListener { openListenerSettings() }
        findViewById<Button>(R.id.btnA11y).setOnClickListener { openAccessibilitySettings() }
        findViewById<Button>(R.id.btnMic).setOnClickListener {
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), REQ_MIC)
        }
        findViewById<Button>(R.id.btnAppInfo).setOnClickListener {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }

        val look = findViewById<LinearLayout>(R.id.cardLook)
        addSlider(look, "Transparenz", Prefs.TRANSPARENCY, 35, 0, 80, "%")
        addSlider(look, "Breite", Prefs.WIDTH, Prefs.DEFAULT_WIDTH, 50, 200, "dp")
        addSlider(look, "Höhe", Prefs.HEIGHT, Prefs.DEFAULT_HEIGHT, 20, 50, "dp")
        addSlider(look, "Nach oben / unten", Prefs.OFFSET_Y, 0, -30, 60, "dp")
        addSlider(look, "Nach links / rechts", Prefs.OFFSET_X, 0, -150, 150, "dp")
        addSwitch(look, "Insel immer zeigen", "Auch ohne Aktivität als kleine Pille um die Kamera", Prefs.SHOW_IDLE, true)
        look.addView(Button(this).apply {
            text = "Position zurücksetzen"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setBackgroundResource(R.drawable.btn)
            setPadding(dp(18), 0, dp(18), 0)
            setOnClickListener {
                prefs.put(Prefs.OFFSET_X, 0)
                prefs.put(Prefs.OFFSET_Y, 0)
                prefs.put(Prefs.WIDTH, Prefs.DEFAULT_WIDTH)
                prefs.put(Prefs.HEIGHT, Prefs.DEFAULT_HEIGHT)
                recreate()
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)).apply { topMargin = dp(8) })
        diagView = TextView(this).apply {
            textSize = 12f
            setTextColor(getColor(R.color.text_secondary))
            setPadding(0, dp(12), 0, dp(4))
            setTextIsSelectable(true)
        }
        look.addView(diagView)

        val show = findViewById<LinearLayout>(R.id.cardShow)
        appsRow = addLinkRow(show, "Apps in der Insel", "") { startActivity(Intent(this, AppsActivity::class.java)) }
        addSwitch(show, "Schnellzugriff in der leeren Insel", "Runterziehen oder wegschnippen: Notiz (Samsung Notes) & Idee aufnehmen", Prefs.SHOW_QUICK, true)
        notesRow = addLinkRow(show, "Notiz öffnet …", "") { startActivity(Intent(this, NotesActivity::class.java)) }
        addSwitch(show, "Alle Benachrichtigungen stapeln", "Sammeln sich in der Insel · nach links oder rechts wischen löscht", Prefs.STACK_NOTIFICATIONS, true)
        addSwitch(show, "Neue Benachrichtigungen", "Kurz ausgeklappt mit Absender und Text", Prefs.SHOW_NOTIFICATIONS, true)
        addSwitch(show, "Musik & Medien", "Cover, Equalizer und Steuerung", Prefs.SHOW_MEDIA, true)
        addSwitch(show, "Anrufe, Timer & Live-Aktivitäten", "Anrufdauer, Countdown, Navigation, Downloads", Prefs.SHOW_LIVE, true)
        addSwitch(show, "Laden", "Akkustand beim Anstecken", Prefs.SHOW_CHARGING, true)
        addSwitch(show, "Ton-Modus", "Lautlos / Vibrieren / Ton an", Prefs.SHOW_RINGER, true)
        addSwitch(show, "Lautstärke in der Insel", "Lautstärketasten zeigen einen Balken in der Insel statt des Samsung-Reglers", Prefs.VOLUME_ISLAND, true)
        addSwitch(show, "Entsperr-Animation", "Kurzes Schloss, das beim Entsperren aufgeht", Prefs.SHOW_UNLOCK, true)

        val hide = findViewById<LinearLayout>(R.id.cardHide)
        addSwitch(hide, "Im Querformat", "z. B. bei Videos und Spielen", Prefs.HIDE_LANDSCAPE, true)
        addSwitch(hide, "Bei offener Benachrichtigungsleiste", "Damit Uhr und Schnelleinstellungen frei bleiben", Prefs.HIDE_SHADE, true)
        addSwitch(hide, "Im Vollbild (experimentell)", "Wenn die Statusleiste ausgeblendet ist", Prefs.HIDE_FULLSCREEN, false)

        findViewById<Button>(R.id.testNotice).setOnClickListener { testNotice() }
        findViewById<Button>(R.id.testTimer).setOnClickListener { testTimer() }
        findViewById<Button>(R.id.testCharge).setOnClickListener { testCharging() }
        findViewById<Button>(R.id.testStack).setOnClickListener { testStack() }
        findViewById<Button>(R.id.testNav).setOnClickListener { testNav() }
        findViewById<Button>(R.id.testTrain).setOnClickListener { testTrain() }
        findViewById<Button>(R.id.testDelivery).setOnClickListener { testDelivery() }
        findViewById<Button>(R.id.testUnlock).setOnClickListener {
            if (requireIsland()) IslandHub.postTransient(Content.Unlock)
        }
        findViewById<Button>(R.id.testQuick).setOnClickListener {
            if (requireIsland()) {
                IslandHub.openQuick()
                Toast.makeText(this, "Geht nur, wenn gerade nichts in der Insel läuft", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        updateStatus()
        // Status kurz nach dem Zurückkehren erneut prüfen (Dienste verbinden sich asynchron).
        handler.postDelayed({ updateStatus() }, 800)
        handler.removeCallbacks(diagLoop)
        handler.post(diagLoop)
    }

    override fun onPause() {
        handler.removeCallbacks(diagLoop)
        super.onPause()
    }

    // ---------------------------------------------------------------- Status

    private fun listenerGranted(): Boolean =
        getSystemService(NotificationManager::class.java)
            .isNotificationListenerAccessGranted(ComponentName(this, NotifListener::class.java))

    private fun a11yEnabled(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val me = ComponentName(this, IslandService::class.java)
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        updateStatus()
    }

    private fun updateStatus() {
        val ok = getColor(R.color.ok)
        val bad = getColor(R.color.bad)
        val l = listenerGranted()
        val a = a11yEnabled()
        val mic = RecorderService.hasMic(this)
        findViewById<TextView>(R.id.statusMic).apply {
            text = if (mic) "✓ Erlaubt – „Idee aufnehmen“ startet sofort" else "Für „Idee aufnehmen“ im Schnellzugriff"
            setTextColor(if (mic) ok else getColor(R.color.text_secondary))
        }
        findViewById<Button>(R.id.btnMic).visibility = if (mic) View.GONE else View.VISIBLE
        val off = prefs.appModeCount(LivePolicy.MODE_OFF)
        val always = prefs.appModeCount(LivePolicy.MODE_ALWAYS)
        notesRow?.text = prefs.notesChoiceLabel?.let { "Samsung Notes: $it" } ?: "Automatisch – neue Notiz in Samsung Notes"
        appsRow?.text = buildString {
            append("Alle Apps")
            if (off > 0) append(" · $off aus")
            if (always > 0) append(" · $always immer")
        }
        findViewById<TextView>(R.id.statusListener).apply {
            text = if (l) "✓ Erlaubt" else "Für Musik, Anrufe und Nachrichten"
            setTextColor(if (l) ok else getColor(R.color.text_secondary))
        }
        findViewById<TextView>(R.id.statusA11y).apply {
            text = when {
                a && IslandHub.islandRunning -> "✓ Aktiv – die Insel läuft"
                a -> "✓ Eingeschaltet"
                else -> "Nötig, um über der Statusleiste zu zeichnen"
            }
            setTextColor(if (a) ok else bad)
        }
        findViewById<Button>(R.id.btnListener).visibility = if (l) View.GONE else View.VISIBLE
        findViewById<Button>(R.id.btnA11y).visibility = if (a) View.GONE else View.VISIBLE
        val allOk = l && a
        findViewById<View>(R.id.restrictedHint).visibility = if (allOk) View.GONE else View.VISIBLE
        findViewById<View>(R.id.btnAppInfo).visibility = if (allOk) View.GONE else View.VISIBLE
    }

    private fun openListenerSettings() {
        val detail = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, ComponentName(this, NotifListener::class.java).flattenToString())
        try {
            startActivity(detail)
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
    }

    private fun openAccessibilitySettings() {
        Toast.makeText(this, "„Installierte Apps“ → Dynamische Insel → Einschalten", Toast.LENGTH_LONG).show()
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    // ---------------------------------------------------------------- Bausteine

    private var appsRow: TextView? = null
    private var notesRow: TextView? = null

    /** Zeile mit Pfeil, die eine weitere Seite öffnet; gibt die Unterzeile zurück. */
    private fun addLinkRow(parent: LinearLayout, label: String, hint: String, onClick: () -> Unit): TextView {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64)
            setPadding(0, dp(8), 0, dp(8))
            isClickable = true
            setOnClickListener { onClick() }
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(this).apply { text = label; textSize = 16f; setTextColor(currentPrimary()) })
        val sub = TextView(this).apply { text = hint; textSize = 13f; setTextColor(getColor(R.color.text_secondary)) }
        texts.addView(sub)
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(TextView(this).apply { text = "›"; textSize = 26f; setTextColor(getColor(R.color.text_secondary)) })
        parent.addView(row)
        return sub
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun addSlider(parent: LinearLayout, label: String, key: String, def: Int, min: Int, max: Int, unit: String) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val title = TextView(this).apply {
            text = label
            textSize = 16f
            setTextColor(currentPrimary())
        }
        val value = TextView(this).apply {
            textSize = 14f
            setTextColor(getColor(R.color.text_secondary))
            gravity = Gravity.END
        }
        head.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(value)
        val seek = SeekBar(this).apply {
            this.max = max - min
            progress = prefs.sp.getInt(key, def) - min
        }
        fun show(p: Int) {
            val v = p + min
            value.text = if (v > 0 && min < 0) "+$v $unit" else "$v $unit"
        }
        show(seek.progress)
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                show(p)
                if (fromUser) prefs.put(key, p + min)
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
        box.addView(head)
        box.addView(seek, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)))
        parent.addView(box)
    }

    private fun currentPrimary(): Int {
        val a = obtainStyledAttributes(intArrayOf(android.R.attr.textColorPrimary))
        val c = a.getColor(0, Color.BLACK)
        a.recycle()
        return c
    }

    private fun addSwitch(parent: LinearLayout, label: String, hint: String, key: String, def: Boolean) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64)
            setPadding(0, dp(8), 0, dp(8))
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(this).apply {
            text = label
            textSize = 16f
            setTextColor(currentPrimary())
        })
        texts.addView(TextView(this).apply {
            text = hint
            textSize = 13f
            setTextColor(getColor(R.color.text_secondary))
        })
        val sw = Switch(this).apply {
            isChecked = prefs.sp.getBoolean(key, def)
            setOnCheckedChangeListener { _, checked -> prefs.put(key, checked) }
        }
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(sw)
        row.setOnClickListener { sw.toggle() }
        parent.addView(row)
    }

    // ---------------------------------------------------------------- Tests

    private fun requireIsland(): Boolean {
        if (IslandHub.islandRunning) return true
        Toast.makeText(this, "Bitte zuerst die Bedienungshilfe einschalten (Schritt 2).", Toast.LENGTH_LONG).show()
        return false
    }

    private var testNoticeNo = 0

    /** Test-Nachricht: kurz ausgeklappt und danach im Stapel (mehrmals drücken = mehrere). */
    private fun testNotice() {
        if (!requireIsland()) return
        val samples = listOf(
            "Hallo 👋" to "So erscheinen neue Nachrichten in deiner Insel. Tippe auf „Antworten“ – oder zur Seite wischen löscht sie.",
            "Paket kommt heute" to "Deine Sendung wird zwischen 14 und 16 Uhr zugestellt.",
            "Erinnerung" to "Mama zurückrufen",
            "Neue E-Mail" to "Die Unterlagen für Montag sind im Anhang.",
        )
        val no = testNoticeNo++ % samples.size
        val (title, text) = samples[no]
        // Erste Test-Nachricht lässt sich direkt aus der Insel beantworten.
        val reply = if (no != 0) null else ReplyInfo(
            android.app.PendingIntent.getBroadcast(
                this, 7, Intent(this, ReplyTestReceiver::class.java),
                android.app.PendingIntent.FLAG_MUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
            ),
            arrayOf(android.app.RemoteInput.Builder(ReplyTestReceiver.KEY).setLabel("Antworten").build()),
            "Antworten",
        )
        val n = NoticeInfo(
            key = "test:notice:${System.currentTimeMillis()}",
            pkg = packageName,
            appLabel = "Dynamische Insel",
            icon = getDrawable(R.mipmap.ic_launcher),
            iconIsPerson = false,
            title = title,
            text = text,
            contentIntent = null,
            autoCancel = false,
            reply = reply,
        )
        IslandHub.putNotification(n)
        IslandHub.postNotice(n)
    }

    private fun testTimer(toast: Boolean = true) {
        if (!requireIsland()) return
        val key = "test:timer"
        val end = System.currentTimeMillis() + 60_000L
        IslandHub.putLive(
            LiveInfo(
                key = key,
                pkg = packageName,
                kind = LiveKind.CHRONO,
                appLabel = "Timer",
                appIcon = getDrawable(R.mipmap.ic_launcher),
                smallIcon = getDrawable(R.drawable.ic_timer),
                bigIcon = null,
                title = "Test-Timer",
                text = "1 Minute",
                shortText = null,
                color = NotifListener.ORANGE,
                chrono = true,
                chronoBase = end,
                countDown = true,
                progress = 0,
                progressMax = 0,
                indeterminate = false,
                actions = listOf(ActionInfo("Stopp", ActionInfo.NEUTRAL, null) { IslandHub.removeLive(key) }),
                contentIntent = null,
                priority = 80,
            )
        )
        handler.removeCallbacksAndMessages(key)
        handler.postAtTime({ IslandHub.removeLive(key) }, key, android.os.SystemClock.uptimeMillis() + 60_000L)
        if (toast) Toast.makeText(this, "Tippe auf die Insel, um sie aufzuklappen", Toast.LENGTH_SHORT).show()
    }

    /** Timer und Download gleichzeitig → zeigt das Stapeln (zweite Aktivität als Blase). */
    /** Fahrt wie bei Google Maps: Entfernung zählt runter, Route füllt sich, dann nächstes Manöver. */
    private fun testNav() {
        if (!requireIsland()) return
        val key = "test:nav"
        handler.removeCallbacksAndMessages(key)
        val steps = listOf(
            "Rechts abbiegen auf Leopoldstraße" to 800,
            "Links abbiegen auf Ludwigstraße" to 500,
        )
        val arrow = getDrawable(R.drawable.ic_turn)
        fun post(i: Int, meters: Int) {
            val instr = steps[i].first
            val dist = "$meters m"
            val done = (steps.take(i).sumOf { it.second } + steps[i].second - meters).toFloat() / 1300f
            val left = ((1f - done) * 12).toInt().coerceAtLeast(1)
            val nav = NavParser.parse("com.google.android.apps.maps", dist, instr,
                listOf("$left Min. · ${"%.1f".format((1f - done) * 3.4f).replace('.', ',')} km · Ankunft 14:32"), dist)
                .copy(arrow = arrow, fraction = done.coerceIn(0f, 1f))
            IslandHub.putLive(
                LiveInfo(
                    key = key, pkg = packageName, kind = LiveKind.NAVIGATION, appLabel = "Navigation",
                    appIcon = getDrawable(R.mipmap.ic_launcher), smallIcon = null, bigIcon = null,
                    title = dist, text = instr, shortText = dist, color = NotifListener.BLUE, chrono = false,
                    chronoBase = 0, countDown = false, progress = 0, progressMax = 0, indeterminate = false,
                    actions = emptyList(), contentIntent = null, priority = 75, nav = nav,
                )
            )
            val next = android.os.SystemClock.uptimeMillis() + 1000L
            when {
                meters > 0 && i < steps.lastIndex -> handler.postAtTime({ post(i, meters - 50) }, key, next)
                i < steps.lastIndex -> handler.postAtTime({ post(i + 1, steps[i + 1].second) }, key, next)
                else -> handler.postAtTime({ IslandHub.removeLive(key) }, key, next + 3000L)
            }
        }
        post(0, steps[0].second)
        Toast.makeText(this, "Test-Navigation läuft ca. 30 Sekunden", Toast.LENGTH_SHORT).show()
    }

    /** Bahnfahrt wie im DB Navigator: Zug, nächster Halt, Gleis, Verspätung, Halte. */
    private fun testTrain() {
        if (!requireIsland()) return
        val key = "test:train"
        handler.removeCallbacksAndMessages(key)
        val nav = NavParser.parse("de.hafas.android.db", "ICE 597 nach München Hbf",
            "Nächster Halt: Augsburg Hbf 14:32, Gleis 3 (+5)", listOf("noch 38 Min."))
            .copy(fraction = 0.56f, stops = listOf(0f, 0.22f, 0.48f, 0.7f, 1f).map { NavInfo.Mark(it, 0) })
        IslandHub.putLive(
            LiveInfo(
                key = key, pkg = packageName, kind = LiveKind.NAVIGATION, appLabel = "Bahnfahrt",
                appIcon = getDrawable(R.mipmap.ic_launcher), smallIcon = null, bigIcon = null,
                title = nav.instruction, text = nav.detail.orEmpty(), shortText = null,
                color = NotifListener.brighten(0xFFEC0016.toInt()), chrono = false, chronoBase = 0, countDown = false,
                progress = 0, progressMax = 0, indeterminate = false, actions = emptyList(), contentIntent = null,
                priority = 75, nav = nav,
            )
        )
        handler.postAtTime({ IslandHub.removeLive(key) }, key, android.os.SystemClock.uptimeMillis() + 20_000L)
        Toast.makeText(this, "Test-Bahnfahrt für 20 Sekunden", Toast.LENGTH_SHORT).show()
    }

    /** Essenslieferung wie bei Lieferando/Uber Eats: bestellt → Zubereitung → unterwegs → da. */
    private fun testDelivery() {
        if (!requireIsland()) return
        val key = "test:delivery-trip"
        handler.removeCallbacksAndMessages(key)
        val steps = listOf(
            Triple("Bestellung bestätigt", "Pizzeria Da Mario", "Ankunft 19:40–19:55"),
            Triple("Dein Essen wird zubereitet", "Pizzeria Da Mario", "25–35 Min."),
            Triple("Dein Essen ist unterwegs", "Fahrer Max · E-Bike", "8 Min."),
            Triple("Dein Essen ist da", "Fahrer Max wartet vor der Tür", ""),
        )
        fun post(i: Int) {
            val (title, text, sub) = steps[i]
            val trip = TripParser.parse("com.ubercab.eats", title, text, listOf(sub)) ?: return
            IslandHub.putLive(
                LiveInfo(
                    key = key, pkg = packageName, kind = LiveKind.TRIP, appLabel = "Lieferung",
                    appIcon = getDrawable(R.mipmap.ic_launcher), smallIcon = getDrawable(R.drawable.ic_bag), bigIcon = null,
                    title = title, text = text, shortText = null, color = NotifListener.BLUE, chrono = false,
                    chronoBase = 0, countDown = false, progress = 0, progressMax = 0, indeterminate = false,
                    actions = emptyList(), contentIntent = null, priority = 72, trip = trip,
                )
            )
            val next = android.os.SystemClock.uptimeMillis() + 5000L
            if (i < steps.lastIndex) handler.postAtTime({ post(i + 1) }, key, next)
            else handler.postAtTime({ IslandHub.removeLive(key) }, key, next)
        }
        post(0)
        Toast.makeText(this, "Test-Lieferung läuft ca. 20 Sekunden", Toast.LENGTH_SHORT).show()
    }

    private fun testStack() {
        if (!requireIsland()) return
        testTimer(toast = false)
        val key = "test:download"
        handler.removeCallbacksAndMessages(key)
        fun post(pct: Int) {
            IslandHub.putLive(
                LiveInfo(
                    key = key,
                    pkg = packageName,
                    kind = LiveKind.PROGRESS,
                    appLabel = "Dateien",
                    appIcon = getDrawable(R.mipmap.ic_launcher),
                    smallIcon = getDrawable(R.drawable.ic_next),
                    bigIcon = null,
                    title = "Urlaubsfotos.zip",
                    text = "Wird heruntergeladen …",
                    shortText = null,
                    color = NotifListener.BLUE,
                    chrono = false,
                    chronoBase = 0,
                    countDown = false,
                    progress = pct,
                    progressMax = 100,
                    indeterminate = false,
                    actions = emptyList(),
                    contentIntent = null,
                    priority = 50,
                )
            )
            val next = android.os.SystemClock.uptimeMillis() + 400L
            if (pct < 100) handler.postAtTime({ post(pct + 1) }, key, next)
            else handler.postAtTime({ IslandHub.removeLive(key) }, key, next + 1500L)
        }
        post(0)
        // Dritte Aktivität wie bei einer Liefer-App (laufende Meldung ohne besondere Kategorie).
        val del = "test:delivery"
        handler.removeCallbacksAndMessages(del)
        IslandHub.putLive(
            LiveInfo(
                key = del,
                pkg = packageName,
                kind = LiveKind.GENERIC,
                appLabel = "Lieferung",
                appIcon = getDrawable(R.mipmap.ic_launcher),
                smallIcon = getDrawable(R.drawable.ic_next),
                bigIcon = null,
                title = "Bestellung ist unterwegs",
                text = "Ankunft in etwa 8 Minuten",
                shortText = "8 Min",
                color = NotifListener.GREEN,
                chrono = false,
                chronoBase = 0,
                countDown = false,
                progress = 0,
                progressMax = 0,
                indeterminate = false,
                actions = emptyList(),
                contentIntent = null,
                priority = LivePolicy.priority(LiveKind.GENERIC, false),
            )
        )
        handler.postAtTime({ IslandHub.removeLive(del) }, del, android.os.SystemClock.uptimeMillis() + 60_000L)
        Toast.makeText(this, "Drei Aktivitäten – Insel nach unten ziehen, um alle zu sehen", Toast.LENGTH_SHORT).show()
    }

    private fun testCharging() {
        if (!requireIsland()) return
        val bm = getSystemService(android.os.BatteryManager::class.java)
        val level = bm?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 80
        IslandHub.postTransient(Content.Charging(level))
    }

    companion object {
        private const val REQ_MIC = 7
    }
}
