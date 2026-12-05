package com.webapp.edithai.clash.core

// ---------------------------------------------------------------------------------------------------------------
// What the screen shows. All of this is plain data so the app (Compose) and the tests read exactly the same thing.
// ---------------------------------------------------------------------------------------------------------------

/** The microphone / controller state. OFF = the microphone is not running at all. */
enum class ListeningState { OFF, LISTENING, PAUSED }

/** What the big microphone button shows. */
enum class Phase { IDLE, LISTENING, PROCESSING, SUCCESS, ERROR }

enum class MessageKind { INFO, SUCCESS, WARNING, ERROR }

/** Why speech recognition did not work, in words a player can act on. [silent] failures are normal (a quiet moment). */
enum class SpeechFailure(val title: String, val advice: String, val fatal: Boolean, val silent: Boolean = false) {
    PERMISSION_DENIED(
        "Microphone permission denied",
        "Allow the microphone for this app, then press the microphone button again.", fatal = true,
    ),
    RECOGNIZER_UNAVAILABLE(
        "No speech recogniser on this phone",
        "Install or enable Google speech services, or install the offline voice pack on the Setup tab.", fatal = true,
    ),
    MODEL_MISSING(
        "Offline voice pack is missing",
        "Install it on the Setup tab, or switch the voice engine to the phone's own recogniser.", fatal = true,
    ),
    NETWORK(
        "The phone's recogniser needs internet",
        "Connect to the internet, or install the offline voice pack on the Setup tab.", fatal = false,
    ),
    LANGUAGE_UNAVAILABLE(
        "This language is not available offline",
        "Install the language in your phone's speech settings, or use the offline voice pack.", fatal = false,
    ),
    AUDIO(
        "Microphone error",
        "Another app may be using the microphone. Close it and try again.", fatal = false,
    ),
    BUSY(
        "The speech recogniser is busy",
        "Wait a moment. It restarts by itself.", fatal = false,
    ),
    NO_SPEECH("No speech heard", "Speak closer to the microphone.", fatal = false, silent = true),
    NO_MATCH("Speech not recognised", "Try again, a little slower.", fatal = false, silent = true),
    UNKNOWN("Speech recognition problem", "Press the microphone button to restart listening.", fatal = false),
}

data class CardStatus(val spoken: String, val kind: Kind, val cardName: String?, val detail: String) {
    enum class Kind { EXACT, CLOSE, AMBIGUOUS, UNKNOWN }
}

data class TowerStatus(val label: String?, val detail: String)

data class HistoryEntry(val id: Long, val atMs: Long, val heard: String, val outcome: String, val kind: MessageKind)

/** A question the assistant is waiting for an answer to. */
data class PromptView(val title: String, val options: List<String>, val yesNo: Boolean)

data class AssistantState(
    val listening: ListeningState = ListeningState.OFF,
    val phase: Phase = Phase.IDLE,
    /** The last thing heard (live while speaking, then final). */
    val heard: String = "",
    val heardFinal: Boolean = false,
    /** What the words were turned into, when different ("a lot two" -> "slot two"). */
    val understood: String? = null,
    /** 0..1 when the recogniser reports it. */
    val confidence: Float? = null,
    val message: String = "Press the microphone button to start listening.",
    val messageKind: MessageKind = MessageKind.INFO,
    val card: CardStatus? = null,
    val tower: TowerStatus? = null,
    /** The card picked with "select ..." and waiting for a place. */
    val selected: String? = null,
    val prompt: PromptView? = null,
    val failure: SpeechFailure? = null,
    val history: List<HistoryEntry> = emptyList(),
    /** Goes up every time "show available commands" is said, so the screen can open the command list. */
    val commandsRequested: Int = 0,
)

/** Everything the assistant needs from the platform: show state, speak, switch the microphone off. */
interface AssistantHost {
    fun onState(state: AssistantState)
    /** Speak a short sentence. May do nothing when spoken feedback is switched off. */
    fun speak(text: String)
    /** The player said "stop listening": turn the microphone off. */
    fun stopMicrophone()
}

class AssistantConfig(
    /** Below this the words are not trusted at all and the player is asked to repeat. */
    var lowConfidence: Float = 0.35f,
    /** Between low and this, a command that would select or play a card is confirmed first. */
    var highConfidence: Float = 0.65f,
    /** An identical sentence heard again within this time is ignored. */
    var duplicateWindowMs: Long = 1500,
    var promptTimeoutMs: Long = 9000,
    var resultHoldMs: Long = 2200,
    /** Send half-finished sentences to the game as they are heard (fastest). Off = only finished sentences. */
    var forwardPartials: Boolean = true,
    /** Ask before using a card name that only sounds like a card (below [closeCardScore]). */
    var confirmWeakCards: Boolean = true,
    var closeCardScore: Double = 0.85,
    /** Check recognition confidence and ask when unsure. When off every finished sentence is trusted. */
    var checkConfidence: Boolean = true,
    var historySize: Int = 40,
)

/**
 * The layer between speech and the game. It decides what a sentence IS before anything is tapped:
 *
 *  1. a command for the assistant itself (start / stop listening, pause, resume, show commands, repeat, cancel);
 *  2. "select <card>": recognise the card ([CardDictionary]), ask if it is ambiguous, then tap it in the hand;
 *  3. a game sentence ("hog rider left bridge"): check the confidence, the card, the tower, then pass it on.
 *
 * Recognising a card, selecting it, and playing it are three separate steps. The assistant never taps anything
 * itself; it only calls [Brain.select] and [Brain.onTranscript].
 *
 * Not thread-safe: call it from the same thread as the [Brain].
 */
class VoiceAssistant(
    private val catalog: CardCatalog,
    private val clock: Clock,
    private val brain: Brain,
    private val host: AssistantHost,
    val config: AssistantConfig = AssistantConfig(),
) {
    private val dictionary = CardDictionary(catalog)

    private sealed class Prompt(val expiresAt: Long, val heard: String) {
        class Confirm(val question: String, val onYes: () -> Unit, expiresAt: Long, heard: String) : Prompt(expiresAt, heard)
        class Choose(val options: List<CardInfo>, val onChoose: (CardInfo) -> Unit, expiresAt: Long, heard: String) : Prompt(expiresAt, heard)
    }

    private class Entry(val id: Long, val atMs: Long, val heard: String) {
        val parts = ArrayList<String>()
        var kind = MessageKind.INFO
    }

    private var state = AssistantState()
    private var listening = ListeningState.OFF
    private var phase = Phase.IDLE
    private var phaseSince = 0L
    private var prompt: Prompt? = null
    private val entries = ArrayList<Entry>()      // newest first
    private var nextId = 1L
    private var lastAcceptedKey = ""
    private var lastAcceptedAt = -1_000_000L
    private var failure: SpeechFailure? = null
    private var commandsRequested = 0

    private var heard = ""
    private var heardFinal = false
    private var understood: String? = null
    private var confidence: Float? = null
    private var message = state.message
    private var messageKind = MessageKind.INFO
    private var card: CardStatus? = null
    private var tower: TowerStatus? = null

    fun setDeck(ids: List<String>) { dictionary.deckIds = ids.toSet() }

    // ------------------------------------------------------------------ microphone lifecycle

    fun onMicrophoneStarted() {
        listening = if (brain.paused) ListeningState.PAUSED else ListeningState.LISTENING
        failure = null
        setMessage(if (listening == ListeningState.PAUSED) "Controller paused. Say \"resume controller\"." else "Listening. Say a command.", MessageKind.INFO, Phase.LISTENING)
        emit()
    }

    fun onMicrophoneStopped() {
        listening = ListeningState.OFF
        prompt = null
        phase = Phase.IDLE
        if (failure == null) { message = "Listening stopped. Press the microphone button to start again."; messageKind = MessageKind.INFO }
        emit()
    }

    /** The speech engine could not hear: shown to the player, and fatal ones switch the assistant off. */
    fun onFailure(f: SpeechFailure, detail: String? = null) {
        if (f.silent) return
        failure = f
        if (f.fatal) { listening = ListeningState.OFF; prompt = null }
        val text = f.title + ". " + f.advice
        val top = entries.firstOrNull()
        if (top == null || top.heard != "(speech)" || top.parts.joinToString(" ") != text) addEntry("(speech)", text, MessageKind.ERROR)
        setMessage(detail?.let { "$text ($it)" } ?: text, MessageKind.ERROR, Phase.ERROR)
        if (f.fatal) host.speak(f.title)
        emit()
    }

    // ------------------------------------------------------------------ speech in

    /** [confidence] is 0..1 when the recogniser gives one (only finished sentences have it), else null. */
    fun onTranscript(text: String, isFinal: Boolean, confidence: Float? = null) {
        if (text.isBlank() || listening == ListeningState.OFF) return
        val pv = brain.preview(text)
        heard = text
        heardFinal = isFinal
        this.confidence = if (isFinal) confidence else null
        understood = pv.tokens.joinToString(" ").takeIf { it != Text.tokenize(text).joinToString(" ") }
        if (!isFinal) { onPartial(text, pv); return }
        if (failure?.fatal != true) failure = null
        onFinal(text, pv, confidence)
    }

    private fun onPartial(text: String, pv: Preview) {
        if (phase != Phase.PROCESSING) { phase = Phase.LISTENING; phaseSince = clock.nowMs() }
        val forward = listening == ListeningState.LISTENING && prompt == null && config.forwardPartials &&
            !config.checkConfidence && !MetaParser.holdsPartial(pv.tokens)
        if (forward) brain.onTranscript(text, false)
        emit()
    }

    private fun onFinal(text: String, pv: Preview, confidence: Float?) {
        val now = clock.nowMs()
        val tokens = pv.tokens
        val key = tokens.joinToString(" ")
        val meta = MetaParser.parse(tokens)
        val answerOnly = meta is MetaCommand.Yes || meta is MetaCommand.No || meta is MetaCommand.Choose

        // ---- an identical sentence a moment ago was already acted on
        if (key.isNotEmpty() && key == lastAcceptedKey && now - lastAcceptedAt < config.duplicateWindowMs) {
            addEntry(text, "Ignored: the same command was just heard.", MessageKind.INFO)
            setMessage("Ignored a duplicate of the last command.", MessageKind.INFO, Phase.LISTENING)
            emit(); return
        }

        // ---- an answer to a question
        prompt?.let { p ->
            if (answerOnly || meta is MetaCommand.CancelCommand || p is Prompt.Choose) {
                if (answer(p, meta, tokens, text, key, now)) return
            }
            // anything else is a new command: the question is dropped
            prompt = null
        }

        // ---- not trusted at all
        if (config.checkConfidence && confidence != null && confidence < config.lowConfidence) {
            val pct = (confidence * 100).toInt()
            addEntry(text, "Not clear enough ($pct%).", MessageKind.WARNING)
            setMessage("I did not hear that clearly ($pct%). Please say it again.", MessageKind.WARNING, Phase.ERROR)
            host.speak("Sorry, please say that again.")
            emit(); return
        }
        val unsure = config.checkConfidence && confidence != null && confidence < config.highConfidence

        val paused = listening == ListeningState.PAUSED
        val command = if (meta != null && !answerOnly) meta else null
        if (command != null) { runMeta(command, text, key, now, unsure, tokens); return }

        if (paused) {
            addEntry(text, "Ignored: the controller is paused.", MessageKind.INFO)
            setMessage("The controller is paused. Say \"resume controller\" or \"start listening\".", MessageKind.INFO, Phase.LISTENING)
            emit(); return
        }
        runGame(text, pv, key, now, unsure, confidence)
    }

    // ------------------------------------------------------------------ assistant commands

    private fun runMeta(cmd: MetaCommand, text: String, key: String, now: Long, unsure: Boolean, tokens: List<String>) {
        val entry = addEntry(text, "", MessageKind.INFO)
        when (cmd) {
            MetaCommand.StartListening -> {
                accept(key, now)
                if (listening == ListeningState.PAUSED) {
                    brain.apply(ControlKind.RESUME); listening = ListeningState.LISTENING
                    done(entry, "Listening again. The controller is resumed.", MessageKind.SUCCESS, speak = "Listening.")
                } else done(entry, "Already listening.", MessageKind.INFO, speak = "I am already listening.")
            }
            MetaCommand.StopListening -> {
                accept(key, now)
                listening = ListeningState.OFF; prompt = null
                done(entry, "Listening stopped. Press the microphone button to start again.", MessageKind.SUCCESS, speak = "Listening stopped.", phase = Phase.IDLE)
                host.stopMicrophone()
            }
            MetaCommand.PauseController -> {
                accept(key, now)
                if (listening == ListeningState.PAUSED) done(entry, "The controller is already paused.", MessageKind.INFO, speak = "Already paused.")
                else {
                    brain.apply(ControlKind.PAUSE); listening = ListeningState.PAUSED; prompt = null
                    done(entry, "Controller paused. Say \"resume controller\" to continue.", MessageKind.SUCCESS, speak = "Controller paused.")
                }
            }
            MetaCommand.ResumeController -> {
                accept(key, now)
                if (listening != ListeningState.PAUSED) done(entry, "The controller is not paused.", MessageKind.INFO, speak = "It is not paused.")
                else {
                    brain.apply(ControlKind.RESUME); listening = ListeningState.LISTENING
                    done(entry, "Controller resumed.", MessageKind.SUCCESS, speak = "Controller resumed.")
                }
            }
            MetaCommand.ShowCommands -> {
                accept(key, now)
                commandsRequested++
                done(entry, "Showing the available commands.", MessageKind.INFO, speak = CommandGuide.SPOKEN)
            }
            MetaCommand.RepeatLast -> {
                if (listening == ListeningState.PAUSED) { done(entry, "The controller is paused, so nothing was repeated.", MessageKind.INFO, speak = "It is paused."); return }
                accept(key, now)
                setMessage("Repeating the last command...", MessageKind.INFO, Phase.PROCESSING)
                entry.parts += "Repeating the last command."
                brain.apply(ControlKind.REPEAT)
                emit()
            }
            MetaCommand.CancelCommand -> {
                accept(key, now)
                card = null; tower = null
                brain.apply(ControlKind.CANCEL)
                done(entry, "Cancelled. Nothing is queued or selected now.", MessageKind.SUCCESS, speak = "Cancelled.")
            }
            is MetaCommand.Select -> {
                if (listening == ListeningState.PAUSED) { done(entry, "The controller is paused, so nothing was selected.", MessageKind.INFO, speak = "It is paused."); return }
                runSelect(cmd.words, entry, text, key, now, unsure)
            }
            else -> done(entry, "Nothing to answer right now.", MessageKind.INFO)
        }
    }

    private fun runSelect(words: List<String>, entry: Entry, text: String, key: String, now: Long, unsure: Boolean) {
        if (words.isEmpty()) {
            done(entry, "Say which card to select, for example \"select Knight\".", MessageKind.WARNING, speak = "Which card?"); return
        }
        // a slot: "select slot two", "select first card"
        MetaParser.slotIndex(words)?.let { i ->
            card = CardStatus(words.joinToString(" "), CardStatus.Kind.EXACT, "Slot ${i + 1}", "A position in your hand, not a name.")
            confirmIf(unsure, "Select slot ${i + 1}?", entry, key, now) { selectNow(CardRef.Slot(i), entry, key) }
            return
        }
        if (looksLikeTower(words)) { unsupportedTower(entry, words); return }
        val (cardWords, rest) = splitCardAndPlace(words)
        val lookup = dictionary.lookupTokens(cardWords)
        card = statusOf(lookup)
        when (lookup) {
            is CardLookup.Exact -> chosenCard(lookup.card, rest, entry, key, now, unsure)
            is CardLookup.Close -> {
                if (config.confirmWeakCards && lookup.score < config.closeCardScore) {
                    confirmIf(true, "Did you mean ${lookup.card.name}?", entry, key, now) { chosenCard(lookup.card, rest, entry, key, now, false) }
                } else chosenCard(lookup.card, rest, entry, key, now, unsure)
            }
            is CardLookup.Ambiguous -> ask(lookup.candidates, entry) { c -> chosenCard(c, rest, entry, key, now, false) }
            is CardLookup.Unknown ->
                if (TowerIntents.mentionsTower(words)) unsupportedTower(entry, words)
                else done(entry, "I do not know a card called \"${cardWords.joinToString(" ")}\".", MessageKind.ERROR, speak = "I do not know that card.")
        }
    }

    private fun looksLikeTower(words: List<String>): Boolean =
        "tower" in words || "towers" in words || words == listOf("king") ||
            words.first() in setOf("enemy", "their", "opponent", "opposing", "friendly")

    private fun unsupportedTower(entry: Entry, words: List<String>) {
        tower = towerStatusOf(TowerIntents.parse(words)) ?: TowerStatus(null, "Towers cannot be selected.")
        done(
            entry,
            "A tower cannot be selected: Clash Royale has no control for that. " +
                "Select a card, then say the tower as a place, for example \"enemy left Princess Tower\".",
            MessageKind.WARNING, speak = "Towers cannot be selected. Select a card, then say the tower as a place.",
        )
    }

    private fun chosenCard(c: CardInfo, rest: List<String>, entry: Entry, key: String, now: Long, unsure: Boolean) {
        if (rest.isNotEmpty()) {
            // "select knight left bridge" is a normal play: the place was said, so the card is played there
            confirmIf(unsure, "Play ${c.name} ${rest.joinToString(" ")}?", entry, key, now) {
                accept(key, now)
                entry.parts += "Playing ${c.name} ${rest.joinToString(" ")}."
                setMessage("Playing ${c.name} ${rest.joinToString(" ")}...", MessageKind.INFO, Phase.PROCESSING)
                brain.onTranscript("${c.name} ${rest.joinToString(" ")}", true)
                emit()
            }
            return
        }
        confirmIf(unsure, "Select ${c.name}?", entry, key, now) { selectNow(CardRef.Named(c), entry, key) }
    }

    private fun selectNow(ref: CardRef, entry: Entry, key: String) {
        accept(key, clock.nowMs())
        when (val r = brain.select(ref)) {
            is SelectResult.Queued -> {
                // the tap can already have failed (the brain clears the selection then): that error is the answer
                if (brain.selection == null) { entry.parts += "The tap did not go through."; emit(); return }
                done(
                    entry, "Selected ${r.name}. Say where to play it, or \"cancel command\".", MessageKind.SUCCESS,
                    speak = "${r.name} selected.",
                )
            }
            is SelectResult.Refused -> done(entry, r.reason, MessageKind.ERROR, speak = shortSpeech(r.reason))
        }
    }

    // ------------------------------------------------------------------ game sentences

    private fun runGame(heardText: String, heardPreview: Preview, key: String, now: Long, unsure: Boolean, confidence: Float?) {
        // A card the game parser did not recognise but the dictionary did ("mega" when only Mega Knight is in the deck):
        // the sentence is sent on with the full name. A sound-alike only is confirmed first (below).
        val fix = shortNameSpan(heardPreview)
        var text = heardText
        var pv = heardPreview
        if (fix != null) {
            text = (pv.tokens.take(fix.start) + Text.tokenize(fix.options[0].name) + pv.tokens.drop(fix.start + fix.len)).joinToString(" ")
            pv = brain.preview(text)
        }
        val items = pv.items
        val entry = addEntry(heardText, "", MessageKind.INFO)
        val playable = items.filterIsInstance<PlayItem>()

        // what the player named: the card and the tower, shown whether or not anything is played
        card = playable.firstOrNull()?.let { statusOf(it.card) }
        val towerParse = TowerIntents.fromItems(items)
        tower = towerStatusOf(towerParse)

        // a card name that fits several cards: ask, never guess
        val amb = ambiguousSpan(pv)
        if (amb != null) {
            card = statusOf(CardLookup.Ambiguous(amb.options, amb.spoken))
            ask(amb.options, entry) { chosen ->
                val fixed = pv.tokens.take(amb.start) + Text.tokenize(chosen.name) + pv.tokens.drop(amb.start + amb.len)
                accept(key, clock.nowMs())
                entry.parts += "Playing ${fixed.joinToString(" ")}."
                setMessage("Playing ${chosen.name}...", MessageKind.INFO, Phase.PROCESSING)
                brain.onTranscript(fixed.joinToString(" "), true)
                emit()
            }
            return
        }

        if (fix != null && fix.weak) {
            val c = fix.options[0]
            card = CardStatus(fix.spoken, CardStatus.Kind.CLOSE, c.name, "Sounds like ${c.name}: asking first.")
            confirmIf(true, "Did you mean ${c.name}?", entry, key, now) { forwardGame(text, entry, key) }
            return
        }

        if (items.isEmpty()) {
            done(entry, "I did not recognise a command in \"$heard\". Say \"show available commands\".", MessageKind.WARNING, speak = "I did not understand that.")
            return
        }

        // a place with no card: explain instead of pretending something happened
        if (items.all { it is OrphanTarget } && brain.selection == null && !brain.hasPendingCard) {
            val where = (towerParse as? TowerParse.Found)?.intent?.label ?: (items.first() as OrphanTarget).target.describe()
            done(entry, "Heard the place \"$where\", but no card is selected. Say \"select\" and a card first, or say a card with the place.",
                MessageKind.WARNING, speak = "No card is selected.")
            return
        }

        // a card whose name only sounds like a card
        val weak = playable.mapNotNull { (it.card as? CardRef.Named)?.takeIf { n -> n.score < config.closeCardScore } }.firstOrNull()
        if (config.confirmWeakCards && weak != null) {
            confirmIf(true, "Did you mean ${weak.card.name}?", entry, key, now) { forwardGame(text, entry, key) }
            return
        }
        if (unsure && playable.isNotEmpty()) {
            val said = pv.tokens.joinToString(" ")
            confirmIf(true, "Did you say \"$said\"?", entry, key, now) { forwardGame(text, entry, key) }
            return
        }
        forwardGame(text, entry, key)
    }

    private fun forwardGame(text: String, entry: Entry, key: String) {
        accept(key, clock.nowMs())
        setMessage("Working on it...", MessageKind.INFO, Phase.PROCESSING)
        entry.parts += "Sent to the game."
        brain.onTranscript(text, true)
        // the brain may have been paused or resumed by the words themselves ("hold", "unpause")
        listening = if (brain.paused) ListeningState.PAUSED else if (listening == ListeningState.PAUSED) ListeningState.LISTENING else listening
        emit()
    }

    // ------------------------------------------------------------------ questions

    private fun confirmIf(needed: Boolean, question: String, entry: Entry, key: String, now: Long, action: () -> Unit) {
        if (!needed) { action(); return }
        prompt = Prompt.Confirm(question, action, now + config.promptTimeoutMs, entry.heard)
        done(entry, "$question Say yes or no.", MessageKind.WARNING, speak = "$question Say yes or no.", phase = Phase.LISTENING)
    }

    private fun ask(options: List<CardInfo>, entry: Entry, onChoose: (CardInfo) -> Unit) {
        val names = options.joinToString(", ") { it.name }
        prompt = Prompt.Choose(options, onChoose, clock.nowMs() + config.promptTimeoutMs, entry.heard)
        done(
            entry, "Several cards match: $names. Say the first, the second, or the full name.", MessageKind.WARNING,
            speak = "Did you mean ${options.joinToString(", or ") { it.name }}?", phase = Phase.LISTENING,
        )
    }

    /** Returns true when the sentence was an answer (or a cancel) and has been dealt with. */
    private fun answer(p: Prompt, meta: MetaCommand?, tokens: List<String>, text: String, key: String, now: Long): Boolean {
        val entry = addEntry(text, "", MessageKind.INFO)
        if (meta is MetaCommand.CancelCommand || meta is MetaCommand.No) {
            prompt = null
            done(entry, "OK, cancelled.", MessageKind.INFO, speak = "Cancelled.")
            return true
        }
        when (p) {
            is Prompt.Confirm -> if (meta is MetaCommand.Yes) { prompt = null; p.onYes(); return true }
            is Prompt.Choose -> {
                val picked: CardInfo? = when {
                    meta is MetaCommand.Choose -> p.options.getOrNull(meta.index)
                    else -> when (val l = dictionary.lookupTokens(tokens)) {
                        is CardLookup.Exact -> p.options.firstOrNull { it.id == l.card.id }
                        is CardLookup.Close -> p.options.firstOrNull { it.id == l.card.id }
                        else -> null
                    }
                }
                if (picked != null) { prompt = null; accept(key, now); card = statusOf(CardLookup.Exact(picked, picked.name)); p.onChoose(picked); return true }
                if (meta is MetaCommand.Choose) {
                    done(entry, "Please choose a number from 1 to ${p.options.size}.", MessageKind.WARNING, speak = "Choose one to ${p.options.size}.", phase = Phase.LISTENING)
                    return true
                }
            }
        }
        entries.remove(entry)      // not an answer after all: the sentence is handled as a new command
        return false
    }

    // ------------------------------------------------------------------ brain events

    /** Results from the [Brain] (played, rejected, waiting ...). Call it from the same thread. */
    fun onBrainEvent(e: HudEvent) {
        val top = entries.firstOrNull()
        when (e) {
            is HudEvent.Played -> {
                top?.parts?.add("Played ${e.cardName} at ${e.where}.")
                top?.kind = MessageKind.SUCCESS
                setMessage("Played ${e.cardName} at ${e.where}.", MessageKind.SUCCESS, Phase.SUCCESS)
            }
            is HudEvent.Rejected -> {
                top?.parts?.add(friendly(e.reason))
                top?.kind = MessageKind.ERROR
                setMessage(friendly(e.reason), MessageKind.ERROR, Phase.ERROR)
            }
            is HudEvent.Waiting -> setMessage(e.message, MessageKind.INFO, Phase.PROCESSING)
            is HudEvent.Dispatched -> if (!e.ok) {
                val m = "Android did not carry out the tap. Is the accessibility service on?"
                top?.parts?.add(m); top?.kind = MessageKind.ERROR
                setMessage(m, MessageKind.ERROR, Phase.ERROR)
                host.speak("The tap did not go through.")
            }
            is HudEvent.Info -> {
                val m = e.message
                if (INFO_PREFIXES.any { m.startsWith(it) }) {
                    top?.parts?.add(m.replaceFirstChar { it.uppercase() })
                    setMessage(m.replaceFirstChar { it.uppercase() }, MessageKind.INFO, Phase.LISTENING)
                }
            }
            is HudEvent.Heard -> return
        }
        emit()
    }

    private fun friendly(reason: String): String = when {
        reason.startsWith("not calibrated") -> "Calibration is not done, so I cannot tap yet. Open the Setup tab and calibrate."
        reason.startsWith("can't see your hand") -> "I cannot see your hand yet. Use slot numbers, for example \"slot two middle\"."
        else -> reason.replaceFirstChar { it.uppercase() }.let { if (it.endsWith(".")) it else "$it." }
    }

    // ------------------------------------------------------------------ time

    /** Call about 30 times a second: ends questions nobody answered and fades the result colour. */
    fun tick() {
        val now = clock.nowMs()
        var changed = false
        prompt?.let {
            if (now > it.expiresAt) {
                prompt = null
                setMessage("No answer, so I cancelled that.", MessageKind.INFO, Phase.LISTENING)
                changed = true
            }
        }
        if (listening != ListeningState.OFF && phase != Phase.LISTENING && now - phaseSince > config.resultHoldMs && prompt == null) {
            phase = Phase.LISTENING; changed = true
        }
        if (brain.selection?.name != state.selected) changed = true
        if (changed) emit()
    }

    // ------------------------------------------------------------------ helpers

    private fun accept(key: String, now: Long) { lastAcceptedKey = key; lastAcceptedAt = now }

    private fun addEntry(heardText: String, outcome: String, kind: MessageKind): Entry {
        val e = Entry(nextId++, clock.nowMs(), heardText)
        if (outcome.isNotEmpty()) e.parts += outcome
        e.kind = kind
        entries.add(0, e)
        while (entries.size > config.historySize) entries.removeAt(entries.lastIndex)
        return e
    }

    private fun done(entry: Entry, text: String, kind: MessageKind, speak: String? = null, phase: Phase? = null) {
        entry.parts += text
        entry.kind = kind
        setMessage(text, kind, phase ?: when (kind) {
            MessageKind.SUCCESS -> Phase.SUCCESS
            MessageKind.ERROR -> Phase.ERROR
            else -> Phase.LISTENING
        })
        if (speak != null) host.speak(speak)
        emit()
    }

    private fun setMessage(text: String, kind: MessageKind, p: Phase) {
        message = text; messageKind = kind; phase = p; phaseSince = clock.nowMs()
    }

    private fun emit() {
        val s = AssistantState(
            listening = listening, phase = phase, heard = heard, heardFinal = heardFinal, understood = understood,
            confidence = confidence, message = message, messageKind = messageKind, card = card, tower = tower,
            selected = brain.selection?.name, prompt = promptView(), failure = failure,
            history = entries.map { HistoryEntry(it.id, it.atMs, it.heard, it.parts.joinToString(" "), it.kind) },
            commandsRequested = commandsRequested,
        )
        if (s != state) { state = s; host.onState(s) }
    }

    private fun promptView(): PromptView? = when (val p = prompt) {
        null -> null
        is Prompt.Confirm -> PromptView(p.question, listOf("Yes", "No"), yesNo = true)
        is Prompt.Choose -> PromptView("Which card?", p.options.map { it.name }, yesNo = false)
    }

    private fun shortSpeech(reason: String) = reason.substringBefore('.').take(80)

    private fun statusOf(l: CardLookup): CardStatus = when (l) {
        is CardLookup.Exact -> CardStatus(l.spoken, CardStatus.Kind.EXACT, l.card.name, "Exact match.")
        is CardLookup.Close -> CardStatus(l.spoken, CardStatus.Kind.CLOSE, l.card.name, "${l.why} (${(l.score * 100).toInt()}% match).")
        is CardLookup.Ambiguous -> CardStatus(l.spoken, CardStatus.Kind.AMBIGUOUS, null, "Could be " + l.candidates.joinToString(" or ") { it.name } + ".")
        is CardLookup.Unknown -> CardStatus(l.spoken, CardStatus.Kind.UNKNOWN, null, "Not a card name I know.")
    }

    private fun statusOf(ref: CardRef): CardStatus = when (ref) {
        is CardRef.Named -> CardStatus(
            ref.card.name, if (ref.score >= 0.999) CardStatus.Kind.EXACT else CardStatus.Kind.CLOSE, ref.card.name,
            if (ref.score >= 0.999) "Exact match." else "Sounds like ${ref.card.name} (${(ref.score * 100).toInt()}% match).",
        )
        is CardRef.Slot -> CardStatus("slot ${ref.index + 1}", CardStatus.Kind.EXACT, "Slot ${ref.index + 1}", "A position in your hand.")
        is CardRef.Pick -> CardStatus("a pick", CardStatus.Kind.EXACT, null, "Chosen from your hand when played.")
    }

    private fun towerStatusOf(p: TowerParse): TowerStatus? = when (p) {
        is TowerParse.Found -> TowerStatus(
            p.intent.label,
            "Understood as a place on screen. Clash Royale has no tower selection, so the card is placed near this tower.",
        )
        is TowerParse.NeedsOwner -> TowerStatus(
            when (p.tower) { TowerKind.KING -> "King Tower"; TowerKind.LEFT_PRINCESS -> "Left Princess Tower"; TowerKind.RIGHT_PRINCESS -> "Right Princess Tower" },
            "Whose tower? Say \"enemy\" or \"my\".",
        )
        TowerParse.None -> null
    }

    /** Splits "mega knight left bridge" into the card words and the place words. */
    private fun splitCardAndPlace(words: List<String>): Pair<List<String>, List<String>> {
        for (end in words.size downTo 1) {
            val rest = words.drop(end)
            val restOk = rest.isEmpty() || TargetVocab.parse(rest, 0)?.endExclusive == rest.size
            if (!restOk) continue
            if (dictionary.lookupTokens(words.take(end)) !is CardLookup.Unknown) return words.take(end) to rest
        }
        return words to emptyList()
    }

    private class Span(val start: Int, val len: Int, val options: List<CardInfo>, val spoken: String, val weak: Boolean = false)

    /**
     * Looks for words in the sentence that fit several cards ("mega" in "mega right bridge"). Words the parser already
     * used, and ordinary command words, are skipped. A sentence with no command in it ("I like mega") is ignored.
     */
    /**
     * Words the game parser left alone that the dictionary reads as one card: "mega" when Mega Knight is the only Mega in the
     * deck. [Span.weak] when it only sounds like the card, so the player is asked first. Null when nothing like that is there.
     */
    private fun shortNameSpan(pv: Preview): Span? {
        val t = pv.tokens
        val covered = BooleanArray(t.size)
        for (item in pv.items) for (i in item.startToken..minOf(item.endToken, t.lastIndex)) covered[i] = true
        if (pv.items.isEmpty() && t.size != 1) return null
        val skip = pv.reserved + TargetVocab.allWords
        for (i in t.indices) {
            if (covered[i] || t[i] in skip) continue
            for (len in 2 downTo 1) {
                if (i + len > t.size) continue
                if ((i until i + len).any { covered[it] || t[it] in skip }) continue
                when (val l = dictionary.lookupTokens(t.subList(i, i + len))) {
                    is CardLookup.Exact -> return Span(i, len, listOf(l.card), l.spoken, weak = false)
                    is CardLookup.Close -> return Span(i, len, listOf(l.card), l.spoken, weak = config.confirmWeakCards && l.score < config.closeCardScore)
                    else -> {}
                }
            }
        }
        return null
    }

    private fun ambiguousSpan(pv: Preview): Span? {
        val t = pv.tokens
        val covered = BooleanArray(t.size)
        for (item in pv.items) {
            // a card the game parser only half-recognised ("mega" read as Mega Knight at 80%) is still checked here
            val inexactCard = item is PlayItem && (item.card as? CardRef.Named)?.let { it.score < 0.999 } == true
            if (!inexactCard) for (i in item.startToken..minOf(item.endToken, t.lastIndex)) covered[i] = true
        }
        val commandPresent = pv.items.isNotEmpty() || t.size == 1
        if (!commandPresent) return null
        val skip = pv.reserved + TargetVocab.allWords
        for (i in t.indices) {
            if (covered[i] || t[i] in skip) continue
            for (len in 2 downTo 1) {
                if (i + len > t.size) continue
                if ((i until i + len).any { covered[it] || t[it] in skip }) continue
                val l = dictionary.lookupTokens(t.subList(i, i + len))
                if (l is CardLookup.Ambiguous) return Span(i, len, l.candidates, l.spoken)
            }
        }
        return null
    }

    private companion object {
        val INFO_PREFIXES = listOf("cancelled", "nothing to cancel", "selection expired", "elixir rate", "learning")
    }
}
