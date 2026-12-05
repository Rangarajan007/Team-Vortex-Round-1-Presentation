package com.webapp.edithai.clash.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import com.webapp.edithai.clash.core.*
import com.webapp.edithai.clash.vision.*
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Wraps a software Bitmap as a [PixelSource]. */
private class BitmapPixels(private val bmp: Bitmap) : PixelSource {
    override val width get() = bmp.width
    override val height get() = bmp.height
    override fun argb(x: Int, y: Int): Int = bmp.getPixel(x.coerceIn(0, bmp.width - 1), y.coerceIn(0, bmp.height - 1))
}

/**
 * Process-wide glue between the three Android components (setup activity, voice service, accessibility service)
 * and the pure-Kotlin [Brain]. The Brain lives on one HandlerThread; screenshots are processed on the
 * accessibility service's capture thread; taps run on the main thread.
 */
object ClashRuntime {
    const val ACTION_ARMED = "com.webapp.edithai.clash.ARMED"
    const val ACTION_DISARMED = "com.webapp.edithai.clash.DISARMED"

    private lateinit var appContext: Context
    private var inited = false

    private val brainThread = HandlerThread("clash-brain").also { it.start() }
    private val brainHandler = Handler(brainThread.looper)
    private val mainHandler = Handler(Looper.getMainLooper())

    val clock = object : Clock { override fun nowMs() = SystemClock.elapsedRealtime() }

    @Volatile var a11y: ClashAccessibilityService? = null
    @Volatile private var brain: Brain? = null
    @Volatile private var assistant: VoiceAssistant? = null

    private val assistantFlow = MutableStateFlow(AssistantState())

    /** Everything the screen shows about the assistant: what was heard, the card and tower status, history, questions. */
    val assistantState: StateFlow<AssistantState> = assistantFlow.asStateFlow()

    /** Set by [ClashVoiceService] while it runs, so "stop listening" can end it. */
    @Volatile var stopService: (() -> Unit)? = null
    @Volatile var armed = false; private set
    @Volatile var inBattle = false; private set
    @Volatile var lastReadingAt = 0L; private set

    lateinit var settings: ClashSettings; private set

    private val templates = TemplateStore()
    private val handReader = HandReader(templates)
    private val elixirReader = ElixirReader()
    @Volatile private var pendingLearn: PendingLearn? = null
    private val frameProcessor by lazy { FrameProcessor(handReader, elixirReader) }
    @Volatile private var layoutSnapshot: ScreenLayout? = null
    @Volatile private var deckSnapshot: Set<String> = emptySet()

    /** Observers (setup screen, Capacitor bridge). Called on the main thread. */
    val eventListeners = CopyOnWriteArrayList<(HudEvent) -> Unit>()
    val stateListeners = CopyOnWriteArrayList<(HudState) -> Unit>()

    @Synchronized fun init(context: Context) {
        if (inited) return
        appContext = context.applicationContext
        settings = ClashSettings(appContext)
        templates.load(settings.templates)
        Speaker.init(appContext)
        inited = true
    }

    /** The card list in use: the built-in cards, common pronunciations, and the aliases the player typed in. */
    fun catalog(): CardCatalog =
        CardDictionary.catalog(settings.costOverrides, CardAliases.parse(settings.cardAliases).aliases)

    // ------------------------------------------------------------------ lifecycle

    private val ticker = object : Runnable {
        override fun run() {
            if (!armed) return
            brain?.tick()
            assistant?.tick()
            pendingLearn?.let { p ->
                if (clock.nowMs() - p.askedAt > LEARN_TIMEOUT_MS) {
                    pendingLearn = null
                    emitEvent(HudEvent.Rejected(
                        "learn failed: no screen frame arrived. Is Screen reading green on the setup screen? (needs Android 11+)"))
                }
            }
            brainHandler.postDelayed(this, 30)
        }
    }

    /**
     * Starts the controller. Only the microphone is required to listen: without the accessibility service or
     * calibration the assistant still hears, understands and answers, it just cannot tap (it says so when asked to).
     * Returns null on success or a reason it could not start.
     */
    fun arm(): String? {
        if (armed) return null
        Diagnostics.reset()
        Diagnostics.log("controller armed")
        val b = buildBrain()
        val cfg = AssistantConfig(checkConfidence = settings.confidenceChecks, forwardPartials = settings.streaming)
        val a = VoiceAssistant(b.catalog, clock, b, assistantHost, cfg).also { it.setDeck(settings.deck) }
        brain = b
        assistant = a
        layoutSnapshot = settings.layout
        deckSnapshot = settings.deck.toSet()
        armed = true
        brainHandler.post { a.onMicrophoneStarted() }
        brainHandler.post(ticker)
        a11y?.onArmed()
        appContext.sendBroadcast(Intent(ACTION_ARMED).setPackage(appContext.packageName))
        return null
    }

    fun disarm() {
        if (!armed && brain == null) return
        armed = false
        inBattle = false
        pendingLearn = null
        brainHandler.removeCallbacks(ticker)
        val a = assistant
        assistant = null
        brain = null
        brainHandler.post { a?.onMicrophoneStopped() }
        a11y?.onDisarmed()
        appContext.sendBroadcast(Intent(ACTION_DISARMED).setPackage(appContext.packageName))
    }

    fun buildBrain(): Brain {
        val s = settings
        val cfg = BrainConfig(
            elixirPolicy = s.elixirPolicy, tapMode = s.tapMode, bareCardMode = s.bareCardMode,
            // with confidence checks on, the assistant passes on finished sentences only
            streaming = s.streaming && !s.confidenceChecks,
        )
        val b = Brain(catalog(), clock, actuator, hud, cfg)
        b.layout = s.layout
        b.setDeck(s.deck)
        b.setWordFixes(VoiceCorrector.parseCustom(s.wordFixes))
        b.learnHandler = { cards, slot -> pendingLearn = PendingLearn(cards.map { it.id }, slot, clock.nowMs()) }
        return b
    }

    private const val LEARN_TIMEOUT_MS = 3500L

    // ------------------------------------------------------------------ inputs

    /** [confidence] is 0..1 when the recogniser gives one. Anything heard while the phone is speaking is its own voice and is dropped. */
    fun onTranscript(text: String, isFinal: Boolean, confidence: Float? = null) {
        if (Speaker.isBusy()) return
        if (text.isNotBlank()) {
            Diagnostics.heard(text)
            if (isFinal) Diagnostics.log("heard: $text" + (confidence?.let { " (%.0f%%)".format(it * 100) } ?: ""))
        }
        brainHandler.post { assistant?.onTranscript(text, isFinal, confidence) }
    }

    /**
     * A command given by tapping a button instead of speaking ("yes", a card name, "pause controller"). It goes through the
     * same assistant as speech, with full confidence, so the history and the checks behave the same.
     */
    fun typeCommand(text: String) {
        brainHandler.post { assistant?.onTranscript(text, true, 1f) }
    }

    /** Shows a problem on the screen when the assistant is not running (for example: the microphone was refused). */
    fun showFailure(failure: SpeechFailure) {
        assistantFlow.value = assistantFlow.value.copy(
            failure = failure, message = failure.title + ". " + failure.advice,
            messageKind = MessageKind.ERROR, phase = Phase.ERROR,
        )
    }

    /** A speech engine problem, in words the player can act on. */
    fun onSpeechFailure(failure: SpeechFailure, detail: String? = null) {
        Diagnostics.log("speech: ${failure.title}" + (detail?.let { " ($it)" } ?: ""))
        brainHandler.post { assistant?.onFailure(failure, detail) }
    }

    /**
     * Called on the accessibility capture thread with a software ARGB_8888 screenshot.
     *
     * Runs whether or not the controller is armed (the setup screen's "Test screen" button uses it as a probe);
     * the Brain only receives readings while armed. The work itself is in [FrameProcessor] (pure Kotlin, tested).
     */
    fun processFrame(bmp: Bitmap, atMs: Long) {
        val lay = layoutSnapshot ?: settings.layout
        val deck = if (armed) deckSnapshot else settings.deck.toSet()
        val pending = pendingLearn
        val r = frameProcessor.process(BitmapPixels(bmp), lay, deck, armed, pending, atMs)
        inBattle = r.inBattle
        if (r.reading != null) lastReadingAt = atMs
        if (r.learnDone && pendingLearn === pending) pendingLearn = null
        if (r.templatesChanged) persistTemplates()
        for (m in r.messages) emitEvent(HudEvent.Info(m))
        val b = brain ?: return
        val reading = r.reading ?: return
        brainHandler.post { b.onVision(reading) }
    }

    private fun persistTemplates() { settings.templates = templates.export() }

    fun forgetTemplates() { templates.clear(); settings.clearTemplates() }
    fun enrolledCards(): Set<String> = templates.ids()

    // ------------------------------------------------------------------ outputs

    private val actuator = object : Actuator {
        override fun execute(plan: GesturePlan, onDone: (ok: Boolean, tookMs: Long) -> Unit) {
            val svc = a11y
            if (svc == null) { brainHandler.post { onDone(false, 0) }; return }
            svc.perform(plan) { ok, took ->
                Diagnostics.tap(ok, took)
                brainHandler.post { onDone(ok, took) }
            }
        }
    }

    private val assistantHost = object : AssistantHost {
        override fun onState(state: AssistantState) { assistantFlow.value = state }
        override fun speak(text: String) { if (settings.spokenFeedback) Speaker.speak(text) }
        override fun stopMicrophone() {
            // let "Listening stopped." be said first, then end the service (which turns the microphone off)
            mainHandler.postDelayed({ stopService?.invoke() }, if (settings.spokenFeedback) 1200L else 0L)
        }
    }

    private val hud = object : Hud {
        override fun onEvent(e: HudEvent) = emitEvent(e)
        override fun onState(s: HudState) {
            mainHandler.post {
                a11y?.hud?.onState(s)
                for (l in stateListeners) l(s)
            }
        }
    }

    private fun emitEvent(e: HudEvent) {
        when (e) {
            is HudEvent.Played -> Diagnostics.log("played ${e.cardName} slot ${e.slot + 1} ${e.where} in ${e.reactionMs} ms")
            is HudEvent.Rejected -> Diagnostics.log("rejected: ${e.reason}")
            is HudEvent.Info -> Diagnostics.log(e.message)
            is HudEvent.Waiting -> Diagnostics.log(e.message)
            is HudEvent.Heard, is HudEvent.Dispatched -> {}
        }
        brainHandler.post { assistant?.onBrainEvent(e) }
        mainHandler.post {
            a11y?.hud?.onEvent(e)
            for (l in eventListeners) l(e)
        }
    }

    fun postInfo(msg: String) = emitEvent(HudEvent.Info(msg))

    fun toast(msg: String) {
        mainHandler.post { runCatching { Toast.makeText(appContext, msg, Toast.LENGTH_LONG).show() } }
    }

    /**
     * Self-test for the hands: drag hand slot 1 to the middle of your side of the arena, with no voice involved.
     * Returns null when the gesture was handed to Android, or why it could not be.
     */
    fun testTap(): String? {
        val svc = a11y ?: return "Turn on the accessibility service first."
        val lay = settings.layout
        if (lay == null || !lay.calibrated) return "Run Calibrate first."
        val to = ArenaGeometry.toScreen(lay, Resolved(ArenaGeometry.CENTER_COL, 21.5f))
        val plan = GesturePlan(lay.slots[0], to, settings.tapMode)
        Diagnostics.log("test tap: slot 1 -> middle of your side (${settings.tapMode})")
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) svc.startProbe(7000)   // overlay + screen read while testing
        svc.perform(plan) { ok, took ->
            Diagnostics.tap(ok, took)
            Diagnostics.log(if (ok) "test tap accepted by Android in $took ms" else "test tap CANCELLED by Android")
            emitEvent(HudEvent.Dispatched(ok, took))
        }
        return null
    }

    /** Self-test for the eyes: read the screen for [ms] ms without arming the controller. */
    fun testScreen(ms: Long = 6000): String? {
        val svc = a11y ?: return "Turn on the accessibility service first."
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) return "Screen reading needs Android 11 or newer."
        Diagnostics.log("screen test for ${ms / 1000}s")
        svc.startProbe(ms)
        return null
    }

    // ------------------------------------------------------------------ helpers for the UI

    fun isAccessibilityEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val me = ComponentName(context, ClashAccessibilityService::class.java).flattenToString()
        val meShort = ComponentName(context, ClashAccessibilityService::class.java).flattenToShortString()
        return enabled.split(':').any { it.equals(me, true) || it.equals(meShort, true) }
    }

    /** Pushes the user's "heard = meant" list into the running controller (no restart needed). */
    fun applyWordFixes() {
        val fixes = VoiceCorrector.parseCustom(settings.wordFixes)
        brainHandler.post { brain?.setWordFixes(fixes) }
    }

    /** What a heard phrase becomes after the word repairs ("a lot two" -> "slot two"), or null if unchanged. */
    fun understood(text: String): String? = buildBrain().understood(text)

    /** Dry-run a sentence against the saved deck/layout without touching the screen. */
    fun explain(text: String): String {
        val b = buildBrain()
        return b.explain(text)
    }
}
