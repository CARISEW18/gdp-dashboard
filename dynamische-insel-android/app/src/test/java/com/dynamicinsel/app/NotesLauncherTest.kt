package com.dynamicinsel.app

import android.content.Intent
import android.util.Xml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader

/**
 * Prüft das Auslesen der Einstiege von Samsung Notes. Die XML-Beispiele sind selbst geschrieben
 * und haben nur den Aufbau einer echten shortcuts.xml bzw. eines Manifests.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NotesLauncherTest {

    private fun parser(xml: String): XmlPullParser = Xml.newPullParser().apply {
        setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        setInput(StringReader(xml))
    }

    private val ns = "xmlns:android=\"http://schemas.android.com/apk/res/android\""
    private val pkg = NotesLauncher.PKG

    @Test
    fun readsShortcutsAndPrefersTypedNote() {
        val xml = """
            <shortcuts $ns>
              <shortcut android:shortcutId="pen" android:shortcutShortLabel="Mit Stift schreiben">
                <intent android:action="demo.PEN" android:targetPackage="$pkg" android:targetClass="$pkg.PenActivity" />
              </shortcut>
              <shortcut android:shortcutId="create_note" android:shortcutShortLabel="Notiz erstellen">
                <intent android:action="android.intent.action.MAIN" android:targetPackage="$pkg" android:targetClass="$pkg.ListActivity" />
                <intent android:action="demo.NEW" android:targetPackage="$pkg" android:targetClass="$pkg.NewActivity">
                  <extra android:name="mode" android:value="text" />
                </intent>
              </shortcut>
              <shortcut android:shortcutId="voice" android:shortcutShortLabel="Sprachaufnahme" android:enabled="false">
                <intent android:action="demo.VOICE" android:targetPackage="$pkg" android:targetClass="$pkg.VoiceActivity" />
              </shortcut>
            </shortcuts>
        """.trimIndent()
        val list = NotesLauncher.parseShortcuts(parser(xml), null)
        assertEquals(listOf("pen", "create_note", "voice"), list.map { it.id })
        val create = list[1]
        assertEquals("Notiz erstellen", create.label)
        // Der letzte <intent> ist das eigentliche Ziel.
        assertEquals("$pkg.NewActivity", create.intent!!.component!!.className)
        assertEquals("demo.NEW", create.intent!!.action)
        assertEquals("text", create.intent!!.getStringExtra("mode"))
        assertFalse(list[2].enabled)

        assertTrue(NotesLauncher.shortcutScore("create_note", "Notiz erstellen") > 0)
        assertTrue(NotesLauncher.shortcutScore("type_note", "Notiz eingeben") > NotesLauncher.shortcutScore("create_note", "Notiz erstellen"))
        assertTrue(NotesLauncher.shortcutScore("pen", "Mit Stift schreiben") < 0)
        assertTrue(NotesLauncher.shortcutScore("voice", "Sprachaufnahme") < 0)
        assertTrue(NotesLauncher.shortcutScore("search", "Suchen") <= 0)
    }

    @Test
    fun readsManifestAndRanksComposer() {
        val xml = """
            <manifest $ns package="$pkg">
              <application>
                <activity android:name=".memolist.MemoListActivity" android:exported="true">
                  <intent-filter>
                    <action android:name="android.intent.action.MAIN" />
                    <category android:name="android.intent.category.LAUNCHER" />
                  </intent-filter>
                </activity>
                <activity android:name="$pkg.nativecomposer.NativeComposerActionNewActivity" android:exported="true" />
                <activity android:name=".share.ShareToNotesActivity" android:exported="true">
                  <intent-filter>
                    <action android:name="android.intent.action.SEND" />
                    <data android:mimeType="text/plain" />
                  </intent-filter>
                </activity>
                <activity android:name=".settings.SettingsActivity" android:exported="true" />
              </application>
            </manifest>
        """.trimIndent()
        val acts = NotesLauncher.parseManifest(parser(xml))!!
        assertEquals(4, acts.size)
        val byName = acts.associateBy { it.name.substringAfterLast('.') }
        assertEquals("$pkg.memolist.MemoListActivity", byName.getValue("MemoListActivity").name)
        val composer = NotesLauncher.activityScore(byName.getValue("NativeComposerActionNewActivity"))
        assertTrue(composer >= 3)
        assertTrue(NotesLauncher.activityScore(byName.getValue("MemoListActivity")) < 0)
        assertTrue(NotesLauncher.activityScore(byName.getValue("ShareToNotesActivity")) < 0)
        assertTrue(NotesLauncher.activityScore(byName.getValue("SettingsActivity")) <= 0)
    }

    @Test
    fun ignoresOtherManifests() {
        // z. B. ein Design-Overlay oder Android selbst im selben Asset-Manager
        val xml = """<manifest $ns package="com.example.overlay"><application /></manifest>"""
        assertNull(NotesLauncher.parseManifest(parser(xml)))
    }

    @Test
    fun withoutSamsungNotesNothingIsFound() {
        val app = RuntimeEnvironment.getApplication()
        assertTrue(NotesLauncher.entries(app).isEmpty())
        var started = 0
        assertFalse(NotesLauncher.openNewNote(app) { started++; true })
        assertEquals(0, started)
        // Die Auswahlseite öffnet sich trotzdem (mit Hinweis).
        Robolectric.buildActivity(NotesActivity::class.java).setup()
    }

    @Test
    fun savedChoiceWins() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = Prefs(app)
        val chosen = Intent("demo.NEW").setClassName(NotesLauncher.PKG, "${NotesLauncher.PKG}.NewActivity")
        prefs.setNotesChoice(chosen.toUri(Intent.URI_INTENT_SCHEME), "Notiz erstellen")
        try {
            var got: Intent? = null
            assertTrue(NotesLauncher.openNewNote(app) { got = it; true })
            assertEquals("${NotesLauncher.PKG}.NewActivity", got!!.component!!.className)
            assertTrue(got!!.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        } finally {
            prefs.setNotesChoice(null, null)
        }
    }
}
