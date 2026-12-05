package com.webapp.edithai.clash.core

sealed interface CardRef {
    /** [score] is how sure the matcher was (1.0 = exact); weak matches are never allowed to wait for a location. */
    data class Named(val card: CardInfo, val score: Double = 1.0) : CardRef
    /** 0-based hand slot, left to right. */
    data class Slot(val index: Int) : CardRef
    /** "cheapest card", "random card", "any spell": chosen from the cards you are holding at the moment it is played. */
    data class Pick(val kind: PickKind) : CardRef
}

enum class PickKind { CHEAPEST, PRICIEST, RANDOM, SPELL }

enum class ControlKind { CANCEL, PAUSE, RESUME, REPEAT, LEARN, RATE }

/** One thing the player said. [startToken]/[endToken] index into the token list that was parsed. */
sealed interface ParsedItem {
    val startToken: Int
    val endToken: Int
}

data class PlayItem(
    val card: CardRef,
    val target: TargetSpec?,
    override val startToken: Int,
    override val endToken: Int,
) : ParsedItem

/** A location with no card ("right bridge"), normally the answer to an earlier "Fireball...". */
data class OrphanTarget(val target: TargetSpec, override val startToken: Int, override val endToken: Int) : ParsedItem

data class ControlItem(
    val kind: ControlKind,
    val cards: List<CardInfo> = emptyList(),
    val rate: Int = 0,
    /** For "learn slot two zap": the 0-based slot to teach; null = the whole hand, in slot order. */
    val learnSlot: Int? = null,
    override val startToken: Int,
    override val endToken: Int,
) : ParsedItem {
    /** "learn ..." lists are only trustworthy once the recognizer has finished the utterance. */
    val requiresFinal: Boolean get() = kind == ControlKind.LEARN
}

/**
 * Turns a token stream into commands. Understands e.g.
 *  - "drop valkyrie in the middle, then fireball the right bridge"
 *  - "play slot two left lane", "first card behind the king"
 *  - "cancel", "pause", "again", "double elixir", "learn hand hog rider musketeer fireball zap"
 *  - "hog rider attack left tower", "push right", "defend left", "fireball their king"
 *  - "hog rider and musketeer right bridge" (both go there), "cheapest card middle", "random card", "any spell right tower"
 *  - "left princess tower" (the word "princess" is skipped when a tower follows)
 */
class CommandParser(private val matcher: CardMatcher) {

    private val verbs = setOf(
        "drop", "play", "put", "place", "deploy", "send", "cast", "throw", "use", "spawn", "launch",
        "fire", "hit", "cue", "please", "now", "quick", "quickly", "edith", "hey", "ok", "okay", "go",
        "let", "lets", "with", "using",
    )
    private val separators = setOf("then", "and", "next", "after", "also", "plus", "followed")
    /** "A and B right bridge": these two separators make the cards share the location that follows. */
    private val sharingSeparators = setOf("and", "plus")
    private val pickAlone = mapOf(
        "cheapest" to PickKind.CHEAPEST, "priciest" to PickKind.PRICIEST, "costliest" to PickKind.PRICIEST,
        "random" to PickKind.RANDOM,
    )
    /** Words that only count as a pick when "card" follows ("best card"), so ordinary chatter cannot play a card. */
    private val pickNeedsCard = mapOf(
        "cheap" to PickKind.CHEAPEST, "expensive" to PickKind.PRICIEST, "biggest" to PickKind.PRICIEST,
        "strongest" to PickKind.PRICIEST, "best" to PickKind.PRICIEST, "any" to PickKind.RANDOM,
    )
    private val ordinals = mapOf(
        "first" to 0, "second" to 1, "third" to 2, "fourth" to 3, "forth" to 3,
        "one" to 0, "two" to 1, "three" to 2, "four" to 3,
        "to" to 1, "too" to 1, "for" to 3,
    )
    private val slotWords = setOf("slot", "card", "number", "position")
    private val strictOrdinals = setOf("first", "second", "third", "fourth", "forth")
    private val plainNumbers = setOf("one", "two", "three", "four")

    init {
        matcher.reservedWords = TargetVocab.allWords + verbs + separators + slotWords + strictOrdinals +
            pickAlone.keys + pickNeedsCard.keys + setOf("spell", "princess") +
            setOf("cancel", "abort", "clear", "pause", "hold", "resume", "again", "repeat", "learn", "hand", "elixir")
    }

    private sealed interface Raw {
        val start: Int
        val end: Int
    }
    private class RCard(val ref: CardRef, override val start: Int, override val end: Int) : Raw
    private class RTarget(val spec: TargetSpec, override val start: Int, override val end: Int) : Raw
    private class RSep(override val start: Int, override val end: Int, val shares: Boolean = false) : Raw
    private class RControl(val item: ControlItem) : Raw {
        override val start get() = item.startToken
        override val end get() = item.endToken
    }

    fun parse(tokens: List<String>, from: Int = 0): List<ParsedItem> {
        val raws = scan(tokens, from)
        return pair(raws)
    }

    private fun scan(t: List<String>, from: Int): List<Raw> {
        val out = ArrayList<Raw>()
        var i = from
        while (i < t.size) {
            val w = t[i]
            // ---- control words
            when (w) {
                "cancel", "abort", "clear", "scratch" -> { out += control(ControlKind.CANCEL, i, i); i++; continue }
                "never" -> if (i + 1 < t.size && t[i + 1] == "mind") {
                    out += control(ControlKind.CANCEL, i, i + 1); i += 2; continue
                }
                "nevermind" -> { out += control(ControlKind.CANCEL, i, i); i++; continue }
                "pause", "hold" -> { out += control(ControlKind.PAUSE, i, i); i++; continue }
                "resume", "unpause" -> { out += control(ControlKind.RESUME, i, i); i++; continue }
                "again", "repeat" -> { out += control(ControlKind.REPEAT, i, i); i++; continue }
                "single", "double", "triple" -> if (i + 1 < t.size && t[i + 1] == "elixir") {
                    val r = when (w) { "single" -> 1; "double" -> 2; else -> 3 }
                    out += RControl(ControlItem(ControlKind.RATE, rate = r, startToken = i, endToken = i + 1))
                    i += 2; continue
                }
                "learn" -> {
                    var j = i + 1
                    var learnSlot: Int? = null
                    // "learn slot two zap" teaches just that slot.
                    if (j + 1 < t.size && t[j] in slotWords && ordinals.containsKey(t[j + 1])) {
                        learnSlot = ordinals[t[j + 1]]; j += 2
                    }
                    val cards = ArrayList<CardInfo>()
                    while (j < t.size) {
                        if (t[j] == "hand" || t[j] in separators) { j++; continue }
                        val m = matcher.matchAt(t, j)
                        if (m != null) { cards += m.card; j += m.tokenCount } else j++
                    }
                    val used = if (learnSlot != null) cards.take(1) else cards
                    out += RControl(ControlItem(ControlKind.LEARN, cards = used, learnSlot = learnSlot, startToken = i, endToken = t.size - 1))
                    i = t.size; continue
                }
            }
            if (w in separators) { out += RSep(i, i, w in sharingSeparators); i++; continue }
            if (w in verbs) { i++; continue }

            // ---- "left princess tower": princess is a card too, but not when it names a tower
            if (w == "princess" && t.getOrNull(i + 1) in TargetVocab.towerWords) { i++; continue }

            // ---- "cheapest card", "random card", "any spell": picked from the hand when played
            val pk = pickAt(t, i)
            if (pk != null) {
                out += RCard(CardRef.Pick(pk.first), i, i + pk.second - 1)
                i += pk.second; continue
            }

            // ---- slot references: "slot two", "card 3", "first card", "second"
            if (w in slotWords && i + 1 < t.size && t[i + 1] in ordinals) {
                var end = i + 1
                out += RCard(CardRef.Slot(ordinals.getValue(t[i + 1])), i, end)
                i = end + 1; continue
            }
            if (w in strictOrdinals) {
                var end = i
                if (i + 1 < t.size && t[i + 1] in slotWords) end = i + 1
                out += RCard(CardRef.Slot(ordinals.getValue(w)), i, end)
                i = end + 1; continue
            }
            // "two card" (number first, then the word card)
            if (w in plainNumbers && t.getOrNull(i + 1) in slotWords) {
                out += RCard(CardRef.Slot(ordinals.getValue(w)), i, i + 1)
                i += 2; continue
            }

            // ---- card names
            val m = matcher.matchAt(t, i)
            if (m != null) {
                out += RCard(CardRef.Named(m.card, m.score), i, i + m.tokenCount - 1)
                i += m.tokenCount; continue
            }

            // ---- locations
            val tp = TargetVocab.parse(t, i)
            if (tp != null) {
                out += RTarget(tp.spec, tp.start, tp.endExclusive - 1)
                i = tp.endExclusive; continue
            }
            i++
        }
        return out
    }

    private fun control(kind: ControlKind, s: Int, e: Int) = RControl(ControlItem(kind, startToken = s, endToken = e))

    /** A pick phrase starting at [i]: its kind and how many tokens it uses, or null. */
    private fun pickAt(t: List<String>, i: Int): Pair<PickKind, Int>? {
        val w = t[i]
        val n = t.getOrNull(i + 1)
        if ((w == "any" || w == "a" || w == "some" || w == "one") && n == "spell") return PickKind.SPELL to 2
        pickAlone[w]?.let { return it to (if (n == "card") 2 else 1) }
        if (n == "card") pickNeedsCard[w]?.let { return it to 2 }
        return null
    }

    private fun pair(raws: List<Raw>): List<ParsedItem> {
        val out = ArrayList<ParsedItem>()
        var leading: RTarget? = null
        var i = 0
        while (i < raws.size) {
            when (val r = raws[i]) {
                is RControl -> { out += r.item; leading = null }
                is RSep -> leading = null
                is RCard -> {
                    // "hog rider and musketeer right bridge": cards joined by and/plus, with no location of their own,
                    // all go to the location that follows (or that came first: "right bridge hog rider and musketeer").
                    var j = i
                    val chain = arrayListOf(r)
                    while (true) {
                        val sep = raws.getOrNull(j + 1)
                        val nextCard = raws.getOrNull(j + 2)
                        if (sep is RSep && sep.shares && nextCard is RCard) { chain += nextCard; j += 2 } else break
                    }
                    val tail = raws.getOrNull(j + 1)
                    val shared: RTarget? = if (chain.size > 1) (tail as? RTarget) ?: leading else null
                    if (shared != null) {
                        for ((k, c) in chain.withIndex()) {
                            val last = k == chain.lastIndex
                            val firstStart = if (k == 0 && shared === leading) shared.start else c.start
                            val endTok = if (last && shared === tail) shared.end else c.end
                            out += PlayItem(c.ref, shared.spec, firstStart, endTok)
                        }
                        leading = null
                        i = if (shared === tail) j + 1 else j
                        i++
                        continue
                    }
                    var target: TargetSpec? = null
                    var end = r.end
                    var start = r.start
                    val next = raws.getOrNull(i + 1)
                    if (next is RTarget) {
                        target = next.spec; end = next.end; i++
                    } else if (leading != null) {
                        target = leading.spec; start = leading.start
                    }
                    leading = null
                    out += PlayItem(r.ref, target, start, end)
                }
                is RTarget -> {
                    val next = raws.getOrNull(i + 1)
                    if (next is RCard) leading = r
                    else out += OrphanTarget(r.spec, r.start, r.end)
                }
            }
            i++
        }
        return out
    }
}
