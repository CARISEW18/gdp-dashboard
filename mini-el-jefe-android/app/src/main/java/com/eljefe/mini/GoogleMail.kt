package com.eljefe.mini

import android.accounts.Account
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/** Gemeinsame Schnittstelle für Gmail über Google-Konto (API) oder über App-Passwort (IMAP). */
interface MailBackend {
    val accountLabel: String
    fun plan(days: Int = 14, max: Int = 200, ai: ((MailInfo) -> MailCategory?)? = null): MailPlan
    fun apply(plan: MailPlan, archive: Set<MailCategory>, progress: (String) -> Unit): String
    fun unread(max: Int = 15): Pair<Int, List<MailInfo>>
}

data class MailPlan(val mails: List<Pair<MailInfo, MailCategory>>) {
    fun byCategory() = mails.groupBy { it.second }.toSortedMap(compareBy { it.ordinal })
}

class NeedsGoogleConsent(val result: AuthorizationResult) : Exception("Google-Freigabe nötig")

/** Antwort der Gmail-API mit Fehlercode. */
class GmailHttpException(val code: Int, msg: String) : IOException(msg)

/** Ein Schritt der Verbindungsprüfung: ok = true (✅), false (❌) oder null (⚠ Hinweis). */
data class Check(val step: String, val ok: Boolean?, val detail: String, val fixUrl: String? = null)

/** Warum die Google-Anmeldung nicht geklappt hat, mit dem wahrscheinlichsten Grund zuerst. */
/**
 * Warum die Google-Anmeldung nicht geklappt hat. [raw] = Googles eigener Fehlertext (z. B. „8: [28405] …“),
 * [retry] = ein zweiter Versuch kann helfen.
 */
data class SignInProblem(
    val title: String,
    val message: String,
    val fixUrl: String?,
    val code: Int?,
    val raw: String? = null,
    val retry: Boolean = false,
)

/**
 * Gmail über dein Google-Konto: Anmeldung mit der Google-Kontoauswahl des Handys,
 * danach spricht El Jefe direkt mit der Gmail-API. Kein Passwort in der App.
 * Voraussetzung (einmalig): ein eigenes kleines Google-Cloud-Projekt mit Gmail-API
 * und einem Android-Client für diese App (Anleitung in der App).
 */
class GoogleMail(private val context: Context) : MailBackend {

    private val sp = context.getSharedPreferences("google_mail", Context.MODE_PRIVATE)

    var connectedAddress: String?
        get() = sp.getString("address", null)
        private set(v) = sp.edit().putString("address", v).apply()

    val connected: Boolean get() = connectedAddress != null
    override val accountLabel: String get() = connectedAddress ?: "Google-Konto"

    /** Zuletzt geholter Zugangsschlüssel (gilt ca. 1 Stunde, Google erneuert ihn von selbst). */
    @Volatile private var cachedToken: String? = null

    /** Trennen und die Freigabe bei Google zurücknehmen (klappt das nicht, bleibt sie in myaccount.google.com sichtbar). */
    fun disconnect() {
        val address = connectedAddress
        if (address != null) runCatching {
            Identity.getAuthorizationClient(context).revokeAccess(
                RevokeAccessRequest.builder().setAccount(Account(address, "com.google")).setScopes(listOf(Scope(SCOPE))).build(),
            )
        }
        cachedToken = null
        sp.edit().clear().apply()
    }

    /** Vergisst nur, welches Konto gemerkt ist (für „Anderes Konto“). */
    fun forgetAccount() {
        cachedToken = null
        sp.edit().remove("address").apply()
    }

    /** Mit gemerktem Konto: keine Kontoauswahl mehr, und Google fragt beim richtigen Konto nach. */
    private fun request() = AuthorizationRequest.builder()
        .setRequestedScopes(listOf(Scope(SCOPE)))
        .apply { connectedAddress?.let { setAccount(Account(it, "com.google")) } }
        .build()

    /** Startet die Anmeldung. Zeigt Google eine Auswahl/Zustimmung, muss die Activity sie anzeigen. */
    /** Wann die Google-Seite geöffnet wurde: ein Abbruch nach wenigen Sekunden heißt „Google hat sofort abgelehnt“. */
    private var launchedAt = 0L

    fun startSignIn(activity: Activity, onToken: (String) -> Unit, onError: (SignInProblem) -> Unit) {
        Identity.getAuthorizationClient(activity).authorize(request())
            .addOnSuccessListener { r ->
                val pi = r.pendingIntent
                if (r.hasResolution() && pi != null) {
                    openGooglePage(activity, pi)
                } else r.accessToken?.let(onToken) ?: onError(problem(null, 0, "Google hat keinen Zugang geliefert."))
            }
            .addOnFailureListener { e ->
                val code = (e as? ApiException ?: e.cause as? ApiException)?.statusCode
                Log.add("Google-Anmeldung: Fehler vor der Google-Seite, Code $code: ${e.message}")
                onError(problem(code, 0, explain(e), e.message))
            }
    }

    /** Öffnet Googles Konto-/Zustimmungsseite; das Ergebnis kommt in onActivityResult mit [REQ_GOOGLE]. */
    fun openGooglePage(activity: Activity, pi: android.app.PendingIntent) {
        launchedAt = android.os.SystemClock.elapsedRealtime()
        Log.add("Google-Anmeldung: öffne Google-Seite")
        activity.startIntentSenderForResult(pi.intentSender, REQ_GOOGLE, null, 0, 0, 0, launchOptions())
    }

    /**
     * Android 14+ startet fremde Seiten aus einer App nur, wenn die App das ausdrücklich erlaubt.
     * El Jefe ist dabei im Vordergrund, also erlauben wir den Start der Google-Seite.
     */
    private fun launchOptions(): android.os.Bundle? {
        if (android.os.Build.VERSION.SDK_INT < 34) return null
        val o = android.app.ActivityOptions.makeBasic()
        @Suppress("DEPRECATION")
        val mode = if (android.os.Build.VERSION.SDK_INT >= 36) android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE
        else android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
        o.setPendingIntentBackgroundActivityStartMode(mode)
        return o.toBundle()
    }

    /** Ergebnis der Google-Seite (aus onActivityResult). */
    fun finishSignIn(activity: Activity, data: android.content.Intent?): String =
        Identity.getAuthorizationClient(activity).getAuthorizationResultFromIntent(data).accessToken
            ?: error("Google hat keinen Zugang geliefert.")

    /**
     * Die Google-Seite kam ohne Zugang zurück. Google legt den echten Grund (Fehlercode) ins Ergebnis,
     * auch bei „abgebrochen“. Den lesen wir aus, statt nur „abgebrochen“ zu melden.
     */
    fun signInFailed(activity: Activity, resultCode: Int, data: android.content.Intent?): SignInProblem {
        val ms = android.os.SystemClock.elapsedRealtime() - launchedAt
        val e = runCatching { Identity.getAuthorizationClient(activity).getAuthorizationResultFromIntent(data) }.exceptionOrNull()
        val code = (e as? ApiException)?.statusCode
        Log.add("Google-Anmeldung: zurück nach ${ms / 1000}s, Ergebnis $resultCode, Code $code, Daten ${if (data == null) "keine" else "da"}" +
            (e?.message?.let { ", Google: $it" } ?: ""))
        return problem(code, ms, e?.let { explain(it) }, e?.message)
    }

    /** Nach der Anmeldung: Adresse holen und merken. Läuft im Hintergrund. */
    fun completeConnection(token: String): String {
        cachedToken = token
        val profile = JSONObject(http("GET", "$BASE/profile", token))
        val address = profile.getString("emailAddress")
        connectedAddress = address
        return address
    }

    /** Frischer Zugangsschlüssel ohne Rückfrage (Google merkt sich die Freigabe). Hintergrund-Thread. */
    private fun token(): String {
        cachedToken?.let { return it }
        return freshToken()
    }

    @Synchronized
    private fun freshToken(): String {
        val r = try {
            Tasks.await(Identity.getAuthorizationClient(context).authorize(request()))
        } catch (e: Exception) {
            throw IllegalStateException(explain(e.cause ?: e))
        }
        if (r.hasResolution()) throw NeedsGoogleConsent(r)
        return (r.accessToken ?: error("Kein Zugang von Google")).also { cachedToken = it }
    }

    /** Abgelaufenen Schlüssel bei Google löschen, damit der nächste wirklich neu ist. */
    private fun dropToken(bad: String) {
        if (cachedToken == bad) cachedToken = null
        runCatching { Tasks.await(Identity.getAuthorizationClient(context).clearToken(ClearTokenRequest.builder().setToken(bad).build())) }
    }

    /**
     * Gmail-Aufruf mit allem, was ihn zuverlässig macht: abgelaufener Schlüssel (401) → bei Google
     * löschen, neuen holen, nochmal; kurze Störungen (Netz, 429, 5xx) → bis zu 3 Versuche mit Pause.
     */
    private fun api(method: String, url: String, body: String? = null): String =
        callWithRenewal(token = ::token, drop = ::dropToken, sleep = { Thread.sleep(it) }) { t -> http(method, url, t, body) }

    // ---------- Verbindung prüfen ----------

    /** Prüft Schritt für Schritt, ob der Google-Zugang klappt, und sagt bei einem Fehler, was zu tun ist. Hintergrund-Thread. */
    fun diagnose(): List<Check> {
        val out = mutableListOf<Check>()
        val play = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context)
        out += if (play == ConnectionResult.SUCCESS) Check("Google-Play-Dienste", true, "vorhanden")
        else Check("Google-Play-Dienste", false, "fehlen oder sind veraltet (Code $play). Im Play Store „Google Play-Dienste“ aktualisieren.")
        if (play != ConnectionResult.SUCCESS) return out

        val net = runCatching {
            (URL("https://gmail.googleapis.com/").openConnection() as HttpURLConnection).run {
                connectTimeout = 8_000; readTimeout = 8_000; responseCode
            }
        }
        out += if (net.isSuccess) Check("Internet", true, "Gmail-Server erreichbar")
        else Check("Internet", false, "Gmail-Server nicht erreichbar: ${net.exceptionOrNull()?.message}")
        if (net.isFailure) return out

        val token = try {
            freshToken()
        } catch (e: NeedsGoogleConsent) {
            out += Check("Anmeldung", null, "Google möchte, dass du die Freigabe bestätigst. Tipp auf „Mit Google anmelden“.")
            return out
        } catch (e: Exception) {
            val msg = e.message.orEmpty()
            out += Check("Anmeldung", false, msg, if (msg.contains("SHA-1")) "https://console.cloud.google.com/auth/clients" else null)
            return out
        }
        out += Check("Anmeldung", true, "Google gibt einen Schlüssel für ${connectedAddress ?: "dein Konto"}")

        try {
            val address = JSONObject(http("GET", "$BASE/profile", token)).getString("emailAddress")
            if (connectedAddress == null) connectedAddress = address
            out += Check("Gmail-API", true, "Postfach $address lesbar")
        } catch (e: GmailHttpException) {
            val fix = if (e.code == 403) "https://console.cloud.google.com/apis/library/gmail.googleapis.com" else null
            out += Check("Gmail-API", false, e.message.orEmpty(), fix)
            if (e.code == 401) dropToken(token)
            return out
        } catch (e: Exception) {
            out += Check("Gmail-API", false, e.message ?: e.javaClass.simpleName)
            return out
        }
        try {
            val n = labelIds(token).size
            out += Check("Labels", true, "$n Labels, El Jefe darf einsortieren")
        } catch (e: Exception) {
            out += Check("Labels", false, e.message ?: e.javaClass.simpleName)
        }
        return out
    }

    // ---------- Gmail-API ----------

    override fun plan(days: Int, max: Int, ai: ((MailInfo) -> MailCategory?)?): MailPlan {
        val ids = listIds("in:inbox newer_than:${days}d", max)
        val infos = fetchAll(ids)
        val list = infos.map { m ->
            var cat = MailRules.classify(m)
            if (cat == MailCategory.OTHER && ai != null) cat = ai(m) ?: cat
            m to cat
        }
        return MailPlan(list.sortedByDescending { it.first.receivedMillis })
    }

    override fun apply(plan: MailPlan, archive: Set<MailCategory>, progress: (String) -> Unit): String {
        val labels = labelIds(null)
        var labelled = 0
        var archived = 0
        for ((cat, entries) in plan.byCategory()) {
            val ids = entries.map { it.first.id }
            if (ids.isEmpty()) continue
            progress("${cat.label}: ${ids.size}")
            val labelId = labels[cat.gmailLabel] ?: createLabel(cat.gmailLabel)
            for (chunk in ids.chunked(500)) {
                val body = JSONObject()
                    .put("ids", JSONArray(chunk))
                    .put("addLabelIds", JSONArray(listOf(labelId)))
                if (cat in archive) body.put("removeLabelIds", JSONArray(listOf("INBOX")))
                api("POST", "$BASE/messages/batchModify", body.toString())
            }
            labelled += ids.size
            if (cat in archive) archived += ids.size
        }
        return "$labelled Mails einsortiert, $archived aus dem Posteingang genommen."
    }

    override fun unread(max: Int): Pair<Int, List<MailInfo>> {
        val res = JSONObject(api("GET", "$BASE/messages?maxResults=$max&q=" + enc("is:unread in:inbox")))
        val ids = res.optJSONArray("messages")?.let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("id") } }.orEmpty()
        val count = res.optInt("resultSizeEstimate", ids.size)
        return count to fetchAll(ids).sortedByDescending { it.receivedMillis }
    }

    private fun listIds(q: String, max: Int): List<String> {
        val ids = mutableListOf<String>()
        var page: String? = null
        do {
            val url = "$BASE/messages?maxResults=${minOf(100, max - ids.size)}&q=${enc(q)}" + (page?.let { "&pageToken=$it" } ?: "")
            val res = JSONObject(api("GET", url))
            res.optJSONArray("messages")?.let { a -> for (i in 0 until a.length()) ids += a.getJSONObject(i).getString("id") }
            page = res.optString("nextPageToken").ifBlank { null }
        } while (page != null && ids.size < max)
        return ids
    }

    /** Kopfzeilen vieler Mails parallel holen (8 gleichzeitig, schont Googles Limits). */
    private fun fetchAll(ids: List<String>): List<MailInfo> = runBlocking(Dispatchers.IO) {
        val gate = Semaphore(8)
        ids.map { id -> async { gate.withPermit { runCatching { fetch(id) }.getOrNull() } } }.awaitAll().filterNotNull()
    }

    private fun fetch(id: String): MailInfo {
        val headers = listOf("From", "Subject", "List-Unsubscribe", "Precedence", "List-Id")
        val url = "$BASE/messages/$id?format=metadata" + headers.joinToString("") { "&metadataHeaders=$it" }
        return parseMessage(JSONObject(api("GET", url)))
    }

    /** Mit [t] direkt (für die Prüfung), sonst über [api] mit allen Wiederholungen. */
    private fun labelIds(t: String?): Map<String, String> {
        val text = if (t != null) http("GET", "$BASE/labels", t) else api("GET", "$BASE/labels")
        val a = JSONObject(text).optJSONArray("labels") ?: return emptyMap()
        return (0 until a.length()).associate { a.getJSONObject(it).let { l -> l.getString("name") to l.getString("id") } }
    }

    private fun createLabel(name: String): String {
        val body = JSONObject().put("name", name).put("labelListVisibility", "labelShow").put("messageListVisibility", "show")
        return JSONObject(api("POST", "$BASE/labels", body.toString())).getString("id")
    }

    private fun http(method: String, url: String, token: String, body: String? = null): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        c.setRequestProperty("Authorization", "Bearer $token")
        c.setRequestProperty("Accept", "application/json")
        if (body != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.outputStream.use { it.write(body.toByteArray()) }
        }
        val code = c.responseCode
        val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty()
        if (code !in 200..299) throw GmailHttpException(code, apiError(code, text))
        return text
    }

    companion object {
        const val SCOPE = "https://www.googleapis.com/auth/gmail.modify"
        const val REQ_GOOGLE = 41
        private const val BASE = "https://gmail.googleapis.com/gmail/v1/users/me"

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

        /**
         * Ein Gmail-Aufruf, der kleine Pannen selbst behebt:
         * 401 (Schlüssel abgelaufen) → Schlüssel verwerfen, neuen holen, einmal nochmal;
         * 429/5xx oder Netzfehler → bis zu 3 weitere Versuche mit 1, 2, 4 Sekunden Pause.
         */
        fun callWithRenewal(token: () -> String, drop: (String) -> Unit, sleep: (Long) -> Unit, call: (String) -> String): String {
            var attempt = 0
            var renewed = false
            while (true) {
                val t = token()
                try {
                    return call(t)
                } catch (e: GmailHttpException) {
                    when {
                        e.code == 401 && !renewed -> { renewed = true; drop(t) }
                        (e.code == 429 || e.code >= 500) && attempt < 3 -> sleep(1000L shl attempt++)
                        else -> throw e
                    }
                } catch (e: IOException) {
                    if (attempt >= 3) throw IOException("Keine Verbindung zu Gmail (${e.message}).")
                    sleep(1000L shl attempt++)
                }
            }
        }

        /** Wandelt eine Antwort der Gmail-API (format=metadata) in [MailInfo]. */
        fun parseMessage(o: JSONObject): MailInfo {
            val hs = o.optJSONObject("payload")?.optJSONArray("headers") ?: JSONArray()
            val h = (0 until hs.length()).associate { hs.getJSONObject(it).let { x -> x.getString("name").lowercase() to x.getString("value") } }
            val (name, address) = splitFrom(h["from"].orEmpty())
            val labels = o.optJSONArray("labelIds")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
            val precedence = h["precedence"]?.lowercase().orEmpty()
            return MailInfo(
                id = o.getString("id"),
                fromName = name,
                fromAddress = address,
                subject = h["subject"]?.ifBlank { null } ?: "(kein Betreff)",
                listUnsubscribe = h.containsKey("list-unsubscribe"),
                bulk = precedence == "bulk" || precedence == "list" || h.containsKey("list-id"),
                unread = "UNREAD" in labels,
                receivedMillis = o.optString("internalDate").toLongOrNull() ?: 0L,
                gmailLabels = labels.toSet(),
                snippet = android.text.Html.fromHtml(o.optString("snippet"), 0).toString().take(200),
            )
        }

        /** "Max Muster <max@x.de>" → ("Max Muster", "max@x.de") */
        fun splitFrom(from: String): Pair<String, String> {
            val m = Regex("""^\s*"?([^"<]*?)"?\s*<([^>]+)>\s*$""").find(from)
            return if (m != null) (m.groupValues[1].ifBlank { m.groupValues[2] } to m.groupValues[2].trim())
            else (from.trim() to from.trim())
        }

        fun apiError(code: Int, body: String): String {
            val msg = runCatching { JSONObject(body).getJSONObject("error").getString("message") }.getOrNull().orEmpty()
            return when {
                code == 401 -> "Google-Anmeldung abgelaufen. Bitte unter „Gmail“ neu anmelden."
                code == 403 && (msg.contains("has not been used", true) || msg.contains("is disabled", true)) ->
                    "Die Gmail-API ist in deinem Google-Cloud-Projekt noch nicht aktiviert (Schritt 2 der Anleitung)."
                code == 403 -> "Google verweigert den Zugriff: $msg"
                code == 429 -> "Zu viele Anfragen an Gmail. Bitte gleich nochmal."
                else -> "Gmail-Fehler $code: ${msg.ifBlank { body.take(120) }}"
            }
        }

        fun explain(e: Throwable): String {
            val api = e as? ApiException ?: e.cause as? ApiException
            return when (api?.statusCode) {
                10 -> "Google kennt diese App noch nicht. Prüf in deinem Cloud-Projekt den Android-Client: Paketname com.eljefe.mini und der SHA-1 aus der Anleitung. Nach dem Anlegen kann es ein paar Minuten dauern."
                16 -> "Google hat die Anmeldung abgebrochen."
                7 -> "Keine Internetverbindung."
                4 -> "Google möchte, dass du dich neu anmeldest. Tipp auf „Mit Google anmelden“."
                8 -> "Google meldet einen internen Fehler" + (api.message?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: "") +
                    ". Kommt er wieder, fehlt meist etwas in der Einrichtung in der Google Cloud."
                17 -> "Die Google Play-Dienste sind veraltet. Bitte im Play Store aktualisieren."
                null -> e.message ?: e.javaClass.simpleName
                else -> "Google-Anmeldung fehlgeschlagen (Code ${api.statusCode}): ${api.message}"
            }
        }

        /**
         * Der wahrscheinlichste Grund für eine gescheiterte Anmeldung.
         * [ms] = wie lange die Google-Seite offen war (0 = gar nicht erst geöffnet).
         */
        fun problem(code: Int?, ms: Long, detail: String?, raw: String? = null): SignInProblem {
            val clients = "https://console.cloud.google.com/auth/clients"
            val audience = "https://console.cloud.google.com/auth/audience"
            val overview = "https://console.cloud.google.com/auth/overview"
            return when {
                code == 8 -> SignInProblem(
                    "Google meldet Fehler 8",
                    "Google meldet einen „internen Fehler“, sagt aber nicht, was fehlt. Kommt das auch beim zweiten Versuch, " +
                        "liegt es fast immer an der Einrichtung in der Google Cloud. Bitte dort prüfen:\n\n" +
                        "• Gibt es überhaupt ein eigenes Cloud-Projekt mit aktivierter Gmail API (Schritte 1–2)? " +
                        "Ohne das geht der Google-Weg nicht.\n" +
                        "• Ist die Google Auth Platform eingerichtet: App-Name, deine Adresse, Zielgruppe Extern (Schritt 3)?\n" +
                        "• Ist die App veröffentlicht oder deine Adresse als Testnutzer eingetragen (Schritt 4)?\n" +
                        "• Liegt der Android-Client (Paketname + SHA-1 unten) im selben Projekt wie die Gmail API (Schritt 5)?\n" +
                        "• Google Play-Dienste im Play Store auf dem neuesten Stand?\n\n" +
                        "Schneller und sicher: das App-Passwort. Damit sortiert El Jefe genauso, ganz ohne Cloud-Projekt.",
                    overview, code, raw, retry = true,
                )
                code == 10 -> SignInProblem(
                    "Google kennt El Jefe noch nicht",
                    "In deinem Google-Cloud-Projekt fehlt der Android-Client für El Jefe, oder Paketname/SHA-1 stimmen nicht " +
                        "(Schritt 5). Paketname: com.eljefe.mini, SHA-1 genau wie in der Anleitung. Nach dem Anlegen 5 Minuten warten.",
                    clients, code, raw,
                )
                code == 7 -> SignInProblem("Kein Internet", "Google war nicht erreichbar. Internet prüfen und nochmal.", null, code, raw, retry = true)
                code == 17 -> SignInProblem("Play-Dienste veraltet", "Bitte im Play Store „Google Play-Dienste“ aktualisieren.", null, code, raw)
                (code == null || code == 16) && ms in 1..4_000 -> SignInProblem(
                    "Google hat sofort abgebrochen",
                    "Die Google-Seite ging gleich wieder zu, ohne dass du etwas tun konntest. Das heißt fast immer: " +
                        "Die Einrichtung in der Google Cloud fehlt oder passt nicht.\n\n" +
                        "• Gibt es das Projekt mit aktivierter Gmail API (Schritte 1–2)?\n" +
                        "• Ist die Google Auth Platform eingerichtet (Schritt 3)?\n" +
                        "• Gibt es den Android-Client mit Paketname com.eljefe.mini und dem SHA-1 aus der Anleitung (Schritt 5)?\n\n" +
                        "Ohne diese Einrichtung lässt Google keine fremde App an Gmail. Schneller geht es mit einem App-Passwort.",
                    clients, code, raw,
                )
                code == null || code == 16 -> SignInProblem(
                    "Anmeldung abgebrochen",
                    "Google hat eine Seite gezeigt und dann abgebrochen.\n\n" +
                        "• Stand dort „Zugriff blockiert“ oder „App wird getestet“? Dann unter Zielgruppe die App veröffentlichen " +
                        "oder deine Adresse als Testnutzer eintragen (Schritt 4).\n" +
                        "• Kam „App nicht überprüft“? Dort auf „Erweitert“ und dann „Zu El Jefe wechseln“ tippen, nicht auf „Zurück“.\n" +
                        "• Wichtig: beim Erlauben das Häkchen für Gmail setzen.\n" +
                        "• Richtiges Konto gewählt (das, das im Projekt eingetragen ist)?",
                    audience, code, raw,
                )
                else -> SignInProblem("Google-Anmeldung fehlgeschlagen", detail ?: "Fehlercode $code", null, code, raw, retry = true)
            }
        }

        /** SHA-1 des Signatur-Zertifikats dieser App, so wie Google es im Android-Client erwartet. */
        fun signingSha1(context: Context): String {
            val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            val cert = info.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray() ?: return "?"
            return MessageDigest.getInstance("SHA-1").digest(cert).joinToString(":") { "%02X".format(it) }
        }
    }
}
