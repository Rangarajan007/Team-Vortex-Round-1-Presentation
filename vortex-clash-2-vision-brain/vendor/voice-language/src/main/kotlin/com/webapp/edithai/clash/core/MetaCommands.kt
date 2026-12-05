package com.webapp.edithai.clash.core

/**
 * Commands that talk to the assistant itself instead of the game. They are matched on the WHOLE sentence (after
 * fillers such as "please" are dropped), so an ordinary game sentence that happens to contain one of these words
 * ("hog rider again", "pause" inside a longer phrase) still goes to the game parser untouched.
 */
sealed interface MetaCommand {
    object StartListening : MetaCommand
    object StopListening : MetaCommand
    object PauseController : MetaCommand
    object ResumeController : MetaCommand
    object ShowCommands : MetaCommand
    object RepeatLast : MetaCommand
    object CancelCommand : MetaCommand

    /** "select <words>": the words after "select", still unresolved (a card, a slot, or a tower that cannot be selected). */
    data class Select(val words: List<String>) : MetaCommand

    /** "yes" / "no": only meaningful while the assistant is waiting for an answer. */
    object Yes : MetaCommand
    object No : MetaCommand

    /** "first", "second", "number two": picks an option while the assistant is asking which card was meant. */
    data class Choose(val index: Int) : MetaCommand
}

object MetaParser {
    /** Words that carry no meaning in a command ("please select the knight"). */
    private val FILLERS = setOf("please", "hey", "edith", "ok", "okay", "now", "just", "kindly", "uh", "um", "the", "me")

    private val SELECT_WORDS = setOf("select", "choose")
    private val YES = setOf("yes", "yeah", "yep", "yup", "confirm", "correct", "sure", "affirmative")
    private val NO = setOf("no", "nope", "nah", "negative", "wrong")
    private val ORDINAL = mapOf(
        "first" to 0, "one" to 0, "second" to 1, "two" to 1, "third" to 2, "three" to 2, "fourth" to 3, "four" to 3,
    )

    /** Every word the meta commands use, for the offline recogniser's word list ([VoiceGrammar]). */
    val WORDS: List<String> = listOf(
        "start", "stop", "begin", "listening", "listen", "pause", "controller", "resume", "continue", "show", "available",
        "commands", "command", "list", "help", "what", "can", "i", "say", "repeat", "last", "that", "again", "cancel",
        "select", "choose", "yes", "no", "confirm", "first", "second", "third", "fourth", "number", "never", "mind",
    )

    /** Whole phrases for the offline recogniser's word list. */
    val PHRASES: List<String> = listOf(
        "start listening", "stop listening", "pause controller", "resume controller", "show available commands",
        "show commands", "repeat last command", "cancel command", "what can i say", "never mind",
    )

    fun parse(tokens: List<String>): MetaCommand? {
        val t = tokens.filter { it !in FILLERS }
        if (t.isEmpty()) return null
        val w = t[0]

        // ---- select <card>: the rest is resolved by the assistant (card dictionary, slot, tower)
        if (w in SELECT_WORDS) return MetaCommand.Select(t.drop(1))

        // ---- fixed phrases
        val text = t.joinToString(" ")
        return when {
            text in START -> MetaCommand.StartListening
            text in STOP -> MetaCommand.StopListening
            text in PAUSE -> MetaCommand.PauseController
            text in RESUME -> MetaCommand.ResumeController
            text in REPEAT -> MetaCommand.RepeatLast
            text in CANCEL -> MetaCommand.CancelCommand
            isShowCommands(t) -> MetaCommand.ShowCommands
            t.size == 1 && w in YES -> MetaCommand.Yes
            t.size == 1 && w in NO -> MetaCommand.No
            t.size <= 2 && w == "number" && t.getOrNull(1) in ORDINAL -> MetaCommand.Choose(ORDINAL.getValue(t[1]))
            t.size <= 2 && w in ORDINAL && (t.size == 1 || t[1] in setOf("one", "option", "card")) -> MetaCommand.Choose(ORDINAL.getValue(w))
            else -> null
        }
    }

    private val STRICT_ORDINALS = mapOf("first" to 0, "second" to 1, "third" to 2, "fourth" to 3)
    private val NUMBERS = mapOf("one" to 0, "two" to 1, "three" to 2, "four" to 3)

    /** "slot two", "second card", "first": the 0-based position in the hand, or null when the words are not a slot. */
    fun slotIndex(words: List<String>): Int? {
        val all = STRICT_ORDINALS + NUMBERS
        return when {
            words.size == 1 -> STRICT_ORDINALS[words[0]]
            words.size == 2 && words[0] in setOf("slot", "card", "number", "position") -> all[words[1]]
            words.size == 2 && words[1] in setOf("card", "slot") -> all[words[0]]
            else -> null
        }
    }

    /**
     * True when a half-finished sentence starts like a meta command, so it must not reach the game yet: the game parser
     * would otherwise act on "knight" in "select knight" before the sentence is finished.
     */
    fun holdsPartial(tokens: List<String>): Boolean {
        val first = tokens.firstOrNull { it !in FILLERS } ?: return false
        return first in HOLD_FIRST
    }

    private val HOLD_FIRST = setOf(
        "select", "choose", "start", "stop", "begin", "pause", "resume", "continue", "unpause", "show", "display", "list",
        "help", "what", "repeat", "cancel", "never", "nevermind", "abort", "scratch", "yes", "no", "forget",
    )

    private val SHOW_WORDS = setOf("show", "list", "display", "give", "available", "all", "commands", "command", "voice", "my", "can", "use")

    private fun isShowCommands(t: List<String>): Boolean = when {
        t == listOf("help") || t == listOf("show", "help") -> true
        t.take(4) == listOf("what", "can", "i", "say") || t == listOf("what", "can", "i", "do") -> true
        t[0] in setOf("show", "list", "display", "give") && t.any { it == "commands" || it == "command" } -> t.all { it in SHOW_WORDS }
        t[0] == "available" && t.size <= 2 && t.last().startsWith("command") -> true
        else -> false
    }

    private val START = setOf("start listening", "begin listening", "start listen", "resume listening", "start listing", "begin listing")
    private val STOP = setOf("stop listening", "stop listen", "stop listing", "end listening")
    private val PAUSE = setOf("pause", "pause controller", "pause control", "hold on")
    private val RESUME = setOf("resume", "resume controller", "resume control", "continue", "unpause", "continue controller")
    private val REPEAT = setOf("repeat", "again", "repeat last command", "repeat last", "repeat that", "repeat command", "do that again", "one more")
    private val CANCEL = setOf(
        "cancel", "cancel command", "cancel that", "cancel it", "cancel last command", "never mind", "nevermind",
        "abort", "scratch that", "forget it",
    )
}

/** One thing the player can say, with what it does. [example] is a real sentence (the tests run every one). */
class CommandExample(val say: String, val does: String)

class CommandGroup(val title: String, val note: String, val examples: List<CommandExample>)

/**
 * The command list shown on screen and read out for "show available commands". It is data, and the unit tests check
 * that every example really is understood, so the list cannot drift away from what the parser does.
 */
object CommandGuide {
    val groups: List<CommandGroup> = listOf(
        CommandGroup(
            "Listening", "Control the assistant itself.",
            listOf(
                CommandExample("Start listening", "Wakes the assistant after a pause."),
                CommandExample("Stop listening", "Turns the microphone off. Press the mic button to start again."),
                CommandExample("Pause controller", "Keeps the microphone on but ignores game commands."),
                CommandExample("Resume controller", "Accepts game commands again."),
                CommandExample("Show available commands", "Opens this list."),
                CommandExample("Repeat last command", "Plays the last card at the same place again."),
                CommandExample("Cancel command", "Drops anything queued, selected or waiting for an answer."),
            ),
        ),
        CommandGroup(
            "Select a card", "Taps the card in your hand. It does not play it.",
            listOf(
                CommandExample("Select Knight", "Taps Knight in your hand."),
                CommandExample("Select Mega Knight", "Taps Mega Knight in your hand."),
                CommandExample("Select slot two", "Taps the second card of your hand."),
            ),
        ),
        CommandGroup(
            "Play a card", "Say the card, then where it goes. The card on its own follows the option you chose.",
            listOf(
                CommandExample("Hog Rider left bridge", "Plays Hog Rider on the left bridge."),
                CommandExample("Fireball enemy right tower", "Drops Fireball on the enemy right Princess Tower."),
                CommandExample("Valkyrie middle", "Plays Valkyrie in the middle of your side."),
                CommandExample("Left bridge", "After \"select\": plays the selected card there."),
            ),
        ),
        CommandGroup(
            "Towers", "Tower names are understood as places on screen. Clash Royale has no way to select a tower.",
            listOf(
                CommandExample("Enemy left Princess Tower", "Recognised as a place. Needs a selected or named card."),
                CommandExample("Enemy right Princess Tower", "Same, on the right."),
                CommandExample("Enemy King Tower", "Same, at the enemy King Tower."),
                CommandExample("My left Princess Tower", "Your own left tower, for example to defend it."),
                CommandExample("My King Tower", "Your own King Tower."),
            ),
        ),
        CommandGroup(
            "More", "Optional extras that already worked before.",
            listOf(
                CommandExample("Cheapest card middle", "Plays the cheapest card in your hand."),
                CommandExample("Hog Rider and Musketeer right bridge", "Plays both at the same place."),
                CommandExample("Double elixir", "Tells the controller the elixir rate."),
            ),
        ),
    )

    /** The one-sentence summary that is read aloud. */
    const val SPOKEN = "You can say: select a card, then a place. Or say a card and a place together. " +
        "Say pause controller, resume controller, repeat last command, cancel command, or stop listening."
}
