package com.webapp.edithai.clash

import com.webapp.edithai.clash.core.*
import org.junit.Assert.*
import org.junit.Test

class VoiceCorrectorBrainTest {

    private val plain = VoiceCorrector()
    private fun fix(s: String, c: VoiceCorrector = plain) = c.correct(Text.tokenize(s)).joinToString(" ")
    private val deckCorrector = VoiceCorrector.forDeck(catalog, deckIds(*DECK))

    // ---- end to end through the Brain

    private val clock = FakeClock(1_000)
    private val actuator = RecordingActuator()
    private val hud = RecordingHud()
    private val brain = Brain(catalog, clock, actuator, hud).also {
        it.layout = testLayout()
        it.setDeck(deckIds(*DECK))
    }

    private fun see(vararg slots: String?) {
        val ids = slots.map { n -> n?.let { catalog.findExact(it)!!.id } }
        brain.onVision(VisionReading(clock.nowMs(), true, 10.0, ids, null))
    }

    @Test fun aLotTwoPlaysSlotTwo() {
        see("Valkyrie", "Fireball", "Zap", "Hog Rider")
        brain.onTranscript("a lot two middle", true)
        assertEquals(1, actuator.plans.size)
        assertEquals(testLayout().slots[1], actuator.plans[0].from)     // slot two = Fireball
        // the overlay can show what the phrase was understood as
        val heard = hud.events.filterIsInstance<HudEvent.Heard>().last()
        assertEquals("a lot two middle", heard.text)
        assertEquals("slot two middle", heard.understood)
    }

    @Test fun mishearingsInsideALongerCommand() {
        see("Valkyrie", "Fireball", "Zap", "Hog Rider")
        brain.onTranscript("hog rider lift bridge then a lot three write tower", true)
        assertEquals(2, actuator.plans.size)
        assertEquals(testLayout().slots[3], actuator.plans[0].from)
        assertEquals(testLayout().slots[2], actuator.plans[1].from)
    }

    @Test fun streamingPartialsStillWork() {
        see("Valkyrie", "Fireball", "Zap", "Hog Rider")
        brain.onTranscript("a", false)
        brain.onTranscript("a lot", false)
        brain.onTranscript("a lot two", false)
        brain.onTranscript("a lot two middle", false)
        var t = 0
        while (t < 400) { clock.t += 20; brain.tick(); t += 20 }
        assertEquals(1, actuator.plans.size)
        brain.onTranscript("a lot two middle", true)          // the final result must not double-fire
        assertEquals(1, actuator.plans.size)
    }

    @Test fun userFixesReachTheBrain() {
        brain.setWordFixes(VoiceCorrector.parseCustom("jackpot = slot"))
        see("Valkyrie", "Fireball", "Zap", "Hog Rider")
        brain.onTranscript("jackpot one left bridge", true)
        assertEquals(1, actuator.plans.size)
        assertEquals(testLayout().slots[0], actuator.plans[0].from)
    }

    @Test fun explainShowsTheRepair() {
        val out = brain.explain("play a lot two middle")
        assertTrue(out, out.contains("understood as: play slot two middle"))
        assertTrue(out, out.contains("slot 2"))
    }
}
