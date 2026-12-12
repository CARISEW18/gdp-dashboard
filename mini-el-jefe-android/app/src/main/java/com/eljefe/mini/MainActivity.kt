package com.eljefe.mini

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.text.method.LinkMovementMethod
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class MainActivity : Activity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val main = Handler(Looper.getMainLooper())
    private lateinit var prefs: Prefs
    private lateinit var ai: LocalAi

    private var awake = false
    private var job: Job? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var recognizer: SpeechRecognizer? = null
    private var listening = false
    private var pendingListen = false
    private var lastActivity = System.currentTimeMillis()

    // Ansichten
    private lateinit var orb: OrbView
    private lateinit var title: TextView
    private lateinit var status: TextView
    private lateinit var sleepBox: LinearLayout
    private lateinit var codeField: EditText
    private lateinit var awakeBox: LinearLayout
    private lateinit var orderField: EditText
    private lateinit var goButton: Button
    private lateinit var answerTitle: TextView
    private lateinit var answer: TextView
    private lateinit var sources: TextView
    private lateinit var logView: TextView
    private lateinit var aiInfo: TextView
    private lateinit var resultCard: LinearLayout
    private lateinit var sourcesTitle: TextView
    private lateinit var itemsBox: LinearLayout
    private lateinit var phone: PhoneTools
    private lateinit var gmail: Gmail
    private lateinit var googleMail: GoogleMail
    private var pendingMailCommand: Command? = null
    private var retryAfterPermission: Command? = null
    /** Kurz in die Einstellungen (Rechte) wechseln, ohne dass El Jefe einschläft. */
    private var stayAwakeOnce = false

    private val gold = Color.rgb(232, 176, 75)
    private val bg = Color.rgb(11, 11, 15)
    private val card = Color.rgb(24, 24, 32)
    private val fg = Color.rgb(237, 237, 237)
    private val dim = Color.rgb(140, 140, 150)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        ai = LocalAi.get(this)
        phone = PhoneTools(this)
        gmail = Gmail(this)
        googleMail = GoogleMail(this)
        ModelStore.cleanupLegacy(this)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        // Im Schlafmodus nichts im App-Wechsler zeigen (Ergebnisse bleiben privat).
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        setContentView(buildUi())
        tts = TextToSpeech(this) { s ->
            if (s == TextToSpeech.SUCCESS) {
                tts?.language = Locale.GERMANY
                ttsReady = true
            }
        }
        sleep(silent = true)
        handleIntent(intent)
        startIdleWatch()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent?) {
        if (i?.getBooleanExtra(EXTRA_LISTEN, false) == true) pendingListen = true
    }

    override fun onResume() {
        super.onResume()
        stayAwakeOnce = false
        refreshAiInfo()
        retryAfterPermission?.let { r ->
            if (awake && phone.hasAllFiles() && (r is Command.FindFiles || r is Command.CleanDownloads)) { retryAfterPermission = null; runCommand(r) }
        }
        if (pendingListen) {
            pendingListen = false
            main.postDelayed({ listen() }, 350)
        }
    }

    override fun onStop() {
        super.onStop()
        // Verlässt man die App, schläft El Jefe wieder ein. Ein laufender Auftrag läuft weiter.
        stopListening()
        tts?.stop()
        if (stayAwakeOnce) return
        if (!isChangingConfigurations) sleep(silent = true)
    }

    override fun onDestroy() {
        scope.cancel()
        recognizer?.destroy()
        tts?.shutdown()
        super.onDestroy()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        lastActivity = System.currentTimeMillis()
    }

    // ---------------- Aufbau der Oberfläche ----------------

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            fitsSystemWindows = true
        }
        // Kopf: Auge + Name + Status
        orb = OrbView(this)
        root.addView(orb, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(150)).apply { topMargin = dp(12) })
        orb.setOnClickListener { if (awake) sleep() else listen() }
        title = text("El Jefe", 30f, fg, bold = true).apply { gravity = Gravity.CENTER; letterSpacing = 0.08f }
        root.addView(title)
        status = text("", 14f, dim).apply { gravity = Gravity.CENTER; setPadding(dp(24), dp(4), dp(24), dp(8)) }
        root.addView(status)

        val content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // ---- Schlafmodus: Geheimcode ----
        sleepBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(28), dp(16), dp(28), dp(16))
        }
        codeField = input("Geheimcode", password = true).apply {
            imeOptions = EditorInfo.IME_ACTION_GO
            setOnEditorActionListener { _, _, _ -> tryTypedCode(); true }
        }
        sleepBox.addView(codeField, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(button("Aufwecken", primary = true) { tryTypedCode() }, LinearLayout.LayoutParams(0, dp(56), 1f).apply { rightMargin = dp(8) })
        row.addView(button("🎤 Sprechen", primary = false) { listen() }, LinearLayout.LayoutParams(0, dp(56), 1f))
        sleepBox.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
        sleepBox.addView(text(
            "Sag oder tippe den Geheimcode. Gleich mit Auftrag geht auch:\n„El Jefe, such nach Akku-Tipps für das S26 Ultra“",
            13f, dim,
        ).apply { gravity = Gravity.CENTER; setPadding(0, dp(20), 0, 0) })
        content.addView(sleepBox)

        // ---- Wach: Auftrag + Ergebnis ----
        awakeBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        val scroll = ScrollView(this)
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(16))
        }
        scroll.addView(inner)
        awakeBox.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // Beispiel-Aufträge
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("Neues zum Galaxy S26 Ultra", "heise.de", "Wetter-Warnungen Deutschland", "Ollama neue Modelle").forEach { ex ->
            chips.addView(chip(ex) { orderField.setText(ex); runOrder(ex) })
        }
        inner.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) })

        resultCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(card, 18)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            visibility = View.GONE
        }
        answerTitle = text("Antwort", 12f, gold, bold = true)
        answer = text("", 16f, fg).apply { setTextIsSelectable(true); setLineSpacing(0f, 1.15f) }
        sources = text("", 13f, Color.rgb(140, 190, 255)).apply { movementMethod = LinkMovementMethod.getInstance() }
        resultCard.addView(answerTitle)
        resultCard.addView(answer, lp(top = 6))
        sourcesTitle = text("QUELLEN", 12f, gold, bold = true)
        resultCard.addView(sourcesTitle, lp(top = 14))
        resultCard.addView(sources, lp(top = 4))
        itemsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        resultCard.addView(itemsBox, lp(top = 8))
        inner.addView(resultCard, lp(top = 12))

        inner.addView(text("WAS EL JEFE GERADE TUT", 12f, dim, bold = true), lp(top = 16))
        logView = text("Bereit. Gib mir einen Auftrag.", 12f, dim).apply { typeface = Typeface.MONOSPACE }
        inner.addView(logView, lp(top = 4))

        aiInfo = text("", 12f, dim).apply { setPadding(0, dp(14), 0, 0) }
        inner.addView(aiInfo)
        val tools = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        tools.addView(button("KI-Modell", false) { showModelDialog() }, LinearLayout.LayoutParams(0, dp(46), 1f).apply { rightMargin = dp(6) })
        tools.addView(button("Einstellungen", false) { showSettings() }, LinearLayout.LayoutParams(0, dp(46), 1f).apply { rightMargin = dp(6) })
        tools.addView(button("Schlafen", false) { sleep() }, LinearLayout.LayoutParams(0, dp(46), 1f))
        inner.addView(tools, lp(top = 8))
        val tools2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        tools2.addView(button("Gmail", false) { showGmailSetup(null) }, LinearLayout.LayoutParams(0, dp(46), 1f).apply { rightMargin = dp(6) })
        tools2.addView(button("Steuerung", false) { showControlSetup() }, LinearLayout.LayoutParams(0, dp(46), 1f).apply { rightMargin = dp(6) })
        tools2.addView(button("Hilfe", false) { runOrder("hilfe") }, LinearLayout.LayoutParams(0, dp(46), 1f))
        inner.addView(tools2, lp(top = 6))

        // Eingabezeile unten
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(12), dp(8), dp(12), dp(12))
            gravity = Gravity.CENTER_VERTICAL
        }
        orderField = input("Auftrag, Thema oder Adresse", password = false).apply {
            imeOptions = EditorInfo.IME_ACTION_SEND
            setSingleLine(true)
            setOnEditorActionListener { _, _, _ -> runOrder(text.toString()); true }
        }
        bar.addView(orderField, LinearLayout.LayoutParams(0, dp(52), 1f))
        bar.addView(button("🎤", false) { listen() }, LinearLayout.LayoutParams(dp(56), dp(52)).apply { leftMargin = dp(6) })
        goButton = button("Los", true) { if (job?.isActive == true) cancelJob() else runOrder(orderField.text.toString()) }
        bar.addView(goButton, LinearLayout.LayoutParams(dp(76), dp(52)).apply { leftMargin = dp(6) })
        awakeBox.addView(bar)
        content.addView(awakeBox)
        return root
    }

    // ---------------- Schlafen / Aufwachen ----------------

    private fun sleep(silent: Boolean = false) {
        awake = false
        orb.mood = OrbView.Mood.SLEEP
        title.setTextColor(Color.rgb(150, 60, 60))
        status.text = "schläft · wartet auf den Geheimcode"
        sleepBox.visibility = View.VISIBLE
        awakeBox.visibility = View.GONE
        codeField.setText("")
        hideKeyboard()
        if (!silent) orb.performHapticFeedback(HapticFeedbackConstants.REJECT)
    }

    private fun wake(order: String) {
        awake = true
        lastActivity = System.currentTimeMillis()
        orb.mood = if (job?.isActive == true) OrbView.Mood.WORK else OrbView.Mood.AWAKE
        title.setTextColor(gold)
        status.text = if (job?.isActive == true) "arbeitet …" else "wach · was soll ich herausfinden?"
        sleepBox.visibility = View.GONE
        awakeBox.visibility = View.VISIBLE
        hideKeyboard()
        orb.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        if (order.isNotBlank()) {
            orderField.setText(order)
            runOrder(order)
        } else if (job?.isActive != true) {
            say("Ja, Chef?")
        }
    }

    private fun tryTypedCode() {
        val m = SecretCode.matchTyped(codeField.text.toString(), prefs.code)
        if (m != null) wake(m.order) else wrongCode()
    }

    private fun wrongCode() {
        codeField.setText("")
        status.text = "Falscher Code. El Jefe schläft weiter."
        orb.performHapticFeedback(HapticFeedbackConstants.REJECT)
        orb.animate().translationX(dp(12).toFloat()).setDuration(60).withEndAction {
            orb.animate().translationX(-dp(12).toFloat()).setDuration(60).withEndAction {
                orb.animate().translationX(0f).setDuration(60).start()
            }.start()
        }.start()
    }

    /** Nach 5 Minuten ohne Berührung schläft El Jefe von selbst ein. */
    private fun startIdleWatch() {
        scope.launch {
            while (isActive) {
                delay(15_000)
                if (awake && job?.isActive != true && !listening &&
                    System.currentTimeMillis() - lastActivity > 5 * 60_000
                ) sleep(silent = true)
            }
        }
    }

    // ---------------- Sprache ----------------

    private fun listen() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            return
        }
        if (listening) { stopListening(); return }
        tts?.stop()
        val r = recognizer ?: createRecognizer() ?: run {
            toast("Spracherkennung ist auf diesem Handy nicht verfügbar. Bitte tippen.")
            return
        }
        recognizer = r
        val wasAwake = awake
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                listening = true
                orb.mood = OrbView.Mood.LISTEN
                status.text = if (wasAwake) "hört zu …" else "hört zu … sag den Geheimcode"
            }
            override fun onPartialResults(partial: Bundle?) {
                val t = partial?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: return
                if (wasAwake) orderField.setText(t) else status.text = "„$t“"
            }
            override fun onResults(results: Bundle?) {
                listening = false
                val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                onHeard(heard, wasAwake)
            }
            override fun onError(error: Int) {
                listening = false
                orb.mood = if (awake) OrbView.Mood.AWAKE else OrbView.Mood.SLEEP
                status.text = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Nichts verstanden."
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Spracherkennung braucht Netz oder ein Offline-Sprachpaket."
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Mikrofon nicht erlaubt."
                    else -> "Spracherkennung: Fehler $error"
                }
            }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { status.text = "verstehe …" }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "de-DE")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }
        r.startListening(intent)
    }

    private fun createRecognizer(): SpeechRecognizer? = try {
        if (SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
        else if (SpeechRecognizer.isRecognitionAvailable(this)) SpeechRecognizer.createSpeechRecognizer(this)
        else null
    } catch (_: Exception) {
        if (SpeechRecognizer.isRecognitionAvailable(this)) SpeechRecognizer.createSpeechRecognizer(this) else null
    }

    private fun onHeard(heard: List<String>, wasAwake: Boolean) {
        if (heard.isEmpty()) { status.text = "Nichts verstanden."; return }
        if (wasAwake) {
            // Wach: alles Gesagte ist der Auftrag (ein vorangestelltes „El Jefe“ wird abgeschnitten).
            val text = heard.first()
            val order = SecretCode.matchSpoken(text, prefs.code)?.order ?: text
            orb.mood = OrbView.Mood.AWAKE
            if (order.isBlank()) { status.text = "Ja, Chef?"; say("Ja, Chef?"); return }
            orderField.setText(order)
            runOrder(order)
            return
        }
        val m = heard.firstNotNullOfOrNull { SecretCode.matchSpoken(it, prefs.code) }
        if (m != null) wake(m.order) else {
            orb.mood = OrbView.Mood.SLEEP
            wrongCode()
            status.text = "„${heard.first()}“ ist nicht der Code."
        }
    }

    private fun stopListening() {
        if (listening) recognizer?.cancel()
        listening = false
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) listen()
        if (requestCode == REQ_PERM) {
            val retry = retryAfterPermission; retryAfterPermission = null
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED && retry != null && awake) runCommand(retry)
            else if (retry != null) finishWith("Ohne diese Berechtigung geht das leider nicht.")
        }
    }

    private fun say(s: String) {
        if (!prefs.speak || !ttsReady) return
        val clean = s.replace(Regex("""\[\d+(,\s*\d+)*]"""), "").replace("•", "").take(3500)
        tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "jefe")
    }

    // ---------------- Der Auftrag ----------------

    private fun runOrder(raw: String) {
        if (!awake || raw.isBlank()) return
        if (job?.isActive == true) return
        hideKeyboard()
        when (val cmd = Router.route(raw)) {
            is Command.Web -> runWeb(cmd.order)
            else -> runCommand(cmd)
        }
    }

    private fun runWeb(order: Order) {
        val logLines = ArrayDeque<String>()
        fun log(s: String) = main.post {
            logLines.addLast(s); while (logLines.size > 14) logLines.removeFirst()
            logView.text = logLines.joinToString("\n")
            Log.add(s)
        }
        showResult("ANTWORT", "…")
        orb.mood = OrbView.Mood.WORK
        status.text = "arbeitet …"
        goButton.text = "Stopp"
        if (order.startUrl != null) log("Start bei ${order.startUrl}")

        job = scope.launch {
            try {
                val pages = mutableListOf<Page>()
                val crawler = Crawler(
                    maxPages = prefs.maxPages,
                    maxDepth = if (order.startUrl != null) 2 else 1,
                    log = ::log,
                    onPage = { p -> log("📄 ${p.title.take(48)}") },
                )
                pages += crawler.run(order)
                val useful = pages.filter { it.text.length > 80 }
                if (useful.isEmpty()) {
                    answer.text = "Ich habe nichts Lesbares gefunden. Prüf die Internetverbindung oder versuch es mit anderen Wörtern."
                    say(answer.text.toString())
                    return@launch
                }
                showSources(useful)
                sourcesTitle.visibility = View.VISIBLE
                val excerpts = Summarizer.excerpts(useful, order.keywords, 14)
                val short = Summarizer.shortAnswer(excerpts)
                answerTitle.text = "KURZFASSUNG (OHNE KI)"
                answer.text = short
                log("${useful.size} Seiten gelesen, ${excerpts.size} passende Sätze")

                if (prefs.useAi && ai.modelFile != null && excerpts.isNotEmpty()) {
                    status.text = "denkt nach (lokale KI) …"
                    log("Lade lokale KI …")
                    val ok = withContext(Dispatchers.Default) { ai.ensureLoaded() }
                    if (!ok) {
                        log("KI konnte nicht starten, bleibe bei der Kurzfassung")
                        say(short)
                    } else {
                        log("KI läuft auf dem ${ai.backend}")
                        val prompt = withContext(Dispatchers.Default) { fitPrompt(order, useful, excerpts) }
                        answerTitle.text = "ANTWORT DER LOKALEN KI"
                        var lastShown = 0L
                        val text = withContext(Dispatchers.Default) {
                            ai.generate(prompt) { partial ->
                                val now = System.currentTimeMillis()
                                if (now - lastShown > 120) {
                                    lastShown = now
                                    main.post { if (job?.isActive == true) answer.text = partial }
                                }
                            }
                        }
                        answer.text = text.ifBlank { short }
                        say(answer.text.toString())
                    }
                } else {
                    if (ai.modelFile == null) log("Tipp: Mit KI-Modell gibt es eine echte Antwort statt der Kurzfassung.")
                    say(short)
                }
                log("✔ fertig")
            } catch (_: CancellationException) {
                log("Abgebrochen.")
            } catch (e: Exception) {
                log("Fehler: ${e.message}")
                answer.text = "Da ist etwas schiefgegangen: ${e.message}"
            } finally {
                goButton.text = "Los"
                if (awake) {
                    orb.mood = OrbView.Mood.AWAKE
                    status.text = "wach · was soll ich herausfinden?"
                }
                lastActivity = System.currentTimeMillis()
            }
        }
    }

    /** Lässt so viele Auszüge weg, bis der Auftrag ins Gedächtnis des Modells passt. */
    private fun fitPrompt(order: Order, pages: List<Page>, excerpts: List<Excerpt>): String {
        val budget = ai.maxTokens - 380
        var list = excerpts
        var prompt = Summarizer.prompt(order, pages, list)
        while (list.size > 2 && ai.countTokens(prompt) > budget) {
            list = list.dropLast(1)
            prompt = Summarizer.prompt(order, pages, list)
        }
        if (ai.countTokens(prompt) > budget) prompt = prompt.take(budget * 3)
        return prompt
    }

    private fun cancelJob() {
        job?.cancel()
        ai.cancel()
        tts?.stop()
    }

    /**
     * Startet einen Auftrag. Solange er läuft, heißt der Knopf „Stopp“ und bricht ihn ab.
     * (Vorher stand dort weiter „Los“, und ein Tipp darauf hat den Auftrag still abgebrochen.)
     */
    private fun launchJob(block: suspend CoroutineScope.() -> Unit): Job {
        goButton.text = "Stopp"
        val j = scope.launch(block = block)
        job = j
        j.invokeOnCompletion { main.post { if (job?.isActive != true) goButton.text = "Los" } }
        return j
    }

    /** Ein Auftrag wurde mit „Stopp“ abgebrochen: kein Fehler, nur eine kurze Notiz. */
    private fun showStopped(text: String) {
        answer.text = text
        Log.add(text)
        if (awake) {
            orb.mood = OrbView.Mood.AWAKE
            status.text = "wach · was soll ich herausfinden?"
        }
    }

    private fun showSources(pages: List<Page>) {
        val html = pages.mapIndexed { i, p ->
            "[${i + 1}] <a href=\"${p.url.replace("\"", "%22")}\">${android.text.TextUtils.htmlEncode(p.title.take(70))}</a>"
        }.joinToString("<br>")
        sources.text = android.text.Html.fromHtml(html, android.text.Html.FROM_HTML_MODE_COMPACT)
    }

    // ---------------- Handy, Gmail, Steuerung ----------------

    private fun showResult(title: String, body: String) {
        resultCard.visibility = View.VISIBLE
        answerTitle.text = title
        answer.text = body
        sources.text = ""
        sourcesTitle.visibility = View.GONE
        itemsBox.removeAllViews()
    }

    private fun finishWith(text: String) {
        answer.text = text
        say(text)
        orb.mood = OrbView.Mood.AWAKE
        status.text = "wach · was soll ich herausfinden?"
    }

    private fun runCommand(cmd: Command) {
        orb.mood = OrbView.Mood.WORK
        status.text = "erledigt das …"
        when (cmd) {
            is Command.Help -> { showResult("WAS ICH KANN", HELP); orb.mood = OrbView.Mood.AWAKE; status.text = "wach"; return }
            is Command.SortMail -> { sortMail(); return }
            is Command.NewMail -> { newMail(); return }
            is Command.Tap, is Command.Navigate, is Command.Control -> { control(cmd); return }
            else -> {}
        }
        showResult("ERLEDIGT", "…")
        launchJob {
            val r = try {
                withContext(Dispatchers.IO) {
                    when (cmd) {
                        is Command.OpenApp -> phone.openApp(cmd.name)
                        is Command.Alarm -> phone.alarm(cmd.hour, cmd.minute, cmd.label)
                        is Command.Timer -> phone.timer(cmd.seconds)
                        is Command.Torch -> phone.torch(cmd.on)
                        Command.Battery -> phone.battery()
                        is Command.Agenda -> phone.agenda(cmd.day)
                        is Command.AddEvent -> phone.addEvent(cmd.title, cmd.day, cmd.hour, cmd.minute)
                        is Command.Call -> phone.call(cmd.name)
                        is Command.Sms -> phone.sms(cmd.name, cmd.text)
                        is Command.FindFiles -> phone.findFiles(cmd.query, cmd.extension)
                        is Command.Photos -> phone.photos(cmd.day)
                        Command.CleanDownloads -> phone.cleanDownloads()
                        else -> ToolResult("Das kann ich noch nicht.")
                    }
                }
            } catch (_: CancellationException) {
                showStopped("Abgebrochen.")
                return@launchJob
            } catch (e: Exception) {
                ToolResult("Das ging schief: ${e.message}")
            }
            if (r.needsPermission != null) { askPermission(r.needsPermission, cmd); answer.text = r.text; orb.mood = OrbView.Mood.AWAKE; return@launchJob }
            finishWith(r.text)
            showItems(r.items)
            r.confirm?.let { askConfirm(it) }
        }
    }

    private fun askPermission(p: String, retry: Command) {
        retryAfterPermission = retry
        if (p == PhoneTools.PERM_ALL_FILES) {
            AlertDialog.Builder(this)
                .setTitle("Zugriff auf alle Dateien")
                .setMessage("Damit El Jefe Dateien finden und Downloads aufräumen kann, schalte im nächsten Fenster „Zugriff auf alle Dateien erlauben“ ein. Gelöscht wird nie ohne deine Bestätigung.")
                .setPositiveButton("Öffnen") { _, _ ->
                    stayAwakeOnce = true
                    startActivity(Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
                }
                .setNegativeButton("Abbrechen", null).show()
        } else {
            requestPermissions(arrayOf(p), REQ_PERM)
        }
    }

    private fun askConfirm(c: Confirm) {
        AlertDialog.Builder(this)
            .setTitle("Bestätigen")
            .setMessage(c.question)
            .setPositiveButton(c.yes) { _, _ ->
                scope.launch {
                    val t = try { withContext(Dispatchers.IO) { c.action() } } catch (e: Exception) { "Ging nicht: ${e.message}" }
                    finishWith(t)
                }
            }
            .setNegativeButton("Nein") { _, _ -> finishWith("Okay, nichts gemacht.") }
            .show()
    }

    private fun showItems(items: List<Item>) {
        itemsBox.removeAllViews()
        items.take(40).forEach { item ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(7), 0, dp(7))
                setOnClickListener { openItem(item) }
            }
            row.addView(text(item.label, 15f, fg))
            if (item.detail.isNotBlank()) row.addView(text(item.detail, 12f, dim))
            itemsBox.addView(row)
        }
    }

    private fun openItem(item: Item) {
        try {
            val uri = item.uri ?: item.file?.let { androidx_fileUri(it) } ?: return
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, item.mime ?: contentResolver.getType(uri) ?: "*/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            toast("Keine App zum Öffnen gefunden.")
        }
    }

    /** Datei über den MediaStore öffnen (funktioniert ohne eigenen FileProvider). */
    private fun androidx_fileUri(f: java.io.File): Uri? {
        val col = android.provider.MediaStore.Files.getContentUri("external")
        contentResolver.query(col, arrayOf(android.provider.MediaStore.Files.FileColumns._ID),
            "${android.provider.MediaStore.Files.FileColumns.DATA} = ?", arrayOf(f.absolutePath), null)?.use {
            if (it.moveToFirst()) return android.content.ContentUris.withAppendedId(col, it.getLong(0))
        }
        return null
    }

    // ---- Gmail ----

    /** Kurze Zeile ins Protokoll unter der Antwort (von jedem Thread aus). */
    private fun note(s: String) {
        Log.add(s)
        main.post { logView.text = (logView.text.toString().lines().takeLast(12) + s).joinToString("\n") }
    }

    /** Gmail mit Google-Konto, sonst mit App-Passwort, sonst nichts. */
    private fun mailBackend(): MailBackend? = when {
        googleMail.connected -> googleMail
        gmail.configured -> gmail
        else -> null
    }

    /**
     * Führt einen Mail-Zugriff aus. Klappt das Google-Konto nicht (außer wenn Google nur eine Bestätigung will)
     * und ist ein App-Passwort gespeichert, nimmt El Jefe automatisch das. Hintergrund-Thread.
     */
    private fun <T> withMail(backend: MailBackend, block: (MailBackend) -> T): Pair<MailBackend, T> = try {
        backend to block(backend)
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        val consent = e is NeedsGoogleConsent || e.cause is NeedsGoogleConsent
        if (backend === googleMail && !consent && gmail.configured) {
            note("Google-Konto klappt gerade nicht (${e.message}). Nehme das App-Passwort.")
            gmail to block(gmail)
        } else throw e
    }

    /** Fehler beim Mail-Zugriff: Braucht Google eine neue Zustimmung, wird sie gezeigt und der Befehl wiederholt. */
    private fun mailFailed(e: Throwable, retry: Command) {
        val consent = e as? NeedsGoogleConsent ?: e.cause as? NeedsGoogleConsent
        val pi = consent?.result?.pendingIntent
        if (pi != null) {
            pendingMailCommand = retry
            stayAwakeOnce = true
            googleMail.openGooglePage(this, pi)
            finishWith("Google möchte die Freigabe noch einmal bestätigen.")
        } else {
            finishWith("Gmail: ${e.message ?: e.javaClass.simpleName}")
            if (googleMail.connected) note("Tipp: Unter „Gmail“ → „Verbindung testen“ siehst du, welcher Schritt hakt.")
        }
    }

    private fun sortMail() {
        val backend = mailBackend() ?: run { showGmailSetup(Command.SortMail); finishWith("Erst Gmail verbinden."); return }
        showResult("GMAIL SORTIEREN", "Lese deinen Posteingang (letzte 14 Tage) …")
        launchJob {
            try {
                val useAi = prefs.useAi && ai.modelFile != null
                var aiCount = 0
                var aiOff = false
                val (used, plan) = withContext(Dispatchers.IO) {
                    withMail(backend) { b ->
                        b.plan(ai = if (!useAi) null else { m ->
                            if (aiOff || aiCount >= 15) null
                            else {
                                if (aiCount == 0) main.post { answer.text = "Lade das KI-Modell für unklare Mails …" }
                                if (!ai.ensureLoaded()) { aiOff = true; null }
                                else {
                                    aiCount++
                                    main.post { answer.text = "KI ordnet unklare Mails ein … ($aiCount von höchstens 15)" }
                                    MailCategory.fromWord(ai.generate(MailRules.aiPrompt(m)) {}.lines().firstOrNull().orEmpty())
                                }
                            }
                        })
                    }
                }
                if (plan.mails.isEmpty()) { finishWith("Keine Mails aus den letzten 14 Tagen im Posteingang."); return@launchJob }
                val groups = plan.byCategory()
                answer.text = "${plan.mails.size} Mails gelesen (${used.accountLabel}):\n" +
                    groups.entries.joinToString("\n") { (c, l) -> "• ${c.label}: ${l.size}" }
                showItems(plan.mails.take(40).map { (m, c) -> Item("${c.label}: ${m.subject}", m.fromName, null) })
                orb.mood = OrbView.Mood.AWAKE
                status.text = "wartet auf deine Freigabe"
                showMailPlan(used, plan)
            } catch (_: CancellationException) {
                showStopped("Abgebrochen. Im Postfach hat sich nichts geändert.")
            } catch (e: Exception) {
                mailFailed(e, Command.SortMail)
            }
        }
    }

    private fun showMailPlan(backend: MailBackend, plan: MailPlan) {
        val groups = plan.byCategory()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(8), dp(22), 0) }
        box.addView(TextView(this).apply {
            textSize = 13f
            text = "Jede Mail bekommt ein Label „El Jefe/…“. Angehakte Gruppen nehme ich zusätzlich aus dem Posteingang " +
                "(archivieren, nicht löschen: sie bleiben unter „Alle Nachrichten“ und dem Label)."
        })
        val checks = groups.keys.associateWith { c ->
            android.widget.CheckBox(this).apply {
                text = "${c.label} (${groups[c]!!.size}) aus dem Posteingang nehmen"
                isChecked = c.archiveByDefault
            }
        }
        checks.values.forEach { box.addView(it) }
        AlertDialog.Builder(this)
            .setTitle("${plan.mails.size} Mails sortieren?")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Sortieren") { _, _ ->
                val archive = checks.filterValues { it.isChecked }.keys
                answer.text = "Sortiere …"
                orb.mood = OrbView.Mood.WORK
                launchJob {
                    try {
                        val r = withContext(Dispatchers.IO) { backend.apply(plan, archive) { p -> main.post { answer.text = "Sortiere … $p" } } }
                        finishWith(r)
                    } catch (_: CancellationException) {
                        showStopped("Abgebrochen. Was schon sortiert war, bleibt sortiert; der Rest ist unverändert.")
                    } catch (e: Exception) {
                        mailFailed(e, Command.SortMail)
                    }
                }
            }
            .setNegativeButton("Nichts ändern") { _, _ -> finishWith("Okay, im Postfach bleibt alles, wie es war.") }
            .show()
    }

    private fun newMail() {
        val backend = mailBackend() ?: run { showGmailSetup(Command.NewMail); finishWith("Erst Gmail verbinden."); return }
        showResult("NEUE MAILS", "Schaue nach …")
        launchJob {
            try {
                val (count, list) = withContext(Dispatchers.IO) { withMail(backend) { it.unread() }.second }
                val text = if (count == 0) "Keine ungelesenen Mails." else
                    "$count ungelesene Mail${if (count == 1) "" else "s"}. Zuletzt von " +
                        list.take(3).joinToString(", ") { it.fromName } + "."
                finishWith(text)
                showItems(list.map { m ->
                    Item(m.subject, listOf(m.fromName, MailRules.classify(m).label, m.snippet.take(90)).filter { it.isNotBlank() }.joinToString(" · "), null)
                })
            } catch (_: CancellationException) {
                showStopped("Abgebrochen.")
            } catch (e: Exception) {
                mailFailed(e, Command.NewMail)
            }
        }
    }

    /** Gmail verbinden: am besten mit dem Google-Konto, sonst mit App-Passwort. */
    private fun showGmailSetup(then: Command?) {
        pendingMailCommand = then
        val sha1 = runCatching { GoogleMail.signingSha1(this) }.getOrDefault("?")
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(8), dp(22), 0) }
        val state = when {
            googleMail.connected && gmail.configured -> "✅ Verbunden mit <b>${googleMail.connectedAddress}</b> (Google-Konto). " +
                "Klappt das Konto mal nicht, nimmt El Jefe automatisch das App-Passwort.<br><br>"
            googleMail.connected -> "✅ Verbunden mit <b>${googleMail.connectedAddress}</b> (Google-Konto). " +
                "El Jefe merkt sich das Konto und holt neue Schlüssel selbst.<br><br>"
            gmail.configured -> "Verbunden mit App-Passwort (${gmail.address}).<br><br>"
            else -> ""
        }
        box.addView(TextView(this).apply {
            textSize = 13f
            movementMethod = LinkMovementMethod.getInstance()
            setTextIsSelectable(true)
            text = android.text.Html.fromHtml(
                state +
                    "<b>Zwei Wege, gleiches Ergebnis</b> (echte Gmail-Labels, Archivieren, Gmails eigene Sortierung hilft mit):<br>" +
                    "• <b>App-Passwort</b>: in 2 Minuten fertig, braucht nur die Bestätigung in zwei Schritten. Unten „App-Passwort einrichten“.<br>" +
                    "• <b>Google-Konto</b>: kein Passwort in der App, aber Google verlangt vorher ein eigenes Cloud-Projekt.<br><br>" +
                    "<b>Einmalig vorbereiten</b> (Google verlangt das für jede App, die Gmail lesen darf, ca. 10 Minuten, am PC am einfachsten):<br>" +
                    "1. <a href=\"https://console.cloud.google.com/projectcreate\">console.cloud.google.com</a> → neues Projekt „El Jefe“.<br>" +
                    "2. <a href=\"https://console.cloud.google.com/apis/library/gmail.googleapis.com\">Gmail API</a> → <i>Aktivieren</i>.<br>" +
                    "3. <a href=\"https://console.cloud.google.com/auth/overview\">Google Auth Platform</a> → <i>Jetzt starten</i>: App-Name „El Jefe“, deine Adresse, Zielgruppe <i>Extern</i>.<br>" +
                    "4. <a href=\"https://console.cloud.google.com/auth/audience\">Zielgruppe</a> → <i>App veröffentlichen</i> (In Produktion). " +
                    "Sonst nimmt Google die Freigabe im Testmodus nach 7 Tagen zurück. (Wer im Testmodus bleibt: dort deine Adresse als Testnutzer eintragen.)<br>" +
                    "5. <a href=\"https://console.cloud.google.com/auth/clients/create\">Client erstellen</a> → Typ <b>Android</b>:<br>" +
                    "&nbsp;&nbsp;Paketname: <b>$packageName</b><br>" +
                    "&nbsp;&nbsp;SHA-1: <b>$sha1</b><br>" +
                    "6. Hier <b>Mit Google anmelden</b>. Google warnt „App nicht überprüft“, weil es deine eigene App ist: " +
                    "<i>Erweitert → Zu El Jefe wechseln</i>, dann Gmail erlauben.<br><br>" +
                    "Hakt etwas, zeigt <b>Verbindung testen</b>, welcher Schritt fehlt.",
                android.text.Html.FROM_HTML_MODE_COMPACT,
            )
        })
        fun extra(label: String, onClick: () -> Unit) = button(label, false, onClick).also {
            it.minHeight = dp(44); it.setPadding(dp(14), dp(10), dp(14), dp(10)); it.textSize = 14f
            box.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        }
        extra("Verbindung testen") { runGmailCheck() }
        extra("Paketname + SHA-1 kopieren") {
            getSystemService(android.content.ClipboardManager::class.java)
                .setPrimaryClip(android.content.ClipData.newPlainText("El Jefe", "Paketname: $packageName\nSHA-1: $sha1"))
            toast("Kopiert")
        }
        if (googleMail.connected) extra("Anderes Google-Konto wählen") { googleMail.forgetAccount(); googleSignIn() }
        val pwButton = extra(if (gmail.configured) "App-Passwort ändern" else "App-Passwort einrichten (2 Minuten)") {}

        val b = AlertDialog.Builder(this)
            .setTitle("Gmail")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(if (googleMail.connected) "Neu anmelden" else "Mit Google anmelden") { _, _ -> googleSignIn() }
            .setNegativeButton("Schließen", null)
        if (googleMail.connected || gmail.configured) b.setNeutralButton("Trennen") { _, _ ->
            googleMail.disconnect(); gmail.forget()
            toast("Gmail getrennt und die Freigabe bei Google zurückgenommen.")
        }
        val dlg = b.create()
        pwButton.setOnClickListener { dlg.dismiss(); showAppPasswordSetup(then) }
        dlg.show()
    }

    /** Prüft den Google-Zugang Schritt für Schritt und zeigt ✅/❌ mit dem, was zu tun ist. */
    private fun runGmailCheck() {
        val dlg = AlertDialog.Builder(this).setTitle("Verbindung testen").setMessage("Prüfe …")
            .setPositiveButton("OK", null).show()
        scope.launch {
            val checks = withContext(Dispatchers.IO) { runCatching { googleMail.diagnose() }.getOrElse { listOf(Check("Prüfung", false, it.message ?: "Fehler")) } }
            val imap = if (gmail.configured) withContext(Dispatchers.IO) { gmail.test() } else null
            val text = buildString {
                checks.forEach { c -> append(when (c.ok) { true -> "✅ "; false -> "❌ "; null -> "⚠️ " }).append(c.step).append(": ").append(c.detail).append("\n\n") }
                if (gmail.configured) append(if (imap == null) "✅ App-Passwort (Ersatz): klappt\n" else "❌ App-Passwort (Ersatz): $imap\n")
                if (checks.all { it.ok == true }) append("\nAlles in Ordnung.")
            }.trim()
            dlg.dismiss()
            val fix = checks.firstOrNull { it.ok != true }
            val result = AlertDialog.Builder(this@MainActivity).setTitle("Verbindung testen").setMessage(text)
                .setPositiveButton("OK", null)
            when {
                fix?.fixUrl != null -> result.setNeutralButton("Beheben") { _, _ ->
                    stayAwakeOnce = true
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(fix.fixUrl)))
                }
                fix != null && fix.step == "Anmeldung" && fix.ok == null ->
                    result.setNeutralButton("Anmelden") { _, _ -> googleSignIn() }
            }
            result.show()
        }
    }

    private fun googleSignIn() {
        stayAwakeOnce = true
        googleMail.startSignIn(this, onToken = { t -> onGoogleToken(t) }, onError = { p ->
            stayAwakeOnce = false
            showSignInProblem(p)
        })
    }

    /** Erklärt, warum die Anmeldung nicht geklappt hat, mit Knopf zur passenden Stelle und dem App-Passwort als Ausweg. */
    private fun showSignInProblem(p: SignInProblem) {
        val details = "\n\n(Fehlercode von Google: ${p.code ?: "keiner"}" +
            (p.raw?.takeIf { it.isNotBlank() }?.let { ". Googles Meldung: „${it.take(300)}“" } ?: "") +
            ". Paket: $packageName, SHA-1: ${runCatching { GoogleMail.signingSha1(this) }.getOrDefault("?")})"
        val b = AlertDialog.Builder(this)
            .setTitle(p.title)
            .setMessage(p.message + details)
            .setPositiveButton(if (p.fixUrl != null) "In Google Cloud prüfen" else "Anleitung") { _, _ ->
                if (p.fixUrl != null) { stayAwakeOnce = true; startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(p.fixUrl))) }
                else showGmailSetup(pendingMailCommand)
            }
            .setNeutralButton("App-Passwort nehmen") { _, _ -> showAppPasswordSetup(pendingMailCommand) }
        if (p.retry) b.setNegativeButton("Nochmal versuchen") { _, _ -> googleSignIn() }
        else b.setNegativeButton("Schließen", null)
        b.show()
    }

    private fun onGoogleToken(token: String) {
        scope.launch {
            try {
                val address = withContext(Dispatchers.IO) { googleMail.completeConnection(token) }
                toast("Gmail verbunden: $address")
                val then = pendingMailCommand; pendingMailCommand = null
                if (then != null && awake) runCommand(then)
            } catch (e: Exception) {
                AlertDialog.Builder(this@MainActivity).setTitle("Gmail")
                    .setMessage(e.message ?: e.javaClass.simpleName).setPositiveButton("OK", null).show()
            }
        }
    }

    private fun showAppPasswordSetup(then: Command?) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(8), dp(22), 0) }
        box.addView(TextView(this).apply {
            textSize = 13f
            movementMethod = LinkMovementMethod.getInstance()
            text = android.text.Html.fromHtml(
                "Ein <b>App-Passwort</b> (nicht dein normales Passwort):<br>" +
                    "1. Bestätigung in zwei Schritten muss an sein.<br>" +
                    "2. <a href=\"https://myaccount.google.com/apppasswords\">myaccount.google.com/apppasswords</a> öffnen, Name „El Jefe“, Erstellen.<br>" +
                    "3. Die 16 Zeichen hier einfügen.<br><br>Gespeichert wird es verschlüsselt nur auf diesem Handy und geht nur an Gmail.",
                android.text.Html.FROM_HTML_MODE_COMPACT,
            )
        })
        val addr = EditText(this).apply { hint = "deine.adresse@gmail.com"; inputType = InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS; setText(gmail.address ?: "") }
        val pw = EditText(this).apply { hint = "App-Passwort (16 Zeichen)"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
        box.addView(addr); box.addView(pw)
        AlertDialog.Builder(this)
            .setTitle("Gmail mit App-Passwort")
            .setView(box)
            .setPositiveButton("Verbinden") { _, _ ->
                val a = addr.text.toString().trim(); val p = pw.text.toString().replace(" ", "")
                if (!a.contains("@") || p.length < 12) { toast("Adresse oder App-Passwort fehlt."); return@setPositiveButton }
                gmail.save(a, p)
                scope.launch {
                    val err = withContext(Dispatchers.IO) { gmail.test() }
                    if (err != null) { gmail.forget(); toast(err) }
                    else { toast("Gmail verbunden."); if (then != null && awake) runCommand(then) }
                }
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    // ---- Steuerung ----

    private fun control(cmd: Command) {
        val svc = ControlService.instance
        if (svc == null) { showControlSetup(); finishWith("Erst die Bedienungshilfe einschalten."); return }
        if (cmd is Command.Control && (ai.modelFile == null || !prefs.useAi)) {
            finishWith("Für „Alles steuern“ brauche ich die lokale KI. Einfache Befehle gehen auch so: „tippe auf …“, „zurück“, „scroll runter“.")
            return
        }
        showResult("STEUERUNG", "Ich übernehme. Unten erscheint eine Leiste mit „Stopp“.")
        val done: (String) -> Unit = { r -> main.post { answer.text = r; Log.add(r) } }
        moveTaskToBack(true)
        when (cmd) {
            is Command.Control -> svc.startTask(cmd.goal, cmd.app, done)
            else -> svc.quick(cmd, done)
        }
    }

    private fun showControlSetup() {
        val on = ControlService.instance != null
        AlertDialog.Builder(this)
            .setTitle("Handy steuern")
            .setMessage(
                (if (on) "Die Bedienungshilfe ist an.\n\n" else "") +
                    "Damit El Jefe tippen, schreiben und wischen kann, braucht er die Bedienungshilfe:\n" +
                    "Einstellungen → Bedienungshilfen → Installierte Apps → El Jefe → einschalten.\n\n" +
                    "Ausgegraut („Eingeschränkte Einstellung“)? Dann zuerst: Einstellungen → Apps → El Jefe → ⋮ → „Eingeschränkte Einstellungen zulassen“.\n\n" +
                    "Sicherheit: El Jefe steuert nur, wenn du ihn mit dem Geheimcode geweckt und einen Auftrag gegeben hast. Knöpfe wie Senden, Kaufen, Löschen oder Bezahlen drückt er nur nach deinem „Erlauben“. Die Bedienungshilfe kann alles auf dem Bildschirm lesen. Schalte sie aus, wenn du sie nicht brauchst.\n\n" +
                    "Beispiele: „steuer in Spotify: spiel meine Lieblingssongs“, „tippe auf Einstellungen“, „scroll runter“, „zurück“."
            )
            .setPositiveButton(if (on) "OK" else "Einstellungen öffnen") { _, _ ->
                if (!on) { stayAwakeOnce = true; startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            }
            .setNegativeButton("Später", null)
            .show()
    }

    // ---------------- KI-Modell ----------------

    private fun refreshAiInfo() {
        if (!::aiInfo.isInitialized) return
        val f = ai.modelFile
        val s = ModelDownloadService.State
        aiInfo.text = when {
            s.running -> "KI-Modell wird geladen: ${ModelDownloadService.progressText()}"
            f != null -> "Lokale KI: ${modelTitle(f)} · ${if (prefs.useAi) "an" else "aus"}" +
                (if (ai.backend.isNotBlank()) " · ${ai.backend}" else "")
            ModelStore.partial(this) != null -> "KI-Download angehalten. Unter „KI-Modell“ → „Weiter“."
            ModelStore.legacy(this).isNotEmpty() -> "Neue KI verfügbar: Gemma 4. Unter „KI-Modell“ laden."
            else -> "Noch kein KI-Modell: El Jefe liefert eine Kurzfassung ohne KI."
        }
    }

    private fun modelTitle(f: java.io.File) = ModelStore.choiceFor(f.name)?.title ?: f.name.removeSuffix(ModelStore.EXT)

    private fun showModelDialog() {
        val ram = ModelStore.ramGb(this)
        val best = ModelStore.recommended(ram)
        val other = ModelStore.CHOICES.first { it != best }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(8), dp(22), 0) }
        val info = TextView(this).apply { textSize = 14f; setTextIsSelectable(true) }
        box.addView(info)
        val bar = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000; visibility = View.GONE }
        box.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(18)).apply { topMargin = dp(10) })
        fun extra(label: String, onClick: () -> Unit) = button(label, false, onClick).also {
            it.minHeight = dp(44); it.setPadding(dp(14), dp(10), dp(14), dp(10)); it.textSize = 14f
            box.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        }
        val dlg = AlertDialog.Builder(this)
            .setTitle("Lokale KI")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Herunterladen", null)
            .setNegativeButton("Schließen", null)
            .create()
        val alt = extra("Stattdessen ${other.title} laden (${mb(other.size)})") { startModelDownload(other, info) }
        val pick = extra("Modell-Datei vom Handy wählen (.litertlm)") {
            stayAwakeOnce = true
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }, REQ_PICK)
            dlg.dismiss()
        }
        val browser = extra("Im Browser herunterladen (Notlösung)") {
            val url = ModelStore.partial(this)?.first?.url ?: with(ModelStore) { best.candidate().url }
            AlertDialog.Builder(this).setTitle("Im Browser laden")
                .setMessage("Der Browser lädt die Datei nach „Downloads“. Danach hier „Modell-Datei vom Handy wählen“ tippen und sie auswählen.")
                .setPositiveButton("Browser öffnen") { _, _ -> startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                .setNegativeButton("Abbrechen", null).show()
        }
        val gpu = extra("Grafikchip wieder versuchen") { ai.resetBackends(); toast("Beim nächsten Auftrag startet die KI wieder auf dem Grafikchip.") }
        val del = extra("Modell löschen") {
            AlertDialog.Builder(this).setMessage("KI-Modell vom Handy löschen?")
                .setPositiveButton("Löschen") { _, _ -> ai.close(); ModelStore.delete(this); refreshAiInfo() }
                .setNegativeButton("Nein", null).show()
        }
        var poll: Job? = null
        fun update() {
            val f = ai.modelFile
            val s = ModelDownloadService.State
            val partial = ModelStore.partial(this)
            val legacy = ModelStore.legacy(this)
            info.text = buildString {
                append("Läuft komplett auf dem Handy, ohne Internet und ohne Konto. ")
                if (ram > 0.5) append("Arbeitsspeicher: ${String.format(Locale.GERMANY, "%.0f", ram)} GB.")
                append("\n\n")
                when {
                    s.running -> append("Lädt ${ModelStore.choiceFor(s.file)?.title ?: s.file}:\n${ModelDownloadService.progressText()}\n\nLäuft weiter, auch wenn du die App verlässt (siehe Benachrichtigung).")
                    s.error != null && !s.finished -> append("⚠ ${s.error}")
                    f != null -> {
                        append("✅ Installiert: ${modelTitle(f)} (${mb(f.length())})\n")
                        ModelStore.choiceFor(f.name)?.let { append(it.blurb).append('\n') }
                        append("Gedächtnis: ${ai.maxTokens} Token")
                    }
                    partial != null -> append("Angefangen: ${ModelStore.choiceFor(partial.first.file)?.title ?: partial.first.file}, ${mb(partial.second)} von ${mb(partial.first.size)}. „Weiter“ setzt dort fort.")
                    else -> {
                        append("Empfohlen für dein Handy: ${best.title} von Google (${mb(best.size)}).\n${best.blurb}\n\n")
                        append("„${best.title} laden“ holt es von Hugging Face, am besten im WLAN. Danach prüft El Jefe die Datei auf Fehler.")
                        if (legacy.isNotEmpty()) append("\n\nDas alte Modell (Qwen 2.5, ${mb(legacy.sumOf { it.length() })}) wird danach gelöscht, die neue KI braucht es nicht.")
                    }
                }
                if (f != null && !s.running) {
                    append("\n\nRechnet auf: ${ai.backend.ifBlank { "startet beim ersten Auftrag" }}")
                    if (ai.loadSeconds > 0) append(" (Start ${ai.loadSeconds} s)")
                    if (prefs.aiBroken.isNotEmpty()) append("\nDer Grafikchip ist hier einmal abgestürzt, deshalb nimmt El Jefe den Prozessor (etwas langsamer).")
                }
            }
            bar.visibility = if (s.running) View.VISIBLE else View.GONE
            if (s.total > 0) { bar.isIndeterminate = false; bar.progress = (s.done * 1000 / s.total).toInt() } else bar.isIndeterminate = s.running
            dlg.getButton(AlertDialog.BUTTON_POSITIVE)?.apply {
                visibility = if (f != null && !s.running && partial == null) View.GONE else View.VISIBLE
                text = when { s.running -> "Anhalten"; partial != null -> "Weiter"; else -> "${best.title} laden" }
            }
            val installed = f?.let { ModelStore.choiceFor(it.name) }
            alt.text = if (installed == null) "Stattdessen ${other.title} laden (${mb(other.size)})"
            else ModelStore.CHOICES.first { it != installed }.let { "Wechseln zu ${it.title} (${mb(it.size)})" }
            alt.visibility = if (s.running || partial != null) View.GONE else View.VISIBLE
            browser.visibility = if (f != null) View.GONE else View.VISIBLE
            gpu.visibility = if (f != null && prefs.aiBroken.isNotEmpty()) View.VISIBLE else View.GONE
            del.visibility = if (f != null || partial != null) View.VISIBLE else View.GONE
            pick.isEnabled = !s.running
        }
        alt.setOnClickListener {
            val installed = ai.modelFile?.let { ModelStore.choiceFor(it.name) }
            val target = if (installed == null) other else ModelStore.CHOICES.first { it != installed }
            startModelDownload(target, info)
        }
        dlg.setOnShowListener {
            update()
            poll = scope.launch { while (isActive) { delay(1000); update(); refreshAiInfo() } }
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val s = ModelDownloadService.State
                val partial = ModelStore.partial(this)
                when {
                    s.running -> ModelDownloadService.cancel(this)
                    partial != null -> { askNotifications(); ModelDownloadService.State.error = null; ModelDownloadService.start(this, partial.first) }
                    else -> startModelDownload(best, info)
                }
                update()
            }
        }
        dlg.setOnDismissListener { poll?.cancel(); refreshAiInfo() }
        dlg.show()
    }

    private fun startModelDownload(choice: ModelStore.Choice, info: TextView) {
        if (ModelDownloadService.State.running) return
        askNotifications()
        info.text = "Frage Hugging Face nach ${choice.title} …"
        scope.launch {
            val notes = mutableListOf<String>()
            val c = withContext(Dispatchers.IO) { ModelStore.findCandidate(choice) { notes += it } }
            notes.forEach { Log.add(it) }
            ai.close()
            ModelDownloadService.State.error = null
            ModelDownloadService.start(this@MainActivity, c)
        }
    }

    /** Ohne diese Erlaubnis läuft der Download trotzdem, nur ohne sichtbaren Fortschritt in der Leiste. */
    private fun askNotifications() {
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
    }

    @Deprecated("Activity result API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == GoogleMail.REQ_GOOGLE) {
            val token = if (resultCode == RESULT_OK) runCatching { googleMail.finishSignIn(this, data) }.getOrNull() else null
            if (token != null) onGoogleToken(token) else showSignInProblem(googleMail.signInFailed(this, resultCode, data))
            return
        }
        if (requestCode != REQ_PICK || resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return
        val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: "modell.litertlm"
        if (!name.endsWith(ModelStore.EXT)) {
            toast(if (name.endsWith(".task")) "Das ist ein altes MediaPipe-Modell. El Jefe 1.2 braucht eine .litertlm-Datei (z. B. Gemma 4)."
            else "Bitte eine .litertlm-Datei wählen.")
            return
        }
        ai.close()
        aiInfo.text = "Kopiere $name …"
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    ModelStore.import(this@MainActivity, uri, name) { n -> main.post { aiInfo.text = "Kopiere $name … ${mb(n)}" } }
                }
                toast("Modell übernommen")
            } catch (e: Exception) {
                toast("Kopieren fehlgeschlagen: ${e.message}")
            }
            refreshAiInfo()
        }
    }

    // ---------------- Einstellungen ----------------

    private fun showSettings() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(8), dp(22), 0) }
        box.addView(TextView(this).apply { text = "Neuer Geheimcode (leer lassen = bleibt)"; textSize = 13f })
        val newCode = EditText(this).apply {
            hint = "z. B. El Jefe 4711"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        }
        box.addView(newCode)
        val pagesLabel = TextView(this).apply { textSize = 13f; setPadding(0, dp(14), 0, 0) }
        box.addView(pagesLabel)
        val seek = SeekBar(this).apply {
            max = 22
            progress = prefs.maxPages - 3
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, v: Int, fromUser: Boolean) {
                    pagesLabel.text = "Seiten pro Auftrag: ${v + 3}"
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        pagesLabel.text = "Seiten pro Auftrag: ${prefs.maxPages}"
        box.addView(seek)
        val speak = Switch(this).apply { text = "Antwort vorlesen"; isChecked = prefs.speak; setPadding(0, dp(10), 0, 0) }
        val useAi = Switch(this).apply { text = "Lokale KI benutzen"; isChecked = prefs.useAi; setPadding(0, dp(10), 0, 0) }
        box.addView(speak)
        box.addView(useAi)
        box.addView(TextView(this).apply {
            textSize = 12f
            setPadding(0, dp(14), 0, 0)
            text = "Hinweis: Gesprochen ist der Code ein Weckwort, kein Passwort, denn wer ihn hört, kann ihn nachsagen. " +
                "Wähl einen eigenen Code, wenn es geheim bleiben soll. Getippt muss er genau stimmen."
        })
        AlertDialog.Builder(this)
            .setTitle("Einstellungen")
            .setView(box)
            .setPositiveButton("Speichern") { _, _ ->
                val c = newCode.text.toString().trim()
                if (c.isNotEmpty()) {
                    if (SecretCode.letters(c).length < 3) toast("Code zu kurz, alter Code bleibt.")
                    else { prefs.code = c; toast("Neuer Geheimcode gespeichert") }
                }
                prefs.maxPages = seek.progress + 3
                prefs.speak = speak.isChecked
                prefs.useAi = useAi.isChecked
                refreshAiInfo()
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    // ---------------- kleine Helfer ----------------

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun input(hint: String, password: Boolean) = EditText(this).apply {
        this.hint = hint
        setHintTextColor(dim)
        setTextColor(fg)
        textSize = 17f
        background = rounded(card, 16)
        setPadding(dp(16), 0, dp(16), 0)
        minHeight = dp(52)
        inputType = if (password) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
        setSingleLine(true)
        typeface = Typeface.DEFAULT // Passwortfelder nehmen sonst eine Schreibmaschinen-Schrift
    }

    private fun button(label: String, primary: Boolean, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 15f
        setTextColor(if (primary) Color.BLACK else fg)
        background = rounded(if (primary) gold else card, 16)
        stateListAnimator = null
        setOnClickListener { onClick() }
    }

    private fun chip(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 13f
        setTextColor(fg)
        background = rounded(card, 20).apply { setStroke(dp(1), Color.rgb(60, 60, 72)) }
        setPadding(dp(14), dp(8), dp(14), dp(8))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(8) }
        setOnClickListener { onClick() }
    }

    private fun rounded(color: Int, radiusDp: Int) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radiusDp).toFloat()
    }

    private fun lp(top: Int = 0) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun mb(b: Long) = if (b >= 1_000_000_000) String.format(Locale.GERMANY, "%.2f GB", b / 1e9) else "${b / 1_000_000} MB"

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun hideKeyboard() {
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(window.decorView.windowToken, 0)
    }

    companion object {
        const val EXTRA_LISTEN = "listen"
        private const val REQ_MIC = 1
        private const val REQ_PICK = 2
        private const val REQ_PERM = 3
        private const val REQ_NOTIF = 4

        val HELP = """
            |Web: „such nach …“, „was gibt es Neues zu …“, eine Adresse wie „heise.de“
            |Apps: „öffne Spotify“
            |Wecker & Timer: „Wecker um 6:30“, „Timer 10 Minuten“
            |Licht & Akku: „Taschenlampe an“, „Akku“
            |Kalender: „Was steht morgen an?“, „Trag Zahnarzt Freitag um 10 Uhr ein“
            |Kontakte: „Ruf Mama an“, „SMS an Tom: bin gleich da“
            |Dateien: „Finde PDF Versicherung“, „Zeig Fotos von gestern“, „Downloads aufräumen“
            |Gmail: „Sortier meine Mails“, „Neue Mails?“
            |Steuern: „steuer in YouTube: such nach Lofi“, „tippe auf Einstellungen“, „scroll runter“, „zurück“
            |Schlafen: Knopf „Schlafen“ oder aufs Auge tippen
        """.trimMargin()
    }
}
