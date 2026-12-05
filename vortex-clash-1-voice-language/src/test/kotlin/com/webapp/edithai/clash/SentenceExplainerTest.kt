package com.webapp.edithai.clash

import com.webapp.edithai.clash.core.*
import org.junit.Assert.*
import org.junit.Test

class SentenceExplainerTest {
    private val ex = SentenceExplainer(catalog, deckIds(*DECK))

    @Test fun aCardAndAPlaceAreExplained() {
        val e = ex.explain("hog rider left bridge")
        assertEquals(Explanation.Kind.GAME_COMMAND, e.kind)
        assertNull("nothing needed repairing", e.understoodAs)
        assertTrue(e.lines.single().startsWith("play Hog Rider (4 elixir)"))
        assertTrue(e.lines.single().contains("left"))
        assertTrue(e.lines.single().contains("bridge"))
    }

    @Test fun aMisheardSlotIsRepairedAndShown() {
        val e = ex.explain("a lot two")
        assertEquals("slot two", e.understoodAs)
        assertTrue(e.lines.single().startsWith("play hand slot 2"))
        assertTrue(e.render().contains("understood:  slot two"))
    }

    @Test fun aCardWithNoPlaceSaysItWaitsForOne() {
        val e = ex.explain("fireball")
        assertTrue(e.lines.single().contains("waits for one"))
    }

    @Test fun twoCardsAreTwoLines() {
        val e = ex.explain("zap left then fireball right")
        assertEquals(2, e.lines.size)
        assertTrue(e.lines[0].contains("Zap"))
        assertTrue(e.lines[1].contains("Fireball"))
    }

    @Test fun anAssistantCommandIsNotTreatedAsAGameCommand() {
        val e = ex.explain("pause controller")
        assertEquals(Explanation.Kind.ASSISTANT_COMMAND, e.kind)
        assertTrue(e.lines.single().contains("pause"))
    }

    @Test fun anEnemyTowerIsDescribedAsPlacementNotSelection() {
        val e = ex.explain("fireball enemy left tower")
        val tower = e.lines.first { it.startsWith("tower:") }
        assertTrue(tower, tower.contains("Enemy left Princess Tower"))
        assertTrue("it must be honest that a tower cannot be selected", tower.contains("no way to select a tower"))
    }

    @Test fun aTowerWithoutAnOwnerAsksWhose() {
        val e = ex.explain("fireball left tower")
        assertTrue(e.lines.any { it.startsWith("tower:") && it.contains("whose") })
    }

    @Test fun pickWordsChooseFromTheHand() {
        val e = ex.explain("cheapest card left")
        assertTrue(e.lines.single().contains("cheapest card in your hand"))
    }

    @Test fun nonsenseAndSilenceSayNothingWasRecognised() {
        assertEquals(Explanation.Kind.NOTHING, ex.explain("purple banana submarine").kind)
        assertEquals(Explanation.Kind.NOTHING, ex.explain("   ").kind)
        assertEquals(Explanation.Kind.NOTHING, ex.explain("").kind)
    }

    @Test fun aSoundAlikeSpellingStillFindsTheDeckCard() {
        val e = ex.explain("fyre ball left")
        assertTrue(e.lines.single().contains("Fireball"))
    }

    @Test fun resolveDeckSeparatesKnownAndUnknownNames() {
        val (ids, unknown) = SentenceExplainer.resolveDeck(listOf("Zap", " Hog Rider ", "Not A Card", ""))
        assertEquals(deckIds("Zap", "Hog Rider"), ids)
        assertEquals(listOf("Not A Card"), unknown)
    }

    @Test fun forDeckNamesBuildsAWorkingExplainer() {
        val e = SentenceExplainer.forDeckNames(listOf("Valkyrie")).explain("valkyrie left")
        assertTrue(e.lines.single().contains("Valkyrie"))
    }

    @Test fun renderedTextKeepsTheOriginalSentenceFirst() {
        val text = ex.explain("zap right").render()
        assertTrue(text.startsWith("heard:       zap right"))
        assertTrue(text.contains("  -> "))
    }
}
