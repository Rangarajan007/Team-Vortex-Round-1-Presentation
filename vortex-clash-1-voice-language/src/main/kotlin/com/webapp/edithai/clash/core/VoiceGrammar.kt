package com.webapp.edithai.clash.core

/**
 * The word/phrase list that tells the offline recogniser (Vosk) what you are likely to say, so it picks
 * "slot" instead of "lot", "left" instead of "lift", "Valkyrie" instead of "while Kerry".
 *
 * Vosk turns this list into a small bigram language model, and drops any word that is not in the model's own
 * dictionary. Two consequences handled here:
 *  - **Phrases that look like real commands** are included ("hog rider left bridge", "slot two middle",
 *    "learn hand ..."), so the likely word-after-word pairs are favoured. Single words are always included as well,
 *    so any order still works.
 *  - **Card names the model has never heard of** (a rare name may simply be missing) would vanish. For each such
 *    word, a few real dictionary words that *sound* like it are added as stand-ins; [VoiceCorrector] and the card
 *    matcher already turn those sound-alikes back into the card. [Result.missingCardWords] tells the setup screen.
 *
 * `[unk]` is included so noise and other speech become "unknown" instead of being forced into a command word.
 * Pure Kotlin, unit-tested.
 */
object VoiceGrammar {

    class Result(
        /** Phrases to hand to Vosk (as a JSON array). Includes "[unk]". */
        val phrases: List<String>,
        /** Deck card words that are not in the model's dictionary (empty if the dictionary is unknown). */
        val missingCardWords: List<String>,
        /** The sound-alike words that were added in their place. */
        val standIns: List<String>,
    ) {
        fun toJson(): String = phrases.joinToString(",", "[", "]") { "\"" + it.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" }
    }

    private val VERBS = listOf("drop", "play", "put", "place", "deploy", "send", "cast", "throw", "use")
    private val SEPARATORS = listOf("then", "and", "next", "after")
    private val ORDINALS = listOf("first", "second", "third", "fourth", "one", "two", "three", "four")
    private val SLOT_WORDS = listOf("slot", "card", "number", "position")
    private val CONTROL = listOf(
        "cancel", "abort", "clear", "never mind", "pause", "hold", "resume", "again", "repeat",
        "double elixir", "triple elixir", "single elixir", "learn hand", "learn slot",
    )
    private val EXTRA_WORDS = listOf(
        "cheapest", "cheap", "priciest", "expensive", "biggest", "strongest", "best", "random", "any", "some", "spell",
        "princess", "crown", "stop", "continue", "more", "once", "again", "card",
    )
    private val ATTACK_TARGETS = listOf(
        "attack left tower", "attack right tower", "push left", "push right", "defend left", "defend right",
        "attack the king", "left princess tower", "right princess tower", "their king", "enemy king",
    )
    private val TARGETS = listOf(
        "left bridge", "right bridge", "middle", "left lane", "right lane", "left tower", "right tower",
        "behind the king", "in the middle", "left pocket", "right pocket", "the river", "behind the left tower",
        "behind the right tower", "enemy left tower", "their right tower",
    )

    /** [modelWords]: the model's dictionary (graph/words.txt), or null when unknown (then nothing is filtered). */
    fun build(catalog: CardCatalog, deckIds: Collection<String>, modelWords: Set<String>? = null): Result {
        val cards = deckIds.mapNotNull { catalog.byId(it) }
        val phrases = LinkedHashSet<String>()

        fun inModel(w: String) = modelWords == null || w in modelWords

        // ---- single words: every word the parser understands
        val words = LinkedHashSet<String>()
        words += TargetVocab.allWords
        words += VERBS + SEPARATORS + ORDINALS + SLOT_WORDS
        words += CONTROL.flatMap { it.split(' ') }
        words += listOf("hand", "elixir", "double", "triple", "single", "learn")
        words += EXTRA_WORDS
        words += MetaParser.WORDS
        val cardWords = LinkedHashSet<String>()
        for (c in cards) {
            cardWords += Text.tokenize(c.name)
            c.aliases.forEach { cardWords += Text.tokenize(it) }
        }
        words += cardWords
        for (w in words) phrases += w

        // ---- command-shaped phrases (bigram evidence). Card names are spoken as written.
        val names = cards.map { Text.tokenize(it.name).joinToString(" ") }
        for (n in names) {
            phrases += n
            for (t in TARGETS) phrases += "$n $t"
            for (t in ATTACK_TARGETS) phrases += "$n $t"
            phrases += "drop $n in the middle"
            phrases += "play $n"
        }
        for (o in listOf("one", "two", "three", "four")) for (slotWord in listOf("slot", "card")) {
            phrases += "$slotWord $o"
            for (t in TARGETS.take(8)) phrases += "$slotWord $o $t"
        }
        phrases += "first card"; phrases += "second card"; phrases += "third card"; phrases += "fourth card"
        for (c in CONTROL) phrases += c
        phrases += MetaParser.PHRASES
        for (n in names) phrases += "select $n"
        phrases += "select slot two"
        for (t in ATTACK_TARGETS) phrases += t
        phrases += "cheapest card"; phrases += "random card"; phrases += "any spell"; phrases += "one more"
        phrases += "cheapest card right bridge"; phrases += "random card middle"; phrases += "any spell right tower"
        if (names.size >= 2) phrases += "${names[0]} and ${names[1]} right bridge"
        if (names.size >= 4) phrases += "learn hand " + names.take(4).joinToString(" ")
        for (n in names) phrases += "learn slot two $n"
        if (names.size >= 2) phrases += "${names[0]} middle then ${names[1]} right bridge"

        // ---- words the model does not know: add sound-alikes that it does
        val missing = ArrayList<String>()
        val standIns = LinkedHashSet<String>()
        if (modelWords != null) {
            for (w in cardWords) {
                if (w in modelWords) continue
                missing += w
                for (s in soundAlikes(w, modelWords, 4)) { standIns += s }
            }
            for (s in standIns) phrases += s
        }

        phrases += "[unk]"
        // Drop phrases that contain nothing the model knows (Vosk would just warn), keep the rest as is.
        val kept = if (modelWords == null) phrases.toList()
        else phrases.filter { p -> p == "[unk]" || p.split(' ').any { inModel(it) } }
        return Result(kept, missing, standIns.toList())
    }

    /** Dictionary words that sound like [word]: close in length, similar letters, similar consonant skeleton. */
    fun soundAlikes(word: String, dictionary: Set<String>, max: Int): List<String> {
        if (word.length < 3) return emptyList()
        val key = Text.phoneticKey(word)
        val scored = ArrayList<Pair<String, Double>>()
        for (d in dictionary) {
            if (d.length < 3 || d.length > word.length + 2 || d.length < word.length - 2) continue
            if (d.any { it !in 'a'..'z' }) continue
            // Cheap pre-filter: same first sound or same skeleton start.
            val dk = Text.phoneticKey(d)
            if (dk.isNotEmpty() && key.isNotEmpty() && dk[0] != key[0] && d[0] != word[0]) continue
            val s = Text.fuzzyScore(d, word, 0.4)
            if (s >= 0.62) scored += d to s
        }
        return scored.sortedByDescending { it.second }.take(max).map { it.first }
    }

    /** Parses Kaldi's graph/words.txt ("word id" per line) into a set. */
    fun parseWordsTxt(text: String): Set<String> {
        val out = HashSet<String>()
        for (line in text.lineSequence()) {
            val sp = line.indexOf(' ')
            val w = if (sp < 0) line.trim() else line.substring(0, sp)
            if (w.isNotEmpty() && !w.startsWith("<") && !w.startsWith("#") && w != "!SIL") out += w
        }
        return out
    }
}
