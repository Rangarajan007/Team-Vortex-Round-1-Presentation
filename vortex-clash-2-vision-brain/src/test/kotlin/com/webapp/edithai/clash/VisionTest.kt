package com.webapp.edithai.clash

import com.webapp.edithai.clash.core.*
import com.webapp.edithai.clash.vision.*
import org.junit.Assert.*
import org.junit.Test
import java.util.Random
import kotlin.math.abs

class VisionTest {

    private val lay = testLayout()

    // ------------------------------------------------------------ elixir bar

    private fun barFrame(fraction: Double, dividers: Boolean = true): IntArrayFrame {
        val f = IntArrayFrame(1080, 2400)
        f.fillRect(0, 0, 1080, 2400, 0xFF808080.toInt())
        val y = lay.elixirLeft.y.toInt()
        val x0 = lay.elixirLeft.x.toInt()
        val x1 = lay.elixirRight.x.toInt()
        val fillEnd = x0 + ((x1 - x0) * fraction).toInt()
        f.fillRect(x0, y - 8, x1, y + 8, 0xFF3A1B5C.toInt())          // empty: dark purple
        f.fillRect(x0, y - 8, fillEnd, y + 8, 0xFFE040C8.toInt())     // fill: bright magenta
        if (dividers) for (s in 1..9) {
            val dx = x0 + (x1 - x0) * s / 10
            f.fillRect(dx - 1, y - 8, dx + 1, y + 8, 0xFF1A0A2A.toInt())
        }
        return f
    }

    @Test fun readsTheElixirBarWithinAFewHundredthsOfAnElixir() {
        val reader = ElixirReader()
        for (frac in listOf(0.04, 0.2, 0.35, 0.5, 0.62, 0.8, 0.97, 1.0)) {
            val r = reader.read(barFrame(frac), lay.elixirLeft, lay.elixirRight)
            assertTrue("bar visible at $frac", r.barVisible)
            assertEquals("fraction $frac", frac * 10.0, r.elixir, 0.2)
        }
    }

    @Test fun segmentDividersDoNotCutTheFillShort() {
        val r = ElixirReader().read(barFrame(0.55, dividers = true), lay.elixirLeft, lay.elixirRight)
        assertEquals(5.5, r.elixir, 0.2)
    }

    @Test fun anAllEmptyBarIsUnknownNeverZeroElixir() {
        // A false 0 would make every card look unaffordable, so "no pink at all" must mean "not seen".
        val r = ElixirReader().read(barFrame(0.0), lay.elixirLeft, lay.elixirRight)
        assertFalse(r.barVisible)
    }

    @Test fun findsTheBarWhenTheMarkerIsAFewPixelsOff() {
        // The bar is drawn 8 px either side of the calibrated line; move the whole bar 30 px lower than the marker.
        val f = IntArrayFrame(1080, 2400)
        f.fillRect(0, 0, 1080, 2400, 0xFF808080.toInt())
        val y = lay.elixirLeft.y.toInt() + 30
        val x0 = lay.elixirLeft.x.toInt(); val x1 = lay.elixirRight.x.toInt()
        f.fillRect(x0, y - 8, x1, y + 8, 0xFF3A1B5C.toInt())
        f.fillRect(x0, y - 8, x0 + ((x1 - x0) * 0.6).toInt(), y + 8, 0xFFE040C8.toInt())
        val r = ElixirReader().read(f, lay.elixirLeft, lay.elixirRight)
        assertTrue("bar found despite the offset", r.barVisible)
        assertEquals(6.0, r.elixir, 0.25)
        assertTrue("it reports how far off the marker was: ${r.rowOffset}", r.rowOffset in 24..36)
    }

    @Test fun aDarkBlueCardTrayIsNotAnElixirBar() {
        val f = IntArrayFrame(1080, 2400)
        f.fillRect(0, 0, 1080, 2400, 0xFF1B2A5A.toInt())          // dark navy, like a UI tray
        assertFalse(ElixirReader().read(f, lay.elixirLeft, lay.elixirRight).barVisible)
    }

    @Test fun pinkOnlyAtTheFarRightIsNotAnElixirBar() {
        val f = IntArrayFrame(1080, 2400)
        f.fillRect(0, 0, 1080, 2400, 0xFF808080.toInt())
        val y = lay.elixirLeft.y.toInt()
        f.fillRect(900, y - 8, 1050, y + 8, 0xFFE040C8.toInt())   // a pink button somewhere else
        assertFalse(ElixirReader().read(f, lay.elixirLeft, lay.elixirRight).barVisible)
    }

    @Test fun noBarMeansNotInBattle() {
        val blank = IntArrayFrame(1080, 2400).also { it.fillRect(0, 0, 1080, 2400, 0xFF808080.toInt()) }
        assertFalse(ElixirReader().read(blank, lay.elixirLeft, lay.elixirRight).barVisible)
    }

    // ------------------------------------------------------------ hand reader

    private val ids = (0..7).map { "card$it" }

    /** Deterministic fake "card art": a coarse random colour mosaic per card. */
    private fun art(id: String): Array<IntArray> {
        val rnd = Random(id.hashCode().toLong())
        return Array(8) { IntArray(6) { (rnd.nextInt(256) shl 16) or (rnd.nextInt(256) shl 8) or rnd.nextInt(256) } }
    }

    private fun drawCard(f: IntArrayFrame, id: String, c: Pt, halfW: Int, halfH: Int, dim: Float = 1f, desat: Float = 0f, noise: Random? = null) {
        val a = art(id)
        for (y in -halfH until halfH) for (x in -halfW until halfW) {
            val rgb = a[(y + halfH) * 8 / (2 * halfH)][(x + halfW) * 6 / (2 * halfW)]
            var r = ((rgb shr 16) and 255).toFloat(); var g = ((rgb shr 8) and 255).toFloat(); var b = (rgb and 255).toFloat()
            val l = 0.299f * r + 0.587f * g + 0.114f * b
            r += (l - r) * desat; g += (l - g) * desat; b += (l - b) * desat
            r = r * dim + 10; g = g * dim + 10; b = b * dim + 10
            if (noise != null) { val n = noise.nextInt(17) - 8; r += n; g += n; b += n }
            f.set((c.x + x).toInt(), (c.y + y).toInt(), (0xFF shl 24) or (r.toInt().coerceIn(0, 255) shl 16) or (g.toInt().coerceIn(0, 255) shl 8) or b.toInt().coerceIn(0, 255))
        }
    }

    private fun handFrame(slotIds: List<String>, nextId: String?, dims: List<Float> = listOf(1f, 1f, 1f, 1f), desat: Float = 0f, noise: Boolean = true): IntArrayFrame {
        val f = IntArrayFrame(1080, 2400)
        f.fillRect(0, 0, 1080, 2400, 0xFF30506A.toInt())
        val rnd = if (noise) Random(5) else null
        slotIds.forEachIndexed { i, id -> drawCard(f, id, lay.slots[i], 62, 72, dims[i], desat, rnd) }
        if (nextId != null) drawCard(f, nextId, lay.nextCard!!, 36, 42, 1f, desat, rnd)
        return f
    }

    private fun enrolled(): Pair<HandReader, TemplateStore> {
        val store = TemplateStore()
        val reader = HandReader(store)
        val read = reader.read(handFrame(ids.subList(0, 4), null), lay, ids.toSet())
        reader.learn(read, ids.subList(0, 4))
        val read2 = reader.read(handFrame(ids.subList(4, 8), null), lay, ids.toSet())
        reader.learn(read2, ids.subList(4, 8))
        return reader to store
    }

    @Test fun recognisesEnrolledCardsInAnyOrderAndSlot() {
        val (reader, _) = enrolled()
        val order = listOf(ids[6], ids[1], ids[7], ids[3])
        val r = reader.read(handFrame(order, ids[0]), lay, ids.toSet())
        assertEquals(order, r.slots)
        assertEquals(ids[0], r.next)
    }

    @Test fun survivesDimmedAndWashedOutCards() {
        val (reader, _) = enrolled()
        val order = listOf(ids[2], ids[5], ids[0], ids[4])
        val dimmed = reader.read(handFrame(order, null, dims = listOf(0.55f, 1f, 0.55f, 1f)), lay, ids.toSet())
        assertEquals(order, dimmed.slots)
        val washed = reader.read(handFrame(order, null, desat = 0.5f), lay, ids.toSet())
        assertEquals(order, washed.slots)
    }

    @Test fun unknownCardIsReportedAsNullNotGuessed() {
        val store = TemplateStore()
        val reader = HandReader(store)
        val r0 = reader.read(handFrame(ids.subList(0, 4), null), lay, ids.toSet())
        reader.learn(r0, listOf(ids[0], ids[1], null, null))
        val r = reader.read(handFrame(ids.subList(0, 4), null), lay, ids.toSet())
        assertEquals(listOf(ids[0], ids[1], null, null), r.slots)
    }

    @Test fun enrolsTheLastMissingCardByElimination() {
        val store = TemplateStore()
        val reader = HandReader(store)
        val first = reader.read(handFrame(ids.subList(0, 4), null), lay, emptySet())
        reader.learn(first, ids.subList(0, 4))
        val second = reader.read(handFrame(ids.subList(4, 8), null), lay, emptySet())
        reader.learn(second, listOf(ids[4], ids[5], ids[6], null))   // card7 never enrolled
        val deck = ids.toSet()
        val r = reader.read(handFrame(listOf(ids[0], ids[7], ids[4], ids[1]), ids[2]), lay, deck)
        assertEquals(listOf(ids[0], ids[7], ids[4], ids[1]), r.slots)
        assertEquals(ids[7], r.autoLearned)
        assertTrue(store.has(ids[7]))
    }

    @Test fun doesNotAutoEnrolWhenTwoThingsAreUnknown() {
        val store = TemplateStore()
        val reader = HandReader(store)
        val first = reader.read(handFrame(ids.subList(0, 4), null), lay, emptySet())
        reader.learn(first, ids.subList(0, 4))
        val r = reader.read(handFrame(listOf(ids[0], ids[5], ids[6], ids[1]), null), lay, ids.toSet())
        assertNull(r.autoLearned)
        assertEquals(listOf(ids[0], null, null, ids[1]), r.slots)
    }

    @Test fun neverEnrolsByEliminationWhenToldTheScreenMightNotBeABattle() {
        val store = TemplateStore()
        val reader = HandReader(store)
        val first = reader.read(handFrame(ids.subList(0, 4), null), lay, emptySet())
        reader.learn(first, ids.subList(0, 4))
        val second = reader.read(handFrame(ids.subList(4, 8), null), lay, emptySet())
        reader.learn(second, listOf(ids[4], ids[5], ids[6], null))
        val frame = handFrame(listOf(ids[0], ids[7], ids[4], ids[1]), ids[2])
        val r = reader.read(frame, lay, ids.toSet(), allowAutoEnrol = false)
        assertNull(r.autoLearned)
        assertFalse(store.has(ids[7]))
        assertNull("the unknown card stays unknown", r.slots[1])
    }

    @Test fun templatesSurviveExportAndImport() {
        val (reader, store) = enrolled()
        val copy = TemplateStore().also { it.load(store.export()) }
        val r = HandReader(copy).read(handFrame(listOf(ids[7], ids[6], ids[5], ids[4]), null), lay, ids.toSet())
        assertEquals(listOf(ids[7], ids[6], ids[5], ids[4]), r.slots)
    }

    @Test fun differentCardsAreFarApartAndSameCardIsClose() {
        val reader = HandReader(TemplateStore())
        val a1 = reader.signature(handFrame(listOf(ids[0], ids[1], ids[2], ids[3]), null), lay.slots[0], 48f, 54f)
        val a2 = reader.signature(handFrame(listOf(ids[0], ids[1], ids[2], ids[3]), null, dims = listOf(0.6f, 1f, 1f, 1f)), lay.slots[0], 48f, 54f)
        val b = reader.signature(handFrame(listOf(ids[1], ids[0], ids[2], ids[3]), null), lay.slots[0], 48f, 54f)
        assertTrue(HandReader.similarity(a1, a2) > 0.9f)
        assertTrue(abs(HandReader.similarity(a1, b)) < 0.5f)
    }
}
