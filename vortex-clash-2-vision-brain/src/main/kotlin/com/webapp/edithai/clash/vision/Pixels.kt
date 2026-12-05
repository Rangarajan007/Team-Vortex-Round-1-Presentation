package com.webapp.edithai.clash.vision

import kotlin.math.max
import kotlin.math.min

/** Read-only view of a screenshot. The Android layer wraps a Bitmap; tests use [IntArrayFrame]. */
interface PixelSource {
    val width: Int
    val height: Int
    fun argb(x: Int, y: Int): Int
}

class IntArrayFrame(override val width: Int, override val height: Int, val pixels: IntArray = IntArray(width * height)) : PixelSource {
    override fun argb(x: Int, y: Int): Int = pixels[y.coerceIn(0, height - 1) * width + x.coerceIn(0, width - 1)]

    fun set(x: Int, y: Int, argb: Int) {
        if (x in 0 until width && y in 0 until height) pixels[y * width + x] = argb
    }

    fun fillRect(x0: Int, y0: Int, x1: Int, y1: Int, argb: Int) {
        for (y in max(0, y0) until min(height, y1)) for (x in max(0, x0) until min(width, x1)) pixels[y * width + x] = argb
    }
}

object Hsv {
    /** Hue in degrees [0,360), saturation and value in [0,1], packed without allocating. */
    class Out { var h = 0f; var s = 0f; var v = 0f }

    fun convert(argb: Int, out: Out) {
        val r = ((argb shr 16) and 0xFF) / 255f
        val g = ((argb shr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        val mx = max(r, max(g, b))
        val mn = min(r, min(g, b))
        val d = mx - mn
        out.v = mx
        out.s = if (mx <= 0f) 0f else d / mx
        out.h = when {
            d <= 1e-6f -> 0f
            mx == r -> 60f * (((g - b) / d) % 6f)
            mx == g -> 60f * ((b - r) / d + 2f)
            else -> 60f * ((r - g) / d + 4f)
        }.let { if (it < 0f) it + 360f else it }
    }
}
