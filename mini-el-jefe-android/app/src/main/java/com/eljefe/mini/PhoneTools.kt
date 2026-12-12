package com.eljefe.mini

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Environment
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.TimeZone

/** Ein Treffer, den man antippen kann (Datei, Foto, Kontakt …). */
data class Item(val label: String, val detail: String, val uri: Uri?, val mime: String? = null, val file: File? = null)

/** Ergebnis eines Handy-Befehls. */
data class ToolResult(
    val text: String,
    val items: List<Item> = emptyList(),
    /** Fehlt eine Berechtigung, steht sie hier; die App fragt danach und versucht es erneut. */
    val needsPermission: String? = null,
    /** Für Schritte, die erst nach deiner Bestätigung passieren. */
    val confirm: Confirm? = null,
)

data class Confirm(val question: String, val yes: String, val action: () -> String)

class PhoneTools(private val context: Context) {

    private fun has(p: String) = context.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    private val de = Locale.GERMANY

    // ---------- Apps ----------

    data class AppEntry(val label: String, val pkg: String)

    fun installedApps(): List<AppEntry> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0).map {
            AppEntry(it.loadLabel(pm).toString(), it.activityInfo.packageName)
        }.distinctBy { it.pkg }
    }

    fun findApp(name: String): AppEntry? = bestMatch(name, installedApps()) { it.label }

    fun openApp(name: String): ToolResult {
        val app = findApp(name) ?: return ToolResult("Ich finde keine App „$name“.")
        val launch = context.packageManager.getLaunchIntentForPackage(app.pkg)
            ?: return ToolResult("${app.label} lässt sich nicht starten.")
        context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return ToolResult("Öffne ${app.label}.")
    }

    // ---------- Wecker, Timer, Licht, Akku ----------

    fun alarm(h: Int, m: Int, label: String?): ToolResult {
        val i = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, h)
            .putExtra(AlarmClock.EXTRA_MINUTES, m)
            .putExtra(AlarmClock.EXTRA_MESSAGE, label ?: "El Jefe")
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(i)
            ToolResult(String.format(de, "Wecker gestellt auf %d:%02d Uhr.", h, m))
        } catch (_: Exception) {
            ToolResult("Keine Uhr-App gefunden, die Wecker annimmt.")
        }
    }

    fun timer(seconds: Int): ToolResult {
        val i = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            .putExtra(AlarmClock.EXTRA_MESSAGE, "El Jefe")
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(i)
            ToolResult("Timer läuft: ${duration(seconds)}.")
        } catch (_: Exception) {
            ToolResult("Keine Uhr-App gefunden, die Timer annimmt.")
        }
    }

    fun torch(on: Boolean): ToolResult {
        val cm = context.getSystemService(CameraManager::class.java)
        val id = cm.cameraIdList.firstOrNull {
            cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return ToolResult("Keine Taschenlampe gefunden.")
        return try {
            cm.setTorchMode(id, on)
            ToolResult(if (on) "Taschenlampe an." else "Taschenlampe aus.")
        } catch (e: Exception) {
            ToolResult("Taschenlampe geht gerade nicht (Kamera belegt?).")
        }
    }

    fun battery(): ToolResult {
        val bm = context.getSystemService(BatteryManager::class.java)
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val charging = bm.isCharging
        val left = bm.computeChargeTimeRemaining()
        val extra = if (charging && left > 0) ", voll in etwa ${duration((left / 1000).toInt())}" else ""
        return ToolResult("Akku: $pct %" + (if (charging) ", lädt$extra." else "."))
    }

    // ---------- Kalender ----------

    fun agenda(day: LocalDate): ToolResult {
        if (!has(Manifest.permission.READ_CALENDAR)) return ToolResult("Ich brauche Zugriff auf den Kalender.", needsPermission = Manifest.permission.READ_CALENDAR)
        val zone = ZoneId.systemDefault()
        val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, start); ContentUris.appendId(it, end)
        }.build()
        val items = mutableListOf<Item>()
        context.contentResolver.query(
            uri,
            arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.ALL_DAY,
                CalendarContract.Instances.EVENT_LOCATION, CalendarContract.Instances.EVENT_ID),
            null, null, CalendarContract.Instances.BEGIN,
        )?.use { c ->
            while (c.moveToNext()) {
                val title = c.getString(0) ?: "(ohne Titel)"
                val allDay = c.getInt(2) == 1
                val time = if (allDay) "ganztägig" else java.time.Instant.ofEpochMilli(c.getLong(1)).atZone(zone)
                    .format(DateTimeFormatter.ofPattern("HH:mm"))
                val loc = c.getString(3)?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""
                items += Item("$time  $title", loc.removePrefix(" · "),
                    ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, c.getLong(4)))
            }
        }
        val dayName = dayName(day)
        val text = if (items.isEmpty()) "$dayName steht nichts im Kalender."
        else "$dayName: " + items.joinToString("; ") { it.label.replace("  ", " ") } + "."
        return ToolResult(text, items)
    }

    fun addEvent(title: String, day: LocalDate, h: Int, m: Int): ToolResult {
        if (!has(Manifest.permission.WRITE_CALENDAR)) return ToolResult("Ich brauche Schreibzugriff auf den Kalender.", needsPermission = Manifest.permission.WRITE_CALENDAR)
        val when_ = String.format(de, "%s um %d:%02d Uhr", dayName(day), h, m)
        return ToolResult(
            "Neuer Termin: „$title“, $when_.",
            confirm = Confirm("„$title“ $when_ in den Kalender eintragen?", "Eintragen") {
                val calId = primaryCalendar() ?: return@Confirm "Kein beschreibbarer Kalender gefunden."
                val zone = ZoneId.systemDefault()
                val start = day.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
                val values = ContentValues().apply {
                    put(CalendarContract.Events.CALENDAR_ID, calId)
                    put(CalendarContract.Events.TITLE, title)
                    put(CalendarContract.Events.DTSTART, start)
                    put(CalendarContract.Events.DTEND, start + 60 * 60_000)
                    put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
                }
                context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
                "Eingetragen: „$title“, $when_."
            },
        )
    }

    private fun primaryCalendar(): Long? {
        context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.IS_PRIMARY, CalendarContract.Calendars.ACCOUNT_TYPE),
            "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ${CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR}",
            null, null,
        )?.use { c ->
            var best: Long? = null
            var bestScore = -1
            while (c.moveToNext()) {
                val score = (if (c.getInt(1) == 1) 2 else 0) + (if (c.getString(2) == "com.google") 1 else 0)
                if (score > bestScore) { bestScore = score; best = c.getLong(0) }
            }
            return best
        }
        return null
    }

    // ---------- Kontakte, Anrufen, SMS ----------

    data class Contact(val name: String, val number: String)

    fun findContact(name: String): Contact? {
        if (!has(Manifest.permission.READ_CONTACTS)) return null
        val all = mutableListOf<Contact>()
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
            null, null, null,
        )?.use { c -> while (c.moveToNext()) all += Contact(c.getString(0) ?: "", c.getString(1) ?: "") }
        return bestMatch(name, all.filter { it.number.isNotBlank() }) { it.name }
    }

    fun call(name: String): ToolResult {
        if (!has(Manifest.permission.READ_CONTACTS)) return ToolResult("Ich brauche Zugriff auf die Kontakte.", needsPermission = Manifest.permission.READ_CONTACTS)
        val c = findContact(name) ?: return ToolResult("Ich finde „$name“ nicht in den Kontakten.")
        // Wählen statt direkt anrufen: der grüne Hörer bleibt bei dir.
        context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(c.number))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return ToolResult("${c.name} ist gewählt, tipp auf Anrufen.")
    }

    fun sms(name: String, body: String): ToolResult {
        if (!has(Manifest.permission.READ_CONTACTS)) return ToolResult("Ich brauche Zugriff auf die Kontakte.", needsPermission = Manifest.permission.READ_CONTACTS)
        val c = findContact(name) ?: return ToolResult("Ich finde „$name“ nicht in den Kontakten.")
        context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(c.number)))
            .putExtra("sms_body", body).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return ToolResult("Nachricht an ${c.name} ist vorbereitet, du musst nur noch senden.")
    }

    // ---------- Dateien & Fotos ----------

    fun hasAllFiles(): Boolean = Environment.isExternalStorageManager()

    fun findFiles(query: String, ext: String?): ToolResult {
        if (!hasAllFiles()) return ToolResult("Für die Dateisuche brauche ich „Zugriff auf alle Dateien“.", needsPermission = PERM_ALL_FILES)
        val root = Environment.getExternalStorageDirectory()
        val words = Keywords.of(query).map { Keywords.stem(it) }
        val hits = mutableListOf<Pair<File, Int>>()
        root.walkTopDown()
            .onEnter { d -> !d.name.startsWith(".") && d.name != "Android" }
            .filter { it.isFile }
            .take(200_000)
            .forEach { f ->
                if (ext != null && !f.name.endsWith(".$ext", true)) return@forEach
                val name = Router.norm(f.nameWithoutExtension.replace('_', ' ').replace('-', ' '))
                val score = if (words.isEmpty()) 1 else words.count { name.contains(it) }
                if (score > 0) hits += f to score
            }
        val best = hits.sortedWith(compareByDescending<Pair<File, Int>> { it.second }.thenByDescending { it.first.lastModified() })
            .take(15).map { (f, _) -> fileItem(f) }
        val what = listOfNotNull(ext?.uppercase(), query.ifBlank { null }).joinToString(" ")
        return if (best.isEmpty()) ToolResult("Keine Datei gefunden für „$what“.")
        else ToolResult("${best.size} Datei${if (best.size == 1) "" else "en"} gefunden. Tipp zum Öffnen.", best)
    }

    fun photos(day: LocalDate): ToolResult {
        val perm = Manifest.permission.READ_MEDIA_IMAGES
        if (!has(perm)) return ToolResult("Ich brauche Zugriff auf deine Fotos.", needsPermission = perm)
        val zone = ZoneId.systemDefault()
        val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val items = mutableListOf<Item>()
        context.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.DATE_TAKEN),
            "${MediaStore.Images.Media.DATE_TAKEN} >= ? AND ${MediaStore.Images.Media.DATE_TAKEN} < ?",
            arrayOf(start.toString(), end.toString()),
            "${MediaStore.Images.Media.DATE_TAKEN} DESC",
        )?.use { c ->
            while (c.moveToNext()) {
                val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0))
                val time = java.time.Instant.ofEpochMilli(c.getLong(2)).atZone(zone).format(DateTimeFormatter.ofPattern("HH:mm"))
                items += Item(c.getString(1) ?: "Foto", time, uri, "image/*")
            }
        }
        return if (items.isEmpty()) ToolResult("${dayName(day)} keine Fotos.")
        else ToolResult("${dayName(day)}: ${items.size} Foto${if (items.size == 1) "" else "s"}.", items)
    }

    /** Downloads aufräumen: zeigt alte und große Dateien, löscht erst nach Bestätigung. */
    fun cleanDownloads(): ToolResult {
        if (!hasAllFiles()) return ToolResult("Zum Aufräumen brauche ich „Zugriff auf alle Dateien“.", needsPermission = PERM_ALL_FILES)
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val cutoff = System.currentTimeMillis() - 60L * 24 * 3600 * 1000
        val old = dir.listFiles { f -> f.isFile && f.lastModified() < cutoff }?.sortedByDescending { it.length() }.orEmpty()
        if (old.isEmpty()) return ToolResult("Im Download-Ordner liegt nichts, das älter als 60 Tage ist.")
        val total = old.sumOf { it.length() }
        return ToolResult(
            "${old.size} Dateien im Download-Ordner sind älter als 60 Tage (${size(total)}).",
            old.take(30).map { fileItem(it) },
            confirm = Confirm("${old.size} alte Dateien (${size(total)}) aus „Download“ löschen? Das lässt sich nicht rückgängig machen.", "Löschen") {
                val n = old.count { it.delete() }
                "$n Dateien gelöscht, ${size(total)} frei."
            },
        )
    }

    private fun fileItem(f: File): Item {
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "*/*"
        val date = java.time.Instant.ofEpochMilli(f.lastModified()).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd.MM.yy"))
        return Item(f.name, "$date · ${size(f.length())} · ${f.parentFile?.name ?: ""}", null, mime, f)
    }

    // ---------- Hilfen ----------

    private fun dayName(day: LocalDate): String {
        val today = LocalDate.now()
        return when (day) {
            today -> "Heute"
            today.plusDays(1) -> "Morgen"
            today.minusDays(1) -> "Gestern"
            else -> day.format(DateTimeFormatter.ofPattern("EEEE, d. MMMM", de))
        }
    }

    companion object {
        const val PERM_ALL_FILES = "all_files"

        fun duration(s: Int): String = buildList {
            if (s >= 3600) add("${s / 3600} Std.")
            if (s % 3600 >= 60) add("${s % 3600 / 60} Min.")
            if (s % 60 > 0) add("${s % 60} Sek.")
        }.joinToString(" ")

        fun size(b: Long): String = when {
            b >= 1_000_000_000 -> String.format(Locale.GERMANY, "%.1f GB", b / 1e9)
            b >= 1_000_000 -> String.format(Locale.GERMANY, "%.1f MB", b / 1e6)
            else -> "${b / 1000} KB"
        }

        /** Unscharfe Namenssuche: genau > Anfang > enthalten > ähnlich geschrieben. */
        fun <T> bestMatch(query: String, list: List<T>, name: (T) -> String): T? {
            val q = SecretCode.letters(query)
            if (q.isEmpty()) return null
            var best: T? = null
            var bestScore = Int.MAX_VALUE
            for (item in list) {
                val n = SecretCode.letters(name(item))
                if (n.isEmpty()) continue
                val score = when {
                    n == q -> 0
                    n.startsWith(q) -> 1
                    n.split(Regex("(?=[A-Z])")).any { it == q } -> 1
                    n.contains(q) -> 2
                    q.contains(n) && n.length >= 4 -> 3
                    else -> 10 + SecretCode.distance(SecretCode.sound(n), SecretCode.sound(q))
                }
                if (score < bestScore || (score == bestScore && best != null && name(item).length < name(best).length)) {
                    bestScore = score; best = item
                }
            }
            val tolerance = 10 + maxOf(1, q.length / 4)
            return if (bestScore <= tolerance) best else null
        }
    }
}
