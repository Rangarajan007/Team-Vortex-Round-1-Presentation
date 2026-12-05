package com.webapp.edithai.clash.desktop

import com.webapp.edithai.clash.core.*
import com.webapp.edithai.clash.vision.*
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * The PC counterpart of the Android ClashRuntime: it connects the shared, tested [Brain] and vision code to a
 * BlueStacks emulator through adb. Screenshots come from `adb exec-out screencap`, finger movements go out as
 * `input swipe` / `input tap`. The Brain runs on one thread (it is not thread-safe); screenshots on another;
 * taps on a third so a slow tap never blocks the Brain.
 */
class DesktopRuntime(val settings: DesktopSettings) {

    val clock = object : Clock { override fun nowMs() = System.nanoTime() / 1_000_000 }

    @Volatile var emulator: Emulator? = null
    @Volatile var armed = false; private set
    @Volatile var inBattle = false; private set

    /** Observers (the window). Called on worker threads: switch to the UI thread yourself. */
    val eventListeners = CopyOnWriteArrayList<(HudEvent) -> Unit>()
    val stateListeners = CopyOnWriteArrayList<(HudState) -> Unit>()

    private val brainExec = ScheduledThreadPoolExecutor(1) { r -> Thread(r, "clash-brain").also { it.isDaemon = true } }
    private val inputExec = Executors.newSingleThreadExecutor { r -> Thread(r, "clash-input").also { it.isDaemon = true } }

    private val templates = TemplateStore()
    private val frameProcessor = FrameProcessor(HandReader(templates), ElixirReader())
    @Volatile private var brain: Brain? = null
    @Volatile private var pendingLearn: PendingLearn? = null
    @Volatile private var layoutSnapshot: ScreenLayout? = null
    @Volatile private var deckSnapshot: Set<String> = emptySet()
    @Volatile private var probeUntil = 0L
    private val captureLock = Any()
    private var captureThread: Thread? = null

    init {
        templates.load(settings.templates)
        brainExec.scheduleWithFixedDelay({
            try { tick() } catch (t: Throwable) { Diagnostics.log("internal error: ${t.javaClass.simpleName}: ${t.message}") }
        }, 30, 30, TimeUnit.MILLISECONDS)
    }

    // ------------------------------------------------------------------ lifecycle

    /** Returns null on success, or a plain-English reason it could not start. */
    fun arm(): String? {
        if (emulator == null) return "Connect to BlueStacks first (press Find BlueStacks)."
        val layout = settings.layout
        if (layout == null || !layout.calibrated) return "Calibrate first."
        if (settings.deck.isEmpty()) return "Save your deck first."
        if (armed) return null
        Diagnostics.reset()
        Diagnostics.log("controller armed")
        brain = buildBrain()
        layoutSnapshot = layout
        deckSnapshot = settings.deck.toSet()
        armed = true
        ensureCapture()
        return null
    }

    fun disarm() {
        armed = false
        inBattle = false
        pendingLearn = null
        brain = null
        Diagnostics.log("controller stopped")
    }

    fun shutdown() {
        disarm()
        probeUntil = 0
        val t = synchronized(captureLock) { captureThread }
        t?.interrupt()
        t?.join(3000)
        brainExec.shutdownNow()
        inputExec.shutdownNow()
        emulator?.close()
    }

    fun buildBrain(): Brain {
        val s = settings
        val cfg = BrainConfig(elixirPolicy = s.elixirPolicy, tapMode = s.tapMode, streaming = s.streaming)
        val b = Brain(CardCatalog.default(), clock, actuator, hud, cfg)
        b.layout = s.layout
        b.setDeck(s.deck)
        b.setWordFixes(VoiceCorrector.parseCustom(s.wordFixes))
        b.learnHandler = { cards, slot -> pendingLearn = PendingLearn(cards.map { it.id }, slot, clock.nowMs()) }
        return b
    }

    private fun tick() {
        if (!armed) return
        brain?.tick()
        pendingLearn?.let { p ->
            if (clock.nowMs() - p.askedAt > LEARN_TIMEOUT_MS) {
                pendingLearn = null
                emit(HudEvent.Rejected("learn failed: no screen picture arrived. Is Screen reading green?"))
            }
        }
    }

    // ------------------------------------------------------------------ eyes: screenshots

    private fun wanted() = armed || clock.nowMs() < probeUntil

    private fun ensureCapture() {
        synchronized(captureLock) {
            if (captureThread != null) return
            captureThread = Thread({ captureLoop() }, "clash-capture").also { it.isDaemon = true; it.start() }
        }
    }

    private fun captureLoop() {
        var failures = 0
        while (true) {
            synchronized(captureLock) {
                if (!wanted()) { captureThread = null; return }
            }
            val t0 = System.nanoTime()
            val emu = emulator
            try {
                if (emu == null) throw AdbException("not connected to BlueStacks")
                val frame = Frames.decode(emu.screenshotPng()) ?: throw AdbException("the screenshot could not be decoded")
                failures = 0
                handleFrame(frame, clock.nowMs())
            } catch (e: InterruptedException) {
                synchronized(captureLock) { captureThread = null }
                return
            } catch (e: AdbException) {
                Diagnostics.frameFailed(e.message ?: "screenshot failed")
                failures++
                pause(minOf(2000L, 300L * failures))
            } catch (t: Throwable) {
                Diagnostics.frameFailed("${t.javaClass.simpleName}: ${t.message}")
                pause(800)
            }
            val spent = (System.nanoTime() - t0) / 1_000_000
            if (spent < MIN_FRAME_GAP_MS) pause(MIN_FRAME_GAP_MS - spent)
        }
    }

    private fun pause(ms: Long) { try { Thread.sleep(ms) } catch (e: InterruptedException) { Thread.currentThread().interrupt() } }

    private fun handleFrame(frame: PixelSource, atMs: Long) {
        val lay = layoutSnapshot ?: settings.layout
        val deck = if (armed) deckSnapshot else settings.deck.toSet()
        val pending = pendingLearn
        val r = frameProcessor.process(frame, lay, deck, armed, pending, atMs)
        inBattle = r.inBattle
        if (r.learnDone && pendingLearn === pending) pendingLearn = null
        for (m in r.messages) emit(HudEvent.Info(m))
        // The brain gets the reading first; saving the learned cards to disk (slow on some PCs) must not hold it up.
        val b = brain
        val reading = r.reading
        if (b != null && reading != null) brainExec.execute { if (brain === b) b.onVision(reading) }
        if (r.templatesChanged) settings.templates = templates.export()
    }

    /** One screenshot for the calibration window. Throws [AdbException] with the reason. */
    fun grabScreenshot(): PixelSource {
        val emu = emulator ?: throw AdbException("not connected to BlueStacks")
        return Frames.decode(emu.screenshotPng()) ?: throw AdbException("the screenshot could not be decoded")
    }

    /** Self-test for the eyes: read the screen for [ms] ms without arming the controller. */
    fun testScreen(ms: Long = 8000): String? {
        if (emulator == null) return "Connect to BlueStacks first."
        Diagnostics.log("screen test for ${ms / 1000}s")
        probeUntil = clock.nowMs() + ms
        ensureCapture()
        return null
    }

    // ------------------------------------------------------------------ ears: text in

    fun onTranscript(text: String, isFinal: Boolean) {
        if (text.isNotBlank()) {
            Diagnostics.heard(text)
            if (isFinal) Diagnostics.log("heard: $text")
        }
        brainExec.execute { brain?.onTranscript(text, isFinal) }
    }

    /** A command typed in the window: the same path as speech, so it is a full test of everything except the microphone. */
    fun typeCommand(text: String) {
        if (!armed) { emit(HudEvent.Info("Press Start first, then type or say a command.")); return }
        onTranscript(text, true)
    }

    // ------------------------------------------------------------------ hands: taps out

    private val actuator = object : Actuator {
        override fun execute(plan: GesturePlan, onDone: (ok: Boolean, tookMs: Long) -> Unit) {
            inputExec.execute {
                val t0 = System.nanoTime()
                val emu = emulator
                val ok = if (emu == null) false else try {
                    emu.shell(InputCommands.forPlan(plan, settings.swipeMs))
                } catch (t: Throwable) {
                    Diagnostics.log("tap failed: ${t.message}"); false
                }
                val took = (System.nanoTime() - t0) / 1_000_000
                Diagnostics.tap(ok, took)
                brainExec.execute { onDone(ok, took) }
            }
        }
    }

    private val hud = object : Hud {
        override fun onEvent(e: HudEvent) = emit(e)
        override fun onState(s: HudState) { for (l in stateListeners) runCatching { l(s) } }
    }

    private fun emit(e: HudEvent) {
        when (e) {
            is HudEvent.Played -> Diagnostics.log("played ${e.cardName} slot ${e.slot + 1} ${e.where} in ${e.reactionMs} ms")
            is HudEvent.Rejected -> Diagnostics.log("rejected: ${e.reason}")
            is HudEvent.Info -> Diagnostics.log(e.message)
            is HudEvent.Waiting -> Diagnostics.log(e.message)
            is HudEvent.Heard, is HudEvent.Dispatched -> {}
        }
        for (l in eventListeners) runCatching { l(e) }
    }

    /** Self-test for the hands: drag hand slot 1 to the middle of your side of the arena, with no voice involved. */
    fun testTap(): String? {
        if (emulator == null) return "Connect to BlueStacks first."
        val lay = settings.layout
        if (lay == null || !lay.calibrated) return "Calibrate first."
        val to = ArenaGeometry.toScreen(lay, Resolved(ArenaGeometry.CENTER_COL, 21.5f))
        val plan = GesturePlan(lay.slots[0], to, settings.tapMode)
        Diagnostics.log("test tap: slot 1 -> middle of your side (${settings.tapMode})")
        probeUntil = clock.nowMs() + 6000
        ensureCapture()
        actuator.execute(plan) { ok, took ->
            Diagnostics.log(if (ok) "test tap sent to BlueStacks in $took ms" else "test tap FAILED: adb could not deliver it")
            emit(HudEvent.Dispatched(ok, took))
        }
        return null
    }

    // ------------------------------------------------------------------ helpers for the window

    /** The health list: BlueStacks first, then the shared checks (screen, elixir bar, hand, voice, last tap). */
    fun checks(): List<Check> {
        val emu = emulator
        val first = if (emu != null) Check(Level.OK, "BlueStacks (ADB)", "connected: ${emu.name}")
        else Check(Level.BAD, "BlueStacks (ADB)", "not connected: press Find BlueStacks")
        return listOf(first) + Diagnostics.checks(armed, true, true).drop(1)
    }

    fun applyWordFixes() {
        val fixes = VoiceCorrector.parseCustom(settings.wordFixes)
        brainExec.execute { brain?.setWordFixes(fixes) }
    }

    fun understood(text: String): String? = buildBrain().understood(text)
    fun explain(text: String): String = buildBrain().explain(text)
    fun forgetTemplates() { templates.clear(); settings.clearTemplates() }
    fun enrolledCards(): Set<String> = templates.ids()

    companion object {
        private const val LEARN_TIMEOUT_MS = 8000L
        private const val MIN_FRAME_GAP_MS = 120L
    }
}
