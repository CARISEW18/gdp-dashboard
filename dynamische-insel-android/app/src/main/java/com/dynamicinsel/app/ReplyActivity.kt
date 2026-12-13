package com.dynamicinsel.app

import android.app.Activity
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Antwort-Feld oben unter der Insel (sieht aus wie die aufgeklappte Insel): Nachricht lesen,
 * Antwort tippen, senden – über die Antwort-Funktion der Benachrichtigung (wie am Sperrbildschirm
 * oder auf der Uhr). Die App selbst wird dabei nicht geöffnet.
 */
class ReplyActivity : Activity() {

    private lateinit var input: EditText
    private var pi: PendingIntent? = null
    private var inputs: Array<RemoteInput> = emptyArray()

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pi = intent.getParcelableExtra(EXTRA_PI, PendingIntent::class.java)
        inputs = intent.getParcelableArrayExtra(EXTRA_INPUTS, RemoteInput::class.java) ?: emptyArray()
        if (pi == null || inputs.none { it.allowFreeFormInput }) { finish(); return }
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)

        val root = FrameLayout(this).apply {
            setBackgroundColor(0x59000000)
            setOnClickListener { finish() }
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(0xF5101012.toInt()); cornerRadius = dp(30f) }
            val p = dp(18f).toInt()
            setPadding(p, dp(16f).toInt(), p, p)
            isClickable = true // Tippen auf die Karte schließt nicht
        }
        val w = minOf(resources.displayMetrics.widthPixels - dp(20f).toInt(), dp(420f).toInt())
        root.addView(card, FrameLayout.LayoutParams(w, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL))

        // Kopf: App-Symbol + App-Name
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val icon = ImageView(this)
        runCatching { icon.setImageDrawable(packageManager.getApplicationIcon(intent.getStringExtra(EXTRA_PKG).orEmpty())) }
        head.addView(icon, LinearLayout.LayoutParams(dp(18f).toInt(), dp(18f).toInt()).apply { marginEnd = dp(8f).toInt() })
        head.addView(text(intent.getStringExtra(EXTRA_APP).orEmpty(), 13f, GREY))
        card.addView(head)

        card.addView(text(intent.getStringExtra(EXTRA_TITLE).orEmpty(), 16f, Color.WHITE, bold = true).apply {
            setPadding(0, dp(8f).toInt(), 0, 0)
        })
        val msg = intent.getStringExtra(EXTRA_TEXT).orEmpty()
        if (msg.isNotBlank()) card.addView(text(msg, 14.5f, 0xDDEBEBF5.toInt()).apply {
            maxLines = 4; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(2f).toInt(), 0, 0)
        })

        // Eingabe + Senden
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
        input = EditText(this).apply {
            hint = intent.getStringExtra(EXTRA_LABEL)?.let { "$it …" } ?: "Antworten …"
            setHintTextColor(GREY)
            setTextColor(Color.WHITE)
            textSize = 15.5f
            background = GradientDrawable().apply { setColor(0x26FFFFFF); cornerRadius = dp(20f) }
            setPadding(dp(14f).toInt(), dp(10f).toInt(), dp(14f).toInt(), dp(10f).toInt())
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
            imeOptions = EditorInfo.IME_ACTION_SEND
            maxLines = 5
            minHeight = dp(40f).toInt()
        }
        row.addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val send = ImageButton(this).apply {
            setImageResource(R.drawable.ic_send)
            setColorFilter(Color.WHITE)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF0A84FF.toInt()) }
            contentDescription = "Senden"
            setOnClickListener { sendReply() }
        }
        row.addView(send, LinearLayout.LayoutParams(dp(40f).toInt(), dp(40f).toInt()).apply { marginStart = dp(8f).toInt() })
        card.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(12f).toInt()
        })

        // Unter Statusleiste/Kamera beginnen (randloses Layout ab Android 15).
        root.setOnApplyWindowInsetsListener { _, insets ->
            val top = insets.getInsets(WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()).top
            (card.layoutParams as FrameLayout.LayoutParams).topMargin = top + dp(8f).toInt()
            card.requestLayout()
            insets
        }
        setContentView(root)
        input.requestFocus()
        input.postDelayed({
            getSystemService(InputMethodManager::class.java)?.showSoftInput(input, 0)
            window.insetsController?.show(WindowInsets.Type.ime())
        }, 120)
    }

    private fun text(t: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = t
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.create(Typeface.DEFAULT, 600, false)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun sendReply() {
        val msg = input.text?.toString()?.trim().orEmpty()
        if (msg.isEmpty()) return
        val target = pi ?: return
        val free = inputs.filter { it.allowFreeFormInput }.toTypedArray()
        val results = Bundle()
        for (ri in free) results.putCharSequence(ri.resultKey, msg)
        val fill = Intent()
        RemoteInput.addResultsToIntent(free, fill, results)
        RemoteInput.setResultsSource(fill, RemoteInput.SOURCE_FREE_FORM_INPUT)
        try {
            target.send(this, 0, fill)
            IslandHub.postTransient(Content.Toast("Gesendet", R.drawable.ic_check, IslandView.GREEN))
        } catch (e: Exception) {
            Log.w("Insel", "Antwort fehlgeschlagen", e)
            IslandHub.postTransient(Content.Toast("Nicht gesendet", R.drawable.ic_reply, IslandView.RED))
        }
        input.visibility = View.INVISIBLE
        finish()
    }

    override fun finish() {
        runCatching { getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(window.decorView.windowToken, 0) }
        super.finish()
        if (android.os.Build.VERSION.SDK_INT >= 34) overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
    }

    companion object {
        private const val GREY = 0x99EBEBF5.toInt()
        private const val EXTRA_PI = "pi"
        private const val EXTRA_INPUTS = "inputs"
        private const val EXTRA_LABEL = "label"
        private const val EXTRA_APP = "app"
        private const val EXTRA_PKG = "pkg"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_TEXT = "text"

        fun intent(ctx: Context, n: NoticeInfo, r: ReplyInfo): Intent = Intent(ctx, ReplyActivity::class.java)
            .putExtra(EXTRA_PI, r.intent)
            .putExtra(EXTRA_INPUTS, r.inputs)
            .putExtra(EXTRA_LABEL, r.label)
            .putExtra(EXTRA_APP, n.appLabel)
            .putExtra(EXTRA_PKG, n.pkg)
            .putExtra(EXTRA_TITLE, n.title)
            .putExtra(EXTRA_TEXT, n.text)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }
}
