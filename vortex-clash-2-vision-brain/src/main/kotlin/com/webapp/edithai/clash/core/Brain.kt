package com.webapp.edithai.clash.core

enum class TapMode { DRAG, TAP_TAP }

/** What to do when a card costs more elixir than we have. */
enum class ElixirPolicy {
    /** Hold the command and fire the moment the elixir is there (up to [BrainConfig.maxWaitMs]). */
    WAIT,
    /** Refuse immediately. */
    DROP,
    /** Tap regardless (the game itself will reject it). */
    IGNORE,
}

/** What to do when a card is named with no location ("hog rider"). */
enum class BareCardMode {
    /** Play it at its usual spot unless a location follows within a moment. */
    PLAY_DEFAULT,
    /** Hold the card and wait (a few seconds) for a location, as in "fireball ... right bridge". */
    WAIT_FOR_LOCATION,
}

class BrainConfig(
    var elixirPolicy: ElixirPolicy = ElixirPolicy.WAIT,
    var maxWaitMs: Long = 3500,
    var tapMode: TapMode = TapMode.DRAG,
    var streaming: Boolean = true,
    var stableMs: Long = 140,
    var slowStableMs: Long = 420,
    var pendingTargetMs: Long = 4000,
    var bareCardMode: BareCardMode = BareCardMode.PLAY_DEFAULT,
    /** A lone card name is released after the words stop changing this long. */
    var bareCardMs: Long = 600,
    /** ...and then still waits this long for a location before it is played at the usual spot. */
    var bareGraceMs: Long = 300,
    /** A card picked with "select ..." stays selected this long; a location said within it plays that card. */
    var selectionMs: Long = 15_000,
)

/**
 * One touch gesture. [selectOnly] means "just tap the card at [from]" (select it, do not deploy it): [to] equals
 * [from] and the [mode] is ignored.
 */
data class GesturePlan(val from: Pt, val to: Pt, val mode: TapMode, val selectOnly: Boolean = false)

/** The card picked by "select ...": it is tapped in the hand, nothing is deployed. */
data class SelectedCard(val ref: CardRef, val name: String, val slot: Int, val atMs: Long)

enum class SelectProblem { PAUSED, NOT_CALIBRATED, HAND_UNKNOWN, NOT_IN_HAND, INVALID }

/** What [Brain.select] did: the tap was queued, or the reason it could not be. */
sealed interface SelectResult {
    data class Queued(val name: String, val slot: Int) : SelectResult
    data class Refused(val problem: SelectProblem, val reason: String) : SelectResult
}

/** The words of a sentence as the parser sees them, without running anything (see [Brain.preview]). */
class Preview(val tokens: List<String>, val items: List<ParsedItem>, val reserved: Set<String>)

/** Performs the touch on the phone. Must call [onDone] exactly once. */
interface Actuator {
    fun execute(plan: GesturePlan, onDone: (ok: Boolean, tookMs: Long) -> Unit)
}

sealed interface HudEvent {
    data class Heard(val text: String, val partial: Boolean, val understood: String? = null) : HudEvent
    data class Played(
        val cardName: String, val slot: Int, val where: String,
        val reactionMs: Long, val waitedMs: Long, val note: String?,
    ) : HudEvent
    data class Waiting(val message: String) : HudEvent
    data class Rejected(val reason: String) : HudEvent
    data class Info(val message: String) : HudEvent
    data class Dispatched(val ok: Boolean, val tookMs: Long) : HudEvent
}

data class HudState(
    val elixir: Double,
    val multiplier: Int,
    val hand: List<String?>,
    val next: String?,
    val queued: Int,
    val paused: Boolean,
    val visionAgeMs: Long?,
    /** Milliseconds since the elixir bar was last actually read; null = never read (the number is an estimate). */
    val elixirAgeMs: Long? = null,
)

interface Hud {
    fun onEvent(e: HudEvent)
    fun onState(s: HudState)
}

/**
 * The decision-maker: speech text in, taps out. Not thread-safe; the Android layer calls every method
 * from one thread.
 *
 * Every tap is the direct result of something the player said. There is no autonomous play.
 */
class Brain(
    val catalog: CardCatalog,
    private val clock: Clock,
    private val actuator: Actuator,
    private val hud: Hud,
    val config: BrainConfig = BrainConfig(),
    private val random: kotlin.random.Random = kotlin.random.Random.Default,
) {
    private class PendingPlay(val ref: CardRef, val spec: TargetSpec, val seenAtMs: Long, val selectOnly: Boolean = false) {
        var waitStartedAt = 0L
    }

    private val matcher = CardMatcher(catalog)
    private val parser = CommandParser(matcher)
    private val assembler = StreamAssembler(parser, config.stableMs, config.slowStableMs, config.streaming)
        .also { it.bareCardMs = if (config.bareCardMode == BareCardMode.PLAY_DEFAULT) config.bareCardMs else -1 }

    val elixir = ElixirModel(clock)
    val hand = HandTracker()

    var layout: ScreenLayout? = null
    /** (cards, slot): slot is null for "learn hand" (cards in slot order) or 0..3 for "learn slot N card". */
    var learnHandler: ((List<CardInfo>, Int?) -> Unit)? = null
    var paused: Boolean = false
        private set

    private val queue = ArrayDeque<PendingPlay>()
    private var deferred: PendingPlay? = null
    private var pendingCard: CardRef? = null
    private var pendingCardAt = 0L
    private var pendingSeenAt = 0L
    /** The card picked by "select ...", until it is played, cancelled or expires. */
    var selection: SelectedCard? = null
        private set
    val hasPendingCard: Boolean get() = pendingCard != null
    /** The lane (left/right) of the last play: "push" or a lone "fireball" goes there. Null until you name one. */
    private var lastLane: Horiz? = null
    private var busy = false
    private var busySince = 0L
    private var lastPlay: Pair<CardRef, TargetSpec>? = null
    private var lastStateAt = 0L
    private var lastElixirMeasureAt = 0L

    private var deckIds: List<String> = emptyList()
    private var wordFixes: Map<String, String> = emptyMap()

    fun setDeck(ids: List<String>) {
        deckIds = ids
        matcher.deckIds = ids.toSet()
        rebuildCorrector()
    }

    /** The player's own "heard = meant" word fixes (see [VoiceCorrector.parseCustom]). */
    fun setWordFixes(fixes: Map<String, String>) {
        wordFixes = fixes
        rebuildCorrector()
    }

    private fun rebuildCorrector() {
        assembler.corrector = VoiceCorrector.forDeck(catalog, deckIds, wordFixes)
    }

    init { rebuildCorrector() }

    /** What the speech was understood as, when different from what was heard (e.g. "a lot two" -> "slot two"). */
    private fun understoodAs(text: String): String? = assembler.corrector?.describe(Text.tokenize(text))

    /** Public form for the mic test: "a lot two" -> "slot two" (null when nothing was changed). */
    fun understood(text: String): String? = understoodAs(text)

    /** Parses a sentence without running it: the corrected words and what the parser found. Changes no state. */
    fun preview(text: String): Preview {
        val raw = Text.tokenize(text)
        val tokens = assembler.corrector?.correct(raw) ?: raw
        return Preview(tokens, parser.parse(tokens), matcher.reservedWords)
    }

    /** Runs a spoken control word (cancel, pause, resume, repeat) exactly as if the parser had heard it. */
    fun apply(kind: ControlKind) = control(ControlItem(kind, startToken = 0, endToken = 0))

    /**
     * "Select Knight": taps the card in your hand and does nothing else. It is a separate step from playing: the
     * card stays selected (see [selection]) so a location said next ("left bridge", "enemy right tower") plays it.
     * [ref] is a [CardRef.Named] (found through the hand reading) or a [CardRef.Slot].
     */
    fun select(ref: CardRef): SelectResult {
        if (paused) return SelectResult.Refused(SelectProblem.PAUSED, "The controller is paused.")
        val lay = layout
        if (lay == null || !lay.calibrated) {
            return SelectResult.Refused(SelectProblem.NOT_CALIBRATED, "Calibration is not done yet, so I do not know where your cards are.")
        }
        if (ref is CardRef.Pick) return SelectResult.Refused(SelectProblem.INVALID, "Name a card or a slot to select.")
        val r = resolveCard(ref)
        if (r.error != null) {
            val problem = if (!hand.anyKnown() && ref is CardRef.Named) SelectProblem.HAND_UNKNOWN else SelectProblem.NOT_IN_HAND
            val reason = when (problem) {
                SelectProblem.HAND_UNKNOWN -> "I cannot see your hand yet. Say a slot number instead, for example \"select slot two\"."
                else -> "${r.card?.name ?: "That card"} is not in your hand right now."
            }
            return SelectResult.Refused(problem, reason)
        }
        queue.addLast(PendingPlay(ref, TargetSpec(), clock.nowMs(), selectOnly = true))
        pump()
        return SelectResult.Queued(r.card?.name ?: "slot ${r.slot + 1}", r.slot)
    }

    fun applyConfig() {
        assembler.stableMs = config.stableMs
        assembler.slowStableMs = config.slowStableMs
        assembler.streaming = config.streaming
        assembler.bareCardMs = if (config.bareCardMode == BareCardMode.PLAY_DEFAULT) config.bareCardMs else -1
    }

    // ------------------------------------------------------------------ inputs

    fun onTranscript(text: String, isFinal: Boolean) {
        val now = clock.nowMs()
        hud.onEvent(HudEvent.Heard(text, !isFinal, understoodAs(text)))
        val committed = if (isFinal) assembler.onFinal(text, now) else assembler.onPartial(text, now)
        for (c in committed) handle(c)
        pump()
    }

    fun onVision(r: VisionReading) {
        if (!r.inBattle) return
        hand.apply(r)
        r.elixir?.let { elixir.measure(it, r.atMs); lastElixirMeasureAt = clock.nowMs() }
        pump()
    }

    /** Call every ~30-50 ms while armed. */
    fun tick() {
        val now = clock.nowMs()
        for (c in assembler.tick(now)) handle(c)
        if (busy && now - busySince > 1500) {
            busy = false
            hud.onEvent(HudEvent.Rejected("tap timed out (is the accessibility service still running?)"))
        }
        selection?.let {
            if (now - it.atMs > config.selectionMs) {
                selection = null
                hud.onEvent(HudEvent.Info("selection expired: ${it.name}"))
            }
        }
        val waiting = pendingCard
        if (waiting != null) {
            if (config.bareCardMode == BareCardMode.PLAY_DEFAULT) {
                // No location came in the grace period: play the card at its usual spot.
                if (now - pendingCardAt >= config.bareGraceMs) { pendingCard = null; playAtUsualSpot(waiting, pendingSeenAt) }
            } else if (now - pendingCardAt > config.pendingTargetMs) pendingCard = null
        }
        pump()
        if (now - lastStateAt >= 200) {
            lastStateAt = now
            hud.onState(
                HudState(
                    elixir = elixir.now(), multiplier = elixir.multiplier, hand = hand.slots.toList(),
                    next = hand.next, queued = queue.size, paused = paused,
                    visionAgeMs = if (hand.lastVisionAtMs == 0L) null else now - hand.lastVisionAtMs,
                    elixirAgeMs = if (lastElixirMeasureAt == 0L) null else now - lastElixirMeasureAt,
                ),
            )
        }
    }

    /** Dry run for the setup screen: what would this sentence do? Changes no state. */
    fun explain(text: String): String {
        val raw = Text.tokenize(text)
        val tokens = assembler.corrector?.correct(raw) ?: raw
        val items = parser.parse(tokens)
        if (items.isEmpty()) return "Nothing recognised."
        val lay = layout
        val fixed = if (tokens != raw) "(understood as: ${tokens.joinToString(" ")})\n" else ""
        return fixed + items.joinToString("\n") { item ->
            when (item) {
                is PlayItem -> {
                    val card = when (val r = item.card) {
                        is CardRef.Named -> r.card
                        is CardRef.Slot -> catalog.byId(hand.slots[r.index])
                        is CardRef.Pick -> null
                    }
                    val label = when (val r = item.card) {
                        is CardRef.Named -> r.card.name + " (" + (if (r.card.elixir > 0) "${r.card.elixir} elixir" else "variable cost") + ")"
                        is CardRef.Slot -> "slot ${r.index + 1}" + (card?.let { " = ${it.name}" } ?: "")
                        is CardRef.Pick -> pickLabel(r.kind)
                    }
                    val spec = item.target
                    if (spec == null) {
                        if (config.bareCardMode == BareCardMode.WAIT_FOR_LOCATION) "$label -> (no location yet, say one next)"
                        else if (item.card is CardRef.Pick) "$label -> (no location: plays at the usual spot of the card it picks)"
                        else {
                            val usual = usualSpot(card)
                            val res = ArenaGeometry.resolve(withLane(usual), card?.isSpellLike ?: false)
                            "$label -> (no location: usual spot = ${usual.describe()}" + (res?.let { ", tile(%.1f, %.1f)".format(it.col, it.row) } ?: "") + ")"
                        }
                    } else {
                        val res = ArenaGeometry.resolve(withLane(spec), card?.isSpellLike ?: false)
                        if (res == null) "$label -> ${spec.describe()}: need left or right"
                        else {
                            val px = if (lay != null && lay.calibrated) ArenaGeometry.toScreen(lay, res) else null
                            "$label -> ${spec.describe()} = tile(%.1f, %.1f)".format(res.col, res.row) +
                                (px?.let { " px(%d, %d)".format(it.x.toInt(), it.y.toInt()) } ?: "") +
                                (res.note?.let { " [$it]" } ?: "")
                        }
                    }
                }
                is OrphanTarget -> "location only: ${item.target.describe()}"
                is ControlItem -> when (item.kind) {
                    ControlKind.LEARN ->
                        if (item.learnSlot != null && item.cards.isNotEmpty()) "learn slot ${item.learnSlot + 1}: ${item.cards.first().name}"
                        else "learn hand: " + item.cards.joinToString(", ") { it.name }
                    ControlKind.RATE -> "elixir rate x${item.rate}"
                    else -> item.kind.name.lowercase()
                }
            }
        }
    }

    // ------------------------------------------------------------------ command handling

    private fun handle(c: Committed) {
        val now = clock.nowMs()
        when (val item = c.item) {
            is PlayItem -> {
                val spec = item.target
                if (spec == null) {
                    // A card heard with no location waits for one - but only if we are quite sure it was that card,
                    // otherwise stray chatter followed by "left" would fire a tap.
                    val sure = (item.card as? CardRef.Named)?.score?.let { it >= 0.9 } ?: true
                    if (sure) {
                        pendingCard = item.card
                        pendingCardAt = now
                        pendingSeenAt = c.seenAtMs
                        if (config.bareCardMode == BareCardMode.WAIT_FOR_LOCATION) hud.onEvent(HudEvent.Waiting("${label(item.card)}: where?"))
                    }
                } else enqueue(item.card, spec, c.seenAtMs)
            }
            is OrphanTarget -> {
                val pc = pendingCard
                val sel = selection
                if (pc != null && now - pendingCardAt <= config.pendingTargetMs) {
                    pendingCard = null
                    enqueue(pc, item.target, c.seenAtMs)
                } else if (sel != null && now - sel.atMs <= config.selectionMs) {
                    // The player picked a card with "select ...": this location is where it goes.
                    enqueue(sel.ref, item.target, c.seenAtMs)
                } else hud.onEvent(HudEvent.Info("heard \"${item.target.describe()}\" but no card was named"))
            }
            is ControlItem -> control(item)
        }
    }

    private fun control(item: ControlItem) {
        when (item.kind) {
            ControlKind.CANCEL -> {
                val n = queue.size + (if (pendingCard != null) 1 else 0) + (if (selection != null) 1 else 0)
                queue.clear(); deferred = null; pendingCard = null; selection = null
                hud.onEvent(HudEvent.Info(if (n == 0) "nothing to cancel" else "cancelled $n"))
            }
            ControlKind.PAUSE -> {
                paused = true; queue.clear(); deferred = null; pendingCard = null; selection = null
                hud.onEvent(HudEvent.Info("paused - say \"resume\""))
            }
            ControlKind.RESUME -> { paused = false; hud.onEvent(HudEvent.Info("resumed")) }
            ControlKind.REPEAT -> {
                val last = lastPlay
                if (last == null) reject("nothing to repeat") else enqueue(last.first, last.second, clock.nowMs())
            }
            ControlKind.RATE -> {
                elixir.setMultiplier(item.rate)
                hud.onEvent(HudEvent.Info("elixir rate x${item.rate}"))
            }
            ControlKind.LEARN -> {
                val h = learnHandler
                if (item.cards.isEmpty()) reject("learn: no card names heard")
                else if (h == null) reject("learning is not available")
                else {
                    h(item.cards, item.learnSlot)
                    hud.onEvent(
                        HudEvent.Info(
                            if (item.learnSlot != null) "learning slot ${item.learnSlot + 1}: ${item.cards.first().name}"
                            else "learning hand: " + item.cards.joinToString(", ") { it.name },
                        ),
                    )
                }
            }
        }
    }

    private class CardResolution(val card: CardInfo?, val slot: Int, val error: String?)

    private fun resolveCard(ref: CardRef): CardResolution = when (ref) {
        is CardRef.Slot -> CardResolution(catalog.byId(hand.slots[ref.index]), ref.index, null)
        is CardRef.Pick -> CardResolution(null, -1, "internal: a pick must be resolved before it is played")
        is CardRef.Named -> {
            val slots = hand.slotsOf(ref.card.id)
            when {
                slots.isNotEmpty() -> CardResolution(ref.card, slots.first(), null)
                !hand.anyKnown() -> CardResolution(ref.card, -1, "can't see your hand yet - say \"slot two\" instead")
                else -> CardResolution(ref.card, -1, "${ref.card.name} isn't in your hand")
            }
        }
    }

    private fun label(ref: CardRef) = when (ref) {
        is CardRef.Named -> ref.card.name
        is CardRef.Slot -> "slot ${ref.index + 1}"
        is CardRef.Pick -> pickLabel(ref.kind)
    }

    private fun pickLabel(k: PickKind) = when (k) {
        PickKind.CHEAPEST -> "cheapest card"
        PickKind.PRICIEST -> "most expensive card you can afford"
        PickKind.RANDOM -> "a random card"
        PickKind.SPELL -> "a spell from your hand"
    }

    /**
     * Turns "cheapest card" / "random card" / "any spell" into the hand slot it means right now, skipping slots that
     * are already queued. Expensive and random picks prefer cards you can afford at the moment.
     */
    private fun concrete(ref: CardRef): CardRef? {
        if (ref !is CardRef.Pick) return ref
        if (!hand.anyKnown()) { reject("can't see your hand yet - say \"slot two\" instead"); return null }
        val taken = queue.map { resolveCard(it.ref).slot }.filter { it >= 0 }.toSet()
        val held = (0..3).filter { it !in taken }.mapNotNull { i -> catalog.byId(hand.slots[i])?.let { i to it } }
        if (held.isEmpty()) { reject("no card left to pick"); return null }
        // Variable-cost cards (Mirror) are only picked when nothing else is left.
        val priced = held.filter { it.second.elixir > 0 }.ifEmpty { held }
        val e = elixir.now() + 1e-9
        val affordable = priced.filter { it.second.elixir <= e }
        val chosen = when (ref.kind) {
            PickKind.CHEAPEST -> priced.minByOrNull { it.second.elixir }
            PickKind.PRICIEST -> affordable.maxByOrNull { it.second.elixir } ?: priced.minByOrNull { it.second.elixir }
            PickKind.RANDOM -> (affordable.ifEmpty { priced }).let { it[random.nextInt(it.size)] }
            PickKind.SPELL -> {
                val spells = held.filter { it.second.type == CardType.SPELL }
                if (spells.isEmpty()) { reject("no spell in your hand"); return null }
                spells.filter { it.second.elixir <= e }.ifEmpty { spells }.let { it[random.nextInt(it.size)] }
            }
        } ?: return null
        return CardRef.Slot(chosen.first)
    }

    // ------------------------------------------------------------------ the usual spot, lanes

    /**
     * Where a card goes when you name it and nothing else: attackers (Hog Rider, Giant, Balloon...) at the bridge of
     * your usual lane, spells and Miner-like cards on the enemy tower of that lane, support spells (Rage, Mirror,
     * Clone) and everything else in the middle of your side.
     */
    private fun usualSpot(card: CardInfo?): TargetSpec {
        val lane = lastLane ?: Horiz.RIGHT
        return when {
            card == null -> TargetSpec(Horiz.CENTER, Feature.MIDDLE)
            card.id in SUPPORT_SPELLS -> TargetSpec(Horiz.CENTER, Feature.MIDDLE, Side.OWN)
            card.isSpellLike -> TargetSpec(lane, Feature.TOWER, Side.ENEMY, intent = Intent.ATTACK)
            card.id in WIN_CONDITIONS -> TargetSpec(lane, Feature.BRIDGE, intent = Intent.ATTACK)
            else -> TargetSpec(Horiz.CENTER, Feature.MIDDLE)
        }
    }

    /** "push", "attack tower", "hog rider enemy tower": no side said, so use the lane you used last (right at first). */
    private fun withLane(spec: TargetSpec): TargetSpec {
        val wantsEnemy = spec.intent != Intent.NONE || spec.side == Side.ENEMY
        val needsLane = spec.feature == null || spec.feature == Feature.BRIDGE || spec.feature == Feature.TOWER ||
            spec.feature == Feature.LANE || spec.feature == Feature.POCKET
        return if (wantsEnemy && spec.horiz == null && needsLane) spec.copy(horiz = lastLane ?: Horiz.RIGHT) else spec
    }

    private fun playAtUsualSpot(ref: CardRef, seenAt: Long) {
        val concrete = concrete(ref) ?: return
        enqueue(concrete, usualSpot(resolveCard(concrete).card), seenAt)
    }

    private fun reject(reason: String) = hud.onEvent(HudEvent.Rejected(reason))

    private fun enqueue(ref0: CardRef, spec0: TargetSpec, seenAt: Long) {
        if (paused) { reject("paused"); return }
        val ref = concrete(ref0) ?: return
        val r = resolveCard(ref)
        if (r.error != null) { reject(r.error); return }
        val spec = withLane(spec0)
        if (ArenaGeometry.resolve(spec, r.card?.isSpellLike ?: false) == null) {
            reject("${spec.describe()}: say left or right"); return
        }
        if (spec.horiz == Horiz.LEFT || spec.horiz == Horiz.RIGHT) lastLane = spec.horiz
        selection = null
        queue.addLast(PendingPlay(ref, spec, seenAt))
    }

    // ------------------------------------------------------------------ firing

    private fun pump() {
        if (busy) return
        while (true) {
            val p = queue.firstOrNull() ?: return
            if (paused) { queue.clear(); deferred = null; return }
            val lay = layout
            if (lay == null || !lay.calibrated) {
                queue.removeFirst(); reject("not calibrated yet - run Calibrate first"); continue
            }
            val r = resolveCard(p.ref)
            if (r.error != null) { queue.removeFirst(); deferred = null; reject(r.error); continue }
            val card = r.card
            val cost = card?.elixir ?: 0
            val now = clock.nowMs()

            if (p.selectOnly) {
                // A tap on the card, nothing else: no elixir check, nothing is spent, the hand does not change.
                queue.removeFirst(); deferred = null
                val at = lay.slots[r.slot]
                val name = card?.name ?: "slot ${r.slot + 1}"
                selection = SelectedCard(if (card != null) CardRef.Named(card) else CardRef.Slot(r.slot), name, r.slot, now)
                busy = true
                busySince = now
                hud.onEvent(HudEvent.Info("selected $name (slot ${r.slot + 1})"))
                actuator.execute(GesturePlan(at, at, config.tapMode, selectOnly = true)) { ok, took ->
                    busy = false
                    if (!ok) { selection = null }
                    hud.onEvent(HudEvent.Dispatched(ok, took))
                    pump()
                }
                return
            }

            if (config.elixirPolicy != ElixirPolicy.IGNORE && cost > 0 && elixir.now() + 1e-9 < cost) {
                if (p !== deferred) {
                    deferred = p
                    val wait = elixir.msUntil(cost.toDouble())
                    if (config.elixirPolicy == ElixirPolicy.DROP || wait > config.maxWaitMs) {
                        queue.removeFirst(); deferred = null
                        reject("not enough elixir for ${card?.name} (need $cost, have %.1f)".format(elixir.now()))
                        continue
                    }
                    p.waitStartedAt = now
                    hud.onEvent(HudEvent.Waiting("${card?.name}: waiting %.1fs for elixir".format(wait / 1000.0)))
                }
                return
            }

            val resolved = ArenaGeometry.resolve(p.spec, card?.isSpellLike ?: false)
            if (resolved == null) { queue.removeFirst(); deferred = null; reject("${p.spec.describe()}: say left or right"); continue }

            queue.removeFirst(); deferred = null
            val from = lay.slots[r.slot]
            val to = ArenaGeometry.toScreen(lay, resolved)
            val waited = if (p.waitStartedAt > 0) now - p.waitStartedAt else 0L
            if (cost > 0) elixir.spend(cost.toDouble())
            hand.onPlayed(r.slot)
            lastPlay = (if (card != null) CardRef.Named(card) else p.ref) to p.spec
            busy = true
            busySince = now
            hud.onEvent(
                HudEvent.Played(
                    cardName = card?.name ?: "slot ${r.slot + 1}", slot = r.slot, where = p.spec.describe(),
                    reactionMs = (now - p.seenAtMs - waited).coerceAtLeast(0), waitedMs = waited, note = resolved.note,
                ),
            )
            actuator.execute(GesturePlan(from, to, config.tapMode)) { ok, took ->
                busy = false
                hud.onEvent(HudEvent.Dispatched(ok, took))
                pump()
            }
            return
        }
    }

    private companion object {
        val SUPPORT_SPELLS = setOf("rage", "mirror", "clone")
        val WIN_CONDITIONS = setOf(
            "hog-rider", "giant", "balloon", "golem", "royal-giant", "lava-hound", "battle-ram", "royal-hogs",
            "ram-rider", "goblin-giant", "elixir-golem", "giant-skeleton",
        )
    }
}
