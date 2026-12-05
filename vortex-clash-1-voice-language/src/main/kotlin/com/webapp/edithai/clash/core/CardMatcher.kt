package com.webapp.edithai.clash.core

data class CardMatch(val card: CardInfo, val score: Double, val tokenCount: Int)

/**
 * Maps a run of spoken tokens to a card. Speech recognizers mangle card names ("while Kerry" for Valkyrie),
 * so matching is fuzzy, but it is strongly biased to the player's 8-card deck: with only 8 candidates a loose
 * threshold is still reliable, whereas matching the whole 120+ card catalog needs a strict one.
 */
class CardMatcher(private val catalog: CardCatalog) {

    private class Entry(val card: CardInfo, val forms: List<String>, val nameWords: Set<String>)

    private val entries: List<Entry> = catalog.all.map { c ->
        val forms = LinkedHashSet<String>()
        forms += Text.tokenize(c.name).joinToString("")
        c.aliases.forEach { a -> Text.tokenize(a).joinToString("").takeIf { it.isNotEmpty() }?.let { forms += it } }
        val words = HashSet<String>()
        words += Text.tokenize(c.name)
        c.aliases.forEach { a -> words += Text.tokenize(a) }
        Entry(c, forms.toList(), words)
    }

    /** Words that are commands/targets; a lone one of these only counts as a card on an exact match. */
    var reservedWords: Set<String> = emptySet()

    var deckIds: Set<String> = emptySet()

    var deckThreshold = 0.74
    var catalogThreshold = 0.88
    private val maxWindow = 5

    fun matchAt(tokens: List<String>, start: Int): CardMatch? {
        if (start >= tokens.size) return null
        var best: CardMatch? = null
        var bestRank = -1.0
        val deckEntries = entries.filter { it.card.id in deckIds }
        for (pass in 0..1) {
            val pool = if (pass == 0) deckEntries else entries
            if (pool.isEmpty()) continue
            val threshold = if (pass == 0) deckThreshold else catalogThreshold
            for (len in 1..maxWindow) {
                if (start + len > tokens.size) break
                val window = tokens.subList(start, start + len)
                val spoken = window.joinToString("")
                val lone = len == 1 && window[0] in reservedWords
                // Short strings are too easy to confuse; demand a near-exact hit.
                val need = when {
                    spoken.length <= 3 -> 0.99
                    spoken.length == 4 -> maxOf(threshold, 0.85)
                    else -> threshold
                }
                // Whole-catalog pass: sound-alike matches must also look alike on paper (see fuzzyScore).
                val gate = if (pass == 0) 0.40 else 0.55
                for (e in pool) {
                    val s = e.forms.maxOf { Text.fuzzyScore(spoken, it, gate) }
                    if (s < need) continue
                    if (lone && s < 0.999) continue
                    // A loose match must never swallow a command or place word that is not part of the card's own name:
                    // "mega right bridge" is Mega Knight + "right bridge", not a card called "mega right".
                    if (len > 1 && s < 0.999 && window.any { it in reservedWords && it !in e.nameWords }) continue
                    val rank = s + 0.01 * len + (if (e.card.id in deckIds) 0.005 else 0.0)
                    if (rank > bestRank) {
                        bestRank = rank
                        best = CardMatch(e.card, s, len)
                    }
                }
            }
            // A confident deck hit means we never need the (noisier) full-catalog pass.
            if (pass == 0 && best != null && best.score >= 0.9) return best
        }
        return best
    }
}
