package com.webapp.edithai.clash

import com.webapp.edithai.clash.core.*
import com.webapp.edithai.clash.vision.*
import org.junit.Assert.*
import org.junit.Test
import java.util.Random

/**
 * A guard, not a benchmark: the Brain and the screen reader must stay far inside the time between two screenshots.
 * The budgets are deliberately loose (a slow CI machine must not fail them); measured on a laptop-class JVM the Brain
 * needs about 0.1 ms per command and reading a 1080 x 2400 screenshot about 0.5 ms.
 */
class PerformanceBudgetTest {
    private val lay = testLayout()
    private val deck = deckIds(*DECK)
    private val hand = listOf("Valkyrie", "Fireball", "Zap", "Hog Rider").map { catalog.findExact(it)!!.id }

    @Test fun aSpokenCommandReachesTheFingerWithinTheBudget() {
        val clock = FakeClock(1_000)
        val actuator = RecordingActuator()
        val brain = Brain(catalog, clock, actuator, RecordingHud()).also { it.layout = lay; it.setDeck(deck) }
        fun once() {
            clock.t += 400
            brain.onVision(VisionReading(clock.t, true, 10.0, hand, null))
            brain.onTranscript("hog rider left bridge", true)
            brain.tick()
        }
        repeat(500) { once() }
        assertTrue("the Brain never tapped, so the timing would measure nothing", actuator.plans.isNotEmpty())
        val n = 2_000
        val t0 = System.nanoTime()
        repeat(n) { once() }
        val meanMs = (System.nanoTime() - t0) / 1e6 / n
        assertTrue("mean %.3f ms per command is over the 5 ms budget".format(meanMs), meanMs < 5.0)
    }

    @Test fun readingAFullSizeScreenshotStaysInsideTheBudget() {
        val w = 1080; val h = 2400
        val f = IntArrayFrame(w, h)
        f.fillRect(0, 0, w, h, 0xFF30506A.toInt())
        val y = lay.elixirLeft.y.toInt(); val x0 = lay.elixirLeft.x.toInt(); val x1 = lay.elixirRight.x.toInt()
        f.fillRect(x0, y - 8, x1, y + 8, 0xFF3A1B5C.toInt())
        f.fillRect(x0, y - 8, x0 + ((x1 - x0) * 0.6).toInt(), y + 8, 0xFFE040C8.toInt())
        hand.forEachIndexed { i, id ->
            val rnd = Random(id.hashCode().toLong())
            val art = Array(8) { IntArray(6) { (rnd.nextInt(256) shl 16) or (rnd.nextInt(256) shl 8) or rnd.nextInt(256) } }
            val c = lay.slots[i]
            for (yy in -72 until 72) for (xx in -62 until 62)
                f.set((c.x + xx).toInt(), (c.y + yy).toInt(), (0xFF shl 24) or art[(yy + 72) * 8 / 144][(xx + 62) * 6 / 124])
        }
        val proc = FrameProcessor(HandReader(TemplateStore()))
        proc.process(f, lay, deck.toSet(), true, PendingLearn(hand, null, 0), 1_000) // learn the hand once, as the app does
        val seen = proc.process(f, lay, deck.toSet(), true, null, 2_000).reading
        assertEquals("the reader must still see the right hand, or the timing measures nothing", hand, seen?.slots)
        repeat(50) { proc.process(f, lay, deck.toSet(), true, null, 3_000L + it) }
        val n = 200
        val t0 = System.nanoTime()
        repeat(n) { proc.process(f, lay, deck.toSet(), true, null, 4_000L + it) }
        val meanMs = (System.nanoTime() - t0) / 1e6 / n
        assertTrue("mean %.3f ms per screenshot is over the 100 ms budget".format(meanMs), meanMs < 100.0)
    }
}
