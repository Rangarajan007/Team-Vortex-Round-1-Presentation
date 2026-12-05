package com.webapp.edithai.clash

import com.webapp.edithai.clash.core.*
import org.junit.Assert.*
import org.junit.Test

class AssemblerTest {

    private fun assembler() = StreamAssembler(parserFor(*DECK))
    private fun names(c: List<Committed>) = c.map { ((it.item as PlayItem).card as CardRef.Named).card.name }

    @Test fun commitsOnlyAfterTheCommandIsCompleteAndStable() {
        val a = assembler()
        assertTrue(a.onPartial("drop valkyrie", 0).isEmpty())
        assertTrue(a.onPartial("drop valkyrie in the middle", 100).isEmpty())
        assertTrue(a.tick(200).isEmpty())          // only 100 ms stable
        val c = a.tick(260)
        assertEquals(listOf("Valkyrie"), names(c))
        assertEquals(100L, c[0].seenAtMs)          // first time it parsed as complete
        assertTrue(c[0].fromPartial)
    }

    @Test fun anAlreadyActedOnCommandIsNotRepeatedByTheFinalResult() {
        val a = assembler()
        a.onPartial("drop valkyrie in the middle", 0)
        assertEquals(1, a.tick(200).size)
        val fin = a.onFinal("drop valkyrie in the middle then fireball the right bridge", 900)
        assertEquals(listOf("Fireball"), names(fin))
        // and the next utterance starts clean
        val next = a.onFinal("zap left tower", 2000)
        assertEquals(listOf("Zap"), names(next))
    }

    @Test fun laterWordsReleaseEarlierCommandsImmediately() {
        val a = assembler()
        val c = a.onPartial("valkyrie middle fireball", 0)
        assertEquals(listOf("Valkyrie"), names(c))   // followed by another word => no stability wait
    }

    @Test fun indefinitePhrasesWaitLonger() {
        val a = assembler()
        a.onPartial("fireball right", 0)
        assertTrue(a.tick(300).isEmpty())
        assertEquals(1, a.tick(430).size)
        val b = assembler()
        b.onPartial("fireball right", 0)
        b.onPartial("fireball right bridge", 300)
        assertEquals(1, b.tick(450).size)             // definite now: 140 ms is enough
    }

    @Test fun incompleteCommandsOnlySurfaceOnFinal() {
        val a = assembler()
        a.onPartial("fireball", 0)
        assertTrue(a.tick(2000).isEmpty())
        val c = a.onFinal("fireball", 2100)
        assertEquals(1, c.size)
        assertNull((c[0].item as PlayItem).target)
    }

    @Test fun learnListsWaitForTheFinalResult() {
        val a = assembler()
        a.onPartial("learn hand hog rider zap", 0)
        assertTrue(a.tick(1000).isEmpty())
        val c = a.onFinal("learn hand hog rider zap fireball musketeer", 1100)
        assertEquals(4, (c[0].item as ControlItem).cards.size)
    }

    @Test fun nonStreamingModeOnlyActsOnFinals() {
        val a = StreamAssembler(parserFor(*DECK), streaming = false)
        a.onPartial("valkyrie middle", 0)
        assertTrue(a.tick(1000).isEmpty())
        assertEquals(1, a.onFinal("valkyrie middle", 1100).size)
    }

    @Test fun aRevisedHypothesisBeforeItIsStableNeverFires() {
        val a = assembler()
        a.onPartial("zap left tower", 0)
        a.onPartial("fireball left tower", 80)       // recogniser changed its mind
        val c = a.tick(260)
        assertEquals(listOf("Fireball"), names(c))
    }
}
