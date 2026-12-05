package com.webapp.edithai.clash.service

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import com.webapp.edithai.clash.core.CardCatalog
import com.webapp.edithai.clash.core.SpeechFailure
import com.webapp.edithai.clash.core.Diagnostics
import com.webapp.edithai.clash.core.VoiceGrammar
import java.io.File
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.SpeechService

/**
 * What a speech engine reports. [onFinal] carries the recogniser's confidence (0..1) when it has one, else null.
 * [onFailure] is a problem the engine keeps working through (no internet, a busy recogniser); [onFatal] means the
 * engine has stopped and will not recover by itself.
 */
interface SpeechListener {
    fun onPartial(text: String)
    fun onFinal(text: String, confidence: Float?)
    fun onStatus(message: String)
    fun onFailure(failure: SpeechFailure, detail: String? = null)
    fun onFatal(failure: SpeechFailure, detail: String? = null)
}

interface SpeechEngine {
    val name: String
    fun start()
    fun stop()
}

fun hasMicPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

/**
 * Fully offline, streaming recogniser (Vosk). It keeps listening without the restart gaps and beeps of
 * the platform recogniser, which is what makes mid-match commands reliable.
 *
 * The model comes from [source]: a pack installed on the phone (VoicePack.download / import) or the one bundled
 * in the APK assets (Gradle task downloadVoskModel).
 *
 * **Smart mode** ([smart]): Vosk is given the words you are likely to say (your deck's card names plus the command
 * words, see [VoiceGrammar]), which it turns into a small language model, so it prefers "slot" to "lot" and
 * "Valkyrie" to "while Kerry". Anything else you say still comes through as "[unk]" (ignored) instead of being
 * forced into a command. If the model does not support it, the engine quietly falls back to open listening.
 */
class VoskSpeechEngine(
    private val context: Context,
    private val listener: SpeechListener,
    private val source: VoicePack.Source,
    private val smart: Boolean = true,
    private val deck: List<String> = emptyList(),
) : SpeechEngine {
    override val name = (when (source) {
        is VoicePack.Source.Installed -> "Vosk offline (${source.pack.label})"
        else -> "Vosk offline (English US)"
    }) + if (smart) ", smart" else ""
    private var model: Model? = null
    private var service: SpeechService? = null
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var stopped = false

    companion object {
        const val ASSET_DIR = "model-en-us"
        fun isModelBundled(context: Context): Boolean =
            runCatching { context.assets.list(ASSET_DIR)?.isNotEmpty() == true }.getOrDefault(false)
    }

    override fun start() {
        stopped = false
        listener.onStatus("loading the offline voice model...")
        Thread({
            try {
                val dir = when (source) {
                    is VoicePack.Source.Installed -> source.dir
                    else -> VoicePack.unpackBundled(context)
                }
                val m = Model(dir.absolutePath)
                val rec = makeRecognizer(m, dir)
                main.post { if (stopped) { runCatching { rec.close() }; m.close() } else { model = m; begin(rec) } }
            } catch (t: Throwable) {
                main.post {
                    listener.onFatal(SpeechFailure.MODEL_MISSING, "the model would not load: ${t.message ?: t.javaClass.simpleName}. Delete it and install it again.")
                }
            }
        }, "clash-vosk-load").start()
    }

    /** Runs on the loader thread. Builds the smart recogniser, or the open one if smart mode is off or fails. */
    private fun makeRecognizer(m: Model, dir: File): Recognizer {
        if (smart) {
            try {
                val words = File(dir, "graph/words.txt").takeIf { it.isFile }
                    ?.let { runCatching { VoiceGrammar.parseWordsTxt(it.readText()) }.getOrNull() }
                val g = VoiceGrammar.build(ClashRuntime.catalog(), deck, words)
                val rec = Recognizer(m, 16000.0f, g.toJson())
                rec.setWords(true)          // word-level confidences, used to tell a clear command from a guess
                val note = "smart voice on: ${g.phrases.size} phrases" +
                    (if (g.missingCardWords.isNotEmpty()) "; card words this model does not know: ${g.missingCardWords.joinToString(", ")}" else "")
                Diagnostics.log(note)
                if (g.missingCardWords.isNotEmpty()) main.post { listener.onStatus(note) }
                return rec
            } catch (t: Throwable) {
                Diagnostics.log("smart voice not available with this model (${t.message}); listening openly")
                main.post { listener.onStatus("smart voice is not supported by this model: listening openly") }
            }
        }
        return Recognizer(m, 16000.0f).also { it.setWords(true) }
    }

    private fun begin(rec: Recognizer) {
        if (!hasMicPermission(context)) { runCatching { rec.close() }; listener.onFatal(SpeechFailure.PERMISSION_DENIED); return }
        try {
            val svc = SpeechService(rec, 16000.0f)
            service = svc
            val started = svc.startListening(object : org.vosk.android.RecognitionListener {
                override fun onPartialResult(hypothesis: String?) {
                    text(hypothesis, "partial")?.let { if (it.isNotBlank()) listener.onPartial(it) }
                }
                override fun onResult(hypothesis: String?) {
                    text(hypothesis, "text")?.let { if (it.isNotBlank()) listener.onFinal(it, confidence(hypothesis)) }
                }
                override fun onFinalResult(hypothesis: String?) {
                    text(hypothesis, "text")?.let { if (it.isNotBlank()) listener.onFinal(it, confidence(hypothesis)) }
                }
                override fun onError(exception: Exception?) { listener.onFatal(SpeechFailure.AUDIO, exception?.message) }
                override fun onTimeout() { /* keeps running */ }
            })
            if (!started) listener.onFatal(SpeechFailure.AUDIO, "another app may be recording")
            else listener.onStatus(if (smart) "listening (offline, smart)" else "listening (offline)")
        } catch (e: Exception) {
            listener.onFatal(SpeechFailure.UNKNOWN, "could not start the recogniser: ${e.message}")
        }
    }

    /**
     * 0..1: the average word confidence of a finished result, lowered for every word the recogniser could not place
     * ("[unk]"). Null when the result carries no word list.
     */
    private fun confidence(json: String?): Float? {
        val words = runCatching { JSONObject(json ?: return null).optJSONArray("result") }.getOrNull() ?: return null
        if (words.length() == 0) return null
        var sum = 0.0; var known = 0
        for (i in 0 until words.length()) {
            val w = words.optJSONObject(i) ?: continue
            if (w.optString("word") == "[unk]") continue
            sum += w.optDouble("conf", 1.0); known++
        }
        if (known == 0) return 0f
        return ((sum / known) * known / words.length()).toFloat().coerceIn(0f, 1f)
    }

    private fun text(json: String?, key: String): String? =
        json?.let { runCatching { JSONObject(it).optString(key, "") }.getOrNull() }
            ?.replace("[unk]", "")?.replace("<unk>", "")?.trim()

    override fun stop() {
        stopped = true
        runCatching { service?.stop(); service?.shutdown() }
        service = null
        runCatching { model?.close() }
        model = null
    }
}

/**
 * Fallback: the platform SpeechRecognizer. It works with no setup but restarts after every phrase (a short
 * deaf gap) and may beep on some phones. It prefers the on-device model (Android 12+), and switches to the
 * online recogniser by itself when that model's language pack is missing: a common reason for "voice does
 * nothing" because the old code retried the failing recogniser forever without saying anything.
 */
class PlatformSpeechEngine(
    private val context: Context,
    private val listener: SpeechListener,
    private val biasWords: List<String>,
) : SpeechEngine {
    override val name get() = if (onDevice) "Android speech (on-device)" else "Android speech (online)"
    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    @Volatile private var running = false
    private var onDevice = false
    private var errorsInARow = 0
    private var busyInARow = 0

    private fun create() {
        runCatching { recognizer?.cancel(); recognizer?.destroy() }
        // isOnDeviceRecognitionAvailable() only exists from Android 13; calling it on 12 would crash.
        onDevice = onDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        recognizer = if (onDevice) SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        else SpeechRecognizer.createSpeechRecognizer(context)
        recognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                Diagnostics.speechStatus = "listening"
                listener.onStatus("listening")
            }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onPartialResults(partialResults: Bundle?) {
                first(partialResults)?.let { errorsInARow = 0; listener.onPartial(it) }
            }
            override fun onResults(results: Bundle?) {
                errorsInARow = 0; busyInARow = 0
                first(results)?.let { listener.onFinal(it, confidenceOf(results)) }
                relisten(40)
            }
            override fun onError(error: Int) = handleError(error)
        })
    }

    private fun handleError(error: Int) {
        when (error) {
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> listener.onFatal(SpeechFailure.PERMISSION_DENIED)
            // Normal: you were silent for a moment.
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> relisten(40)
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY, 10 /* ERROR_TOO_MANY_REQUESTS */ -> {
                if (++busyInARow >= 3) { busyInARow = 0; create(); listener.onFailure(SpeechFailure.BUSY) }
                relisten(400)
            }
            SpeechRecognizer.ERROR_AUDIO -> {
                errorsInARow++; Diagnostics.speechErrors++
                listener.onFailure(SpeechFailure.AUDIO)
                relisten(1500)
            }
            12, 13 -> { // ERROR_LANGUAGE_NOT_SUPPORTED / ERROR_LANGUAGE_UNAVAILABLE (API 31)
                if (onDevice) {
                    onDevice = false
                    create()
                    note("the on-device English pack is missing: using Google's online recogniser (needs internet). Install the offline voice pack to avoid this.")
                    relisten(200)
                } else {
                    errorsInARow++; Diagnostics.speechErrors++
                    note("English is not available in this phone's speech recogniser")
                    if (errorsInARow <= 1 || errorsInARow % 10 == 0) listener.onFailure(SpeechFailure.LANGUAGE_UNAVAILABLE)
                    relisten(2000)
                }
            }
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER -> {
                errorsInARow++; Diagnostics.speechErrors++
                note("the Android recogniser needs internet. Install the offline voice pack on the setup screen.")
                if (errorsInARow <= 1 || errorsInARow % 10 == 0) listener.onFailure(SpeechFailure.NETWORK)
                relisten(1500)
            }
            SpeechRecognizer.ERROR_CLIENT, 11 /* ERROR_SERVER_DISCONNECTED */ -> { create(); relisten(300) }
            else -> {
                errorsInARow++; Diagnostics.speechErrors++
                note("recogniser error $error")
                if (errorsInARow <= 1 || errorsInARow % 10 == 0) listener.onFailure(SpeechFailure.UNKNOWN, "error code $error")
                relisten(500)
            }
        }
    }

    private fun note(message: String) {
        Diagnostics.speechStatus = message
        // Same message every half second would flood the log: tell the listener only on the first and every 10th.
        if (errorsInARow <= 1 || errorsInARow % 10 == 0) listener.onStatus(message)
    }

    override fun start() {
        running = true
        main.post {
            if (!hasMicPermission(context)) { listener.onFatal(SpeechFailure.PERMISSION_DENIED); return@post }
            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                listener.onFatal(SpeechFailure.RECOGNIZER_UNAVAILABLE)
                return@post
            }
            onDevice = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
            create()
            listen()
        }
    }

    private fun first(b: Bundle?): String? =
        b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()

    /** The recogniser's own 0..1 score for the best result; it reports -1 (or nothing) when it has none. */
    private fun confidenceOf(b: Bundle?): Float? =
        b?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)?.firstOrNull()?.takeIf { it in 0f..1f }

    private fun relisten(delayMs: Long) {
        if (running) main.postDelayed({ if (running) listen() }, delayMs)
    }

    private fun listen() {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, ClashRuntime.settings.speechLanguage)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            // Only insist on offline when the on-device model is what we are using; otherwise allow the online one.
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, onDevice)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(biasWords))
            }
        }
        runCatching { recognizer?.startListening(i) }
    }

    override fun stop() {
        running = false
        main.post {
            runCatching { recognizer?.cancel(); recognizer?.destroy() }
            recognizer = null
        }
    }
}

/** Picks the best available recogniser for the saved preference. */
object EngineFactory {
    class Choice(val engine: SpeechEngine, val note: String?)

    fun create(context: Context, listener: SpeechListener): Choice {
        val s = ClashRuntime.settings
        val source = VoicePack.resolve(context, s.voicePack)
        val haveVosk = source !is VoicePack.Source.None
        val bias = bias(s.deck)
        return when {
            s.engine == EnginePref.ANDROID ->
                Choice(PlatformSpeechEngine(context, listener, bias), null)
            haveVosk ->
                Choice(VoskSpeechEngine(context, listener, source, s.smartVoice, s.deck), null)
            s.engine == EnginePref.VOSK ->
                Choice(PlatformSpeechEngine(context, listener, bias),
                    "no offline voice pack yet: using the Android recogniser. Install a pack on the setup screen.")
            else ->
                Choice(PlatformSpeechEngine(context, listener, bias),
                    "no offline voice pack yet: using the Android recogniser (Install pack on the setup screen).")
        }
    }

    fun platformFallback(context: Context, listener: SpeechListener): SpeechEngine =
        PlatformSpeechEngine(context, listener, bias(ClashRuntime.settings.deck))

    private fun bias(deck: List<String>): List<String> {
        val cat = ClashRuntime.catalog()
        return deck.mapNotNull { cat.byId(it)?.name } +
            listOf(
                "left", "right", "bridge", "middle", "tower", "king", "pocket", "lane", "cancel", "then", "learn hand",
                "attack", "push", "defend", "cheapest card", "random card", "any spell", "again",
                "select", "start listening", "stop listening", "pause controller", "resume controller",
                "show available commands", "repeat last command", "cancel command",
            )
    }
}

/**
 * The setup screen's "Test mic": listens for a few seconds WITHOUT arming the controller and shows what was
 * understood, so voice problems can be told apart from screen or tap problems.
 */
class MicTest(
    private val context: Context,
    private val onText: (text: String, final: Boolean) -> Unit,
    private val onState: (String) -> Unit,
    private val onEnd: () -> Unit,
) {
    private var engine: SpeechEngine? = null
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var active = false

    fun start(durationMs: Long = 10_000): String? {
        if (active) return null
        if (!hasMicPermission(context)) return "Allow the microphone first."
        active = true
        val listener = object : SpeechListener {
            override fun onPartial(text: String) { Diagnostics.heard(text); main.post { onText(text, false) } }
            override fun onFinal(text: String, confidence: Float?) {
                Diagnostics.heard(text); Diagnostics.log("mic test heard: $text"); main.post { onText(text, true) }
            }
            override fun onStatus(message: String) { Diagnostics.speechStatus = message; main.post { onState(message) } }
            override fun onFailure(failure: SpeechFailure, detail: String?) {
                val m = failure.title + ". " + failure.advice
                Diagnostics.speechStatus = m
                main.post { onState(m) }
            }
            override fun onFatal(failure: SpeechFailure, detail: String?) {
                val m = failure.title + ". " + failure.advice + (detail?.let { " ($it)" } ?: "")
                Diagnostics.speechErrors += 3; Diagnostics.speechStatus = m
                main.post { onState(m); stop() }
            }
        }
        val choice = EngineFactory.create(context, listener)
        engine = choice.engine
        Diagnostics.speechEngine = choice.engine.name
        choice.note?.let { onState(it) }
        choice.engine.start()
        main.postDelayed({ stop() }, durationMs)
        return null
    }

    fun stop() {
        if (!active) return
        active = false
        engine?.stop(); engine = null
        if (!ClashRuntime.armed) Diagnostics.speechEngine = ""
        onEnd()
    }
}
