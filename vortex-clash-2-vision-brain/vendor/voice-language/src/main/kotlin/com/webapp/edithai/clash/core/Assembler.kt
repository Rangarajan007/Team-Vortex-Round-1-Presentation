package com.webapp.edithai.clash.core

/** A command the assembler decided to act on. [seenAtMs] is when it first parsed as complete (for latency stats). */
data class Committed(val item: ParsedItem, val seenAtMs: Long, val fromPartial: Boolean)

/**
 * Sits between the speech engine and the controller. Recognizers only emit a "final" result after they hear
 * a pause, which costs 0.5-1 s. This acts on streaming partial results instead: a command is released as soon
 * as it parses as complete AND has stopped changing for [stableMs]. Words already acted on are remembered
 * (by token count) so the later "final" result does not trigger them twice.
 */
class StreamAssembler(
    private val parser: CommandParser,
    var stableMs: Long = 140,
    var slowStableMs: Long = 420,
    var streaming: Boolean = true,
    /**
     * A card named with no location ("hog rider") is released after the words have stopped changing this long, so the
     * brain can play it at its usual spot. Negative = never (the brain then waits for a location from the next phrase).
     */
    var bareCardMs: Long = -1,
) {
    /** Repairs mis-heard command words ("a lot two" -> "slot two") before parsing. */
    var corrector: VoiceCorrector? = null

    private var consumed = 0
    private var lastTokens: List<String> = emptyList()
    private var lastChangeAt = 0L
    private val firstSeen = HashMap<Int, Long>()

    private fun tokensOf(text: String): List<String> {
        val raw = Text.tokenize(text)
        return corrector?.correct(raw) ?: raw
    }

    fun onPartial(text: String, now: Long): List<Committed> {
        val tokens = tokensOf(text)
        if (tokens != lastTokens) {
            lastTokens = tokens
            lastChangeAt = now
        }
        if (!streaming) return emptyList()
        return evaluate(tokens, now, isFinal = false)
    }

    fun onFinal(text: String, now: Long): List<Committed> {
        val tokens = tokensOf(text)
        val out = evaluate(tokens, now, isFinal = true)
        reset()
        return out
    }

    /** Call periodically so the stability timers can fire even when no new partial arrives. */
    fun tick(now: Long): List<Committed> {
        if (!streaming || lastTokens.isEmpty()) return emptyList()
        return evaluate(lastTokens, now, isFinal = false)
    }

    fun reset() {
        consumed = 0
        lastTokens = emptyList()
        firstSeen.clear()
    }

    private fun isComplete(item: ParsedItem): Boolean = when (item) {
        is PlayItem -> item.target != null
        is OrphanTarget -> true
        is ControlItem -> !item.requiresFinal
    }

    private fun isDefinite(item: ParsedItem): Boolean = when (item) {
        is PlayItem -> item.target?.isDefinite ?: false
        is OrphanTarget -> item.target.isDefinite
        is ControlItem -> true
    }

    private fun evaluate(tokens: List<String>, now: Long, isFinal: Boolean): List<Committed> {
        if (consumed > tokens.size) consumed = tokens.size
        val items = parser.parse(tokens, consumed)
        val out = ArrayList<Committed>()
        for ((idx, item) in items.withIndex()) {
            val isLast = idx == items.lastIndex && item.endToken >= tokens.size - 1
            val bare = item is PlayItem && item.target == null
            // A bare card is releasable once something else follows it, or once it has been the last word for a while.
            val bareReady = bare && bareCardMs >= 0 && (!isLast || now - lastChangeAt >= bareCardMs)
            val complete = isComplete(item) || bareReady
            if (complete) firstSeen.putIfAbsent(item.startToken, now)
            if (!isFinal) {
                if (!complete) break // keep order: nothing after an unfinished command may jump the queue
                if (isLast && !bare) {
                    val need = if (isDefinite(item)) stableMs else slowStableMs
                    if (now - lastChangeAt < need) break
                }
            }
            val seen = firstSeen[item.startToken] ?: now
            out += Committed(item, seen, fromPartial = !isFinal)
            consumed = item.endToken + 1
        }
        return out
    }
}
