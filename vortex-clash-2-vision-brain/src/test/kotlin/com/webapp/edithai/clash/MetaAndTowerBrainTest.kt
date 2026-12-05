package com.webapp.edithai.clash

import com.webapp.edithai.clash.core.*
import org.junit.Assert.*
import org.junit.Test

/** The assistant's own commands, the tower intents, and the command list shown on screen. */
class MetaAndTowerBrainTest {

    private val corrector = VoiceCorrector.forDeck(catalog, deckIds(*DECK))
    private fun toks(s: String) = corrector.correct(Text.tokenize(s))
    private fun meta(s: String) = MetaParser.parse(toks(s))

    // ------------------------------------------------------------------ towers

    private fun tower(s: String) = TowerIntents.parse(toks(s))
    private fun found(s: String) = (tower(s) as TowerParse.Found).intent

    @Test fun everyExampleOnTheScreenIsUnderstood() {
        val brain = Brain(catalog, FakeClock(), RecordingActuator(), RecordingHud()).also { it.setDeck(deckIds(*DECK)) }
        var n = 0
        for (g in CommandGuide.groups) for (e in g.examples) {
            n++
            val tokens = brain.preview(e.say).tokens
            val ok = MetaParser.parse(tokens) != null || brain.preview(e.say).items.isNotEmpty() ||
                TowerIntents.parse(tokens) != TowerParse.None
            assertTrue("not understood: \"${e.say}\"", ok)
        }
        assertTrue(n >= 20)
    }

    @Test fun towerIntentsBecomeScreenPositions() {
        fun tile(i: TowerIntent, spell: Boolean) = ArenaGeometry.resolve(i.toTarget(), spell)!!
        val el = tile(found("enemy left princess tower"), spell = true)
        assertEquals(3.5f, el.col); assertEquals(6.5f, el.row)
        val er = tile(found("enemy right princess tower"), spell = true)
        assertEquals(14.5f, er.col); assertEquals(6.5f, er.row)
        val ek = tile(found("enemy king tower"), spell = true)
        assertEquals(9.0f, ek.col); assertEquals(3.0f, ek.row)
        val fl = tile(found("my left princess tower"), spell = true)
        assertEquals(3.5f, fl.col); assertEquals(25.5f, fl.row)
        val fk = tile(found("my king tower"), spell = true)
        assertEquals(9.0f, fk.col); assertEquals(29.0f, fk.row)
        // a troop cannot be put on the enemy half: it goes to the bridge of that lane and walks on
        val troop = tile(found("enemy left princess tower"), spell = false)
        assertEquals(3.5f, troop.col); assertEquals(17.6f, troop.row)
    }
}
