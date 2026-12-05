package com.webapp.edithai.clash

import com.webapp.edithai.clash.core.*

class FakeClock(var t: Long = 0L) : Clock {
    override fun nowMs(): Long = t
}

class RecordingActuator(var autoComplete: Boolean = true, var tookMs: Long = 12) : Actuator {
    val plans = ArrayList<GesturePlan>()
    private var pendingDone: ((Boolean, Long) -> Unit)? = null
    override fun execute(plan: GesturePlan, onDone: (ok: Boolean, tookMs: Long) -> Unit) {
        plans += plan
        if (autoComplete) onDone(true, tookMs) else pendingDone = onDone
    }
    fun finish() { pendingDone?.invoke(true, tookMs); pendingDone = null }
}

class RecordingHud : Hud {
    val events = ArrayList<HudEvent>()
    var state: HudState? = null
    override fun onEvent(e: HudEvent) { events += e }
    override fun onState(s: HudState) { state = s }
    fun played() = events.filterIsInstance<HudEvent.Played>()
    fun rejected() = events.filterIsInstance<HudEvent.Rejected>().map { it.reason }
}

fun testLayout() = ScreenLayout(
    screenW = 1080, screenH = 2400,
    bridgeLeft = Pt(270f, 1000f), bridgeRight = Pt(810f, 1000f),
    slots = (0..3).map { Pt(330f + it * 160f, 2100f) },
    nextCard = Pt(120f, 2150f),
    elixirLeft = Pt(216f, 2340f), elixirRight = Pt(1050f, 2340f),
    calibrated = true,
)

val catalog: CardCatalog = CardCatalog.default()

fun deckIds(vararg names: String): List<String> = names.map { n ->
    requireNotNull(catalog.findExact(n)) { "unknown card in test: $n" }.id
}

fun matcherFor(vararg deck: String): CardMatcher = CardMatcher(catalog).also { it.deckIds = deckIds(*deck).toSet() }

fun parserFor(vararg deck: String): CommandParser = CommandParser(matcherFor(*deck))

fun parse(text: String, vararg deck: String): List<ParsedItem> = parserFor(*deck).parse(Text.tokenize(text))

val DECK = arrayOf("Valkyrie", "Fireball", "Zap", "Hog Rider", "Musketeer", "Ice Spirit", "Cannon", "The Log")
