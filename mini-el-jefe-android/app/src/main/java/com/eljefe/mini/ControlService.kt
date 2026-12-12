package com.eljefe.mini

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Bedienungshilfe: Damit kann El Jefe den Bildschirm lesen, tippen, schreiben und wischen.
 * Sie tut nur etwas, wenn El Jefe wach ist und du einen Auftrag gibst. Während sie arbeitet,
 * steht unten eine Leiste mit „Stopp“. Riskante Knöpfe (Senden, Kaufen, Löschen …) drückt
 * sie erst, wenn du in der Leiste „Erlauben“ tippst.
 */
class ControlService : AccessibilityService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var task: Job? = null
    private var bar: LinearLayout? = null
    private var barText: TextView? = null
    private var allowBtn: Button? = null
    private var pendingConfirm: CompletableDeferred<Boolean>? = null
    private var nodes: List<AccessibilityNodeInfo> = emptyList()

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        scope.cancel()
        hideBar()
        super.onDestroy()
    }

    val busy: Boolean get() = task?.isActive == true

    fun stop() {
        task?.cancel()
        pendingConfirm?.complete(false)
        hideBar()
    }

    // ---------- Bildschirm lesen ----------

    /** Bedienelemente des aktiven Fensters, durchnummeriert (höchstens 40). */
    fun screen(): List<ScreenNode> {
        val root = rootInActiveWindow ?: return emptyList()
        val found = mutableListOf<AccessibilityNodeInfo>()
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 40 || found.size >= 40) return
            if (!n.isVisibleToUser) return
            val label = label(n)
            val useful = (n.isClickable || n.isEditable || n.isCheckable || n.isLongClickable) && label.isNotBlank() ||
                (n.childCount == 0 && label.length >= 2)
            if (useful && n.packageName != packageName) found += n
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        nodes = found
        return found.mapIndexed { i, n -> ScreenNode(i + 1, kind(n), label(n).take(45)) }
    }

    fun currentApp(): String = rootInActiveWindow?.packageName?.toString() ?: "?"

    private fun label(n: AccessibilityNodeInfo): String {
        val t = n.text?.toString()?.trim().orEmpty()
        val d = n.contentDescription?.toString()?.trim().orEmpty()
        val h = n.hintText?.toString()?.trim().orEmpty()
        val base = listOf(t, d).filter { it.isNotBlank() }.distinct().joinToString(" · ")
        if (base.isNotBlank()) return base.replace('\n', ' ')
        if (h.isNotBlank()) return "Hinweis: $h"
        // Bei Symbol-Knöpfen ohne Text hilft oft der Name im Layout („search_button“).
        return n.viewIdResourceName?.substringAfterLast('/')?.replace('_', ' ').orEmpty()
    }

    private fun kind(n: AccessibilityNodeInfo): String = when {
        n.isEditable -> "Eingabefeld"
        n.isCheckable -> if (n.isChecked) "Schalter(an)" else "Schalter(aus)"
        n.isClickable -> "Knopf"
        else -> "Text"
    }

    // ---------- Handeln ----------

    fun tapNode(nr: Int): Boolean {
        val n = nodes.getOrNull(nr - 1) ?: return false
        var cur: AccessibilityNodeInfo? = n
        while (cur != null) {
            if (cur.isClickable && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            cur = cur.parent
        }
        val r = Rect().also { n.getBoundsInScreen(it) }
        return tapAt(r.exactCenterX(), r.exactCenterY())
    }

    fun labelOf(nr: Int): String = nodes.getOrNull(nr - 1)?.let { label(it) } ?: ""

    fun typeInto(nr: Int, text: String): Boolean {
        val n = nodes.getOrNull(nr - 1) ?: return false
        n.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        return n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    /** Tippt das Element, dessen Text am besten passt („tippe auf Einstellungen“). */
    fun tapByLabel(query: String): String {
        val list = screen()
        val hit = PhoneTools.bestMatch(query, list) { it.label } ?: return "Ich sehe „$query“ nicht auf dem Bildschirm."
        if (ControlAgent.isRisky(hit.label)) return "RISKY:${hit.nr}:${hit.label}"
        return if (tapNode(hit.nr)) "Getippt: „${hit.label}“." else "Tippen auf „${hit.label}“ hat nicht geklappt."
    }

    fun scroll(down: Boolean): Boolean {
        val root = rootInActiveWindow
        fun find(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (n == null) return null
            if (n.isScrollable && n.isVisibleToUser) return n
            for (i in 0 until n.childCount) find(n.getChild(i))?.let { return it }
            return null
        }
        val s = find(root)
        if (s != null && s.performAction(if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) return true
        val dm = resources.displayMetrics
        val x = dm.widthPixels / 2f
        val (y1, y2) = if (down) dm.heightPixels * 0.75f to dm.heightPixels * 0.3f else dm.heightPixels * 0.3f to dm.heightPixels * 0.75f
        return swipe(x, y1, x, y2)
    }

    fun back() = performGlobalAction(GLOBAL_ACTION_BACK)
    fun home() = performGlobalAction(GLOBAL_ACTION_HOME)

    private fun tapAt(x: Float, y: Float): Boolean {
        val p = Path().apply { moveTo(x, y) }
        return dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p, 0, 60)).build(), null, null)
    }

    private fun swipe(x1: Float, y1: Float, x2: Float, y2: Float): Boolean {
        val p = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
        return dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p, 0, 350)).build(), null, null)
    }

    /** Einfache Befehle ohne KI: tippen, zurück, Startbildschirm, wischen. */
    fun quick(cmd: Command, onFinish: (String) -> Unit) {
        if (busy) { onFinish("Ich bin schon an einer Aufgabe."); return }
        hideBar()
        task = scope.launch {
            delay(700) // bis El Jefe im Hintergrund ist
            val r = when (cmd) {
                is Command.Tap -> {
                    val s = tapByLabel(cmd.label)
                    if (s.startsWith("RISKY:")) {
                        val parts = s.split(":", limit = 3)
                        if (confirm("Darf ich „${parts[2]}“ tippen?")) {
                            if (tapNode(parts[1].toInt())) "Getippt: „${parts[2]}“." else "Tippen hat nicht geklappt."
                        } else "Nicht getippt."
                    } else s
                }
                is Command.Navigate -> when (cmd.action) {
                    "back" -> { back(); "Zurück." }
                    "home" -> { home(); "Startbildschirm." }
                    "down" -> { scroll(true); "Runtergewischt." }
                    else -> { scroll(false); "Hochgewischt." }
                }
                else -> "Das kann ich so nicht."
            }
            showBar(r, final = true)
            onFinish(r)
            delay(3500)
            hideBar()
        }
    }

    // ---------- Aufgabe mit der lokalen KI ----------

    fun startTask(goal: String, appName: String?, onFinish: (String) -> Unit) {
        if (busy) { onFinish("Ich bin schon an einer Aufgabe. Erst „Stopp“ tippen."); return }
        val ai = LocalAi.get(applicationContext)
        hideBar()
        task = scope.launch {
            showBar("El Jefe übernimmt …")
            val result = try {
                if (appName != null) {
                    val r = PhoneTools(this@ControlService).openApp(appName)
                    showBar(r.text)
                    delay(1800)
                }
                if (!withContext(Dispatchers.Default) { ai.ensureLoaded() }) {
                    "Für „Alles steuern“ brauche ich das KI-Modell. Lade es unter „KI-Modell“."
                } else loop(goal, ai)
            } catch (e: kotlinx.coroutines.CancellationException) {
                "Gestoppt."
            } catch (e: Exception) {
                "Fehler beim Steuern: ${e.message}"
            }
            Log.add("Steuern: $result")
            showBar(result, final = true)
            onFinish(result)
            delay(6000)
            hideBar()
        }
    }

    private suspend fun loop(goal: String, ai: LocalAi): String {
        val history = mutableListOf<String>()
        var invalid = 0
        repeat(ControlAgent.MAX_STEPS) { i ->
            val screen = screen()
            if (screen.isEmpty()) { delay(800); return@repeat }
            showBar("Schritt ${i + 1}: überlege …")
            val prompt = ControlAgent.prompt(goal, screen, history, currentApp())
            val reply = withContext(Dispatchers.Default) { ai.generate(prompt) {} }
            val step = ControlAgent.parse(reply)
            val what = ControlAgent.describe(step, screen)
            when (step) {
                is Step.Done -> return step.answer
                is Step.Invalid -> {
                    history += "Antwort unklar"
                    if (++invalid >= 3) return "Die KI kommt hier nicht weiter. Versuch einen einfacheren Auftrag."
                    return@repeat
                }
                is Step.Tap -> {
                    val label = labelOf(step.nr)
                    if (label.isBlank()) { history += "[${step.nr}] gibt es nicht"; return@repeat }
                    if (ControlAgent.isRisky(label) && !confirm("Darf ich „$label“ tippen?")) return "Abgebrochen bei „$label“. Nichts davon wurde ausgeführt."
                    showBar("Schritt ${i + 1}: $what")
                    history += if (tapNode(step.nr)) what else "$what (ging nicht)"
                }
                is Step.Type -> {
                    showBar("Schritt ${i + 1}: $what")
                    history += if (typeInto(step.nr, step.text)) what else "$what (ging nicht)"
                }
                is Step.Scroll -> { showBar("Schritt ${i + 1}: $what"); scroll(step.down); history += what }
                Step.Back -> { showBar("Schritt ${i + 1}: zurück"); back(); history += what }
                Step.Wait -> history += what
            }
            delay(1300)
        }
        return "Nach ${ControlAgent.MAX_STEPS} Schritten nicht fertig. Ich habe aufgehört."
    }

    /** Wartet, bis du in der Leiste „Erlauben“ oder „Stopp“ tippst. */
    suspend fun confirm(question: String): Boolean {
        val d = CompletableDeferred<Boolean>()
        pendingConfirm = d
        showBar(question, askAllow = true)
        val ok = d.await()
        pendingConfirm = null
        return ok
    }

    // ---------- Leiste unten ----------

    private fun showBar(text: String, askAllow: Boolean = false, final: Boolean = false) {
        val wm = getSystemService(WindowManager::class.java)
        if (bar == null) {
            val dp = resources.displayMetrics.density
            val b = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = GradientDrawable().apply { setColor(Color.argb(235, 20, 20, 28)); cornerRadius = 22 * dp; setStroke((1 * dp).toInt(), Color.rgb(232, 176, 75)) }
                setPadding((14 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt())
            }
            val tv = TextView(this).apply { setTextColor(Color.WHITE); textSize = 14f; maxLines = 3 }
            b.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val allow = Button(this).apply {
                setText("Erlauben"); isAllCaps = false; setTextColor(Color.BLACK)
                background = GradientDrawable().apply { setColor(Color.rgb(232, 176, 75)); cornerRadius = 16 * dp }
                setOnClickListener { pendingConfirm?.complete(true) }
            }
            val stop = Button(this).apply {
                setText("Stopp"); isAllCaps = false; setTextColor(Color.WHITE)
                background = GradientDrawable().apply { setColor(Color.rgb(170, 40, 40)); cornerRadius = 16 * dp }
                setOnClickListener {
                    if (pendingConfirm != null) pendingConfirm?.complete(false) else stop()
                }
            }
            b.addView(allow, LinearLayout.LayoutParams((96 * dp).toInt(), (44 * dp).toInt()).apply { leftMargin = (6 * dp).toInt() })
            b.addView(stop, LinearLayout.LayoutParams((80 * dp).toInt(), (44 * dp).toInt()).apply { leftMargin = (6 * dp).toInt() })
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.BOTTOM
                x = 0; y = (90 * dp).toInt()
                horizontalMargin = 0.03f
            }
            wm.addView(b, lp)
            bar = b; barText = tv; allowBtn = allow
        }
        barText?.text = "El Jefe: $text"
        allowBtn?.visibility = if (askAllow) View.VISIBLE else View.GONE
        (bar?.getChildAt(2) as? Button)?.text = if (final) "OK" else "Stopp"
        if (final) (bar?.getChildAt(2) as? Button)?.setOnClickListener { hideBar() }
    }

    private fun hideBar() {
        bar?.let { runCatching { getSystemService(WindowManager::class.java).removeView(it) } }
        bar = null; barText = null; allowBtn = null
    }

    companion object {
        @Volatile var instance: ControlService? = null
    }
}
