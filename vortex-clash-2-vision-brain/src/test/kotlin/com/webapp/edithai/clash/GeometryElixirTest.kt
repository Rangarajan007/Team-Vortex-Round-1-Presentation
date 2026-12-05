package com.webapp.edithai.clash

import com.webapp.edithai.clash.core.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class GeometryElixirTest {

    private val lay = testLayout()
    private fun close(a: Float, b: Float, eps: Float = 0.6f) = abs(a - b) <= eps

    @Test fun gridMappingFromTwoBridgeMarkers() {
        assertEquals(540f / 11f, lay.tileW, 1e-3f)
        val l = lay.tileToScreen(3.5f, 16f)
        assertEquals(270f, l.x, 1e-3f); assertEquals(1000f, l.y, 1e-3f)
        val r = lay.tileToScreen(14.5f, 16f)
        assertEquals(810f, r.x, 1e-3f)
        val c = lay.tileToScreen(9f, 16f)
        assertEquals(540f, c.x, 1e-3f)
        val down = lay.tileToScreen(9f, 20f)
        assertEquals(1000f + 4 * lay.tileH, down.y, 1e-3f)
        assertTrue(lay.tileToScreen(9f, 3f).y < 1000f)
    }

    @Test fun spellsDefaultToTheEnemySide() {
        val tower = ArenaGeometry.resolve(TargetSpec(Horiz.LEFT, null), spellLike = true)!!
        assertEquals(3.5f, tower.col, 1e-4f); assertEquals(6.5f, tower.row, 1e-4f)
        val king = ArenaGeometry.resolve(TargetSpec(null, Feature.KING), true)!!
        assertEquals(3.0f, king.row, 1e-4f)
        val ownTower = ArenaGeometry.resolve(TargetSpec(Horiz.RIGHT, Feature.TOWER, Side.OWN), true)!!
        assertEquals(25.5f, ownTower.row, 1e-4f)
        val bridge = ArenaGeometry.resolve(TargetSpec(Horiz.RIGHT, Feature.BRIDGE), true)!!
        assertEquals(14.5f, bridge.col, 1e-4f); assertEquals(16f, bridge.row, 1e-4f)
    }

    @Test fun troopsStayOnYourHalf() {
        val mid = ArenaGeometry.resolve(TargetSpec(Horiz.CENTER, Feature.MIDDLE), false)!!
        assertTrue(mid.row > 17f)
        val lane = ArenaGeometry.resolve(TargetSpec(Horiz.LEFT, null), false)!!
        assertEquals(3.5f, lane.col, 1e-4f); assertTrue(lane.row > 17f)
        val bridge = ArenaGeometry.resolve(TargetSpec(Horiz.LEFT, Feature.BRIDGE), false)!!
        assertTrue(bridge.row > 17f && bridge.row < 19f)
        val enemy = ArenaGeometry.resolve(TargetSpec(Horiz.LEFT, Feature.TOWER, Side.ENEMY), false)!!
        assertTrue(enemy.row > 17f); assertNotNull(enemy.note)
        assertTrue(ArenaGeometry.resolve(TargetSpec(Horiz.LEFT, Feature.TOWER, null, Depth.BEHIND), false)!!.row >
            ArenaGeometry.resolve(TargetSpec(Horiz.LEFT, Feature.TOWER), false)!!.row)
    }

    @Test fun sideDependentTargetsNeedLeftOrRight() {
        assertNull(ArenaGeometry.resolve(TargetSpec(null, Feature.BRIDGE), true))
        assertNull(ArenaGeometry.resolve(TargetSpec(null, Feature.LANE), false))
    }

    @Test fun screenPointsAreClampedIntoTheScreen() {
        val p = ArenaGeometry.toScreen(lay, Resolved(30f, 90f))
        assertTrue(p.x <= 1079f && p.y <= 2399f)
    }

    // ---------------------------------------------------------------- elixir

    @Test fun deadReckoningAndSpending() {
        val clock = FakeClock(0)
        val e = ElixirModel(clock)
        e.measure(3.0, 0)
        clock.t = 2800
        assertEquals(4.0, e.now(), 0.02)
        e.spend(4.0)
        assertEquals(0.0, e.now(), 0.02)
        assertTrue(abs(e.msUntil(4.0) - 11200L) <= 5L)
        clock.t += 20000
        assertEquals(7.14, e.now(), 0.05)
        clock.t += 60000
        assertEquals(10.0, e.now(), 1e-9)
        assertEquals(Long.MAX_VALUE, e.msUntil(11.0))
    }

    @Test fun measurementsCorrectDriftButSmallNoiseIsBlended() {
        val clock = FakeClock(0)
        val e = ElixirModel(clock)
        e.measure(2.0, 0)
        clock.t = 1000
        e.measure(7.0, 1000) // big disagreement: trust the screen
        assertEquals(7.0, e.now(), 0.05)
        clock.t = 2000
        val before = e.now()
        e.measure(before + 0.4, 2000) // small disagreement: blend
        assertEquals(before + 0.2, e.now(), 0.05)
    }

    @Test fun learnsDoubleElixirFromTheBarSlope() {
        val clock = FakeClock(0)
        val e = ElixirModel(clock)
        var v = 1.0
        var t = 0L
        e.measure(v, t)
        repeat(12) {
            t += 1000; clock.t = t
            v = (v + 2.0 / 2.8).coerceAtMost(10.0)
            if (v < 9.2) e.measure(v, t)
        }
        assertEquals(2, e.multiplier)
    }

    @Test fun rateCanBeSetByVoice() {
        val e = ElixirModel(FakeClock(0))
        e.setMultiplier(3)
        assertEquals(3, e.multiplier)
        assertEquals(3.0 / 2.8, e.perSecond, 1e-9)
    }

    @Test fun handTrackerPredictsTheNextCardIntoThePlayedSlot() {
        val h = HandTracker()
        h.apply(VisionReading(100, true, 5.0, listOf("a", "b", "c", "d"), "e"))
        assertEquals(listOf(1), h.slotsOf("b"))
        h.onPlayed(1)
        assertEquals("e", h.slots[1])
        assertNull(h.next)
        // an unreadable frame keeps the prediction for a few frames, then gives up
        repeat(3) { h.apply(VisionReading(200L + it, true, null, listOf("a", null, "c", "d"), null)) }
        assertEquals("e", h.slots[1])
        h.apply(VisionReading(300, true, null, listOf("a", null, "c", "d"), null))
        assertNull(h.slots[1])
        h.apply(VisionReading(400, true, null, listOf("a", "x", "c", "d"), null))
        assertEquals("x", h.slots[1])
    }
}
