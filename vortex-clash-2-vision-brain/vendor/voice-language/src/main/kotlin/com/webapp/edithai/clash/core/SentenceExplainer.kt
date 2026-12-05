package com.webapp.edithai.clash.core

/**
 * What the language layer makes of one sentence, without a phone, a screen or a game.
 *
 * It is the same chain the controller runs on every sentence it hears: the recogniser's text is tokenised, the
 * [VoiceCorrector] repairs the usual mis-hearings ("a lot two" -> "slot two"), the [MetaParser] checks for a command
 * that talks to the assistant itself ("pause controller"), and otherwise the [CommandParser] turns the words into
 * cards and places. Nothing here taps anything; it only explains, which makes it the easiest part of the project to
 * try, test and demonstrate.
 */
data class Explanation(
    /** The sentence exactly as the recogniser (or the keyboard) gave it. */
    val heard: String,
    /** The sentence after the word repairs, or null when nothing needed repairing. */
    val understoodAs: String?,
    val kind: Kind,
    /** One human-readable line per thing understood. */
    val lines: List<String>,
) {
    enum class Kind { ASSISTANT_COMMAND, GAME_COMMAND, NOTHING }

    fun render(): String = buildString {
        append("heard:       ").append(heard).append('\n')
        if (understoodAs != null) append("understood:  ").append(understoodAs).append('\n')
        for (l in lines) append("  -> ").append(l).append('\n')
    }.trimEnd()
}

class SentenceExplainer(
    private val catalog: CardCatalog = CardCatalog.default(),
    deckIds: Collection<String> = emptyList(),
    custom: Map<String, String> = emptyMap(),
) {
    private val corrector: VoiceCorrector = VoiceCorrector.forDeck(catalog, deckIds, custom)
    private val parser: CommandParser = CommandParser(CardMatcher(catalog).also { it.deckIds = deckIds.toSet() })

    companion object {
        /** An explainer for a deck given by card names, e.g. "Hog Rider". Names the catalog does not know are skipped. */
        fun forDeckNames(names: List<String>, catalog: CardCatalog = CardCatalog.default()): SentenceExplainer =
            SentenceExplainer(catalog, resolveDeck(names, catalog).first)

        /** Deck card names -> their ids (the ones the catalog knows) and the names it does not. */
        fun resolveDeck(names: List<String>, catalog: CardCatalog = CardCatalog.default()): Pair<List<String>, List<String>> {
            val ids = ArrayList<String>()
            val unknown = ArrayList<String>()
            for (n in names.map { it.trim() }.filter { it.isNotEmpty() }) {
                val c = catalog.findExact(n)
                if (c != null) ids += c.id else unknown += n
            }
            return ids to unknown
        }
    }

    fun explain(text: String): Explanation {
        val raw = Text.tokenize(text)
        if (raw.isEmpty()) return Explanation(text, null, Explanation.Kind.NOTHING, listOf("nothing heard"))
        val tokens = corrector.correct(raw)
        val understood = if (tokens != raw) tokens.joinToString(" ") else null

        MetaParser.parse(tokens)?.let { meta ->
            return Explanation(text, understood, Explanation.Kind.ASSISTANT_COMMAND, listOf(describe(meta)))
        }

        val items = parser.parse(tokens)
        if (items.isEmpty()) return Explanation(text, understood, Explanation.Kind.NOTHING, listOf("no card or command recognised"))

        val lines = ArrayList<String>()
        for (item in items) lines += describe(item)
        when (val t = TowerIntents.fromItems(items)) {
            is TowerParse.Found ->
                lines += "tower: ${t.intent.label} (the card is placed near it; the game has no way to select a tower)"
            is TowerParse.NeedsOwner ->
                lines += "tower: ${t.tower.name.lowercase().replace('_', ' ')}, but whose? say \"enemy\" or \"my\""
            TowerParse.None -> {}
        }
        return Explanation(text, understood, Explanation.Kind.GAME_COMMAND, lines)
    }

    private fun describe(meta: MetaCommand): String = when (meta) {
        MetaCommand.StartListening -> "assistant: start listening"
        MetaCommand.StopListening -> "assistant: stop listening"
        MetaCommand.PauseController -> "assistant: pause the controller (nothing is tapped until you resume)"
        MetaCommand.ResumeController -> "assistant: resume the controller"
        MetaCommand.ShowCommands -> "assistant: show the list of commands"
        MetaCommand.RepeatLast -> "assistant: repeat the last command"
        MetaCommand.CancelCommand -> "assistant: cancel the command it is waiting on"
        is MetaCommand.Select -> "assistant: select \"${meta.words.joinToString(" ")}\" (a card or a hand slot)"
        MetaCommand.Yes -> "assistant: yes (answers a question it asked)"
        MetaCommand.No -> "assistant: no (answers a question it asked)"
        is MetaCommand.Choose -> "assistant: option ${meta.index + 1} (answers \"which card did you mean?\")"
    }

    private fun describe(item: ParsedItem): String = when (item) {
        is PlayItem -> {
            val label = when (val r = item.card) {
                is CardRef.Named -> r.card.name + " (" + (if (r.card.elixir > 0) "${r.card.elixir} elixir" else "variable cost") + ")"
                is CardRef.Slot -> "hand slot ${r.index + 1}"
                is CardRef.Pick -> when (r.kind) {
                    PickKind.CHEAPEST -> "the cheapest card in your hand"
                    PickKind.PRICIEST -> "the most expensive card you can afford"
                    PickKind.RANDOM -> "a random card from your hand"
                    PickKind.SPELL -> "a spell from your hand"
                }
            }
            "play $label " + (item.target?.let { "at: ${it.describe()}" } ?: "(no location yet: it waits for one)")
        }
        is OrphanTarget -> "location only: ${item.target.describe()} (applies to the next card)"
        is ControlItem -> when (item.kind) {
            ControlKind.LEARN ->
                if (item.learnSlot != null && item.cards.isNotEmpty()) "teach slot ${item.learnSlot + 1}: ${item.cards.first().name}"
                else "teach the hand: " + item.cards.joinToString(", ") { it.name }
            ControlKind.RATE -> "elixir rate x${item.rate}"
            else -> "control: ${item.kind.name.lowercase()}"
        }
    }
}
