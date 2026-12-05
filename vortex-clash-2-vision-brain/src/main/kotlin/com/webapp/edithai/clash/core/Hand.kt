package com.webapp.edithai.clash.core

/** What the screen reader saw in one frame. Slot ids are card ids, null when a slot could not be identified. */
data class VisionReading(
    val atMs: Long,
    val inBattle: Boolean,
    val elixir: Double?,
    val slots: List<String?>,
    val next: String?,
)

/**
 * Which card is in which of the four hand slots. Screen reads are authoritative; between reads, after we
 * play a card, the slot is predicted to hold the "next" preview card so back-to-back commands still work.
 */
class HandTracker {
    val slots = arrayOfNulls<String>(4)
    var next: String? = null
        private set
    private val predicted = BooleanArray(4)
    private val nullStreak = IntArray(4)
    var lastVisionAtMs: Long = 0
        private set

    fun slotsOf(cardId: String): List<Int> = (0..3).filter { slots[it] == cardId }

    fun anyKnown(): Boolean = slots.any { it != null }

    fun apply(r: VisionReading) {
        lastVisionAtMs = r.atMs
        for (i in 0..3) {
            val seen = r.slots.getOrNull(i)
            if (seen != null) {
                slots[i] = seen; predicted[i] = false; nullStreak[i] = 0
            } else {
                nullStreak[i]++
                // Keep a predicted card for a few unreadable frames (e.g. while a new card animates in).
                if (!predicted[i] || nullStreak[i] > 3) { slots[i] = null; predicted[i] = false }
            }
        }
        next = r.next ?: next
    }

    fun onPlayed(slot: Int) {
        slots[slot] = next
        predicted[slot] = next != null
        nullStreak[slot] = 0
        next = null
    }
}
