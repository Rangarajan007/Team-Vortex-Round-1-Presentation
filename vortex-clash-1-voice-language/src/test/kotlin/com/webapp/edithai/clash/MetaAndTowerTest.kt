package com.webapp.edithai.clash

import com.webapp.edithai.clash.core.*
import org.junit.Assert.*
import org.junit.Test

/** The assistant's own commands, the tower intents, and the command list shown on screen. */
class MetaAndTowerTest {

    private val corrector = VoiceCorrector.forDeck(catalog, deckIds(*DECK))
    private fun toks(s: String) = corrector.correct(Text.tokenize(s))
    private fun meta(s: String) = MetaParser.parse(toks(s))

    // ------------------------------------------------------------------ the nine commands

    @Test fun startAndStopListening() {
        assertEquals(MetaCommand.StartListening, meta("Start listening"))
        assertEquals(MetaCommand.StartListening, meta("please start listening"))
        assertEquals(MetaCommand.StopListening, meta("Stop listening"))
        assertEquals(MetaCommand.StopListening, meta("stop listening now"))
    }

    @Test fun pauseAndResumeTheController() {
        assertEquals(MetaCommand.PauseController, meta("Pause controller"))
        assertEquals(MetaCommand.PauseController, meta("pause the controller"))
        assertEquals(MetaCommand.ResumeController, meta("Resume controller"))
        assertEquals(MetaCommand.ResumeController, meta("resume"))
    }

    @Test fun showRepeatAndCancel() {
        assertEquals(MetaCommand.ShowCommands, meta("Show available commands"))
        assertEquals(MetaCommand.ShowCommands, meta("show commands"))
        assertEquals(MetaCommand.ShowCommands, meta("show me the available commands"))
        assertEquals(MetaCommand.ShowCommands, meta("what can I say"))
        assertEquals(MetaCommand.ShowCommands, meta("help"))
        assertEquals(MetaCommand.RepeatLast, meta("Repeat last command"))
        assertEquals(MetaCommand.RepeatLast, meta("repeat that"))
        assertEquals(MetaCommand.CancelCommand, meta("Cancel command"))
        assertEquals(MetaCommand.CancelCommand, meta("never mind"))
    }

    @Test fun selectKeepsTheWordsAfterIt() {
        assertEquals(MetaCommand.Select(listOf("knight")), meta("Select Knight"))
        assertEquals(MetaCommand.Select(listOf("mega", "knight")), meta("Select Mega Knight"))
        assertEquals(MetaCommand.Select(listOf("slot", "two")), meta("select slot two"))
        assertEquals(MetaCommand.Select(emptyList()), meta("select"))
    }

    @Test fun commonMishearingsStillWork() {
        assertEquals(MetaCommand.StopListening, meta("stop listing"))
        assertEquals(MetaCommand.StartListening, meta("start lessening"))
        assertEquals(MetaCommand.ShowCommands, meta("show available comments"))
        assertEquals(MetaCommand.PauseController, meta("paws controller"))
        assertEquals(MetaCommand.CancelCommand, meta("council command"))
    }

    @Test fun gameSentencesAreNotMistakenForCommands() {
        assertNull(meta("hog rider left bridge"))
        assertNull(meta("hog rider again"))
        assertNull(meta("fireball and then cancel the log"))
        assertNull(meta("stop"))                 // a bare "stop" is not "stop listening"
        assertNull(meta("listen"))
        assertNull(meta("valkyrie middle"))
        assertNull(meta(""))
    }

    @Test fun yesNoAndChoices() {
        assertEquals(MetaCommand.Yes, meta("yes"))
        assertEquals(MetaCommand.No, meta("no"))
        assertEquals(MetaCommand.Choose(0), meta("the first one"))
        assertEquals(MetaCommand.Choose(1), meta("second"))
        assertEquals(MetaCommand.Choose(1), meta("number two"))
    }

    @Test fun halfFinishedMetaSentencesAreHeldBack() {
        for (s in listOf("select", "select knight", "stop", "stop listening", "pause", "cancel", "show", "repeat", "start")) {
            assertTrue(s, MetaParser.holdsPartial(toks(s)))
        }
        for (s in listOf("hog rider", "knight", "fireball right", "slot two", "valkyrie middle")) {
            assertFalse(s, MetaParser.holdsPartial(toks(s)))
        }
    }

    @Test fun slotPhrases() {
        assertEquals(1, MetaParser.slotIndex(listOf("slot", "two")))
        assertEquals(0, MetaParser.slotIndex(listOf("first", "card")))
        assertEquals(3, MetaParser.slotIndex(listOf("fourth")))
        assertNull(MetaParser.slotIndex(listOf("knight")))
        assertNull(MetaParser.slotIndex(listOf("two")))
    }

    // ------------------------------------------------------------------ towers

    private fun tower(s: String) = TowerIntents.parse(toks(s))
    private fun found(s: String) = (tower(s) as TowerParse.Found).intent

    @Test fun enemyTowers() {
        assertEquals(TowerIntent(TowerOwner.ENEMY, TowerKind.LEFT_PRINCESS), found("enemy left princess tower").copy(ownerWasImplied = false))
        assertEquals(TowerKind.RIGHT_PRINCESS, found("enemy right princess tower").tower)
        assertEquals(TowerKind.RIGHT_PRINCESS, found("their right tower").tower)
        assertEquals(TowerOwner.ENEMY, found("enemy king tower").owner)
        assertEquals(TowerKind.KING, found("enemy king tower").tower)
        assertEquals(TowerKind.KING, found("their king").tower)
    }

    @Test fun friendlyTowers() {
        val l = found("my left princess tower")
        assertEquals(TowerOwner.FRIENDLY, l.owner); assertEquals(TowerKind.LEFT_PRINCESS, l.tower)
        assertEquals(TowerOwner.FRIENDLY, found("our right tower").owner)
        val k = found("my king tower")
        assertEquals(TowerOwner.FRIENDLY, k.owner); assertEquals(TowerKind.KING, k.tower)
    }

    @Test fun attackAndDefendImplyWhoseTower() {
        val a = found("attack left tower")
        assertEquals(TowerOwner.ENEMY, a.owner); assertTrue(a.ownerWasImplied)
        assertEquals(TowerOwner.FRIENDLY, found("defend right tower").owner)
    }

    @Test fun aTowerWithNoOwnerIsAskedAbout() {
        assertEquals(TowerParse.NeedsOwner(TowerKind.LEFT_PRINCESS), tower("left princess tower"))
        assertEquals(TowerParse.NeedsOwner(TowerKind.RIGHT_PRINCESS), tower("right tower"))
    }

    @Test fun noTowerMeansNone() {
        assertEquals(TowerParse.None, tower("hog rider left bridge"))
        assertEquals(TowerParse.None, tower("valkyrie middle"))
        assertEquals(TowerParse.None, tower("princess"))      // the Princess card is not a tower
    }

    @Test fun theLabelsAreReadable() {
        assertEquals("Enemy left Princess Tower", found("enemy left princess tower").label)
        assertEquals("Enemy King Tower", found("enemy king tower").label)
        assertEquals("Your right Princess Tower", found("my right tower").label)
    }
}
