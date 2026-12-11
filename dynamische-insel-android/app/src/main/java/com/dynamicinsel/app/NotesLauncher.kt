package com.dynamicinsel.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.content.res.XmlResourceParser
import android.net.Uri
import android.util.AttributeSet
import android.util.Log
import org.xmlpull.v1.XmlPullParser

/**
 * Öffnet Samsung Notes möglichst direkt mit einer neuen Notiz.
 *
 * Samsung Notes hat keinen dokumentierten Befehl dafür. Die App bietet aber selbst Einstiege an:
 * die Verknüpfungen beim langen Drücken aufs App-Symbol ("Notiz erstellen" …) und eigene Fenster
 * zum Schreiben. Beides wird hier direkt auf dem Handy aus Samsung Notes ausgelesen – so passt es
 * auch nach Updates von Samsung Notes. Wer will, wählt den Einstieg selbst ([NotesActivity]).
 */
object NotesLauncher {
    const val PKG = "com.samsung.android.app.notes"
    private const val TAG = "Insel"
    private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"

    const val SOURCE_SHORTCUT = 0
    const val SOURCE_ACTIVITY = 1
    const val SOURCE_SHARE = 2
    const val SOURCE_APP = 3

    /** [auto] = darf ohne Auswahl automatisch benutzt werden. */
    class Entry(val label: String, val detail: String, val intent: Intent, val score: Int, val source: Int, val auto: Boolean) {
        val uri: String get() = intent.toUri(Intent.URI_INTENT_SCHEME)
    }

    // ------------------------------------------------------------------ Öffnen

    /**
     * Startet die Notiz. [start] versucht einen Intent zu starten und meldet, ob es geklappt hat.
     * Reihenfolge: selbst gewählter Einstieg → beste Verknüpfung / bestes Schreib-Fenster.
     * Gibt false zurück, wenn nichts davon ging (dann übernimmt der allgemeine Weg).
     */
    fun openNewNote(ctx: Context, start: (Intent) -> Boolean): Boolean {
        val prefs = Prefs(ctx)
        prefs.notesChoice?.let { uri ->
            val i = runCatching { Intent.parseUri(uri, Intent.URI_INTENT_SCHEME) }.getOrNull()
            if (i != null && start(prepare(i))) return true
        }
        for (e in entries(ctx)) {
            if (!e.auto) continue
            if (start(prepare(e.intent))) {
                Log.i(TAG, "Notiz über ${e.detail}")
                return true
            }
        }
        return false
    }

    /** Wie ein Launcher: eigene Aufgabe, frisch gestartet. */
    fun prepare(i: Intent): Intent = Intent(i).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)

    fun installed(ctx: Context): Boolean =
        runCatching { ctx.packageManager.getApplicationInfo(PKG, 0); true }.getOrDefault(false)

    // ------------------------------------------------------------------ Einstiege finden

    /** Alle gefundenen Einstiege, bester zuerst. */
    fun entries(ctx: Context): List<Entry> {
        if (!installed(ctx)) return emptyList()
        val pm = ctx.packageManager
        val out = ArrayList<Entry>()
        val res = runCatching { pm.getResourcesForApplication(PKG) }.getOrNull()

        // 1) Verknüpfungen (Symbol lange drücken)
        if (res != null) {
            val launchers = pm.queryIntentActivities(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(PKG), 0,
            )
            for (ri in launchers) {
                val cn = ComponentName(ri.activityInfo.packageName, ri.activityInfo.name)
                val id = runCatching { pm.getActivityInfo(cn, PackageManager.GET_META_DATA).metaData?.getInt("android.app.shortcuts") }
                    .getOrNull() ?: 0
                if (id == 0) continue
                val parser = runCatching { res.getXml(id) }.getOrNull() ?: continue
                parser.useParser { p ->
                    for (s in parseShortcuts(p, res)) {
                        if (!s.enabled) continue
                        val intent = s.intent ?: continue
                        if (intent.component == null && intent.`package` == null) intent.setPackage(PKG)
                        val sc = shortcutScore(s.id, s.label)
                        // Offizielle Einstiege von Samsung Notes zuerst.
                        out += Entry(s.label ?: s.id, "Verknüpfung „${s.id}“", intent, if (sc > 0) sc + 10 else sc, SOURCE_SHORTCUT, auto = sc > 0)
                    }
                }
            }
        }

        // 2) Eigene Fenster zum Schreiben aus dem Manifest von Samsung Notes
        for (a in readManifestActivities(ctx)) {
            val cn = ComponentName(PKG, a.name)
            val info = runCatching { pm.getActivityInfo(cn, 0) }.getOrNull() ?: continue
            if (!info.exported || !info.enabled) continue
            val score = activityScore(a)
            if (score <= 0) continue
            val action = bestAction(a)
            val intent = Intent(action).setComponent(cn)
            out += Entry(prettyName(a.name), "Fenster ${a.name.substringAfterLast('.')}" + (if (action != Intent.ACTION_MAIN) " · $action" else ""),
                intent, score, SOURCE_ACTIVITY, auto = score >= 3)
        }

        // 3) Leere Notiz per "Teilen" (nur zur Auswahl, nie automatisch)
        val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "").setPackage(PKG)
        if (pm.queryIntentActivities(share, 0).isNotEmpty()) {
            out += Entry("Neue Notiz über „Teilen“", "leerer Text an Samsung Notes", share, 0, SOURCE_SHARE, auto = false)
        }
        // 4) Einfach Samsung Notes öffnen
        pm.getLaunchIntentForPackage(PKG)?.let { out += Entry("Samsung Notes normal öffnen", "Notizliste", it, -100, SOURCE_APP, auto = false) }

        return out.distinctBy { it.uri }.sortedByDescending { it.score }
    }

    // ------------------------------------------------------------------ Verknüpfungen lesen

    class Shortcut(val id: String, val label: String?, val enabled: Boolean, val intent: Intent?)

    /** Liest eine shortcuts.xml (kompiliert aus einer anderen App oder als Text im Test). */
    fun parseShortcuts(p: XmlPullParser, res: Resources?): List<Shortcut> {
        val out = ArrayList<Shortcut>()
        var id: String? = null
        var label: String? = null
        var enabled = true
        var intent: Intent? = null
        var inShortcut = false
        while (true) {
            val ev = p.next()
            if (ev == XmlPullParser.END_DOCUMENT) break
            if (ev == XmlPullParser.START_TAG) {
                when (p.name) {
                    "shortcut" -> {
                        inShortcut = true
                        id = attr(p, android.R.attr.shortcutId, "shortcutId")
                        label = text(p, res, android.R.attr.shortcutShortLabel, "shortcutShortLabel")
                            ?: text(p, res, android.R.attr.shortcutLongLabel, "shortcutLongLabel")
                        enabled = attr(p, android.R.attr.enabled, "enabled")?.let { it != "false" } ?: true
                        intent = null
                    }
                    // Bei mehreren <intent> ist der letzte das Ziel (die anderen liegen darunter).
                    "intent" -> if (inShortcut) intent = readIntent(p)
                    "extra" -> intent?.let { i ->
                        val n = attr(p, android.R.attr.name, "name")
                        val v = attr(p, android.R.attr.value, "value")
                        if (n != null) i.putExtra(n, v)
                    }
                    "categories" -> attr(p, android.R.attr.name, "name")?.let { intent?.addCategory(it) }
                }
            } else if (ev == XmlPullParser.END_TAG && p.name == "shortcut") {
                inShortcut = false
                val sid = id
                if (sid != null) out += Shortcut(sid, label, enabled, intent)
            }
        }
        return out
    }

    private fun readIntent(p: XmlPullParser): Intent {
        val i = Intent(attr(p, android.R.attr.action, "action") ?: Intent.ACTION_VIEW)
        val pkg = attr(p, android.R.attr.targetPackage, "targetPackage")
        val cls = attr(p, android.R.attr.targetClass, "targetClass")
        if (pkg != null && cls != null) i.setClassName(pkg, cls) else if (pkg != null) i.setPackage(pkg)
        val data = attr(p, android.R.attr.data, "data")
        val type = attr(p, android.R.attr.mimeType, "mimeType")
        when {
            data != null && type != null -> i.setDataAndType(Uri.parse(data), type)
            data != null -> i.data = Uri.parse(data)
            type != null -> i.type = type
        }
        return i
    }

    // ------------------------------------------------------------------ Manifest lesen

    class ManifestActivity(val name: String, val actions: List<String>, val categories: List<String>, val hasData: Boolean)

    /** Aktivitäten von Samsung Notes samt ihrer Intent-Filter. */
    private fun readManifestActivities(ctx: Context): List<ManifestActivity> {
        val pc = runCatching { ctx.createPackageContext(PKG, 0) }.getOrNull() ?: return emptyList()
        // Der Asset-Manager enthält auch Android selbst und Design-Overlays: das richtige Manifest suchen.
        for (cookie in listOf(0) + (1..12)) {
            val p = runCatching {
                if (cookie == 0) pc.assets.openXmlResourceParser("AndroidManifest.xml")
                else pc.assets.openXmlResourceParser(cookie, "AndroidManifest.xml")
            }.getOrNull() ?: continue
            val list = p.useParser { parseManifest(it) }
            if (list != null) return list
        }
        return emptyList()
    }

    /** Gibt null zurück, wenn das Manifest nicht zu Samsung Notes gehört. */
    fun parseManifest(p: XmlPullParser, pkg: String = PKG): List<ManifestActivity>? {
        val out = ArrayList<ManifestActivity>()
        var name: String? = null
        var actions = ArrayList<String>()
        var cats = ArrayList<String>()
        var hasData = false
        var depth = 0
        var activityDepth = -1
        try {
            while (true) {
                val ev = p.next()
                if (ev == XmlPullParser.END_DOCUMENT) break
                if (ev == XmlPullParser.START_TAG) {
                    depth++
                    when (p.name) {
                        "manifest" -> if (plain(p, "package") != pkg) return null
                        "activity", "activity-alias" -> if (activityDepth < 0) {
                            val n = attr(p, android.R.attr.name, "name") ?: continue
                            name = if (n.startsWith(".")) pkg + n else if (!n.contains('.')) "$pkg.$n" else n
                            actions = ArrayList(); cats = ArrayList(); hasData = false
                            activityDepth = depth
                        }
                        "action" -> if (activityDepth >= 0) attr(p, android.R.attr.name, "name")?.let { actions += it }
                        "category" -> if (activityDepth >= 0) attr(p, android.R.attr.name, "name")?.let { cats += it }
                        "data" -> if (activityDepth >= 0) hasData = true
                    }
                } else if (ev == XmlPullParser.END_TAG) {
                    if (depth == activityDepth) {
                        name?.let { out += ManifestActivity(it, actions, cats, hasData) }
                        activityDepth = -1
                        name = null
                    }
                    depth--
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Manifest von Samsung Notes nicht lesbar", e)
            return if (out.isEmpty()) null else out
        }
        return out
    }

    // ------------------------------------------------------------------ Bewerten

    private val GOOD_TYPE = listOf("type", "text", "tipp", "keyboard", "tastatur", "eingeb")
    private val GOOD_NEW = listOf("create", "new", "neu", "erstell", "compose", "add", "hinzu", "write", "schreib", "memo", "note", "notiz")
    private val BAD = listOf("pen", "stift", "handwrit", "draw", "zeichn", "voice", "audio", "record", "aufnahm", "sprach",
        "pdf", "scan", "camera", "kamera", "foto", "photo", "image", "bild", "search", "such", "folder", "ordner",
        "screen", "lock", "setting", "einstell", "trash", "papierkorb", "share", "import", "picker", "widget", "sync",
        "template", "vorlage", "aod")

    fun shortcutScore(id: String, label: String?): Int {
        val t = (id + " " + (label ?: "")).lowercase()
        var s = 0
        if (GOOD_TYPE.any { it in t }) s += 3
        if (GOOD_NEW.any { it in t }) s += 2
        if (BAD.any { it in t }) s -= 6
        return s
    }

    fun activityScore(a: ManifestActivity): Int {
        val cls = a.name.substringAfterLast('.').lowercase()
        val acts = a.actions.joinToString(" ").lowercase()
        var s = 0
        if (listOf("actionnew", "createnote", "newnote", "newmemo", "quickcompose", "composeractionnew").any { it in cls }) s += 4
        if (Regex("(new|create|compose|add)[_.]?(note|memo)|create_note|new_note|action_new").containsMatchIn(acts)) s += 3
        if ("composer" in cls || "compose" in cls) s += 1
        // Nur Fenster, die man ohne Datei öffnen kann (keine reinen Teilen-/Anzeigen-Ziele).
        val onlyData = a.hasData && a.actions.all { it == Intent.ACTION_SEND || it == Intent.ACTION_SEND_MULTIPLE || it == Intent.ACTION_VIEW || it == Intent.ACTION_EDIT }
        if (onlyData) s -= 10
        if (BAD.any { it in cls }) s -= 6
        if (Intent.CATEGORY_LAUNCHER in a.categories) s -= 10 // das ist die Notizliste
        return s
    }

    private fun bestAction(a: ManifestActivity): String =
        a.actions.firstOrNull { Regex("(?i)(new|create|compose|add)").containsMatchIn(it) && it != Intent.ACTION_SEND }
            ?: a.actions.firstOrNull { it == Intent.ACTION_MAIN }
            ?: a.actions.firstOrNull { it != Intent.ACTION_SEND && it != Intent.ACTION_SEND_MULTIPLE && it != Intent.ACTION_VIEW }
            ?: Intent.ACTION_MAIN

    private fun prettyName(cls: String): String {
        val simple = cls.substringAfterLast('.').removeSuffix("Activity")
        return simple.replace(Regex("([a-z])([A-Z])"), "$1 $2")
    }

    // ------------------------------------------------------------------ Attribute

    /** Attribut über die Ressourcen-ID (kompiliertes XML) oder den Namen (Text-XML). */
    private fun attr(p: XmlPullParser, id: Int, name: String): String? {
        val set = p as? AttributeSet
        for (i in 0 until p.attributeCount) {
            val byId = set != null && set.getAttributeNameResource(i) == id
            val byName = p.getAttributeName(i).removePrefix("android:") == name &&
                (p.getAttributeNamespace(i).isNullOrEmpty() || p.getAttributeNamespace(i) == ANDROID_NS)
            if (byId || byName) return p.getAttributeValue(i)
        }
        return null
    }

    /** Text-Attribut, das auch ein Verweis auf eine Zeichenkette in der anderen App sein kann. */
    private fun text(p: XmlPullParser, res: Resources?, id: Int, name: String): String? {
        val set = p as? XmlResourceParser
        if (set != null && res != null) {
            for (i in 0 until set.attributeCount) {
                if (set.getAttributeNameResource(i) == id || set.getAttributeName(i) == name) {
                    val ref = set.getAttributeResourceValue(i, 0)
                    if (ref != 0) return runCatching { res.getString(ref) }.getOrNull()
                    return set.getAttributeValue(i)
                }
            }
        }
        return attr(p, id, name)?.takeUnless { it.startsWith("@") }
    }

    /** Attribut ohne Namensraum (z. B. package am <manifest>). */
    private fun plain(p: XmlPullParser, name: String): String? {
        for (i in 0 until p.attributeCount) if (p.getAttributeName(i) == name) return p.getAttributeValue(i)
        return null
    }

    private inline fun <T> XmlPullParser.useParser(block: (XmlPullParser) -> T): T =
        try { block(this) } finally { (this as? XmlResourceParser)?.close() }
}
