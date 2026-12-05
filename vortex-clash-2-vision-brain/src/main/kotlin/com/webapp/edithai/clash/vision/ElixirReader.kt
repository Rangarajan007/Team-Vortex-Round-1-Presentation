package com.webapp.edithai.clash.vision

import com.webapp.edithai.clash.core.Pt

/**
 * Colour thresholds for the elixir bar: bright pink/magenta = filled, dark purple = empty.
 * The ranges are deliberately wide: they only have to tell "bar-like pixel" from "arena or menu pixel".
 */
data class ElixirProfile(
    val fillHueMin: Float = 270f, val fillHueMax: Float = 350f, val fillMinSat: Float = 0.30f, val fillMinVal: Float = 0.55f,
    val emptyHueMin: Float = 250f, val emptyHueMax: Float = 340f, val emptyMinSat: Float = 0.15f,
    val emptyMinVal: Float = 0.06f, val emptyMaxVal: Float = 0.62f,
)

/**
 * [elixir] runs 0..10 (fractional). [barVisible] is false when the line does not look like an elixir bar at all.
 * [barFraction] = share of the line that looked like a bar, [fillSamples] = how many samples were "filled",
 * [rowOffset] = how many pixels above/below the calibrated line the bar was actually found (diagnostics).
 */
data class ElixirRead(
    val elixir: Double,
    val barVisible: Boolean,
    val barFraction: Float = 0f,
    val fillSamples: Int = 0,
    val rowOffset: Int = 0,
)

class ElixirReader(
    private val profile: ElixirProfile = ElixirProfile(),
    private val samples: Int = 120,
    /** Search this many pixels above and below the calibrated line; null = 1.8% of the screen height. */
    private val bandPx: Int? = null,
) {
    private enum class K { FILL, EMPTY, OTHER }

    private val hsv = Hsv.Out()

    private fun classify(argb: Int): K {
        Hsv.convert(argb, hsv)
        val p = profile
        if (hsv.v >= p.fillMinVal && hsv.s >= p.fillMinSat && hsv.h in p.fillHueMin..p.fillHueMax) return K.FILL
        if (hsv.v in p.emptyMinVal..p.emptyMaxVal && hsv.s >= p.emptyMinSat && hsv.h in p.emptyHueMin..p.emptyHueMax) return K.EMPTY
        return K.OTHER
    }

    private fun xAt(left: Pt, right: Pt, t: Float, w: Int) = (left.x + (right.x - left.x) * t).toInt().coerceIn(0, w - 1)
    private fun yAt(left: Pt, right: Pt, t: Float) = (left.y + (right.y - left.y) * t).toInt()

    /** How bar-like one row looks (coarse, 40 samples). Used to find the bar when the marker is a few pixels off. */
    private fun rowScore(src: PixelSource, left: Pt, right: Pt, dy: Int): Int {
        var score = 0
        for (k in 0 until 40) {
            val t = k / 39f
            val y = (yAt(left, right, t) + dy).coerceIn(0, src.height - 1)
            val kind = classify(src.argb(xAt(left, right, t, src.width), y))
            if (kind == K.FILL) score += 3 else if (kind == K.EMPTY) score += 1
        }
        return score
    }

    fun read(src: PixelSource, left: Pt, right: Pt): ElixirRead {
        val band = bandPx ?: (src.height * 0.018f).toInt().coerceAtLeast(6)

        // 1) Find the rows that look most like the bar and aim at the middle of that stretch (the bar is a
        //    band several pixels tall, so the middle is the safest row to read).
        val offsets = ArrayList<Int>()
        val scores = ArrayList<Int>()
        var dy = -band
        while (dy <= band) { offsets += dy; scores += rowScore(src, left, right, dy); dy += 3 }
        if (0 !in offsets) { offsets += 0; scores += rowScore(src, left, right, 0) }
        val top = scores.max()
        val plateau = offsets.indices.filter { scores[it] >= top * 0.92 }.map { offsets[it] }.sorted()
        val bestDy = if (top <= 0) 0 else plateau[plateau.size / 2]

        // 2) Read it in detail.
        val kinds = Array(samples) { K.OTHER }
        var barSamples = 0
        var fillSamples = 0
        for (k in 0 until samples) {
            val t = k / (samples - 1f)
            val x = xAt(left, right, t, src.width)
            val y = yAt(left, right, t) + bestDy
            var fill = 0
            var empty = 0
            // Three rows per sample: one noisy pixel (or a segment divider) must not decide the result.
            for (d in intArrayOf(-2, 0, 2)) {
                when (classify(src.argb(x, (y + d).coerceIn(0, src.height - 1)))) {
                    K.FILL -> fill++
                    K.EMPTY -> empty++
                    K.OTHER -> {}
                }
            }
            kinds[k] = when {
                fill >= 2 -> K.FILL
                fill + empty >= 2 -> K.EMPTY
                else -> K.OTHER
            }
            if (kinds[k] != K.OTHER) barSamples++
            if (kinds[k] == K.FILL) fillSamples++
        }
        val barFraction = barSamples.toFloat() / samples

        // The bar fills from the left, so a real reading has some pink near the left end. An all-dark line
        // (an empty bar, a menu, the card tray) is reported as "not seen", NEVER as 0 elixir: a false 0 would
        // make every card look unaffordable.
        val firstFill = kinds.indexOfFirst { it == K.FILL }
        val visible = fillSamples >= 3 && firstFill in 0..(samples / 4)
        if (!visible) return ElixirRead(0.0, false, barFraction, fillSamples, bestDy)

        // Walk right from the first pink; tolerate short gaps (the segment dividers) but stop at a real run of non-fill.
        var lastFill = firstFill
        var gap = 0
        for (k in firstFill until samples) {
            if (kinds[k] == K.FILL) { lastFill = k; gap = 0 } else { gap++; if (gap > 2) break }
        }
        val elixir = if (lastFill >= samples - 1) 10.0 else (lastFill + 0.5) / samples * 10.0
        return ElixirRead(elixir, true, barFraction, fillSamples, bestDy)
    }
}
