package com.dynamicinsel.app

import kotlin.math.abs

/**
 * Bestimmt die Mitte des Kameralochs in Bildschirm-Pixeln.
 *
 * Galaxy-Geräte laufen oft mit reduzierter Auflösung (z. B. FHD+ 1080 px statt QHD+ 1440 px).
 * Manche Firmware meldet das Kameraloch dann noch in Panel-Koordinaten – die Insel säße
 * seitlich daneben. Das wird hier erkannt und umgerechnet. Liegt die Kamera ungefähr mittig
 * (wie beim S26 Ultra), wird exakt auf die Bildschirmmitte ausgerichtet.
 */
object CameraLocator {

    class Result(
        val cx: Float,
        val cy: Float,
        val found: Boolean,
        val scaled: Boolean,
        val snapped: Boolean,
        val rawCx: Float,
        val rawCy: Float,
    )

    /**
     * @param hole Kameraloch (links, oben, rechts, unten) wie vom System gemeldet, oder null.
     * @param physicalRatio kurze Panel-Seite / kurze aktuelle Bildschirmseite (1.0 = volle Auflösung).
     * @param fallbackCy vertikale Mitte, falls kein Kameraloch gemeldet wird.
     */
    fun locate(hole: FloatArray?, screenW: Int, physicalRatio: Float, fallbackCy: Float): Result {
        val mid = screenW / 2f
        if (hole == null) return Result(mid, fallbackCy, found = false, scaled = false, snapped = true, rawCx = mid, rawCy = fallbackCy)

        val rawCx = (hole[0] + hole[2]) / 2f
        val rawCy = (hole[1] + hole[3]) / 2f
        var cx = rawCx
        var cy = rawCy
        var scaled = false

        if (abs(physicalRatio - 1f) > 0.04f) {
            val sx = rawCx / physicalRatio
            val rawDist = abs(rawCx - mid)
            val scaledDist = abs(sx - mid)
            val outOfBounds = hole[2] > screenW + 1f
            if (outOfBounds || (scaledDist + screenW * 0.02f < rawDist && scaledDist < screenW * 0.1f)) {
                cx = sx
                cy = rawCy / physicalRatio
                scaled = true
            }
        }

        var snapped = false
        if (abs(cx - mid) < screenW * 0.1f) {
            cx = mid
            snapped = true
        }
        return Result(cx, cy, found = true, scaled = scaled, snapped = snapped, rawCx = rawCx, rawCy = rawCy)
    }
}
