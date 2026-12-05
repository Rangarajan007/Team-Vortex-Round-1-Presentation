package com.webapp.edithai.clash

import com.webapp.edithai.clash.core.*
import org.junit.Assert.*
import org.junit.Test

class GrammarTest {
    private val deck = deckIds(*DECK)

    @Test fun grammarHasEveryCommandWordAndEveryDeckWord() {
        val g = VoiceGrammar.build(catalog, deck)
        val words = g.phrases.filter { ' ' !in it }.toSet()
        for (w in listOf("slot", "left", "right", "middle", "bridge", "tower", "king", "lane", "pocket", "cancel", "pause",
            "resume", "again", "learn", "hand", "elixir", "double", "then", "drop", "play", "one", "two", "three", "four")) {
            assertTrue("missing '$w'", w in words)
        }
        for (w in listOf("valkyrie", "fireball", "zap", "hog", "rider", "musketeer", "ice", "spirit", "cannon", "the", "log")) {
            assertTrue("missing deck word '$w'", w in words)
        }
        assertTrue("[unk]" in g.phrases)
        assertTrue(g.missingCardWords.isEmpty())   // no dictionary given -> nothing is reported missing
    }

    @Test fun grammarHasCommandShapedPhrases() {
        val g = VoiceGrammar.build(catalog, deck).phrases
        assertTrue("hog rider left bridge" in g)
        assertTrue("slot two middle" in g)
        assertTrue("learn hand valkyrie fireball zap hog rider" in g)
        assertTrue("learn slot two musketeer" in g)
    }

    @Test fun jsonIsValidAndEscaped() {
        val j = VoiceGrammar.build(catalog, deck).toJson()
        assertTrue(j.startsWith("[\"") && j.endsWith("\"]"))
        assertFalse(j.contains("\n"))
        assertEquals(j.count { it == '[' }, 2)   // the outer bracket plus "[unk]"
    }

    @Test fun cardWordsMissingFromTheModelGetSoundAlikeStandIns() {
        // A dictionary that has the command words and most card words, but not "valkyrie".
        val dict = HashSet<String>()
        dict += VoiceGrammar.build(catalog, deck).phrases.flatMap { it.split(' ') }.filter { it != "[unk]" && it != "valkyrie" }
        dict += listOf("valkyries", "valley", "walker", "volcano", "balkan", "colorful", "valerie")
        val g = VoiceGrammar.build(catalog, deck, dict)
        assertEquals(listOf("valkyrie"), g.missingCardWords)
        assertTrue("no stand-ins found", g.standIns.isNotEmpty())
        assertTrue(g.standIns.any { it == "valerie" || it == "valkyries" })
        for (s in g.standIns) assertTrue(s in dict)
        assertTrue("valkyrie" !in g.phrases.filter { ' ' !in it })   // not forced in as a single word if the model lacks it
    }

    @Test fun parsesKaldiWordsFile() {
        val txt = "<eps> 0\n!SIL 1\n[unk] 2\nslot 3\nleft 4\nvalkyrie 5\n#0 6\n"
        val w = VoiceGrammar.parseWordsTxt(txt)
        assertEquals(setOf("[unk]", "slot", "left", "valkyrie"), w)
    }

    @Test fun soundAlikesAreRankedAndBounded() {
        val dict = setOf("valkyries", "valley", "walker", "balkan", "tear", "zebra")
        val s = VoiceGrammar.soundAlikes("valkyrie", dict, 2)
        assertTrue(s.size <= 2)
        // "walker" has the same consonant skeleton as valkyrie, "valkyries" the same letters: both are good stand-ins.
        assertEquals(setOf("walker", "valkyries"), s.toSet())
        assertTrue("zebra" !in s && "tear" !in s)
    }
}
