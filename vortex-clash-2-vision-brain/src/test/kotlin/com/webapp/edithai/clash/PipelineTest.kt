package com.webapp.edithai.clash

import com.webapp.edithai.clash.core.*
import com.webapp.edithai.clash.vision.*
import org.junit.Assert.*
import org.junit.Test
import java.util.Random

/**
 * The whole chain on the JVM with synthetic screenshots: what you say -> what the screen shows -> where the
 * finger goes. Android supplies the real microphone, screenshot and gesture; everything between is tested here.
 */
class PipelineTest {

    private val lay = testLayout()
    private val deck = deckIds(*DECK)

    private inner class Rig {
        val store = TemplateStore()
        val reader = HandReader(store)
        val proc = FrameProcessor(reader)
        val clock = FakeClock(1_000)
        val actuator = RecordingActuator()
        val hud = RecordingHud()
        val brain = Brain(catalog, clock, actuator, hud).also { it.layout = lay; it.setDeck(deck) }
        var pending: PendingLearn? = null

        init { brain.learnHandler = { cards, slot -> pending = PendingLearn(cards.map { it.id }, slot, clock.nowMs()) } }

        fun frame(f: PixelSource, armed: Boolean = true): FrameResult {
            clock.t += 360
            val r = proc.process(f, lay, deck.toSet(), armed, pending, clock.nowMs())
            if (r.learnDone) pending = null
            r.reading?.let { brain.onVision(it) }
            return r
        }

        fun say(text: String) = brain.onTranscript(text, true)
    }

    // ---- synthetic screen

    private fun art(id: String): Array<IntArray> {
        val rnd = Random(id.hashCode().toLong())
        return Array(8) { IntArray(6) { (rnd.nextInt(256) shl 16) or (rnd.nextInt(256) shl 8) or rnd.nextInt(256) } }
    }

    private fun drawCard(f: IntArrayFrame, id: String, c: Pt, halfW: Int, halfH: Int) {
        val a = art(id)
        for (y in -halfH until halfH) for (x in -halfW until halfW) {
            f.set((c.x + x).toInt(), (c.y + y).toInt(), (0xFF shl 24) or a[(y + halfH) * 8 / (2 * halfH)][(x + halfW) * 6 / (2 * halfW)])
        }
    }

    private fun battle(hand: List<String?>, next: String? = null, bar: Double? = 0.6, w: Int = 1080, h: Int = 2400): IntArrayFrame {
        val f = IntArrayFrame(w, h)
        f.fillRect(0, 0, w, h, 0xFF30506A.toInt())
        if (bar != null) {
            val y = lay.elixirLeft.y.toInt(); val x0 = lay.elixirLeft.x.toInt(); val x1 = lay.elixirRight.x.toInt()
            f.fillRect(x0, y - 8, x1, y + 8, 0xFF3A1B5C.toInt())
            f.fillRect(x0, y - 8, x0 + ((x1 - x0) * bar).toInt(), y + 8, 0xFFE040C8.toInt())
        }
        hand.forEachIndexed { i, n -> if (n != null) drawCard(f, id(n), lay.slots[i], 62, 72) }
        if (next != null) drawCard(f, id(next), lay.nextCard!!, 36, 42)
        return f
    }

    private fun id(name: String) = catalog.findExact(name)!!.id
    private val fullHand = listOf("Hog Rider", "Musketeer", "Fireball", "Zap")

    private fun where(spec: TargetSpec) = ArenaGeometry.toScreen(lay, ArenaGeometry.resolve(spec, false)!!)

    // ---- tests

    @Test fun learnByVoiceThenPlayByVoice() {
        Diagnostics.reset()
        val rig = Rig()

        // Nothing learned yet: the bar proves we are in a battle, the four cards are unknown.
        val first = rig.frame(battle(fullHand, "Valkyrie"))
        assertTrue(first.inBattle)
        assertEquals(listOf(null, null, null, null), first.reading!!.slots)

        // "learn hand ..." is carried out on the very next frame.
        rig.say("learn hand hog rider musketeer fireball zap")
        assertNotNull(rig.pending)
        val learned = rig.frame(battle(fullHand, "Valkyrie"))
        assertTrue(learned.learnDone)
        assertTrue(learned.templatesChanged)
        assertTrue(learned.messages.any { it.startsWith("learned 4") })
        assertEquals(fullHand.map { id(it) }, learned.reading!!.slots)
        assertNull(rig.pending)
        assertEquals(4, Diagnostics.handKnown)

        // (plenty of elixir for the rest of the test)
        rig.frame(battle(fullHand, "Valkyrie", bar = 0.95))

        // Now speaking a card sends the finger from that card's slot to the spoken place.
        rig.say("hog rider left bridge")
        assertEquals(1, rig.actuator.plans.size)
        assertEquals(lay.slots[0], rig.actuator.plans[0].from)
        assertEquals(where(TargetSpec(Horiz.LEFT, Feature.BRIDGE)), rig.actuator.plans[0].to)
        assertEquals(listOf("Hog Rider"), rig.hud.played().map { it.cardName })

        // ...and a card that moved to another slot is still found by what it looks like.
        rig.say("zap middle")
        assertEquals(lay.slots[3], rig.actuator.plans[1].from)
    }

    @Test fun learnOneSlotOnly() {
        val rig = Rig()
        rig.frame(battle(fullHand))
        rig.say("learn slot two musketeer")
        val r = rig.frame(battle(fullHand))
        assertTrue(r.messages.any { it.startsWith("learned slot 2") })
        assertEquals(listOf(null, id("Musketeer"), null, null), r.reading!!.slots)
    }

    @Test fun cardsAreStillUsableWhenTheElixirBarIsNotFound() {
        val rig = Rig()
        rig.frame(battle(fullHand))
        rig.say("learn hand hog rider musketeer fireball zap")
        rig.frame(battle(fullHand))

        // The calibrated marker is off the bar (or the bar is hidden): no elixir reading, but the hand is known.
        val r = rig.frame(battle(fullHand, bar = null))
        assertTrue("known cards mean we are in a battle", r.inBattle)
        assertNull(r.reading!!.elixir)
        assertFalse(Diagnostics.barVisible)

        rig.say("zap middle")
        assertEquals("the controller keeps working on its own elixir estimate", 1, rig.actuator.plans.size)
    }

    @Test fun aMenuScreenIsNotABattle() {
        val rig = Rig()
        val menu = IntArrayFrame(1080, 2400).also { it.fillRect(0, 0, 1080, 2400, 0xFF808080.toInt()) }
        val r = rig.frame(menu)
        assertFalse(r.inBattle)
        rig.say("hog rider left bridge")
        assertEquals(0, rig.actuator.plans.size)
    }

    @Test fun aBlackScreenshotIsReportedNotTreatedAsNoBar() {
        Diagnostics.reset()
        val rig = Rig()
        val black = IntArrayFrame(1080, 2400)   // all zeros: what a blocked screenshot looks like
        val r = rig.frame(black)
        assertNull(r.reading)
        assertTrue(Diagnostics.frameBlack)
        val screen = Diagnostics.checks(armed = true, a11yOn = true).first { it.title == "Screen reading" }
        assertEquals(Level.BAD, screen.level)
        assertTrue(screen.detail.contains("black"))
    }

    @Test fun aScreenshotOfAnotherSizeAsksForRecalibration() {
        Diagnostics.reset()
        val rig = Rig()
        val r = rig.frame(battle(fullHand, w = 1080, h = 2340))
        assertNull(r.reading)
        assertNotNull(Diagnostics.sizeMismatch)
        assertTrue(Diagnostics.sizeMismatch!!.contains("recalibrate"))
        // Back to the right size: the warning clears.
        rig.frame(battle(fullHand))
        assertNull(Diagnostics.sizeMismatch)
    }

    @Test fun theProbeNeverEnrolsCardsByElimination() {
        val rig = Rig()
        val ids8 = deck
        // Seven of the eight cards are already known.
        val seven = ids8.take(7)
        val frameA = battle(listOf("Valkyrie", "Fireball", "Zap", "Hog Rider"))
        val frameB = battle(listOf("Musketeer", "Ice Spirit", "Cannon", "The Log"))
        rig.reader.learn(rig.reader.read(frameA, lay, deck.toSet(), false), listOf("Valkyrie", "Fireball", "Zap", "Hog Rider").map { id(it) })
        rig.reader.learn(rig.reader.read(frameB, lay, deck.toSet(), false), listOf("Musketeer", "Ice Spirit", "Cannon", null).map { it?.let { n -> id(n) } })
        assertEquals(7, rig.store.ids().size)
        assertEquals(seven.size, 7)

        // Unarmed (self-test) frame with the unknown 8th card on screen: nothing is enrolled.
        val probe = rig.frame(battle(listOf("The Log", "Zap", "Fireball", "Hog Rider"), "Valkyrie"), armed = false)
        assertFalse(probe.templatesChanged)
        assertEquals(7, rig.store.ids().size)

        // Armed, in a battle: the same frame enrols it, because only one card is missing.
        val live = rig.frame(battle(listOf("The Log", "Zap", "Fireball", "Hog Rider"), "Valkyrie"), armed = true)
        assertTrue(live.templatesChanged)
        assertEquals(8, rig.store.ids().size)
    }
}
