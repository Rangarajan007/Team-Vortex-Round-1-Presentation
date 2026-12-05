package com.webapp.edithai.clash.vision

import com.webapp.edithai.clash.core.Pt
import com.webapp.edithai.clash.core.ScreenLayout
import kotlin.math.max
import kotlin.math.sqrt

/**
 * How cards in the hand are recognised without shipping any game art: the player's own deck is enrolled
 * from their own screen (see [TemplateStore]), and each hand slot is compared against only those <= 8 cards.
 */
data class HandParams(
    val grid: Int = 12,
    /** Half-size of the sampled crop as a fraction of the distance between neighbouring slots. */
    val halfWFrac: Float = 0.30f,
    val halfHFrac: Float = 0.34f,
    /** The small "next card" preview is drawn at roughly this fraction of a hand card's size. */
    val nextScale: Float = 0.6f,
    val acceptSim: Float = 0.72f,
    val margin: Float = 0.04f,
)

data class Scored(val id: String, val sim: Float, val runnerUp: Float)

class TemplateStore(private val maxPerCard: Int = 4) {
    private val map = LinkedHashMap<String, MutableList<FloatArray>>()

    fun ids(): Set<String> = map.keys.toSet()
    fun has(id: String) = map[id]?.isNotEmpty() == true
    fun clear() = map.clear()

    fun add(id: String, sig: FloatArray) {
        val list = map.getOrPut(id) { ArrayList() }
        // Skip near-duplicates so the few slots per card hold genuinely different looks (e.g. dimmed).
        if (list.any { HandReader.similarity(it, sig) > 0.97f }) return
        if (list.size >= maxPerCard) list.removeAt(0)
        list.add(sig)
    }

    /** Best matching card among [restrictTo] (or all). [Scored.runnerUp] is the best score of any OTHER card. */
    fun best(sig: FloatArray, restrictTo: Set<String>? = null): Scored? {
        var bestId: String? = null
        var best = -2f
        var second = -2f
        for ((id, list) in map) {
            if (restrictTo != null && id !in restrictTo) continue
            var s = -2f
            for (t in list) s = max(s, HandReader.similarity(t, sig))
            if (s > best) { second = best; best = s; bestId = id } else if (s > second) second = s
        }
        return bestId?.let { Scored(it, best, second) }
    }

    fun export(): Map<String, List<FloatArray>> = map.mapValues { it.value.toList() }

    fun load(data: Map<String, List<FloatArray>>) {
        map.clear()
        for ((k, v) in data) map[k] = v.toMutableList()
    }
}

class HandRead(
    val slots: List<String?>,
    val next: String?,
    val slotSigs: List<FloatArray>,
    val nextSig: FloatArray?,
    /** Set when a card was enrolled automatically by elimination in this frame. */
    val autoLearned: String?,
)

class HandReader(private val store: TemplateStore, private val params: HandParams = HandParams()) {
    companion object {
        /** Cosine-style similarity of two signatures made by [signature], in about -1..1. */
        fun similarity(a: FloatArray, b: FloatArray): Float {
            if (a.size != b.size) return -1f
            val g2 = a.size / 4          // layout: [colour 3*g2 | luminance g2]
            var c = 0f
            for (i in 0 until 3 * g2) c += a[i] * b[i]
            var l = 0f
            for (i in 3 * g2 until a.size) l += a[i] * b[i]
            return 0.5f * (c + l)
        }
    }

    fun signature(src: PixelSource, center: Pt, halfW: Float, halfH: Float): FloatArray {
        val g = params.grid
        val colour = FloatArray(3 * g * g)
        val lum = FloatArray(g * g)
        val cw = 2f * halfW / g
        val ch = 2f * halfH / g
        for (gy in 0 until g) for (gx in 0 until g) {
            var r = 0f; var gr = 0f; var b = 0f
            // 2x2 sub-samples per cell = a cheap box filter.
            for (sy in 0..1) for (sx in 0..1) {
                val x = (center.x - halfW + (gx + 0.25f + 0.5f * sx) * cw).toInt().coerceIn(0, src.width - 1)
                val y = (center.y - halfH + (gy + 0.25f + 0.5f * sy) * ch).toInt().coerceIn(0, src.height - 1)
                val p = src.argb(x, y)
                r += ((p shr 16) and 0xFF); gr += ((p shr 8) and 0xFF); b += (p and 0xFF)
            }
            val i = gy * g + gx
            colour[3 * i] = r / 4f; colour[3 * i + 1] = gr / 4f; colour[3 * i + 2] = b / 4f
            lum[i] = 0.299f * colour[3 * i] + 0.587f * colour[3 * i + 1] + 0.114f * colour[3 * i + 2]
        }
        normalise(colour)
        normalise(lum)
        return colour + lum
    }

    private fun normalise(v: FloatArray) {
        var mean = 0f
        for (x in v) mean += x
        mean /= v.size
        var n = 0f
        for (i in v.indices) { v[i] -= mean; n += v[i] * v[i] }
        val norm = sqrt(n)
        if (norm < 1e-4f) { v.fill(0f); return }
        for (i in v.indices) v[i] /= norm
    }

    private fun accept(s: Scored?): String? =
        if (s != null && s.sim >= params.acceptSim && s.sim - s.runnerUp >= params.margin) s.id else null

    /**
     * [allowAutoEnrol] = learn a card by elimination. Turn it off when the screen may not be a battle
     * (menus), so a stray frame can never enrol the wrong picture.
     */
    fun read(src: PixelSource, layout: ScreenLayout, deckIds: Set<String>, allowAutoEnrol: Boolean = true): HandRead {
        val sp = layout.slotSpacing
        val hw = sp * params.halfWFrac
        val hh = sp * params.halfHFrac
        val restrict = deckIds.ifEmpty { null }

        val sigs = layout.slots.map { signature(src, it, hw, hh) }
        val ids = sigs.map { accept(store.best(it, restrict)) }.toMutableList()

        val nextSig = layout.nextCard?.let { signature(src, it, hw * params.nextScale, hh * params.nextScale) }
        var nextId = nextSig?.let { accept(store.best(it, restrict)) }

        // Enrol by elimination: exactly one deck card has never been seen and exactly one thing on screen
        // is unrecognised -> they must be the same card.
        var learned: String? = null
        val missing = deckIds.filter { !store.has(it) }
        if (allowAutoEnrol && missing.size == 1) {
            val unknown = ids.indices.filter { ids[it] == null }
            val nextUnknown = nextSig != null && nextId == null
            if (unknown.size + (if (nextUnknown) 1 else 0) == 1) {
                val id = missing[0]
                if (unknown.size == 1) { store.add(id, sigs[unknown[0]]); ids[unknown[0]] = id }
                else { store.add(id, nextSig!!); nextId = id }
                learned = id
            }
        }
        return HandRead(ids, nextId, sigs, nextSig, learned)
    }

    /** Enrols the current hand: [names] are card ids in slot order (null = skip that slot). */
    fun learn(read: HandRead, names: List<String?>) {
        for ((i, id) in names.withIndex()) if (id != null && i < read.slotSigs.size) store.add(id, read.slotSigs[i])
    }
}
