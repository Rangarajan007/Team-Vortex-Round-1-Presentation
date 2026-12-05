package com.webapp.edithai.clash

import com.webapp.edithai.clash.demo.DEFAULT_DECK
import com.webapp.edithai.clash.demo.runDemo
import org.junit.Assert.*
import org.junit.Test
import java.io.BufferedReader
import java.io.StringReader

class LanguageDemoTest {
    private fun run(vararg args: String, stdin: String = ""): Pair<Int, String> {
        val out = StringBuilder()
        val code = runDemo(args.toList(), BufferedReader(StringReader(stdin)), out)
        return code to out.toString()
    }

    @Test fun oneSentenceOnTheCommandLineIsExplainedAndTheProgramExits() {
        val (code, text) = run("hog rider left bridge")
        assertEquals(0, code)
        assertTrue(text, text.contains("play Hog Rider"))
    }

    @Test fun severalSentencesAreExplainedInOrder() {
        val (_, text) = run("zap left", "fireball right")
        assertTrue(text.indexOf("Zap") in 0 until text.indexOf("Fireball"))
    }

    @Test fun typedSentencesAreExplainedUntilAnEmptyLine() {
        val (code, text) = run(stdin = "zap left\nvalkyrie right\n\nshould not be read\n")
        assertEquals(0, code)
        assertTrue(text.contains("Zap"))
        assertTrue(text.contains("Valkyrie"))
        assertFalse(text.contains("should not be read"))
    }

    @Test fun anEndOfInputEndsTheSession() {
        val (code, _) = run(stdin = "")
        assertEquals(0, code)
    }

    @Test fun aCustomDeckChangesWhatIsUnderstood() {
        val (_, text) = run("--deck", "Golem,Zap", "golem left")
        assertTrue(text, text.contains("play Golem"))
    }

    @Test fun cardsThatDoNotExistInTheDeckListAreReportedNotCrashed() {
        val (code, text) = run("--deck", "Zap,Not A Card", "zap left")
        assertEquals(0, code)
        assertTrue(text.contains("not in the card catalog (ignored): Not A Card"))
    }

    @Test fun anUnknownOptionIsAUsageError() {
        val (code, text) = run("--nope")
        assertEquals(2, code)
        assertTrue(text.contains("--help"))
    }

    @Test fun helpListsTheModes() {
        val (code, text) = run("--help")
        assertEquals(0, code)
        for (flag in listOf("--mic", "--download", "--doctor", "--deck")) assertTrue(flag, text.contains(flag))
    }

    @Test fun theDefaultDeckIsEightRealCards() {
        assertEquals(8, DEFAULT_DECK.size)
        assertTrue(DEFAULT_DECK.all { catalog.findExact(it) != null })
    }
}
