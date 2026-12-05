package com.webapp.edithai.clash.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

interface Clock { fun nowMs(): Long }

/**
 * Live elixir estimate. Between camera frames it dead-reckons (1 elixir per 2.8 s in normal play,
 * x2 in double elixir, x3 in triple), subtracts the cost of every card we play immediately, and is
 * corrected whenever the screen reader sees the elixir bar.
 */
class ElixirModel(private val clock: Clock) {
    companion object {
        const val BASE_PER_SEC = 1.0 / 2.8
        const val MAX = 10.0
    }

    /** 1, 2 or 3. Set by voice ("double elixir") or learned from the bar's slope. */
    var multiplier: Int = 1
        private set

    private var base = 5.0
    private var baseAt = clock.nowMs()

    // Slope-learning anchor: valid only while nothing was spent since it was taken.
    private var anchorValue = Double.NaN
    private var anchorAt = 0L

    val perSecond: Double get() = BASE_PER_SEC * multiplier

    fun now(): Double = valueAt(clock.nowMs())

    private fun valueAt(t: Long): Double = min(MAX, base + max(0L, t - baseAt) / 1000.0 * perSecond)

    fun setMultiplier(m: Int) {
        val t = clock.nowMs()
        base = valueAt(t); baseAt = t
        multiplier = m.coerceIn(1, 3)
        anchorValue = Double.NaN
    }

    fun spend(cost: Double) {
        val t = clock.nowMs()
        base = max(0.0, valueAt(t) - cost)
        baseAt = t
        anchorValue = Double.NaN
    }

    /** Milliseconds until [target] elixir is available (0 if already there, Long.MAX_VALUE if impossible). */
    fun msUntil(target: Double): Long {
        if (target > MAX) return Long.MAX_VALUE
        val have = now()
        if (have >= target) return 0
        return ((target - have) / perSecond * 1000.0).toLong() + 1
    }

    /**
     * Feed a reading from the screen. Large disagreements snap to the reading; small ones are blended so
     * the estimate does not jitter with bar-detection noise.
     */
    fun measure(value: Double, atMs: Long) {
        val v = value.coerceIn(0.0, MAX)
        val predicted = valueAt(atMs)
        val corrected = if (abs(v - predicted) > 1.0) v else predicted * 0.5 + v * 0.5
        base = corrected
        baseAt = atMs
        learnSlope(v, atMs)
    }

    private fun learnSlope(v: Double, atMs: Long) {
        if (anchorValue.isNaN() || v > 9.2) { anchorValue = v; anchorAt = atMs; return }
        val dt = (atMs - anchorAt) / 1000.0
        if (dt < 2.5) return
        val slope = (v - anchorValue) / dt
        anchorValue = v; anchorAt = atMs
        if (slope <= 0.0) return
        val ratio = slope / BASE_PER_SEC
        val snapped = when {
            ratio in 0.7..1.4 -> 1
            ratio in 1.6..2.5 -> 2
            ratio in 2.6..3.6 -> 3
            else -> return
        }
        if (snapped != multiplier) {
            val t = clock.nowMs()
            base = valueAt(t); baseAt = t
            multiplier = snapped
        }
    }
}
