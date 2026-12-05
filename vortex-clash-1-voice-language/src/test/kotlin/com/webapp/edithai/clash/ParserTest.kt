package com.webapp.edithai.clash

import com.webapp.edithai.clash.core.*
import org.junit.Assert.*
import org.junit.Test

class ParserTest {

    private fun play(item: ParsedItem) = item as PlayItem
    private fun named(item: ParsedItem) = (play(item).card as CardRef.Named).card.name

    @Test fun scenarioFromTheBrief() {
        val items = parse("Drop Valkyrie in the middle, then Fireball the right bridge.", *DECK)
        assertEquals(2, items.size)
        assertEquals("Valkyrie", named(items[0]))
        assertEquals(TargetSpec(Horiz.CENTER, Feature.MIDDLE), play(items[0]).target)
        assertEquals("Fireball", named(items[1]))
        assertEquals(TargetSpec(Horiz.RIGHT, Feature.BRIDGE), play(items[1]).target)
    }

    @Test fun toleratesMishearingBecauseTheDeckIsKnown() {
        for (said in listOf("valkerie", "valkery", "val kyrie", "valkyri", "balkyrie", "walkyrie")) {
            val items = parse("$said middle", *DECK)
            assertEquals("'$said'", 1, items.size)
            assertEquals("'$said'", "Valkyrie", named(items[0]))
        }
        assertEquals("Hog Rider", named(parse("hog left lane", *DECK)[0]))
        assertEquals("Hog Rider", named(parse("hog rider left lane", *DECK)[0]))
        assertEquals("Ice Spirit", named(parse("ice spirit right pocket", *DECK)[0]))
        assertEquals("The Log", named(parse("log left bridge", *DECK)[0]))
    }

    @Test fun cardsOutsideTheDeckNeedAStricterMatch() {
        // Not in this deck: exact name still works, sloppy mishearing is ignored.
        assertEquals("Golem", named(parse("golem middle", *DECK)[0]))
        assertTrue(parse("goalem middle", *DECK).isEmpty() || named(parse("goalem middle", *DECK)[0]) == "Golem")
    }

    @Test fun lookAlikeWordsDoNotBecomeDeckCards() {
        // Same consonant skeleton as "hog rider", but clearly different words.
        for (w in listOf("creator", "greater", "hardware", "criteria")) {
            assertTrue("'$w'", parse("$w middle", *DECK).none { it is PlayItem })
        }
        // Common nicknames and plausible mishearings still work.
        assertEquals("Hog Rider", named(parse("hog middle", *DECK)[0]))
    }

    @Test fun ordinaryChatterIsIgnored() {
        assertTrue(parse("what a great game that was", *DECK).isEmpty())
        assertTrue(parse("hey edith how are you doing today", *DECK).isEmpty())
    }

    @Test fun slotReferences() {
        val a = play(parse("play slot two left lane", *DECK)[0])
        assertEquals(CardRef.Slot(1), a.card)
        assertEquals(TargetSpec(Horiz.LEFT, Feature.LANE), a.target)
        val b = play(parse("first card behind the king", *DECK)[0])
        assertEquals(CardRef.Slot(0), b.card)
        assertEquals(Feature.KING, b.target!!.feature)
        assertEquals(Depth.BEHIND, b.target!!.depth)
        assertEquals(CardRef.Slot(3), play(parse("card four middle", *DECK)[0]).card)
        assertEquals(CardRef.Slot(1), play(parse("slot to middle", *DECK)[0]).card)
    }

    @Test fun targetPhrases() {
        fun t(s: String) = play(parse("fireball $s", *DECK)[0]).target!!
        assertEquals(TargetSpec(Horiz.LEFT, Feature.TOWER, Side.ENEMY), t("enemy left tower"))
        assertEquals(TargetSpec(Horiz.RIGHT, Feature.TOWER, Side.ENEMY), t("their right tower"))
        assertEquals(TargetSpec(null, Feature.KING, Side.ENEMY), t("the enemy king"))
        assertEquals(TargetSpec(Horiz.LEFT, Feature.TOWER, null, Depth.BEHIND), t("behind the left tower"))
        assertEquals(TargetSpec(Horiz.LEFT, Feature.POCKET), t("on the left pocket"))
        assertEquals(TargetSpec(Horiz.CENTER, Feature.RIVER), t("center river"))
        assertEquals(TargetSpec(Horiz.RIGHT, null), t("right"))
        assertEquals(TargetSpec(Horiz.RIGHT, Feature.BRIDGE), t("write bridge"))
    }

    @Test fun commandWithoutLocationIsIncomplete() {
        val p = play(parse("fireball", *DECK)[0])
        assertNull(p.target)
    }

    @Test fun locationOnlyIsAnOrphan() {
        val items = parse("right bridge", *DECK)
        assertEquals(1, items.size)
        assertTrue(items[0] is OrphanTarget)
    }

    @Test fun locationBeforeTheCardBindsToIt() {
        val items = parse("on the left lane drop hog rider", *DECK)
        assertEquals(1, items.size)
        assertEquals("Hog Rider", named(items[0]))
        assertEquals(TargetSpec(Horiz.LEFT, Feature.LANE), play(items[0]).target)
    }

    @Test fun chainWithoutConnectorWords() {
        val items = parse("hog left lane musketeer right pocket zap right bridge", *DECK)
        assertEquals(listOf("Hog Rider", "Musketeer", "Zap"), items.map { named(it) })
        assertEquals(Feature.POCKET, play(items[1]).target!!.feature)
    }

    @Test fun controlCommands() {
        assertEquals(ControlKind.CANCEL, (parse("cancel", *DECK)[0] as ControlItem).kind)
        assertEquals(ControlKind.CANCEL, (parse("never mind", *DECK)[0] as ControlItem).kind)
        assertEquals(ControlKind.PAUSE, (parse("pause", *DECK)[0] as ControlItem).kind)
        assertEquals(ControlKind.RESUME, (parse("resume", *DECK)[0] as ControlItem).kind)
        assertEquals(ControlKind.REPEAT, (parse("same again", *DECK)[0] as ControlItem).kind)
        val r = parse("double elixir", *DECK)[0] as ControlItem
        assertEquals(ControlKind.RATE, r.kind); assertEquals(2, r.rate)
        val l = parse("learn hand hog rider musketeer fireball zap", *DECK)[0] as ControlItem
        assertEquals(ControlKind.LEARN, l.kind)
        assertEquals(listOf("Hog Rider", "Musketeer", "Fireball", "Zap"), l.cards.map { it.name })
        assertTrue(l.requiresFinal)
    }

    @Test fun tokenEndsLetTheAssemblerConsumeWords() {
        val tokens = Text.tokenize("drop valkyrie in the middle then fireball the right bridge")
        val items = parserFor(*DECK).parse(tokens)
        assertEquals(tokens.indexOf("middle"), items[0].endToken)
        assertEquals(tokens.lastIndex, items[1].endToken)
        // Parsing from an offset skips what was already acted on.
        val rest = parserFor(*DECK).parse(tokens, items[0].endToken + 1)
        assertEquals(1, rest.size)
        assertEquals("Fireball", named(rest[0]))
    }

    @Test fun textHelpers() {
        assertEquals(listOf("mini", "pekka"), Text.tokenize("Mini P.E.K.K.A."))
        assertEquals(listOf("three", "musketeers"), Text.tokenize("3 Musketeers"))
        assertEquals(Text.phoneticKey("valkyrie"), Text.phoneticKey("valkerie"))
        assertEquals(1, Text.levenshtein("zap", "zip"))
    }

    @Test fun catalogLookups() {
        assertEquals("pekka", catalog.findExact("P.E.K.K.A")!!.id)
        assertEquals("mini-pekka", catalog.findExact("mini pekka")!!.id)
        assertEquals("x-bow", catalog.findExact("xbow")!!.id)
        assertNull(catalog.findExact("not a card"))
        assertEquals(124, catalog.all.size)
        assertEquals(4, CardCatalog.default(mapOf("valkyrie" to 4)).byId("valkyrie")!!.elixir)
        assertEquals(9, CardCatalog.default(mapOf("valkyrie" to 9)).byId("valkyrie")!!.elixir)
        assertTrue(catalog.byId("miner")!!.isSpellLike)
        assertTrue(catalog.byId("goblin-barrel")!!.isSpellLike)
        assertFalse(catalog.byId("valkyrie")!!.isSpellLike)
    }
}
