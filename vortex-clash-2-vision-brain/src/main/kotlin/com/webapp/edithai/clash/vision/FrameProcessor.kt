package com.webapp.edithai.clash.vision

import com.webapp.edithai.clash.core.Diagnostics
import com.webapp.edithai.clash.core.ScreenLayout
import com.webapp.edithai.clash.core.VisionReading

/** "learn hand ..." / "learn slot 2 ..." waiting for the next screen frame. */
class PendingLearn(val ids: List<String>, val slot: Int?, val askedAt: Long)

class FrameResult(
    /** What to give the Brain; null when the frame was unusable (black, wrong size, not calibrated). */
    val reading: VisionReading?,
    val inBattle: Boolean,
    /** Short human-readable lines for the HUD / log. */
    val messages: List<String>,
    /** The template store changed: persist it. */
    val templatesChanged: Boolean,
    /** The pending learn request was carried out. */
    val learnDone: Boolean,
)

/**
 * Everything that happens to one screenshot, with no Android in it: black-frame and size checks, finding the
 * elixir bar, reading the hand, carrying out a pending "learn", and reporting to [Diagnostics].
 * Unit-tested with synthetic frames; ClashRuntime only wraps a Bitmap around it.
 */
class FrameProcessor(
    private val handReader: HandReader,
    private val elixirReader: ElixirReader = ElixirReader(),
) {
    fun process(
        src: PixelSource,
        layout: ScreenLayout?,
        deck: Set<String>,
        armed: Boolean,
        pending: PendingLearn?,
        atMs: Long,
    ): FrameResult {
        val messages = ArrayList<String>()
        Diagnostics.frameOk(src.width, src.height)

        val black = looksBlack(src)
        Diagnostics.frameBlack = black
        if (black) {
            Diagnostics.barVisible = false
            return FrameResult(null, false, messages, false, false)
        }
        if (layout == null || !layout.calibrated) return FrameResult(null, false, messages, false, false)

        if (src.width != layout.screenW || src.height != layout.screenH) {
            // Rotated, or Android reports a different size than the calibration screen did: coordinates would be wrong.
            Diagnostics.sizeMismatch =
                "screenshot is ${src.width}x${src.height} but you calibrated at ${layout.screenW}x${layout.screenH}: recalibrate (portrait, same display)"
            return FrameResult(null, false, messages, false, false)
        }
        Diagnostics.sizeMismatch = null

        val e = elixirReader.read(src, layout.elixirLeft, layout.elixirRight)
        Diagnostics.barVisible = e.barVisible
        Diagnostics.barFraction = e.barFraction
        Diagnostics.elixirRead = if (e.barVisible) e.elixir else null

        // Enrol-by-elimination only when the bar proves we are in a match, so a menu frame can never enrol a wrong picture.
        var read = handReader.read(src, layout, deck, allowAutoEnrol = armed && e.barVisible && pending == null)
        var changed = false
        var learnDone = false

        if (pending != null) {
            val names: List<String?> =
                if (pending.slot != null) List(4) { if (it == pending.slot) pending.ids.firstOrNull() else null }
                else pending.ids.take(4)
            handReader.learn(read, names)
            changed = true; learnDone = true
            val what = if (pending.slot != null) "slot ${pending.slot + 1}" else "${names.count { it != null }} card(s)"
            messages += "learned $what from your screen" + if (e.barVisible) "" else " (warning: elixir bar not seen, are you in a match?)"
            read = handReader.read(src, layout, deck, allowAutoEnrol = false)
        }
        if (read.autoLearned != null) {
            changed = true
            messages += "auto-learned a card by elimination"
        }

        val known = read.slots.count { it != null }
        Diagnostics.handKnown = known
        val inBattle = e.barVisible || known > 0
        val reading = VisionReading(atMs, inBattle, if (e.barVisible) e.elixir else null, read.slots, read.next)
        return FrameResult(reading, inBattle, messages, changed, learnDone)
    }

    /** A screenshot where every sampled pixel is near-black means the game (or the phone) is blocking capture. */
    private fun looksBlack(src: PixelSource): Boolean {
        for (iy in 1..8) for (ix in 1..6) {
            val p = src.argb(src.width * ix / 7, src.height * iy / 9)
            if (((p shr 16) and 0xFF) + ((p shr 8) and 0xFF) + (p and 0xFF) > 30) return false
        }
        return true
    }
}
