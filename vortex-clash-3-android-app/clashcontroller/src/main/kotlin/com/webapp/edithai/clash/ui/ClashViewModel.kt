package com.webapp.edithai.clash.ui

import android.app.Application
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import com.webapp.edithai.clash.core.AssistantState
import com.webapp.edithai.clash.core.CardInfo
import com.webapp.edithai.clash.core.Check
import com.webapp.edithai.clash.core.Diagnostics
import com.webapp.edithai.clash.core.MicPermission
import com.webapp.edithai.clash.core.PackInstaller
import com.webapp.edithai.clash.core.SetupInputs
import com.webapp.edithai.clash.core.SpeechFailure
import com.webapp.edithai.clash.core.VoiceCorrector
import com.webapp.edithai.clash.service.ClashRuntime
import com.webapp.edithai.clash.service.MicTest
import com.webapp.edithai.clash.service.VoicePack
import com.webapp.edithai.clash.service.hasMicPermission
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow

/** What the phone looks like right now: permissions, services, setup progress, health checks. Refreshed about once a second while the screen is visible. */
data class DeviceState(
    val mic: MicPermission = MicPermission.NOT_ASKED,
    val accessibilityOn: Boolean = false,
    val voiceDescription: String = "",
    val voiceInstalled: Boolean = false,
    val voiceSkipped: Boolean = false,
    val deck: List<CardInfo> = emptyList(),
    val calibrated: Boolean = false,
    val calibrationSize: String? = null,
    val learned: Int = 0,
    val sdk: Int = 0,
    val checks: List<Check> = emptyList(),
    val elixir: Float? = null,
    val log: List<String> = emptyList(),
) {
    val setup: SetupInputs
        get() = SetupInputs(mic, accessibilityOn, voiceInstalled || voiceSkipped, deck.size, calibrated, sdk)
}

/** The offline voice pack download / import. */
data class PackUi(val busy: Boolean = false, val progress: Float = 0f, val text: String = "", val error: String? = null)

/** The 10-second microphone test. */
data class MicTestUi(val running: Boolean = false, val text: String = "")

/**
 * Holds what the screens show and runs the actions behind the buttons. The screens only read the three StateFlows
 * and call these functions; everything with a lifecycle (permissions, intents) lives in the Activity.
 */
class ClashViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx get() = getApplication<Application>()

    init { ClashRuntime.init(app) }

    val assistant: StateFlow<AssistantState> = ClashRuntime.assistantState

    private val deviceFlow = MutableStateFlow(DeviceState())
    val device: StateFlow<DeviceState> = deviceFlow.asStateFlow()

    private val packFlow = MutableStateFlow(PackUi())
    val pack: StateFlow<PackUi> = packFlow.asStateFlow()

    private val micTestFlow = MutableStateFlow(MicTestUi())
    val micTest: StateFlow<MicTestUi> = micTestFlow.asStateFlow()

    private val messageChannel = Channel<String>(Channel.BUFFERED)
    /** One-off notices (shown as a toast by the Activity, only while it is visible). */
    val messages: Flow<String> = messageChannel.receiveAsFlow()

    private var packJob: VoicePack.Job? = null
    private var test: MicTest? = null

    fun say(message: String) { messageChannel.trySend(message) }

    // ------------------------------------------------------------------ device state

    /** [micRationale]: Android's shouldShowRequestPermissionRationale(RECORD_AUDIO), which only an Activity can ask. */
    fun refresh(micRationale: Boolean) {
        val s = ClashRuntime.settings
        val granted = hasMicPermission(ctx)
        val source = VoicePack.resolve(ctx, s.voicePack)
        val reading = Diagnostics.elixirRead
        deviceFlow.value = DeviceState(
            mic = MicPermission.of(granted, s.micAsked, micRationale),
            accessibilityOn = ClashRuntime.isAccessibilityEnabled(ctx),
            voiceDescription = VoicePack.describe(ctx, s.voicePack).replaceFirstChar { it.uppercase() },
            voiceInstalled = source !is VoicePack.Source.None,
            voiceSkipped = s.voiceSkipped,
            deck = s.deck.mapNotNull { ClashRuntime.catalog().byId(it) },
            calibrated = s.layout?.calibrated == true,
            calibrationSize = s.layout?.takeIf { it.calibrated }?.let { "${it.screenW}×${it.screenH}" },
            learned = ClashRuntime.enrolledCards().size,
            sdk = Build.VERSION.SDK_INT,
            checks = Diagnostics.checks(ClashRuntime.armed, ClashRuntime.isAccessibilityEnabled(ctx), Build.VERSION.SDK_INT >= 30),
            elixir = if (Diagnostics.barVisible && reading != null) reading.toFloat() else null,
            log = Diagnostics.recentLog(8),
        )
    }

    fun onPermissionResult(micRationale: Boolean) {
        ClashRuntime.settings.micAsked = true
        refresh(micRationale)
        if (!hasMicPermission(ctx)) ClashRuntime.showFailure(SpeechFailure.PERMISSION_DENIED)
    }

    // ------------------------------------------------------------------ deck

    /** Saves the deck and returns a note for the player (unknown names, wrong count), or an empty string. */
    fun saveDeck(text: String): String {
        val cat = ClashRuntime.catalog()
        val names = text.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        val found = names.map { it to cat.findExact(it) }
        val unknown = found.filter { it.second == null }.map { it.first }
        val ids = found.mapNotNull { it.second?.id }.distinct()
        ClashRuntime.settings.deck = ids
        refresh(false)
        return buildString {
            if (unknown.isNotEmpty()) append("Not recognised: ${unknown.joinToString(", ")}. Check the spelling.\n")
            if (ids.size != 8) append("A deck has 8 cards; you entered ${ids.size}.")
        }.trim()
    }

    fun deckText(): String = ClashRuntime.settings.deck.mapNotNull { ClashRuntime.catalog().byId(it)?.name }.joinToString(", ")

    // ------------------------------------------------------------------ voice pack

    fun onPackButton() {
        val s = ClashRuntime.settings
        val p = VoicePack.packById(s.voicePack)
        packJob?.let { it.cancel(); return }
        if (VoicePack.isInstalled(ctx, p.id)) {
            if (ClashRuntime.armed) { say("Stop listening first."); return }
            VoicePack.delete(ctx, p.id); packFlow.value = PackUi(); refresh(false); return
        }
        packFlow.value = PackUi(busy = true, text = "Connecting...")
        packJob = VoicePack.download(
            ctx, p,
            onProgress = { done, total ->
                val mb = done / 1_048_576.0
                packFlow.value = if (total > 0) PackUi(true, done.toFloat() / total, "%.1f of %.1f MB".format(mb, total / 1_048_576.0))
                else PackUi(true, 0f, "%.1f MB".format(mb))
            },
            onDone = { res ->
                packJob = null
                packFlow.value = when (res) {
                    is PackInstaller.Result.Ok -> { say("${p.label} voice pack installed"); PackUi() }
                    is PackInstaller.Result.Failed -> PackUi(error = "Download failed: ${res.reason}. Check your internet and try again.")
                    PackInstaller.Result.Cancelled -> PackUi()
                }
                refresh(false)
            },
        )
    }

    fun importPack(uri: Uri) {
        val p = VoicePack.packById(ClashRuntime.settings.voicePack)
        packFlow.value = PackUi(busy = true, text = "Installing from the file...")
        VoicePack.importZip(ctx, p, uri) { res ->
            packFlow.value = when (res) {
                is PackInstaller.Result.Ok -> { say("${p.label} voice pack installed from the file"); PackUi() }
                is PackInstaller.Result.Failed ->
                    PackUi(error = "That file did not work: ${res.reason}. It must be the Vosk model .zip (for example vosk-model-small-en-us-0.15.zip).")
                PackInstaller.Result.Cancelled -> PackUi()
            }
            refresh(false)
        }
    }

    // ------------------------------------------------------------------ text settings

    fun saveWordFixes(text: String): String {
        ClashRuntime.settings.wordFixes = text
        ClashRuntime.applyWordFixes()
        val n = VoiceCorrector.parseCustom(text).size
        return if (n == 0) "Saved (no fixes yet)" else "Saved $n word fix${if (n == 1) "" else "es"}"
    }

    /** Saves the card aliases; the note says how many were understood and which lines were not. */
    fun saveCardAliases(text: String): String {
        val parsed = com.webapp.edithai.clash.core.CardAliases.parse(text, ClashRuntime.catalog())
        ClashRuntime.settings.cardAliases = text
        val n = parsed.aliases.values.sumOf { it.size }
        val head = if (n == 0) "Saved (no aliases yet)" else "Saved $n alias${if (n == 1) "" else "es"}. They apply the next time you start listening."
        return if (parsed.problems.isEmpty()) head else head + "\n" + parsed.problems.joinToString("\n")
    }

    fun explain(text: String): String = ClashRuntime.explain(text)

    fun forgetLearned() { ClashRuntime.forgetTemplates(); refresh(false) }

    // ------------------------------------------------------------------ self-tests

    fun toggleMicTest() {
        val t = test
        if (t != null) { t.stop(); return }
        if (ClashRuntime.armed) { say("Stop listening first: it is using the microphone."); return }
        micTestFlow.value = MicTestUi(true, "Listening... say \"hog rider left bridge\"")
        val mt = MicTest(
            ctx,
            onText = { text, final ->
                micTestFlow.value = if (final) {
                    val u = ClashRuntime.understood(text)
                    MicTestUi(true, "Heard: “$text”" + (if (u != null) "\nUnderstood as: “$u”" else ""))
                } else MicTestUi(true, "… $text")
            },
            onState = { msg -> if (micTestFlow.value.text.startsWith("Listening")) micTestFlow.value = MicTestUi(true, "Listening... ($msg)") },
            onEnd = {
                test = null
                val last = micTestFlow.value
                micTestFlow.value = MicTestUi(false, if (last.text.startsWith("Listening")) "Nothing was heard. Check the voice light below, or install the offline voice pack." else last.text)
                refresh(false)
            },
        )
        test = mt
        val err = mt.start()
        if (err != null) { test = null; micTestFlow.value = MicTestUi(false, err) }
    }

    fun testTap(): String? = ClashRuntime.testTap()
    fun testScreen(): String? = ClashRuntime.testScreen(10_000)

    override fun onCleared() {
        test?.stop()
        packJob?.cancel()
        super.onCleared()
    }
}
