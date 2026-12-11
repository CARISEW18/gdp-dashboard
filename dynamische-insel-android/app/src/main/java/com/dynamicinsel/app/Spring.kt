package com.dynamicinsel.app

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/** Kleine Feder-Physik (Masse 1) für die typischen "federnden" Insel-Animationen. */
class Spring(
    initial: Float,
    var stiffness: Float = 380f,
    var dampingRatio: Float = 0.78f,
    private val epsilon: Float = 0.5f,
) {
    var value = initial
    var target = initial
    var velocity = 0f

    val isAtRest get() = value == target && velocity == 0f

    fun snap(v: Float) {
        value = v; target = v; velocity = 0f
    }

    fun step(dtSeconds: Float) {
        if (isAtRest) return
        var remaining = dtSeconds.coerceIn(0f, 0.064f)
        val omega = sqrt(stiffness)
        val c = 2f * dampingRatio * omega
        while (remaining > 0f) {
            val h = min(remaining, 1f / 240f)
            val a = -stiffness * (value - target) - c * velocity
            velocity += a * h
            value += velocity * h
            remaining -= h
        }
        if (abs(value - target) < epsilon && abs(velocity) < epsilon * 8f) {
            value = target; velocity = 0f
        }
    }
}
