package com.eljefe.mini

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.sun.mail.imap.IMAPFolder
import java.security.KeyStore
import java.util.Date
import java.util.Properties
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.mail.FetchProfile
import javax.mail.Flags
import javax.mail.Folder
import javax.mail.Message
import javax.mail.Session
import javax.mail.Store
import javax.mail.UIDFolder
import javax.mail.internet.InternetAddress
import javax.mail.search.ComparisonTerm
import javax.mail.search.FlagTerm
import javax.mail.search.ReceivedDateTerm

/**
 * Gmail über IMAP mit einem App-Passwort.
 * Die Zugangsdaten liegen verschlüsselt im Android-Schlüsselspeicher des Handys
 * und gehen nur an imap.gmail.com.
 */
class Gmail(private val context: Context) : MailBackend {

    private val sp = context.getSharedPreferences("gmail", Context.MODE_PRIVATE)

    val address: String? get() = sp.getString("address", null)
    override val accountLabel: String get() = address ?: "Gmail"
    val configured: Boolean get() = address != null && sp.getString("pw", null) != null

    fun save(address: String, appPassword: String) {
        sp.edit().putString("address", address.trim())
            .putString("pw", Vault.encrypt(appPassword.replace(" ", ""))).apply()
    }

    fun forget() = sp.edit().clear().apply()

    private fun connect(): Store {
        val props = Properties().apply {
            put("mail.store.protocol", "imaps")
            put("mail.imaps.host", "imap.gmail.com")
            put("mail.imaps.port", "993")
            put("mail.imaps.ssl.enable", "true")
            put("mail.imaps.ssl.checkserveridentity", "true")
            put("mail.imaps.connectiontimeout", "15000")
            put("mail.imaps.timeout", "30000")
        }
        val store = Session.getInstance(props).getStore("imaps")
        val pw = Vault.decrypt(sp.getString("pw", null) ?: error("kein Passwort"))
        store.connect("imap.gmail.com", address, pw)
        return store
    }

    /** Prüft die Zugangsdaten. Gibt null zurück, wenn alles klappt, sonst den Grund. */
    fun test(): String? = try {
        connect().close(); null
    } catch (e: javax.mail.AuthenticationFailedException) {
        "Anmeldung abgelehnt. Stimmt das App-Passwort (16 Zeichen) und die Adresse?"
    } catch (e: Exception) {
        "Keine Verbindung zu Gmail: ${e.message ?: e.javaClass.simpleName}"
    }

    /** Liest die Kopfzeilen der Mails im Posteingang der letzten [days] Tage (ändert nichts). */
    override fun plan(days: Int, max: Int, ai: ((MailInfo) -> MailCategory?)?): MailPlan {
        val store = connect()
        try {
            val inbox = store.getFolder("INBOX") as IMAPFolder
            inbox.open(Folder.READ_ONLY)
            val since = Date(System.currentTimeMillis() - days * 86_400_000L)
            val msgs = inbox.search(ReceivedDateTerm(ComparisonTerm.GE, since)).takeLast(max).toTypedArray()
            inbox.fetch(msgs, FetchProfile().apply {
                add(FetchProfile.Item.ENVELOPE); add(FetchProfile.Item.FLAGS); add(UIDFolder.FetchProfileItem.UID)
                add("List-Unsubscribe"); add("Precedence"); add("List-Id")
            })
            val categories = gmailCategories(inbox, days)
            val list = msgs.map { info(inbox, it) }.map { m ->
                categories[m.id.toLong()]?.let { m.copy(gmailLabels = setOf(it)) } ?: m
            }.map { m ->
                var cat = MailRules.classify(m)
                if (cat == MailCategory.OTHER && ai != null) cat = ai(m) ?: cat
                m to cat
            }
            inbox.close(false)
            return MailPlan(list.sortedByDescending { it.first.receivedMillis })
        } finally {
            store.close()
        }
    }

    /**
     * Setzt die Labels „El Jefe/…“ und nimmt die gewählten Kategorien aus dem Posteingang
     * (Archivieren, nicht Löschen: Die Mails bleiben unter „Alle Nachrichten“).
     */
    override fun apply(plan: MailPlan, archive: Set<MailCategory>, progress: (String) -> Unit): String {
        val store = connect()
        try {
            val inbox = store.getFolder("INBOX") as IMAPFolder
            inbox.open(Folder.READ_WRITE)
            val allMail = findAllMail(store)
            var labelled = 0
            var archived = 0
            for ((cat, entries) in plan.byCategory()) {
                val msgs = entries.mapNotNull { inbox.getMessageByUID(it.first.id.toLong()) }.toTypedArray()
                if (msgs.isEmpty()) continue
                progress("${cat.label}: ${msgs.size}")
                val label = store.getFolder(cat.gmailLabel)
                if (!label.exists()) label.create(Folder.HOLDS_MESSAGES)
                inbox.copyMessages(msgs, label)
                labelled += msgs.size
                if (cat in archive && allMail != null) {
                    inbox.moveMessages(msgs, allMail)
                    archived += msgs.size
                }
            }
            inbox.close(false)
            val note = if (archive.isNotEmpty() && allMail == null) " (Archivieren ging nicht: Ordner „Alle Nachrichten“ nicht gefunden)" else ""
            return "$labelled Mails einsortiert, $archived aus dem Posteingang genommen$note."
        } finally {
            store.close()
        }
    }

    /** Ungelesene Mails im Posteingang (nur Kopfzeilen). */
    override fun unread(max: Int): Pair<Int, List<MailInfo>> {
        val store = connect()
        try {
            val inbox = store.getFolder("INBOX") as IMAPFolder
            inbox.open(Folder.READ_ONLY)
            val msgs = inbox.search(FlagTerm(Flags(Flags.Flag.SEEN), false))
            val recent = msgs.takeLast(max).toTypedArray()
            inbox.fetch(recent, FetchProfile().apply {
                add(FetchProfile.Item.ENVELOPE); add(FetchProfile.Item.FLAGS); add(UIDFolder.FetchProfileItem.UID)
                add("List-Unsubscribe"); add("Precedence")
            })
            val infos = recent.map { info(inbox, it) }.sortedByDescending { it.receivedMillis }
            inbox.close(false)
            return msgs.size to infos
        } finally {
            store.close()
        }
    }

    private fun findAllMail(store: Store): Folder? =
        store.defaultFolder.list("*").firstOrNull { f ->
            (f as? IMAPFolder)?.attributes?.any { it.equals("\\All", true) } == true
        }

    /**
     * Gmails eigene Sortierung (Werbung, Soziale Netzwerke, Foren, Benachrichtigungen) auch per IMAP:
     * Gmail versteht dort seine Suchsprache (X-GM-RAW). Klappt das nicht, sortieren die eigenen Regeln allein.
     */
    private fun gmailCategories(folder: IMAPFolder, days: Int): Map<Long, String> {
        val out = HashMap<Long, String>()
        for ((query, label) in CATEGORY_QUERIES) {
            runCatching {
                folder.doCommand { p ->
                    val args = com.sun.mail.iap.Argument().writeAtom("X-GM-RAW").writeString("category:$query newer_than:${days}d")
                    val r = p.command("UID SEARCH", args)
                    p.handleResult(r.last())
                    parseSearch(r).forEach { uid -> out.putIfAbsent(uid, label) }
                    null
                }
            }.onFailure { Log.add("Gmail-Kategorie $query per IMAP nicht lesbar: ${it.message}") }
        }
        return out
    }

    private fun info(folder: IMAPFolder, m: Message): MailInfo {
        val from = (m.from?.firstOrNull() as? InternetAddress)
        val precedence = m.getHeader("Precedence")?.firstOrNull()?.lowercase() ?: ""
        return MailInfo(
            id = folder.getUID(m).toString(),
            fromName = from?.personal ?: from?.address ?: "?",
            fromAddress = from?.address ?: "",
            subject = m.subject ?: "(kein Betreff)",
            listUnsubscribe = m.getHeader("List-Unsubscribe") != null,
            bulk = precedence == "bulk" || precedence == "list" || m.getHeader("List-Id") != null,
            unread = !m.isSet(Flags.Flag.SEEN),
            receivedMillis = (m.receivedDate ?: m.sentDate ?: Date(0)).time,
        )
    }
}

/** Gmail-Kategorien in der Reihenfolge, in der sie zählen (eine Mail mit zwei Kategorien bekommt die erste). */
val CATEGORY_QUERIES = listOf(
    "social" to "CATEGORY_SOCIAL",
    "promotions" to "CATEGORY_PROMOTIONS",
    "forums" to "CATEGORY_FORUMS",
    "updates" to "CATEGORY_UPDATES",
)

/** UIDs aus den Antworten „* SEARCH 3 7 9“ eines IMAP-Suchbefehls. */
fun parseSearch(responses: Array<com.sun.mail.iap.Response>): List<Long> {
    val uids = mutableListOf<Long>()
    for (r in responses) {
        val ir = r as? com.sun.mail.imap.protocol.IMAPResponse ?: continue
        if (!ir.isUnTagged || !ir.keyEquals("SEARCH")) continue
        while (true) {
            val n = ir.readAtom() ?: break
            uids += n.toLongOrNull() ?: break
        }
    }
    return uids
}

/** Verschlüsselt kleine Geheimnisse mit einem Schlüssel, der das Handy nie verlässt. */
object Vault {
    private const val ALIAS = "el_jefe_vault"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return gen.generateKey()
    }

    fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val out = c.iv + c.doFinal(plain.toByteArray())
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    fun decrypt(enc: String): String {
        val raw = Base64.decode(enc, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, 12))
        return String(c.doFinal(raw, 12, raw.size - 12))
    }
}
