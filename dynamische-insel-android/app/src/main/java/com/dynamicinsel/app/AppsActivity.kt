package com.dynamicinsel.app

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.TextView

/**
 * Alle Apps können in die Insel: Hier legt man pro App fest, ob sie automatisch
 * (Anrufe, Timer, Live-Updates, Lieferungen …), immer (jede laufende Meldung) oder gar nicht erscheint.
 */
class AppsActivity : Activity() {

    private class App(val pkg: String, val label: String, var icon: Drawable? = null)

    private lateinit var prefs: Prefs
    private var all: List<App> = emptyList()
    private var shown: List<App> = emptyList()
    private var active: Set<String> = emptySet()
    private lateinit var adapter: BaseAdapter

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        active = IslandHub.livePackages()

        val primary = obtainStyledAttributes(intArrayOf(android.R.attr.textColorPrimary)).let {
            val c = it.getColor(0, Color.BLACK); it.recycle(); c
        }
        val secondary = getColor(R.color.text_secondary)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(56), dp(18), 0)
            setBackgroundColor(getColor(R.color.bg))
        }
        root.addView(TextView(this).apply {
            text = "Apps in der Insel"
            textSize = 30f
            setTextColor(primary)
        })
        root.addView(TextView(this).apply {
            text = "Jede App kann in der Insel erscheinen. „Automatisch“ zeigt Anrufe, Timer, Navigation, " +
                "Downloads, Live-Updates und laufende Meldungen wie Lieferungen oder Fahrten. " +
                "„Immer“ zeigt jede laufende Meldung der App, „Aus“ gar nichts (auch keine Pop-ups)."
            textSize = 14f
            setTextColor(secondary)
            setPadding(0, dp(6), 0, dp(12))
        })
        val search = EditText(this).apply {
            hint = "App suchen"
            setSingleLine()
            textSize = 16f
        }
        root.addView(search, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val list = ListView(this).apply {
            divider = null
            clipToPadding = false
            setPadding(0, dp(6), 0, dp(32))
        }
        adapter = object : BaseAdapter() {
            override fun getCount() = shown.size
            override fun getItem(position: Int) = shown[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val row = (convertView as? LinearLayout) ?: makeRow(primary, secondary)
                val app = shown[position]
                val icon = row.getChildAt(0) as ImageView
                val texts = row.getChildAt(1) as LinearLayout
                if (app.icon == null) app.icon = try { packageManager.getApplicationIcon(app.pkg) } catch (_: Exception) { null }
                icon.setImageDrawable(app.icon)
                (texts.getChildAt(0) as TextView).text = app.label
                val mode = prefs.appMode(app.pkg)
                (texts.getChildAt(1) as TextView).apply {
                    text = modeLabel(mode) + if (app.pkg in active) " · gerade in der Insel" else ""
                    setTextColor(if (mode == LivePolicy.MODE_OFF) getColor(R.color.bad) else secondary)
                }
                return row
            }
        }
        list.adapter = adapter
        list.setOnItemClickListener { _, view, position, _ -> choose(view, shown[position]) }
        root.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = filter(s?.toString().orEmpty())
        })

        Thread {
            val pm = packageManager
            val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { it.activityInfo.packageName }
                .distinct()
                .filter { it != packageName }
                .map { pkg ->
                    App(pkg, try { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() } catch (_: Exception) { pkg })
                }
                // Gerade aktive und angepasste Apps zuerst, sonst alphabetisch.
                .sortedWith(compareBy<App>({ it.pkg !in active }, { prefs.appMode(it.pkg) == LivePolicy.MODE_AUTO }, { it.label.lowercase() }))
            runOnUiThread {
                all = apps
                filter(search.text.toString())
            }
        }.start()
    }

    private fun filter(q: String) {
        val t = q.trim().lowercase()
        shown = if (t.isEmpty()) all else all.filter { it.label.lowercase().contains(t) || it.pkg.contains(t) }
        adapter.notifyDataSetChanged()
    }

    private fun makeRow(primary: Int, secondary: Int): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64)
            setPadding(dp(4), dp(8), dp(4), dp(8))
        }
        row.addView(ImageView(this), LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(14) })
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(this).apply { textSize = 16f; setTextColor(primary); setSingleLine() })
        texts.addView(TextView(this).apply { textSize = 13f; setTextColor(secondary); setSingleLine() })
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    private fun modeLabel(mode: Int) = when (mode) {
        LivePolicy.MODE_ALWAYS -> "Immer zeigen"
        LivePolicy.MODE_OFF -> "Aus"
        else -> "Automatisch"
    }

    private fun choose(anchor: View, app: App) {
        val menu = PopupMenu(this, anchor, Gravity.END)
        menu.menu.add(0, LivePolicy.MODE_AUTO, 0, "Automatisch (empfohlen)")
        menu.menu.add(0, LivePolicy.MODE_ALWAYS, 1, "Immer zeigen – jede laufende Meldung")
        menu.menu.add(0, LivePolicy.MODE_OFF, 2, "Aus – nichts von dieser App")
        menu.setOnMenuItemClickListener { item ->
            prefs.setAppMode(app.pkg, item.itemId)
            adapter.notifyDataSetChanged()
            NotifListener.instance?.reclassifyAll()
            true
        }
        menu.show()
    }
}
