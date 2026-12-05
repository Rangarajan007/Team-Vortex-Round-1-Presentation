package com.webapp.edithai.clash

import com.webapp.edithai.clash.core.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

/** Card name alone, attack/defend, "cheapest card", "A and B", and English control words. */
class VoiceUpgradeTest {

    // ------------------------------------------------------------------ helpers

    private val corrector = VoiceCorrector.forDeck(catalog, deckIds(*DECK))
    private val parser = parserFor(*DECK)
    private fun items(text: String) = parser.parse(corrector.correct(Text.tokenize(text)))
    private fun play(i: ParsedItem) = i as PlayItem
    private fun named(i: ParsedItem) = ((i as PlayItem).card as CardRef.Named).card.name
    private fun slotOf(card: String) = listOf("Valkyrie", "Fireball", "Zap", "Hog Rider").indexOf(card)

    // ------------------------------------------------------------------ parser: attack, defend, picks, sharing

    @Test fun attackAndDefendWords() {
        val a = play(items("hog rider attack left tower")[0]).target!!
        assertEquals(Intent.ATTACK, a.intent); assertEquals(Horiz.LEFT, a.horiz); assertEquals(Feature.TOWER, a.feature)
        val p = items("push right")
        assertEquals(1, p.size)
        assertEquals(Intent.ATTACK, (p[0] as OrphanTarget).target.intent)
        val d = play(items("musketeer defend left")[0]).target!!
        assertEquals(Intent.DEFEND, d.intent); assertEquals(Horiz.LEFT, d.horiz)
        val e = play(items("fireball their king")[0]).target!!
        assertEquals(Side.ENEMY, e.side); assertEquals(Feature.KING, e.feature)
    }

    @Test fun princessTowerIsATowerNotACard() {
        val i = items("fireball left princess tower")
        assertEquals(1, i.size)
        assertEquals("Fireball", named(i[0]))
        assertEquals(TargetSpec(Horiz.LEFT, Feature.TOWER), play(i[0]).target)
        assertEquals(TargetSpec(Horiz.RIGHT, Feature.TOWER), play(items("fireball right crown tower")[0]).target)
    }

    @Test fun pickPhrases() {
        fun pick(s: String) = (play(items(s)[0]).card as CardRef.Pick).kind
        assertEquals(PickKind.CHEAPEST, pick("cheapest card right bridge"))
        assertEquals(PickKind.CHEAPEST, pick("cheap card middle"))
        assertEquals(PickKind.PRICIEST, pick("best card middle"))
        assertEquals(PickKind.PRICIEST, pick("most expensive card left lane".replace("most ", "")))
        assertEquals(PickKind.RANDOM, pick("random card"))
        assertEquals(PickKind.RANDOM, pick("any card left bridge"))
        assertEquals(PickKind.SPELL, pick("any spell right tower"))
        // ordinary words never play a card on their own
        assertEquals(0, items("that was the best").size)
        assertEquals(0, items("cheap").size)
    }

    @Test fun cardsJoinedByAndShareTheLocation() {
        val i = items("hog rider and musketeer right bridge")
        assertEquals(2, i.size)
        assertEquals(listOf("Hog Rider", "Musketeer"), i.map { named(it) })
        assertTrue(i.all { play(it).target == TargetSpec(Horiz.RIGHT, Feature.BRIDGE) })
        // the location first works too
        val j = items("right bridge hog rider and musketeer")
        assertEquals(2, j.size)
        assertTrue(j.all { play(it).target == TargetSpec(Horiz.RIGHT, Feature.BRIDGE) })
        // "then" does not share: the first one has no location of its own
        val k = items("hog rider then musketeer right bridge")
        assertNull(play(k[0]).target)
        assertNotNull(play(k[1]).target)
        // each with its own location stays separate
        val m = items("hog rider left bridge and musketeer right bridge")
        assertEquals(Horiz.LEFT, play(m[0]).target!!.horiz)
        assertEquals(Horiz.RIGHT, play(m[1]).target!!.horiz)
    }

    @Test fun numberBeforeCardWord() {
        assertEquals(CardRef.Slot(1), play(items("two card middle")[0]).card)
        assertEquals(CardRef.Slot(3), play(items("four card left lane")[0]).card)
    }

    // ------------------------------------------------------------------ control words

    @Test fun englishControlWords() {
        fun kind(s: String) = (items(s)[0] as ControlItem).kind
        assertEquals(ControlKind.CANCEL, kind("cancel"))
        assertEquals(ControlKind.CANCEL, kind("never mind"))
        assertEquals(ControlKind.PAUSE, kind("pause"))
        assertEquals(ControlKind.RESUME, kind("resume"))
        assertEquals(ControlKind.RESUME, kind("continue"))
        assertEquals(ControlKind.REPEAT, kind("again"))
        assertEquals(ControlKind.REPEAT, kind("one more"))
        assertEquals(ControlKind.REPEAT, kind("do it again"))
    }

    @Test fun stopIsNotACancelAlias() {
        // "stop" now belongs to "stop listening"; it must not silently cancel queued plays
        assertEquals(listOf("stop"), corrector.correct(listOf("stop")))
    }

    @Test fun mishearingsOfTheNewWords() {
        assertEquals("push right", corrector.correct(Text.tokenize("bush right")).joinToString(" "))
        assertEquals("attack left tower", corrector.correct(Text.tokenize("attack left power")).joinToString(" "))
    }

    // ------------------------------------------------------------------ assembler: a lone card name

    @Test fun aLoneCardIsReleasedAfterAPause() {
        val a = StreamAssembler(parser, bareCardMs = 600)
        a.corrector = corrector
        assertTrue(a.onPartial("hog rider", 0).isEmpty())
        assertTrue(a.tick(300).isEmpty())
        val out = a.tick(700)
        assertEquals(1, out.size)
        assertNull((out[0].item as PlayItem).target)
        // while the words are still changing it is held back
        val b = StreamAssembler(parser, bareCardMs = 600).also { it.corrector = corrector }
        b.onPartial("hog", 0); b.onPartial("hog rider", 500)
        assertTrue(b.tick(900).isEmpty())
        // and it is released at once when another command follows it
        val c = StreamAssembler(parser, bareCardMs = 600).also { it.corrector = corrector }
        val two = c.onPartial("hog rider then musketeer right bridge", 0)
        assertEquals(1, two.size)   // the first card is released as soon as another command follows it...
        assertNull((two[0].item as PlayItem).target)
        assertEquals(1, c.tick(1000).size)   // ...the last one once its words settle
        // switched off: never released from a partial
        val off = StreamAssembler(parser).also { it.corrector = corrector }
        off.onPartial("hog rider", 0)
        assertTrue(off.tick(5000).isEmpty())
    }

    // ------------------------------------------------------------------ the Smart word list

    @Test fun smartListKnowsTheNewWords() {
        val r = VoiceGrammar.build(catalog, deckIds(*DECK), null)
        for (w in listOf("push", "defend", "attack", "cheapest", "random", "select", "listening")) {
            assertTrue("missing '$w'", w in r.phrases)
        }
        assertTrue("attack left tower" in r.phrases)
        assertTrue(r.phrases.any { it == "hog rider attack left tower" })
        // words the model's dictionary does not have are dropped instead of upsetting the recogniser
        val dict = setOf("push", "left", "right", "hog", "rider", "bridge", "attack", "tower", "the", "valkyrie", "fireball", "zap")
        val withDict = VoiceGrammar.build(catalog, deckIds(*DECK), dict)
        assertFalse("select" in withDict.phrases)
        assertTrue("push" in withDict.phrases)
    }
}
