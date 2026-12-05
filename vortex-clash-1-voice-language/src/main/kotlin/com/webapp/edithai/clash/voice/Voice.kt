package com.webapp.edithai.clash.voice

import com.webapp.edithai.clash.core.CardCatalog
import com.webapp.edithai.clash.core.Diagnostics
import com.webapp.edithai.clash.core.PackInstaller
import com.webapp.edithai.clash.core.VoiceGrammar
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.TargetDataLine
import kotlin.math.sqrt

interface VoiceListener {
    fun onPartial(text: String)
    fun onFinal(text: String)
    fun onStatus(message: String)
    fun onFatal(message: String)
    /** Microphone loudness, 0..1, about 16 times a second: lets the window show that the mic is alive. */
    fun onLevel(level: Float)
}

/** Microphones on the PC. Vosk wants 16 kHz, 16-bit, mono. */
object Microphones {
    val FORMAT = AudioFormat(16000f, 16, 1, true, false)
    private val INFO = DataLine.Info(TargetDataLine::class.java, FORMAT)

    fun list(): List<String> = AudioSystem.getMixerInfo()
        .filter { runCatching { AudioSystem.getMixer(it).isLineSupported(INFO) }.getOrDefault(false) }
        .map { it.name }

    fun open(nameContains: String?): TargetDataLine {
        val wanted = nameContains?.trim().orEmpty()
        val info = if (wanted.isEmpty()) null
        else AudioSystem.getMixerInfo().firstOrNull {
            it.name.contains(wanted, ignoreCase = true) && runCatching { AudioSystem.getMixer(it).isLineSupported(INFO) }.getOrDefault(false)
        }
        val line = if (info != null) AudioSystem.getMixer(info).getLine(INFO) as TargetDataLine else AudioSystem.getLine(INFO) as TargetDataLine
        line.open(FORMAT, 16000)   // about half a second of audio buffer
        line.start()
        return line
    }

    fun level(buf: ByteArray, n: Int): Float {
        var sum = 0.0
        var count = 0
        var i = 0
        while (i + 1 < n) {
            val s = ((buf[i + 1].toInt() shl 8) or (buf[i].toInt() and 0xFF)).toShort().toInt()
            sum += s.toDouble() * s
            count++
            i += 2
        }
        if (count == 0) return 0f
        return (sqrt(sum / count) / 32768.0 * 6.0).coerceIn(0.0, 1.0).toFloat()
    }
}

/** The offline Vosk model on the PC: downloaded once into ~/.clash-voice/voice/<id>. */
object DesktopVoicePack {
    class Pack(val id: String, val label: String, val sizeMb: Int, val urls: List<String>)

    val PACKS = listOf(
        Pack("en-us", "English (US)", 40, listOf("https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip")),
        Pack("en-in", "English (India), better for Indian accents", 36, listOf("https://alphacephei.com/vosk/models/vosk-model-small-en-in-0.4.zip")),
    )

    fun root(): File = File(System.getProperty("user.home"), ".clash-voice/voice")
    fun dir(id: String): File = File(root(), id)
    fun packById(id: String): Pack = PACKS.firstOrNull { it.id == id } ?: PACKS.first()
    fun isInstalled(id: String): Boolean = PackInstaller.looksLikeVoskModel(dir(id))

    /** The model folder to use: the chosen pack if installed, else any installed pack, else null. */
    fun resolve(preferredId: String): File? {
        val order = listOf(packById(preferredId)) + PACKS.filter { it.id != preferredId }
        return order.firstOrNull { isInstalled(it.id) }?.let { dir(it.id) }
    }

    /** Blocking: call from a worker thread. */
    fun download(pack: Pack, onProgress: (Long, Long) -> Unit, cancel: AtomicBoolean): PackInstaller.Result =
        try {
            PackInstaller.install(pack.urls, dir(pack.id), File(root().parentFile, "voice-download"), onProgress, cancel)
        } catch (t: Throwable) {
            PackInstaller.Result.Failed("${t.javaClass.simpleName}: ${t.message}")
        }

    /** Installs a Vosk model .zip you already downloaded (no internet needed). Blocking. */
    fun importZip(pack: Pack, zip: File): PackInstaller.Result =
        try {
            PackInstaller.install(listOf(zip.toURI().toString()), dir(pack.id), File(root().parentFile, "voice-import"))
        } catch (t: Throwable) {
            PackInstaller.Result.Failed("${t.javaClass.simpleName}: ${t.message}")
        }
}

/**
 * Fully offline, streaming recogniser (Vosk) listening to the PC microphone. Smart mode gives Vosk the words you are
 * likely to say (your deck and the command words) exactly like the Android app does; see [VoiceGrammar].
 */
class VoskDesktopEngine(
    private val modelDir: File,
    private val smart: Boolean,
    private val deck: List<String>,
    private val micName: String,
    private val listener: VoiceListener,
) {
    @Volatile private var running = false
    private var worker: Thread? = null

    val name: String get() = "Vosk offline" + if (smart) ", smart" else ""

    fun start() {
        if (running) return
        running = true
        worker = Thread({ loop() }, "clash-voice").also { it.isDaemon = true; it.start() }
    }

    fun stop() {
        running = false
        worker?.join(1500)
        worker = null
    }

    private fun loop() {
        var model: Model? = null
        var rec: Recognizer? = null
        var line: TargetDataLine? = null
        try {
            listener.onStatus("loading the offline voice model...")
            LibVosk.setLogLevel(LogLevel.WARNINGS)
            model = Model(modelDir.absolutePath)
            rec = makeRecognizer(model)
            line = Microphones.open(micName)
            listener.onStatus(if (smart) "listening (offline, smart)" else "listening (offline)")
            val buf = ByteArray(2000)
            while (running) {
                val n = line.read(buf, 0, buf.size)
                if (n <= 0) continue
                listener.onLevel(Microphones.level(buf, n))
                if (rec.acceptWaveForm(buf, n)) {
                    clean(JsonLite.stringField(rec.result, "text"))?.let { listener.onFinal(it) }
                } else {
                    clean(JsonLite.stringField(rec.partialResult, "partial"))?.let { listener.onPartial(it) }
                }
            }
            clean(JsonLite.stringField(rec.finalResult, "text"))?.let { listener.onFinal(it) }
        } catch (t: Throwable) {
            if (running) {
                running = false
                listener.onFatal(
                    when {
                        t is javax.sound.sampled.LineUnavailableException -> "the microphone is busy or blocked: close other apps using it and check Windows Settings > Privacy > Microphone"
                        t is IllegalArgumentException && t.message?.contains("line", ignoreCase = true) == true -> "no microphone found: plug one in or pick another"
                        else -> "voice engine stopped: ${t.message ?: t.javaClass.simpleName}"
                    },
                )
            }
        } finally {
            runCatching { line?.stop(); line?.close() }
            runCatching { rec?.close() }
            runCatching { model?.close() }
        }
    }

    private fun makeRecognizer(m: Model): Recognizer {
        if (smart) {
            try {
                val words = File(modelDir, "graph/words.txt").takeIf { it.isFile }
                    ?.let { runCatching { VoiceGrammar.parseWordsTxt(it.readText()) }.getOrNull() }
                val g = VoiceGrammar.build(CardCatalog.default(), deck, words)
                val rec = Recognizer(m, 16000.0f, g.toJson())
                val note = "smart voice on: ${g.phrases.size} phrases" +
                    (if (g.missingCardWords.isNotEmpty()) "; card words this model does not know: ${g.missingCardWords.joinToString(", ")}" else "")
                Diagnostics.log(note)
                if (g.missingCardWords.isNotEmpty()) listener.onStatus(note)
                return rec
            } catch (t: Throwable) {
                Diagnostics.log("smart voice not available with this model (${t.message}); listening openly")
                listener.onStatus("smart voice is not supported by this model: listening openly")
            }
        }
        return Recognizer(m, 16000.0f)
    }

    private fun clean(s: String?): String? = s?.replace("[unk]", "")?.replace("<unk>", "")?.trim()?.takeIf { it.isNotEmpty() }
}
