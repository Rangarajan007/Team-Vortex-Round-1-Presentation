package com.webapp.edithai.clash.demo

import com.webapp.edithai.clash.core.CardCatalog
import com.webapp.edithai.clash.core.PackInstaller
import com.webapp.edithai.clash.core.SentenceExplainer
import com.webapp.edithai.clash.voice.DesktopVoicePack
import com.webapp.edithai.clash.voice.Microphones
import com.webapp.edithai.clash.voice.VoiceListener
import com.webapp.edithai.clash.voice.VoskDesktopEngine
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Try the voice and language layer on its own: no phone, no emulator, no game.
 *
 *   vortex-language-demo                          type sentences, see how each one is understood
 *   vortex-language-demo "hog rider left bridge"  explain one sentence and exit
 *   vortex-language-demo --mic                    speak: Vosk (offline) hears you, the language layer explains it
 *   vortex-language-demo --download [en-us|en-in] download the offline Vosk voice model once (about 40 MB)
 *   vortex-language-demo --doctor                 which microphones and voice model it can see
 *   add  --deck "Valkyrie,Fireball,Zap,Hog Rider,Musketeer,Ice Spirit,Cannon,The Log"  to use your own deck
 */
val DEFAULT_DECK = listOf("Valkyrie", "Fireball", "Zap", "Hog Rider", "Musketeer", "Ice Spirit", "Cannon", "The Log")

fun main(args: Array<String>) {
    val code = runDemo(args.toList(), BufferedReader(InputStreamReader(System.`in`)), System.out)
    if (code != 0) System.exit(code)
}

/** The whole command line, with its input and output passed in so tests can drive it. Returns the exit code. */
fun runDemo(args: List<String>, input: BufferedReader, out: Appendable): Int {
    fun say(s: String = "") { out.append(s).append('\n') }

    var deckNames = DEFAULT_DECK
    var mode = "sentences"
    var packId = "en-us"
    val sentences = ArrayList<String>()
    var i = 0
    while (i < args.size) {
        when (val a = args[i]) {
            "--deck" -> { deckNames = args.getOrNull(i + 1)?.split(',')?.map { it.trim() }.orEmpty().ifEmpty { DEFAULT_DECK }; i++ }
            "--mic", "--doctor" -> mode = a.removePrefix("--")
            "--download" -> { mode = "download"; args.getOrNull(i + 1)?.takeIf { !it.startsWith("--") }?.let { packId = it; i++ } }
            "--help", "-h" -> mode = "help"
            else -> if (a.startsWith("--")) { say("unknown option $a (try --help)"); return 2 } else sentences += a
        }
        i++
    }

    val catalog = CardCatalog.default()
    val (ids, unknown) = SentenceExplainer.resolveDeck(deckNames, catalog)
    if (unknown.isNotEmpty()) say("not in the card catalog (ignored): ${unknown.joinToString(", ")}")
    val explainer = SentenceExplainer(catalog, ids)

    when (mode) {
        "help" -> { say(USAGE); return 0 }
        "doctor" -> {
            say("microphones: ${runCatching { Microphones.list() }.getOrDefault(emptyList())}")
            val m = DesktopVoicePack.resolve(packId)
            say("voice model: ${m?.path ?: "not installed (run with --download)"}")
            return 0
        }
        "download" -> return download(packId, ::say)
        "mic" -> return listen(ids, explainer, ::say)
    }

    if (sentences.isNotEmpty()) {
        for (s in sentences) say(explainer.explain(s).render())
        return 0
    }
    say("Type a sentence and press Enter (empty line to quit). Deck: ${deckNames.joinToString(", ")}")
    while (true) {
        out.append("> ")
        val line = input.readLine()?.trim() ?: break
        if (line.isEmpty()) break
        say(explainer.explain(line).render())
    }
    return 0
}

private fun download(packId: String, say: (String) -> Unit): Int {
    val pack = DesktopVoicePack.packById(packId)
    say("downloading ${pack.label} (about ${pack.sizeMb} MB) ...")
    var lastPct = -1
    val r = DesktopVoicePack.download(pack, { done, total ->
        if (total > 0) { val pct = (done * 100 / total).toInt(); if (pct / 10 != lastPct / 10) { lastPct = pct; say("  $pct%") } }
    }, AtomicBoolean(false))
    return when (r) {
        is PackInstaller.Result.Failed -> { say("could not download it: ${r.reason}"); 1 }
        else -> { say("voice model ready in ${DesktopVoicePack.dir(pack.id)}"); 0 }
    }
}

private fun listen(deckIds: List<String>, explainer: SentenceExplainer, say: (String) -> Unit): Int {
    val model = DesktopVoicePack.resolve("en-us")
    if (model == null) { say("no voice model yet. Run with --download first (about 40 MB, once)."); return 1 }
    val deckNames = deckIds.mapNotNull { CardCatalog.default().byId(it)?.name }
    val done = CountDownLatch(1)
    val listener = object : VoiceListener {
        override fun onPartial(text: String) { print("\r  ... $text      ") }
        override fun onFinal(text: String) { say("\r" + explainer.explain(text).render()); say("") }
        override fun onStatus(message: String) = say("[$message]")
        override fun onFatal(message: String) { say("[stopped: $message]"); done.countDown() }
        override fun onLevel(level: Float) {}
    }
    val engine = VoskDesktopEngine(model, true, deckNames, "", listener)
    say("Speak, for example: \"hog rider left bridge\". Press Ctrl+C to stop.")
    engine.start()
    Runtime.getRuntime().addShutdownHook(Thread { engine.stop() })
    done.await()
    return 1
}

private val USAGE = """
    vortex-language-demo                          type sentences, see how each one is understood
    vortex-language-demo "hog rider left bridge"  explain one sentence and exit
    vortex-language-demo --mic                    speak: Vosk (offline) hears you, the language layer explains it
    vortex-language-demo --download [en-us|en-in] download the offline Vosk voice model once (about 40 MB)
    vortex-language-demo --doctor                 which microphones and voice model it can see
    add --deck "Valkyrie,Fireball,Zap,Hog Rider,Musketeer,Ice Spirit,Cannon,The Log" to use your own deck
""".trimIndent()
