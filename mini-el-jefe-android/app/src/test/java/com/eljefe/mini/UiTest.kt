package com.eljefe.mini

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.EditText
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class UiTest {

    private fun all(v: View): List<View> =
        if (v is android.view.ViewGroup) listOf(v) + (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else listOf(v)

    private fun shot(root: View, name: String) {
        val dir = System.getProperty("shots.dir") ?: return
        root.measure(View.MeasureSpec.makeMeasureSpec(1236, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2745, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1236, 2745)
        val bmp = Bitmap.createBitmap(1236, 2745, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        File(dir).mkdirs()
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun wakeWithCodeAndRunCommand() {
        // wie ein Galaxy S26 Ultra mit 12 GB (Android meldet ca. 11,2 GB)
        val am = org.robolectric.RuntimeEnvironment.getApplication().getSystemService(android.app.ActivityManager::class.java)!!
        org.robolectric.Shadows.shadowOf(am).setMemoryInfo(android.app.ActivityManager.MemoryInfo().apply { totalMem = 11_200_000_000L })
        val ctl = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = ctl.get()
        val root = a.window.decorView
        val views = all(root)
        val code = views.filterIsInstance<EditText>().first { it.hint == "Geheimcode" }
        shot(root, "1-schlaf")

        // falscher Code: bleibt im Schlaf
        code.setText("hallo")
        code.onEditorAction(0)
        assertTrue(views.filterIsInstance<TextView>().any { it.text.contains("Falscher Code") })

        // richtiger Code mit Auftrag: wacht auf und erledigt ihn
        code.setText("El Jefe, hilfe")
        code.onEditorAction(0)
        ShadowLooper.idleMainLooper()
        val awakeViews = all(root)
        assertTrue(awakeViews.filterIsInstance<TextView>().any { it.text.contains("Wecker & Timer") })
        assertEquals(View.GONE, code.rootView.let { (code.parent as View).visibility })
        shot(root, "2-wach-hilfe")

        // KI-Fenster und Gmail-Fenster öffnen ohne Absturz
        for ((label, name) in listOf("KI-Modell" to "3-ki-modell", "Gmail" to "4-gmail")) {
            val btn = all(root).filterIsInstance<android.widget.Button>().first { it.text == label }
            btn.performClick()
            ShadowLooper.idleMainLooper()
            val dlg = org.robolectric.shadows.ShadowDialog.getLatestDialog() as android.app.AlertDialog
            assertTrue(dlg.isShowing)
            shot(dlg.window!!.decorView, name)
            dlg.dismiss()
            ShadowLooper.idleMainLooper()
        }
    }
}
