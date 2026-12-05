package com.webapp.edithai.clash.core

/**
 * Repairs what a speech recogniser *thinks* it heard, before the command parser sees it.
 *
 * Recognisers pick the most common real English word that sounds close, so "slot two" becomes "a lot two",
 * "left" becomes "lift", "right" becomes "write" or "light", "tower" becomes "power" or "tour", and so on
 * (it is worse with accents, and on short words). This maps those back to the command vocabulary.
 *
 * Three layers, strongest first:
 *  1. **Your own fixes** ("heard = meant" lines you type in the app): they always win.
 *  2. **Built-in rules**: a table of common mishearings, plus phrase rules ("a lot two" -> "slot two",
 *     "all right" -> "right", "be hind" -> "behind"), plus number homophones right after "slot"
 *     ("slot tree" -> "slot three").
 *  3. **Close spellings**: a token that is not any known word but is a typo-distance from a command word
 *     ("bridg", "midle", "pockit") is snapped to it.
 *
 * Words of the cards in your deck are **protected**: "log", "hog", "rider" and friends are never altered, so
 * a fix for one word cannot damage a card name. (Layer 1 can still override them on purpose.)
 *
 * Pure, deterministic function of the token list: the same partial text always gives the same result, which
 * the streaming assembler relies on. Unit-tested on the JVM.
 */
class VoiceCorrector(
    private val protectedWords: Set<String> = emptySet(),
    private val custom: Map<String, String> = emptyMap(),
) {

    fun correct(tokens: List<String>): List<String> {
        if (tokens.isEmpty()) return tokens
        val phrased = applyPhraseRules(tokens)
        val out = ArrayList<String>(phrased.size)
        for ((i, w) in phrased.withIndex()) {
            out += fixWord(w, if (i > 0) out[i - 1] else null)
        }
        return out
    }

    /** What [correct] changed, for display ("heard 'a lot two', understood 'slot two'"); null when nothing changed. */
    fun describe(tokens: List<String>): String? {
        val fixed = correct(tokens)
        return if (fixed == tokens) null else fixed.joinToString(" ")
    }

    // ------------------------------------------------------------------ layer 2a: phrases

    private fun applyPhraseRules(t: List<String>): List<String> {
        val out = ArrayList<String>(t.size)
        var i = 0
        while (i < t.size) {
            val w = t[i]
            val n = t.getOrNull(i + 1)
            val n2 = t.getOrNull(i + 2)
            when {
                // "a lot two" / "is lot three" -> "slot two": the recogniser split the "s" off as a word.
                n != null && n in LOT_WORDS && w in SLOT_PREFIXES && w !in protectedWords -> { out += "slot"; i += 2 }
                // "the lot two" only counts when a number follows (otherwise it might be anything).
                n != null && n in LOT_WORDS && w == "the" && n2 != null && n2 in NUMBER_LIKE -> { out += "slot"; i += 2 }
                w == "all" && n == "right" -> { out += "right"; i += 2 }
                // "one more" / "once more" / "do it again" -> again
                (w == "one" || w == "once") && n == "more" -> { out += "again"; i += 2 }
                w == "do" && n == "it" && n2 == "again" -> { out += "again"; i += 3 }
                w == "be" && n == "hind" -> { out += "behind"; i += 2 }
                w == "any" && n == "me" -> { out += "enemy"; i += 2 }
                w == "in" && n == "me" && n2 != null && n2 in TARGET_NOUNS -> { out += "enemy"; i += 2 }
                // "learn and" -> "learn hand" (the h is soft).
                w == "learn" && n == "and" -> { out += "learn"; out += "hand"; i += 2 }
                // "let" is a filler verb ("let's play"), but "let bridge" can only be "left bridge".
                w == "let" && n != null && n in TARGET_NOUNS -> { out += "left"; i += 1 }
                else -> { out += w; i += 1 }
            }
        }
        return out
    }

    // ------------------------------------------------------------------ layers 1, 2b, 3: one word

    private fun fixWord(w: String, prev: String?): String {
        custom[w]?.let { return it }
        if (w in protectedWords) return w
        if (prev != null && prev in SLOT_WORDS) NUMBER_HOMOPHONES[w]?.let { return it }
        ALIASES[w]?.let { return it }
        if (w.length >= 4 && w !in KNOWN) {
            var best: String? = null
            var bestScore = 0.0
            for (c in FUZZY_TARGETS) {
                val s = Text.fuzzyScore(w, c, 0.5)
                if (s > bestScore) { bestScore = s; best = c }
            }
            if (best != null && bestScore >= FUZZY_MIN) return best
        }
        return w
    }

    companion object {
        private const val FUZZY_MIN = 0.82

        private val LOT_WORDS = setOf("lot", "lots", "slot", "slots", "slat", "sloth")
        private val SLOT_PREFIXES = setOf("a", "is", "as", "it", "so", "s", "us", "uh")
        private val SLOT_WORDS = setOf("slot", "card", "number", "position")
        private val NUMBER_LIKE = setOf(
            "one", "two", "three", "four", "first", "second", "third", "fourth",
            "won", "to", "too", "tree", "free", "for", "fore",
        )
        private val TARGET_NOUNS = setOf("bridge", "bridges", "lane", "lanes", "tower", "towers", "pocket", "pockets", "side", "king", "back")

        /** "slot tree" -> "slot three". Only applied directly after a slot word, so normal speech is untouched. */
        private val NUMBER_HOMOPHONES = mapOf(
            "won" to "one", "wan" to "one",
            "tu" to "two",
            "tree" to "three", "free" to "three", "thee" to "three", "tri" to "three",
            "fore" to "four", "ford" to "four", "pour" to "four",
        )

        /**
         * Common mishearings -> the command word that was meant.
         * Each key is a word that is never a command itself.
         */
        val ALIASES: Map<String, String> = buildMap {
            fun add(meant: String, vararg heard: String) { for (h in heard) put(h, meant) }
            add("slot", "lot", "lots", "slots", "slat", "sloth", "slott", "slotted")
            add("left", "lift", "loft", "laughed", "leaf", "lefts", "lefty", "lept", "lest", "lef")
            add("right", "write", "rite", "wright", "alright", "light", "rights", "righty", "ride", "righ", "rite")
            add("middle", "meadow", "medal", "muddle", "metal", "middel", "midel", "mittle", "middles", "madel")
            add("bridge", "bridges", "brig", "bridget", "bridgit", "bridg", "ridge", "breach")
            add("tower", "towers", "tour", "power", "towel", "tauer")
            add("king", "kings", "ring", "kin", "kink")
            add("lane", "lanes", "line", "lines", "lain")
            add("pocket", "pockets", "packet", "packets", "pocked", "bucket", "poket")
            add("river", "rival", "rover", "liver", "reever")
            add("front", "frond", "fronts")
            add("enemy", "enemies", "enemey", "enamy", "anime", "enemys")
            add("then", "than", "den")
            add("cancel", "cancer", "council", "counsel", "cansel", "cancelled", "canceled", "cancels")
            add("pause", "paws", "paus", "pores", "pours")
            add("resume", "presume", "reassume", "resumes")
            add("repeat", "repeats", "repeated")
            add("learn", "lawn", "learned", "learning", "lern", "learns")
            add("double", "dabble", "dubble", "doble", "doubled")
            add("triple", "tripple", "tipple", "tripel")
            add("single", "signal", "singel", "singles")
            add("elixir", "elixer", "elixar", "elexir", "ilixir", "elixirs")
            add("attack", "attacked", "tack", "attach")
            add("push", "bush", "pouch", "pooch", "pushed")
            add("defend", "defund", "depend", "defended")
            add("rush", "rash", "brush", "russ")
            add("cheapest", "cheapes", "cheepest", "cheapist")
            add("random", "rando", "randomly")
            add("resume", "continue")
            add("select", "selects", "selected", "selecting")
            add("listening", "listing", "lessening", "listenin", "listning")
            add("commands", "comments", "commons")
        }

        /** Words that already mean something to the parser, so the close-spelling layer must leave them alone. */
        private val KNOWN: Set<String> = TargetVocab.allWords + ALIASES.values + setOf(
            // verbs / fillers / separators / ordinals / controls used by CommandParser
            "drop", "play", "put", "place", "deploy", "send", "cast", "throw", "use", "spawn", "launch",
            "fire", "hit", "cue", "please", "now", "quick", "quickly", "edith", "hey", "ok", "okay", "go",
            "let", "lets", "with", "using", "then", "and", "next", "after", "also", "plus", "followed",
            "slot", "card", "number", "position", "first", "second", "third", "fourth", "forth",
            "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "zero",
            "cancel", "abort", "clear", "scratch", "never", "mind", "nevermind", "pause", "hold", "resume", "unpause",
            "again", "repeat", "single", "double", "triple", "elixir", "learn", "hand",
            "cheapest", "cheap", "priciest", "costliest", "expensive", "biggest", "strongest", "best", "random", "any", "spell",
            "princess", "crown",
        )

        /** Command words a close spelling may snap to (length >= 4 so short real words are never grabbed). */
        private val FUZZY_TARGETS: List<String> = listOf(
            "slot", "left", "right", "middle", "center", "bridge", "tower", "king", "lane", "pocket", "river",
            "behind", "front", "enemy", "cancel", "pause", "resume", "repeat", "learn", "double", "triple",
            "single", "elixir", "position", "number", "attack", "defend", "cheapest", "priciest",
        ).filter { it.length >= 4 }

        /** Parses the user's own fixes: lines or commas of `heard = meant` (also `heard -> meant`). */
        fun parseCustom(text: String): Map<String, String> {
            val out = LinkedHashMap<String, String>()
            for (line in text.split('\n', ',', ';')) {
                val parts = line.split("->", "=>", "=", ":", limit = 2)
                if (parts.size != 2) continue
                val heard = Text.tokenize(parts[0]).joinToString(" ")
                val meant = Text.tokenize(parts[1]).joinToString(" ")
                // Only single-word "heard" keys: the corrector works one token at a time.
                if (heard.isEmpty() || meant.isEmpty() || ' ' in heard || heard == meant) continue
                out[heard] = meant
            }
            return out
        }

        /** A corrector that protects every word of the cards in [deckIds] (names and aliases). */
        fun forDeck(catalog: CardCatalog, deckIds: Collection<String>, custom: Map<String, String> = emptyMap()): VoiceCorrector {
            val words = HashSet<String>()
            for (id in deckIds) {
                val c = catalog.byId(id) ?: continue
                words += Text.tokenize(c.name)
                c.aliases.forEach { words += Text.tokenize(it) }
            }
            return VoiceCorrector(words, custom)
        }
    }
}
