package com.webapp.edithai.clash.core

import kotlin.math.max
import kotlin.math.min

/** Text helpers shared by the card matcher and the command parser. Pure Kotlin so they unit-test on the JVM. */
object Text {
    private val numberWords = mapOf(
        "0" to "zero", "1" to "one", "2" to "two", "3" to "three", "4" to "four", "5" to "five",
        "6" to "six", "7" to "seven", "8" to "eight", "9" to "nine", "10" to "ten",
    )

    /** Lower-case, strip dots/apostrophes (P.E.K.K.A -> pekka), split on everything else, spell out digits. */
    fun tokenize(raw: String): List<String> {
        val cleaned = raw.lowercase()
            .replace(".", "").replace("'", "").replace("’", "").replace("`", "")
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()
        if (cleaned.isEmpty()) return emptyList()
        return cleaned.split(' ').map { numberWords[it] ?: it }
    }

    fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = min(min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
            }
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }

    fun similarity(a: String, b: String): Double {
        val m = max(a.length, b.length)
        if (m == 0) return 1.0
        return 1.0 - levenshtein(a, b).toDouble() / m
    }

    /**
     * Cheap consonant-skeleton key so "valkyrie", "valkerie" and "val kerry" collapse to the same key.
     * Not a real Metaphone; just enough to tolerate speech-recognizer spellings of card names.
     */
    fun phoneticKey(s: String): String {
        var t = s.lowercase().filter { it in 'a'..'z' }
        t = t.replace("ph", "f").replace("ck", "k").replace("kn", "n").replace("wr", "r")
            .replace("qu", "kw").replace("x", "ks").replace("c", "k").replace("sh", "s").replace("ch", "s")
        val sb = StringBuilder()
        for ((i, ch0) in t.withIndex()) {
            if (i == 0 && ch0 == 'w') { sb.append('f'); continue }   // recognisers swap leading v/w ("while Kerry")
            if (ch0 in "aeiouyhw") {
                if (i == 0) sb.append(ch0)
                continue
            }
            val ch = when (ch0) { 'b' -> 'p'; 'd' -> 't'; 'g' -> 'k'; 'v' -> 'f'; 'z' -> 's'; 'j' -> 's'; else -> ch0 }
            if (sb.isEmpty() || sb[sb.length - 1] != ch) sb.append(ch)
        }
        return sb.toString()
    }

    /**
     * Combined fuzzy score in 0..1 between a spoken window (tokens joined) and a candidate name.
     * The phonetic score is only trusted when the two strings are also roughly the same length and
     * share at least [minLetterForPhonetic] letter similarity; without that, unrelated words collide
     * ("great" and "cart" have the same consonant skeleton).
     */
    fun fuzzyScore(spoken: String, candidate: String, minLetterForPhonetic: Double = 0.0): Double {
        if (spoken == candidate) return 1.0
        val letter = similarity(spoken, candidate)
        val ratio = spoken.length.toDouble() / max(1, candidate.length)
        if (ratio < 0.7 || ratio > 1.4 || letter < minLetterForPhonetic) return letter
        val ks = phoneticKey(spoken)
        val kc = phoneticKey(candidate)
        val phon = if (ks.length >= 3 && kc.length >= 3) similarity(ks, kc) * 0.95 else 0.0
        return max(letter, phon)
    }
}
