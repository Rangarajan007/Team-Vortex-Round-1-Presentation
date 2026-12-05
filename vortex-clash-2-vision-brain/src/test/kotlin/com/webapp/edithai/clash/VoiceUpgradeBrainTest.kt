package com.webapp.edithai.clash

import com.webapp.edithai.clash.core.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

/** Card name alone, attack/defend, "cheapest card", "A and B", and English control words. */
class VoiceUpgradeBrainTest {

    // ------------------------------------------------------------------ helpers

    private val corrector = VoiceCorrector.forDeck(catalog, deckIds(*DECK))
    private val parser = parserFor(*DECK)
    private fun items(text: String) = parser.parse(corrector.correct(Text.tokenize(text)))
    private fun play(i: ParsedItem) = i as PlayItem
    private fun named(i: ParsedItem) = ((i as PlayItem).card as CardRef.Named).card.name

    private val clock = FakeClock(1_000)
    private val actuator = RecordingActuator()
    private val hud = RecordingHud()
    private var brain = newBrain()

    private fun newBrain(cfg: BrainConfig = BrainConfig(), random: Random = Random(7), deck: Array<String> = DECK) =
        Brain(catalog, clock, actuator, hud, cfg, random).also { it.layout = testLayout(); it.setDeck(deckIds(*deck)) }

    private fun see(vararg slots: String?, next: String? = null, elixir: Double? = 10.0) {
        val ids = slots.map { n -> n?.let { catalog.findExact(it)!!.id } }
        brain.onVision(VisionReading(clock.nowMs(), true, elixir, ids, next?.let { catalog.findExact(it)!!.id }))
    }
    private fun say(text: String, final: Boolean = true) = brain.onTranscript(text, final)
    private fun advance(ms: Long) { var left = ms; while (left > 0) { val s = minOf(left, 20L); clock.t += s; left -= s; brain.tick() } }
    private fun px(col: Float, row: Float) = testLayout().tileToScreen(col, row)
    private fun hand() = see("Valkyrie", "Fireball", "Zap", "Hog Rider")
    private fun slotOf(card: String) = listOf("Valkyrie", "Fireball", "Zap", "Hog Rider").indexOf(card)

    // ------------------------------------------------------------------ geometry

    @Test fun attackAndDefendGeometry() {
        val troop = ArenaGeometry.resolve(TargetSpec(Horiz.RIGHT, intent = Intent.ATTACK), false)!!
        assertEquals(14.5f, troop.col, 0.01f); assertEquals(17.6f, troop.row, 0.01f); assertNull(troop.note)
        val spell = ArenaGeometry.resolve(TargetSpec(Horiz.RIGHT, intent = Intent.ATTACK), true)!!
        assertEquals(14.5f, spell.col, 0.01f); assertEquals(6.5f, spell.row, 0.01f)
        val towerTroop = ArenaGeometry.resolve(TargetSpec(Horiz.LEFT, Feature.TOWER, Side.ENEMY, intent = Intent.ATTACK), false)!!
        assertEquals(3.5f, towerTroop.col, 0.01f); assertEquals(17.6f, towerTroop.row, 0.01f); assertNull(towerTroop.note)
        val defendTroop = ArenaGeometry.resolve(TargetSpec(Horiz.RIGHT, intent = Intent.DEFEND), false)!!
        assertEquals(12.0f, defendTroop.col, 0.01f); assertEquals(19.5f, defendTroop.row, 0.01f)
        val defendSpell = ArenaGeometry.resolve(TargetSpec(Horiz.RIGHT, intent = Intent.DEFEND), true)!!
        assertEquals(14.5f, defendSpell.col, 0.01f); assertEquals(20.0f, defendSpell.row, 0.01f)
        // no intent: a troop sent to the enemy side still gets the warning
        val plain = ArenaGeometry.resolve(TargetSpec(Horiz.LEFT, Feature.TOWER, Side.ENEMY), false)!!
        assertNotNull(plain.note)
    }

    // ------------------------------------------------------------------ brain: the card name alone

    @Test fun aCardNameAloneSpawnsIt() {
        hand()
        say("valkyrie")
        assertEquals(0, actuator.plans.size)          // a moment for a location to follow
        advance(400)
        assertEquals(1, actuator.plans.size)
        assertEquals(testLayout().slots[0], actuator.plans[0].from)
        assertEquals(px(9f, 21.5f), actuator.plans[0].to)             // middle of your side
    }

    @Test fun attackersGoToTheBridgeAndSpellsToTheEnemyTower() {
        hand()
        say("hog rider"); advance(400)
        assertEquals(px(14.5f, 17.6f), actuator.plans.last().to)       // right bridge (no lane used yet)
        hand()
        say("fireball"); advance(400)
        assertEquals(px(14.5f, 6.5f), actuator.plans.last().to)        // enemy right tower
    }

    @Test fun theUsualLaneIsTheOneYouUsedLast() {
        hand()
        say("valkyrie left lane"); assertEquals(1, actuator.plans.size)
        hand()
        say("hog rider"); advance(400)
        assertEquals(px(3.5f, 17.6f), actuator.plans.last().to)
        hand()
        say("fireball"); advance(400)
        assertEquals(px(3.5f, 6.5f), actuator.plans.last().to)
    }

    @Test fun aLocationInTheNextBreathStillWins() {
        hand()
        say("fireball")
        say("left bridge")
        assertEquals(1, actuator.plans.size)
        assertEquals(px(3.5f, 16f), actuator.plans[0].to)
        advance(2000)
        assertEquals("the card is not played a second time", 1, actuator.plans.size)
    }

    @Test fun aLoneCardInAPartialResultSpawnsToo() {
        hand()
        say("hog rider", final = false)
        advance(1200)
        assertEquals(1, actuator.plans.size)
    }

    @Test fun supportSpellsAndNothingToWaitFor() {
        brain = newBrain(deck = arrayOf("Rage", "Fireball", "Zap", "Hog Rider", "Valkyrie", "Musketeer", "Cannon", "The Log"))
        see("Rage", "Fireball", "Zap", "Hog Rider")
        say("rage"); advance(400)
        assertEquals(px(9f, 21.5f), actuator.plans.last().to)          // not on the enemy tower
    }

    @Test fun waitModeKeepsTheOldBehaviour() {
        brain = newBrain(BrainConfig(bareCardMode = BareCardMode.WAIT_FOR_LOCATION))
        hand()
        say("valkyrie"); advance(3000)
        assertEquals(0, actuator.plans.size)
        say("middle")
        assertEquals(1, actuator.plans.size)
    }

    // ------------------------------------------------------------------ brain: attack, defend, picks, sharing

    @Test fun attackingTheEnemyTower() {
        hand()
        say("hog rider attack left tower")
        assertEquals(px(3.5f, 17.6f), actuator.plans.last().to)
        assertNull(hud.played().last().note)
        hand()
        say("fireball their left tower")
        assertEquals(px(3.5f, 6.5f), actuator.plans.last().to)
        hand()
        say("zap enemy king")
        assertEquals(px(9f, 3f), actuator.plans.last().to)
        hand()
        say("hog rider enemy tower")      // no side said: your usual lane
        assertEquals(px(3.5f, 17.6f), actuator.plans.last().to)
    }

    @Test fun pushWithoutAPlaceUsesYourLane() {
        hand()
        say("hog rider push")
        advance(400)
        assertEquals(px(14.5f, 17.6f), actuator.plans.last().to)
        hand()
        say("valkyrie")
        say("push left")                  // the card first, the intent next
        assertEquals(px(3.5f, 17.6f), actuator.plans.last().to)
    }

    @Test fun defendingPlacesInFrontOfYourTower() {
        hand()
        say("valkyrie defend right")
        assertEquals(px(12f, 19.5f), actuator.plans.last().to)
        hand()
        say("fireball defend left")
        assertEquals(px(3.5f, 20f), actuator.plans.last().to)
    }

    @Test fun cheapestAndPriciestPicks() {
        hand()
        say("cheapest card middle")
        assertEquals(testLayout().slots[slotOf("Zap")], actuator.plans.last().from)
        brain = newBrain()
        see("Valkyrie", "Fireball", "Zap", "Hog Rider", elixir = 3.0)
        say("best card middle")           // the most expensive one you can afford: only Zap (2)
        assertEquals(testLayout().slots[slotOf("Zap")], actuator.plans.last().from)
        brain = newBrain()
        see("Valkyrie", "Fireball", "Zap", "Hog Rider", elixir = 10.0)
        say("best card middle")
        assertEquals(4, hud.played().last().let { catalog.findExact(it.cardName)!!.elixir })
    }

    @Test fun randomAndSpellPicks() {
        see("Valkyrie", "Fireball", "Zap", "Hog Rider", elixir = 2.5)
        say("random card middle")         // only Zap is affordable
        assertEquals("Zap", hud.played().last().cardName)
        brain = newBrain(); hud.events.clear()
        see("Valkyrie", "Fireball", "Zap", "Hog Rider")
        say("any spell right tower")
        assertTrue(hud.played().last().cardName in setOf("Fireball", "Zap"))
        brain = newBrain(); hud.events.clear()
        see("Valkyrie", "Hog Rider", "Musketeer", "Cannon")
        say("any spell middle")
        assertTrue(hud.rejected().any { it.contains("no spell") })
    }

    @Test fun twoPicksNeverChooseTheSameSlot() {
        hand()
        say("cheapest card middle then cheapest card left bridge")
        assertEquals(2, actuator.plans.size)
        assertNotEquals(actuator.plans[0].from, actuator.plans[1].from)
    }

    @Test fun picksNeedAKnownHand() {
        say("cheapest card middle")
        assertTrue(hud.rejected().any { it.contains("can't see your hand") })
        assertEquals(0, actuator.plans.size)
    }

    @Test fun twoCardsToOnePlace() {
        hand()
        say("hog rider and valkyrie right bridge")
        assertEquals(2, actuator.plans.size)
        assertTrue(actuator.plans.all { it.to == px(14.5f, 17.6f) })
        assertEquals(setOf("Hog Rider", "Valkyrie"), hud.played().map { it.cardName }.toSet())
    }

    // ------------------------------------------------------------------ English sentences through the whole brain

    @Test fun englishEndToEnd() {
        hand()
        say("hog rider left bridge")
        assertEquals(px(3.5f, 17.6f), actuator.plans.last().to)
        hand()
        say("fireball attack right tower")
        assertEquals(px(14.5f, 6.5f), actuator.plans.last().to)
        hand()
        say("again")
        assertEquals(3, actuator.plans.size)
        say("cancel")
        assertTrue(hud.events.any { it is HudEvent.Info && it.message.startsWith("nothing to cancel") })
    }

    @Test fun wordByWordPartialsOfASentencePlayExactlyOnce() {
        hand()
        val words = "hog rider right bridge please".split(' ')
        for (n in 1..words.size) { say(words.take(n).joinToString(" "), final = false); advance(60) }
        advance(300)
        say(words.joinToString(" "), final = true)
        advance(1500)
        assertEquals(1, actuator.plans.size)
        assertEquals(px(14.5f, 17.6f), actuator.plans[0].to)
    }

    @Test fun aSlowSpeakerWhoPausesAfterTheCardNameStillGetsTheirPlace() {
        hand()
        say("hog rider", final = false); advance(450)             // paused, but not long enough to count as "just the card"
        say("hog rider left bridge", final = false); advance(300)
        say("hog rider left bridge", final = true)
        advance(1500)
        assertEquals(1, actuator.plans.size)
        assertEquals(px(3.5f, 17.6f), actuator.plans[0].to)
    }

    @Test fun explainShowsTheUsualSpotAndTheLane() {
        hand()
        val e = brain.explain("hog rider")
        assertTrue(e, e.contains("usual spot"))
        val p = brain.explain("push left with hog rider")
        assertTrue(p, p.contains("tile(3.5"))
    }
}
