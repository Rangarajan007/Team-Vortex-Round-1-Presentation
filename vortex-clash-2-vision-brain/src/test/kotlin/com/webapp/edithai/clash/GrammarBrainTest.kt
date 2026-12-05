package com.webapp.edithai.clash

import com.webapp.edithai.clash.core.*
import org.junit.Assert.*
import org.junit.Test

class GrammarBrainTest {
    private val deck = deckIds(*DECK)

    // ---- the stand-in promise: the model only knows a sound-alike word, the controller still finds the card

    private val clock = FakeClock(1_000)
    private val actuator = RecordingActuator()
    private val hud = RecordingHud()
    private val brain = Brain(catalog, clock, actuator, hud).also { it.layout = testLayout(); it.setDeck(deckIds(*DECK)) }

    private fun playsFromSlotOne(said: String): Boolean {
        actuator.plans.clear()
        val ids = listOf("Valkyrie", "Fireball", "Zap", "Hog Rider").map { catalog.findExact(it)!!.id }
        brain.onVision(VisionReading(clock.nowMs(), true, 10.0, ids, null))
        brain.onTranscript(said, true)
        return actuator.plans.size == 1 && actuator.plans[0].from == testLayout().slots[0]
    }

    @Test fun aSoundAlikeStandInStillPlaysTheRightCard() {
        assertTrue("walker", playsFromSlotOne("walker middle"))
        assertTrue("valkyries", playsFromSlotOne("valkyries left bridge"))
    }

    @Test fun theRealNameStillWorks() {
        assertTrue(playsFromSlotOne("valkyrie middle"))
    }
}
