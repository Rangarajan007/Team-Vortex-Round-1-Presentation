package com.webapp.edithai.clash

import com.webapp.edithai.clash.core.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class BrainTest {

    private val clock = FakeClock(1_000)
    private val actuator = RecordingActuator()
    private val hud = RecordingHud()
    private fun newBrain(config: BrainConfig = BrainConfig()) = Brain(catalog, clock, actuator, hud, config).also {
        it.layout = testLayout()
        it.setDeck(deckIds(*DECK))
    }
    private var brain = newBrain()

    private fun see(vararg slots: String?, next: String? = null, elixir: Double? = 10.0) {
        val ids = slots.map { n -> n?.let { catalog.findExact(it)!!.id } }
        brain.onVision(VisionReading(clock.nowMs(), true, elixir, ids, next?.let { catalog.findExact(it)!!.id }))
    }

    private fun say(text: String, final: Boolean = true) = brain.onTranscript(text, final)

    private fun advance(ms: Long) {
        var left = ms
        while (left > 0) { val step = minOf(left, 20L); clock.t += step; left -= step; brain.tick() }
    }

    private fun px(col: Float, row: Float) = testLayout().tileToScreen(col, row)

    @Test fun theScenarioFromTheBrief() {
        see("Valkyrie", "Fireball", "Zap", "Hog Rider", next = "Musketeer")
        say("Drop Valkyrie in the middle, then Fireball the right bridge")
        assertEquals(2, actuator.plans.size)
        val v = actuator.plans[0]
        assertEquals(testLayout().slots[0], v.from)
        val mid = ArenaGeometry.toScreen(testLayout(), ArenaGeometry.resolve(TargetSpec(Horiz.CENTER, Feature.MIDDLE), false)!!)
        assertEquals(mid, v.to)
        val f = actuator.plans[1]
        assertEquals(testLayout().slots[1], f.from)
        assertEquals(px(14.5f, 16f), f.to)
        // 4 (Valkyrie) + 4 (Fireball) spent from a full bar
        assertEquals(2.0, brain.elixir.now(), 0.05)
        assertEquals(listOf("Valkyrie", "Fireball"), hud.played().map { it.cardName })
    }

    @Test fun actsOnPartialResultsBeforeTheRecognizerEndsTheUtterance() {
        see("Valkyrie", "Fireball", "Zap", "Hog Rider")
        say("drop valkyrie", final = false); advance(60)
        say("drop valkyrie in the middle", final = false)
        assertEquals(0, actuator.plans.size)         // not stable yet
        advance(200)
        assertEquals(1, actuator.plans.size)          // fired ~140 ms after the last word, no final needed
        say("drop valkyrie in the middle", final = true)
        assertEquals(1, actuator.plans.size)          // the final result must not double-fire
        assertTrue(hud.played()[0].reactionMs in 100..260)
    }

    @Test fun aBareDirectionWaitsForTheRestOfThePhrase() {
        see("Valkyrie", "Fireball", "Zap", "Hog Rider")
        say("fireball the right", final = false); advance(200)
        assertEquals(0, actuator.plans.size)
        say("fireball the right bridge", final = false); advance(200)
        assertEquals(1, actuator.plans.size)
        assertEquals(px(14.5f, 16f), actuator.plans[0].to)
    }

    @Test fun waitsForElixirThenFires() {
        see("Valkyrie", "Fireball", "Zap", "Hog Rider", elixir = 3.0)
        say("valkyrie middle")
        assertEquals(0, actuator.plans.size)
        assertTrue(hud.events.any { it is HudEvent.Waiting })
        advance(2000); assertEquals(0, actuator.plans.size)
        advance(1000); assertEquals(1, actuator.plans.size)
        val p = hud.played()[0]
        assertTrue("waited ${p.waitedMs}", p.waitedMs in 2500..3100)
        assertTrue(p.reactionMs < 100)
    }

    @Test fun refusesWhenTheWaitIsTooLong() {
        see("Valkyrie", "Fireball", "Zap", "Hog Rider", elixir = 0.0)
        say("fireball left tower")   // 4 elixir from 0 = 11 s
        assertEquals(0, actuator.plans.size)
        assertTrue(hud.rejected().any { it.contains("not enough elixir") })
        advance(12000)
        assertEquals(0, actuator.plans.size)
    }

    @Test fun policyIgnoreTapsAnyway() {
        brain.config.elixirPolicy = ElixirPolicy.IGNORE
        see("Valkyrie", "Fireball", "Zap", "Hog Rider", elixir = 0.0)
        say("fireball left tower")
        assertEquals(1, actuator.plans.size)
    }

    @Test fun chainRunsInOrderAsElixirAllows() {
        see("Valkyrie", "Fireball", "Zap", "Hog Rider", elixir = 7.0)
        say("valkyrie middle then fireball right bridge")
        assertEquals(1, actuator.plans.size)           // 7 -> 3 left; fireball needs 4, ~2.8 s away
        advance(2000)
        assertEquals(1, actuator.plans.size)
        advance(1000)
        assertEquals(2, actuator.plans.size)
        assertEquals(listOf("Valkyrie", "Fireball"), hud.played().map { it.cardName })
    }

    @Test fun rejectsCardsNotInHand() {
        see("Valkyrie", "Fireball", "Zap", "Hog Rider")
        say("musketeer left lane")
        assertEquals(0, actuator.plans.size)
        assertTrue(hud.rejected().single().contains("isn't in your hand"))
    }

    @Test fun neverGuessesWhenTheHandIsUnreadable() {
        say("valkyrie middle")
        assertEquals(0, actuator.plans.size)
        assertTrue(hud.rejected().single().contains("slot"))
    }

    @Test fun slotCommandsWorkWithoutVision() {
        say("play slot two left lane")
        assertEquals(1, actuator.plans.size)
        assertEquals(testLayout().slots[1], actuator.plans[0].from)
    }

    @Test fun refusesToTapUntilCalibrated() {
        brain.layout = testLayout().copy(calibrated = false)
        see("Valkyrie", "Fireball", "Zap", "Hog Rider")
        say("valkyrie middle")
        assertEquals(0, actuator.plans.size)
        assertTrue(hud.rejected().single().contains("calibrat"))
    }

    @Test fun cardNowThenLocationNext() {
        brain = newBrain(BrainConfig(bareCardMode = BareCardMode.WAIT_FOR_LOCATION))
        see("Valkyrie", "Fireball", "Zap", "Hog Rider")
        say("fireball")
        assertEquals(0, actuator.plans.size)
        assertTrue(hud.events.any { it is HudEvent.Waiting })
        say("right bridge")
        assertEquals(1, actuator.plans.size)
        assertEquals(px(14.5f, 16f), actuator.plans[0].to)
    }

    @Test fun staleCardExpires() {
        brain = newBrain(BrainConfig(bareCardMode = BareCardMode.WAIT_FOR_LOCATION))
        see("Valkyrie", "Fireball", "Zap", "Hog Rider")
        say("fireball")
        advance(5000)
        say("right bridge")
        assertEquals(0, actuator.plans.size)
    }

    @Test fun cancelAndPause() {
        see("Valkyrie", "Fireball", "Zap", "Hog Rider", elixir = 1.0)
        say("valkyrie middle")           // waiting for elixir
        say("cancel")
        advance(5000)
        assertEquals(0, actuator.plans.size)

        say("pause")
        say("valkyrie middle")
        advance(100)
        assertEquals(0, actuator.plans.size)
        say("resume")
        see("Valkyrie", "Fireball", "Zap", "Hog Rider", elixir = 10.0)
        say("valkyrie middle")
        assertEquals(1, actuator.plans.size)
    }

    @Test fun repeatReplaysTheLastCardWhereverItIsNow() {
        see("Valkyrie", "Fireball", "Zap", "Hog Rider", next = "Musketeer")
        say("zap left tower")
        assertEquals(1, actuator.plans.size)
        // Zap has cycled to the back; vision shows it back in slot 3 later.
        see("Valkyrie", "Fireball", "Musketeer", "Hog Rider", next = "Cannon")
        say("again")
        assertEquals(0, hud.rejected().count { !it.contains("isn't in your hand") })
        assertTrue(hud.rejected().any { it.contains("Zap isn't in your hand") })
        see("Valkyrie", "Fireball", "Musketeer", "Zap", next = "Cannon")
        say("again")
        assertEquals(2, actuator.plans.size)
        assertEquals(testLayout().slots[3], actuator.plans[1].from)
        assertEquals(actuator.plans[0].to, actuator.plans[1].to)
    }

    @Test fun doesNotStartANewTapWhileOneIsInFlight() {
        actuator.autoComplete = false
        see("Valkyrie", "Fireball", "Zap", "Hog Rider")
        say("valkyrie middle then fireball right bridge")
        assertEquals(1, actuator.plans.size)
        advance(100)
        assertEquals(1, actuator.plans.size)
        actuator.finish()
        assertEquals(2, actuator.plans.size)
    }

    @Test fun aLostTapCallbackDoesNotFreezeTheController() {
        actuator.autoComplete = false
        see("Valkyrie", "Fireball", "Zap", "Hog Rider")
        say("valkyrie middle")
        advance(1700)
        assertTrue(hud.rejected().any { it.contains("timed out") })
        actuator.autoComplete = true
        see("Valkyrie", "Fireball", "Zap", "Hog Rider")
        say("fireball left tower")
        assertEquals(2, actuator.plans.size)
    }

    @Test fun learnHandIsForwardedToTheEnrolmentHandler() {
        var learned: List<String>? = null
        brain.learnHandler = { cards, _ -> learned = cards.map { it.name } }
        say("learn hand hog rider musketeer fireball zap")
        assertEquals(listOf("Hog Rider", "Musketeer", "Fireball", "Zap"), learned)
    }

    @Test fun explainShowsWhatWouldHappen() {
        see("Valkyrie", "Fireball", "Zap", "Hog Rider")
        val s = brain.explain("drop valkyrie in the middle then fireball the right bridge")
        assertTrue(s, s.contains("Valkyrie") && s.contains("Fireball") && s.contains("px("))
        assertEquals("Nothing recognised.", brain.explain("nice weather"))
    }

    @Test fun costOverridesChangeGating() {
        val b2 = Brain(CardCatalog.default(mapOf("valkyrie" to 9)), clock, actuator, hud)
        b2.layout = testLayout(); b2.setDeck(deckIds(*DECK))
        b2.onVision(VisionReading(clock.nowMs(), true, 5.0, listOf("valkyrie", "fireball", "zap", "hog-rider"), null))
        b2.onTranscript("valkyrie middle", true)
        assertEquals(0, actuator.plans.size)   // 9 > 5 and wait would be ~11 s
    }

    @Test fun reactionTimeIsReportedAndSmall() {
        see("Valkyrie", "Fireball", "Zap", "Hog Rider")
        say("fireball right bridge")
        assertTrue(hud.played()[0].reactionMs <= 5)
        assertTrue(abs(hud.played()[0].waitedMs) == 0L)
    }
}
