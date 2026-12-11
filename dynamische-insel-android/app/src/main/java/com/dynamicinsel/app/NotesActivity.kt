package com.dynamicinsel.app

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * Auswahl, wie "Notiz" in der Insel Samsung Notes öffnet. Listet die Einstiege, die Samsung Notes
 * auf diesem Handy anbietet. Antippen probiert den Einstieg sofort aus und merkt ihn sich.
 */
class NotesActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var list: LinearLayout
    private var primary = Color.BLACK
    private var secondary = Color.GRAY

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        primary = obtainStyledAttributes(intArrayOf(android.R.attr.textColorPrimary)).let {
            val c = it.getColor(0, Color.BLACK); it.recycle(); c
        }
        secondary = getColor(R.color.text_secondary)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(56), dp(18), dp(32))
        }
        root.addView(TextView(this).apply {
            text = "Notiz in der Insel"
            textSize = 30f
            setTextColor(primary)
        })
        root.addView(TextView(this).apply {
            text = "Das sind die Einstiege, die Samsung Notes auf deinem Handy anbietet. Tippe einen an: " +
                "Er wird sofort ausprobiert und ab jetzt für „Notiz“ in der Insel benutzt. " +
                "Öffnet sich keine neue, leere Notiz, nimm einfach den nächsten."
            textSize = 14f
            setTextColor(secondary)
            setPadding(0, dp(6), 0, dp(12))
        })
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(list)
        setContentView(ScrollView(this).apply {
            setBackgroundColor(getColor(R.color.bg))
            addView(root)
        })
        fill()
    }

    private fun fill() {
        list.removeAllViews()
        val chosen = prefs.notesChoice
        addRow("Automatisch (empfohlen)", "Die Insel sucht selbst den besten Einstieg", chosen == null) {
            prefs.setNotesChoice(null, null)
            Toast.makeText(this, "Automatisch – zum Testen in der Insel auf „Notiz“ tippen", Toast.LENGTH_SHORT).show()
            fill()
        }
        val entries = NotesLauncher.entries(this)
        if (entries.isEmpty()) {
            list.addView(TextView(this).apply {
                text = "Samsung Notes ist nicht installiert. „Notiz“ öffnet dann eine andere Notiz-App."
                textSize = 14f
                setTextColor(getColor(R.color.bad))
                setPadding(0, dp(12), 0, 0)
            })
            return
        }
        val autoFirst = entries.firstOrNull { it.auto }
        for (e in entries) {
            val kind = when (e.source) {
                NotesLauncher.SOURCE_SHORTCUT -> "Verknüpfung"
                NotesLauncher.SOURCE_ACTIVITY -> "Fenster"
                NotesLauncher.SOURCE_SHARE -> "Teilen"
                else -> "App"
            }
            val hint = buildString {
                append(kind).append(" · ").append(e.detail)
                if (chosen == null && e === autoFirst) append(" · wird automatisch benutzt")
            }
            addRow(e.label, hint, chosen == e.uri) {
                prefs.setNotesChoice(e.uri, e.label)
                val ok = try {
                    startActivity(NotesLauncher.prepare(e.intent)); true
                } catch (ex: Exception) {
                    false
                }
                Toast.makeText(
                    this,
                    if (ok) "Gespeichert. Keine neue Notiz? Zurück und den nächsten Eintrag nehmen."
                    else "Dieser Einstieg lässt sich nicht öffnen – bitte einen anderen wählen.",
                    Toast.LENGTH_LONG,
                ).show()
                if (!ok) prefs.setNotesChoice(null, null)
                fill()
            }
        }
    }

    private fun addRow(title: String, hint: String, selected: Boolean, onClick: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64)
            setPadding(dp(4), dp(8), dp(4), dp(8))
            isClickable = true
            setOnClickListener { onClick() }
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(this).apply { text = title; textSize = 16f; setTextColor(primary) })
        texts.addView(TextView(this).apply { text = hint; textSize = 13f; setTextColor(secondary) })
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(TextView(this).apply {
            text = "✓"
            textSize = 22f
            setTextColor(getColor(R.color.ok))
            visibility = if (selected) View.VISIBLE else View.INVISIBLE
        })
        list.addView(row)
    }

    override fun onResume() {
        super.onResume()
        if (::list.isInitialized) fill()
    }
}
