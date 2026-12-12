package com.eljefe.mini

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.min
import kotlin.math.sin

/** Das „Auge“ von El Jefe: dunkelrot schlafend, gold wach, pulsierend beim Arbeiten. */
class OrbView(context: Context) : View(context) {

    enum class Mood { SLEEP, AWAKE, LISTEN, WORK }

    var mood: Mood = Mood.SLEEP
        set(v) { field = v; invalidate() }

    private var t = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val anim = ValueAnimator.ofFloat(0f, 1000f).apply {
        duration = 1_000_000L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { t = it.animatedValue as Float; invalidate() }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); anim.start() }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r0 = min(width, height) / 2f * 0.62f
        val (core, glow, speed, amp) = when (mood) {
            Mood.SLEEP -> Quad(Color.rgb(120, 20, 20), Color.argb(60, 160, 20, 20), 0.6f, 0.03f)
            Mood.AWAKE -> Quad(Color.rgb(232, 176, 75), Color.argb(90, 232, 176, 75), 1.2f, 0.04f)
            Mood.LISTEN -> Quad(Color.rgb(90, 200, 250), Color.argb(110, 90, 200, 250), 4f, 0.10f)
            Mood.WORK -> Quad(Color.rgb(255, 200, 90), Color.argb(120, 255, 160, 40), 3f, 0.07f)
        }
        val pulse = 1f + amp * sin(t * speed)
        val r = r0 * pulse
        paint.shader = RadialGradient(cx, cy, r * 1.6f, glow, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, r * 1.6f, paint)
        paint.shader = RadialGradient(cx - r * 0.25f, cy - r * 0.3f, r, Color.WHITE.blend(core, 0.55f), core, Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, r, paint)
        paint.shader = null
        if (mood == Mood.WORK || mood == Mood.LISTEN) {
            for (i in 0..2) {
                val phase = ((t * speed * 0.15f) + i / 3f) % 1f
                ring.color = core
                ring.alpha = ((1f - phase) * 160).toInt()
                ring.strokeWidth = r * 0.05f
                canvas.drawCircle(cx, cy, r * (1f + phase * 0.7f), ring)
            }
        }
    }

    private data class Quad(val a: Int, val b: Int, val c: Float, val d: Float)

    private fun Int.blend(other: Int, f: Float): Int = Color.rgb(
        (Color.red(this) * (1 - f) + Color.red(other) * f).toInt(),
        (Color.green(this) * (1 - f) + Color.green(other) * f).toInt(),
        (Color.blue(this) * (1 - f) + Color.blue(other) * f).toInt(),
    )
}
