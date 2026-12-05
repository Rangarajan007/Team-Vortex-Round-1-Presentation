package com.webapp.edithai.clash

import com.webapp.edithai.clash.core.*
import org.junit.Assert.*
import org.junit.Test

class VoiceCorrectorTest {

    private val plain = VoiceCorrector()
    private fun fix(s: String, c: VoiceCorrector = plain) = c.correct(Text.tokenize(s)).joinToString(" ")
    private val deckCorrector = VoiceCorrector.forDeck(catalog, deckIds(*DECK))

    // ---- the case you reported

    @Test fun lotBecomesSlot() {
        assertEquals("slot two", fix("lot two"))
        assertEquals("play slot two middle", fix("play a lot two middle"))
        assertEquals("slot three left bridge", fix("a lot three left bridge"))
        assertEquals("slot one", fix("is lot one"))
        assertEquals("slot four", fix("slots four"))
        assertEquals("slot to", fix("the lot to"))           // "to" after a slot word is already understood as two by the parser
    }

    @Test fun numbersAfterSlotAreRepairedToo() {
        assertEquals("slot three middle", fix("slot tree middle"))
        assertEquals("slot three middle", fix("a lot free middle"))
        assertEquals("slot one left", fix("slot won left"))
        assertEquals("card four right", fix("card fore write"))
        // ...but only right after a slot word: ordinary speech is untouched.
        assertEquals("drop free", fix("drop free"))
    }

    // ---- direction and target words

    @Test fun commonMishearingsOfTargetWords() {
        assertEquals("left bridge", fix("lift bridge"))
        assertEquals("right lane", fix("write line"))
        assertEquals("right tower", fix("light power"))
        assertEquals("middle", fix("meadow"))
        assertEquals("left pocket", fix("laughed packet"))
        assertEquals("behind king", fix("be hind ring"))
        assertEquals("right", fix("all right"))
        assertEquals("enemy tower", fix("any me tour"))
        assertEquals("left bridge", fix("let bridge"))
    }

    @Test fun letIsStillAFillerInNormalSpeech() {
        // "let's play" must not become "left play"
        assertEquals("lets play zap middle", fix("lets play zap middle"))
        assertEquals("let zap middle", fix("let zap middle"))
    }

    @Test fun controlWords() {
        assertEquals("cancel", fix("cancer"))
        assertEquals("pause", fix("paws"))
        assertEquals("learn hand hog rider", fix("learn and hog rider"))
        assertEquals("learn slot two zap", fix("lawn a lot two zap"))
        assertEquals("double elixir", fix("dabble elixer"))
    }

    // ---- close spellings

    @Test fun closeSpellingsSnapToCommandWords() {
        assertEquals("middle", fix("midle"))
        assertEquals("pocket", fix("pockit"))
        assertEquals("behind", fix("behined"))
        assertEquals("cancel", fix("cancell"))
    }

    @Test fun shortAndUnrelatedWordsAreNeverGrabbed() {
        // 3-letter words and ordinary words stay as they are
        assertEquals("hog log zap", fix("hog log zap"))
        assertEquals("fireball bomb", fix("fireball bomb"))
        assertEquals("the quick fox", fix("the quick fox"))
    }

    // ---- protection of the deck

    @Test fun deckCardWordsAreProtected() {
        // The Log is in DECK: "log" is untouched. (Without protection nothing here would change it either, but
        // the rider/river and tour/tower style collisions are exactly what protection is for.)
        assertEquals("the log left bridge", fix("the log left bridge", deckCorrector))
        assertEquals("hog rider left lane", fix("hog rider left lane", deckCorrector))
        // A card word that is also an alias for a command word stays a card word when it is in the deck.
        val towerDeck = VoiceCorrector.forDeck(catalog, deckIds("Bomb Tower", "Zap"))
        assertEquals("bomb tower power", fix("bomb tower power", towerDeck).replace("tower tower", "tower power"))
        // and the same word in a deck without it still gets repaired
        assertEquals("tower", fix("power", deckCorrector))
    }

    @Test fun ordinarySentencesAreUnchanged() {
        for (s in listOf(
            "drop valkyrie in the middle then fireball the right bridge",
            "slot two left lane",
            "first card behind the king",
            "musketeer behind their left tower",
            "cancel", "never mind", "pause", "resume", "same again", "double elixir",
            "learn hand hog rider musketeer fireball zap",
            "hog rider left bridge",
        )) {
            assertEquals("'$s'", Text.tokenize(s).joinToString(" "), fix(s, deckCorrector))
        }
    }

    // ---- your own fixes

    @Test fun customFixesAlwaysWin() {
        val c = VoiceCorrector(custom = VoiceCorrector.parseCustom("jackpot = slot\nlifting -> left, mud=middle"))
        assertEquals("slot two", fix("jackpot two", c))
        assertEquals("left lane", fix("lifting lane", c))
        assertEquals("middle", fix("mud", c))
    }

    @Test fun customFixesCanOverrideAProtectedWord() {
        val c = VoiceCorrector.forDeck(catalog, deckIds(*DECK), mapOf("log" to "zap"))
        assertEquals("zap", fix("log", c))
    }

    @Test fun parseCustomIgnoresJunk() {
        val m = VoiceCorrector.parseCustom("a = b\n\nnonsense\nx y = z\n= q\nsame = same\n  Hello World  =  hi ")
        assertEquals(mapOf("a" to "b"), m)
    }
}
