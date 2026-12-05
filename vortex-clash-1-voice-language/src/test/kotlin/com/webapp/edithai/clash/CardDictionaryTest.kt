package com.webapp.edithai.clash

import com.webapp.edithai.clash.core.*
import org.junit.Assert.*
import org.junit.Test

/** Recognising a card name: exact names, sound-alikes, ambiguity and the player's own aliases. */
class CardDictionaryTest {

    private val dict = CardDictionary(CardDictionary.catalog())

    private fun exact(spoken: String): String = (dict.lookup(spoken) as CardLookup.Exact).card.name
    private fun names(l: CardLookup): List<String> = (l as CardLookup.Ambiguous).candidates.map { it.name }

    @Test fun exactNamesAndAliases() {
        assertEquals("Hog Rider", exact("Hog Rider"))
        assertEquals("Hog Rider", exact("hog"))
        assertEquals("P.E.K.K.A", exact("pekka"))
        assertEquals("P.E.K.K.A", exact("P.E.K.K.A"))
        assertEquals("Mega Knight", exact("mega knight"))
        assertEquals("The Log", exact("the log"))
        assertEquals("The Log", exact("log"))
    }

    @Test fun spacesNeverMatter() {
        assertEquals("Lumberjack", exact("lumber jack"))
        assertEquals("Hog Rider", exact("hogrider"))
        assertEquals("Mini P.E.K.K.A", exact("mini pekka"))
    }

    @Test fun knightSoundsLikeNight() {
        assertEquals("Knight", exact("night"))
        assertEquals("Knight", exact("nite"))
        assertEquals("Mega Knight", exact("mega night"))
    }

    @Test fun anExactNameBeatsALongerNameThatContainsIt() {
        assertEquals("Knight", exact("knight"))
        assertEquals("Prince", exact("prince"))
        assertEquals("Princess", exact("princess"))
        assertEquals("Wizard", exact("wizard"))
        assertEquals("Skeletons", exact("skeleton"))
        assertEquals("Goblins", exact("goblin"))
    }

    @Test fun similarNamesStayApart() {
        assertEquals("Ice Wizard", exact("ice wizard"))
        assertEquals("Electro Wizard", exact("electro wizard"))
        assertEquals("Inferno Dragon", exact("inferno dragon"))
        assertEquals("Inferno Tower", exact("inferno"))
        assertEquals("Mega Minion", exact("mega minion"))
        assertEquals("Skeleton Army", exact("skeleton army"))
        assertEquals("Giant Skeleton", exact("giant skeleton"))
    }

    @Test fun aSoundAlikeIsCloseNotExact() {
        val v = dict.lookup("valkery")
        assertTrue(v is CardLookup.Exact || v is CardLookup.Close)
        val l = dict.lookup("valkyre") as CardLookup.Close
        assertEquals("Valkyrie", l.card.name)
        assertTrue(l.score >= 0.78)
    }

    @Test fun twoCardsThatSoundAlikeAreAskedAbout() {
        // "royal goat" is one letter away from both Royal Ghost and Royal Giant
        val l = dict.lookup("royal goat")
        assertTrue(l.toString(), l is CardLookup.Ambiguous)
        assertEquals(listOf("Royal Ghost", "Royal Giant"), names(l))
        assertTrue(dict.lookup("spirit") is CardLookup.Ambiguous)
    }

    @Test fun halfANameIsAmbiguousWhenSeveralCardsShareIt() {
        assertEquals(listOf("Mega Knight", "Mega Minion"), names(dict.lookup("mega")))
        assertTrue(names(dict.lookup("ice")).containsAll(listOf("Ice Spirit", "Ice Golem", "Ice Wizard")))
        assertTrue(names(dict.lookup("royal")).size >= 3)
        assertTrue(names(dict.lookup("electro")).size >= 3)
        assertTrue(names(dict.lookup("mega")).size <= 4)
    }

    @Test fun halfANameIsCloseWhenOnlyOneCardHasIt() {
        val l = dict.lookup("dark") as CardLookup.Close
        assertEquals("Dark Prince", l.card.name)
    }

    @Test fun theDeckBreaksATieOnlyWhenExactlyOneCandidateIsInIt() {
        val d = CardDictionary(CardDictionary.catalog())
        d.deckIds = setOf("mega-knight", "fireball")
        assertEquals("Mega Knight", (d.lookup("mega") as CardLookup.Close).card.name)
        d.deckIds = setOf("mega-knight", "mega-minion")
        assertTrue(d.lookup("mega") is CardLookup.Ambiguous)
        d.deckIds = emptySet()
        assertTrue(d.lookup("mega") is CardLookup.Ambiguous)
    }

    @Test fun unknownWordsAreUnknown() {
        assertTrue(dict.lookup("banana split") is CardLookup.Unknown)
        assertTrue(dict.lookup("") is CardLookup.Unknown)
        assertTrue(dict.lookup("hi") is CardLookup.Unknown)
        assertTrue(dict.lookup("left bridge") is CardLookup.Unknown)
    }

    @Test fun aLookupIsOnlyAnAnswerAndChangesNothing() {
        val a = dict.lookup("mega knight")
        val b = dict.lookup("mega knight")
        assertEquals(a, b)
    }

    @Test fun theYouTypedAliasesWork() {
        val parsed = CardAliases.parse("""
            mega knight = big boy, mk
            # a comment
            hog rider = pig
            nonsense card = x
            fireball
        """.trimIndent())
        assertEquals(listOf("big boy", "mk"), parsed.aliases["mega-knight"])
        assertEquals(listOf("pig"), parsed.aliases["hog-rider"])
        assertEquals(2, parsed.problems.size)
        val d = CardDictionary(CardDictionary.catalog(extraAliases = parsed.aliases))
        assertEquals("Mega Knight", (d.lookup("big boy") as CardLookup.Exact).card.name)
        assertEquals("Hog Rider", (d.lookup("pig") as CardLookup.Exact).card.name)
        // and the game parser, which uses the same catalog, understands them too
        val cat = CardDictionary.catalog(extraAliases = parsed.aliases)
        val m = CardMatcher(cat).matchAt(listOf("big", "boy"), 0)
        assertEquals("Mega Knight", m?.card?.name)
    }

    @Test fun everyCardCanBeFoundByItsOwnName() {
        for (c in CardData.defaults) {
            val l = dict.lookup(c.name)
            val ok = (l as? CardLookup.Exact)?.card?.id == c.id
            assertTrue("${c.name} -> $l", ok)
        }
    }

    @Test fun aLooseCardMatchNeverSwallowsAPlaceWord() {
        val m = CardMatcher(catalog).also {
            it.deckIds = deckIds("Knight", "Mega Knight", "Fireball", "Hog Rider").toSet()
            it.reservedWords = TargetVocab.allWords
        }
        // "mega right" must not become one card name: "right" belongs to "right bridge"
        val hit = m.matchAt(listOf("mega", "right", "bridge"), 0)
        assertTrue(hit == null || hit.tokenCount == 1)
        // the full name still matches
        assertEquals("Mega Knight", m.matchAt(listOf("mega", "knight", "right", "bridge"), 0)?.card?.name)
    }
}
