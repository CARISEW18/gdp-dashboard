package com.eljefe.mini

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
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

    private val gold = Color.rgb(232, 176, 75)
    private val bg = Color.rgb(11, 11, 15)
    private val card = Color.rgb(24, 24, 32)
    private val fg = Color.rgb(237, 237, 237)
    private val dim = Color.rgb(140, 140, 150)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        ai = LocalAi(applicationContext)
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
        refreshAiInfo()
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
        if (!isChangingConfigurations) sleep(silent = true)
    }

    override fun onDestroy() {
        scope.cancel()
        recognizer?.destroy()
        tts?.shutdown()
        ai.close()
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
        sleepBox.addView(codeField)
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
        resultCard.addView(text("QUELLEN", 12f, gold, bold = true), lp(top = 14))
        resultCard.addView(sources, lp(top = 4))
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
        val order = Order.parse(raw)
        val logLines = ArrayDeque<String>()
        fun log(s: String) = main.post {
            logLines.addLast(s); while (logLines.size > 14) logLines.removeFirst()
            logView.text = logLines.joinToString("\n")
            Log.add(s)
        }
        resultCard.visibility = View.VISIBLE
        answerTitle.text = "ANTWORT"
        answer.text = "…"
        sources.text = ""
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
        tts?.stop()
    }

    private fun showSources(pages: List<Page>) {
        val html = pages.mapIndexed { i, p ->
            "[${i + 1}] <a href=\"${p.url.replace("\"", "%22")}\">${android.text.TextUtils.htmlEncode(p.title.take(70))}</a>"
        }.joinToString("<br>")
        sources.text = android.text.Html.fromHtml(html, android.text.Html.FROM_HTML_MODE_COMPACT)
    }

    // ---------------- KI-Modell ----------------

    private fun refreshAiInfo() {
        if (!::aiInfo.isInitialized) return
        val f = ai.modelFile
        val p = ModelStore.progress(this)
        aiInfo.text = when {
            p != null && p.third != DownloadManager.STATUS_SUCCESSFUL && p.third != DownloadManager.STATUS_FAILED ->
                "KI-Modell wird geladen: ${mb(p.first)} von ${if (p.second > 0) mb(p.second) else "?"}"
            f != null -> "Lokale KI: ${f.name.substringBefore('_').substringBefore(".task")} (${mb(f.length())}) · ${if (prefs.useAi) "an" else "aus"}"
            else -> "Noch kein KI-Modell: El Jefe liefert eine Kurzfassung ohne KI."
        }
    }

    private fun showModelDialog() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(8), dp(22), 0) }
        val info = TextView(this).apply { textSize = 14f }
        box.addView(info)
        val dlg = AlertDialog.Builder(this)
            .setTitle("Lokale KI")
            .setView(box)
            .setPositiveButton("Herunterladen", null)
            .setNeutralButton("Datei wählen", null)
            .setNegativeButton("Löschen", null)
            .create()
        var poll: Job? = null
        fun update() {
            val f = ai.modelFile
            val p = ModelStore.progress(this)
            val loading = p != null && p.third != DownloadManager.STATUS_SUCCESSFUL && p.third != DownloadManager.STATUS_FAILED
            info.text = buildString {
                append("Das Modell läuft komplett auf dem Handy, ohne Internet und ohne Konto.\n\n")
                when {
                    loading -> append("Lädt: ${mb(p!!.first)} von ${if (p.second > 0) mb(p.second) else "?"}" +
                        (if (p.second > 0) "  (${p.first * 100 / p.second} %)" else "") +
                        "\nDer Download läuft auch weiter, wenn die App zu ist.")
                    p?.third == DownloadManager.STATUS_FAILED -> append("Download fehlgeschlagen. Nochmal versuchen oder Datei wählen.")
                    f != null -> append("Installiert: ${f.name}\n${mb(f.length())}, Kontext ${ModelStore.contextTokens(f.name)} Token")
                    else -> append("Noch kein Modell. „Herunterladen“ holt ein kleines Qwen-Modell (ca. 1,5–2 GB) von Hugging Face. Am besten im WLAN.\n\nOder: eine .task-Datei vom Handy wählen (z. B. aus „Downloads“).")
                }
            }
            dlg.getButton(AlertDialog.BUTTON_POSITIVE)?.text = if (loading) "Abbrechen" else "Herunterladen"
        }
        dlg.setOnShowListener {
            update()
            poll = scope.launch { while (isActive) { delay(1000); update(); refreshAiInfo() } }
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val p = ModelStore.progress(this)
                if (p != null && p.third != DownloadManager.STATUS_SUCCESSFUL && p.third != DownloadManager.STATUS_FAILED) {
                    ModelStore.cancelDownload(this); update(); return@setOnClickListener
                }
                info.text = "Suche passendes Modell …"
                scope.launch {
                    val notes = mutableListOf<String>()
                    val c = withContext(Dispatchers.IO) { ModelStore.findCandidate { notes += it } }
                    if (c == null) {
                        info.text = "Kein Modell gefunden.\n" + notes.joinToString("\n") + "\n\nInternet prüfen oder „Datei wählen“."
                    } else {
                        ai.close()
                        ModelStore.startDownload(this@MainActivity, c)
                        toast("Lade ${c.file} (${mb(c.size)})")
                        update()
                    }
                }
            }
            dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
                }, REQ_PICK)
                dlg.dismiss()
            }
            dlg.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                ai.close(); ModelStore.delete(this); update(); refreshAiInfo()
            }
        }
        dlg.setOnDismissListener { poll?.cancel(); refreshAiInfo() }
        dlg.show()
    }

    @Deprecated("Activity result API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_PICK || resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return
        val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: "modell.task"
        if (!name.endsWith(".task")) {
            toast("Bitte eine .task-Datei wählen (MediaPipe-Modell).")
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
    }
}
