package com.webapp.edithai.clash.core

/**
 * What a spoken card name turned out to be. **Recognising a card never selects or plays it**: this is only the
 * answer to "which card did the player mean?". Selecting is [Brain.select], playing is the rest of the [Brain].
 */
sealed interface CardLookup {
    val spoken: String

    /** The words are a card's name, an alias or a listed pronunciation variant, and only one card has them. */
    data class Exact(val card: CardInfo, override val spoken: String) : CardLookup

    /** Not an exact name, but only one card fits ("wiz", a sound-alike like "valkery", a short name like "log"). */
    data class Close(val card: CardInfo, override val spoken: String, val score: Double, val why: String) : CardLookup

    /** Several cards fit equally well ("mega" is Mega Knight or Mega Minion): ask, never guess. */
    data class Ambiguous(val candidates: List<CardInfo>, override val spoken: String) : CardLookup

    /** Nothing in the dictionary is near these words. */
    data class Unknown(override val spoken: String) : CardLookup
}

/**
 * The English card-name dictionary: every card's name, the aliases written in [CardData], the common spoken
 * variants of hard names ([PRONUNCIATIONS], for example "night" for Knight) and any aliases the player added in the
 * app (see [CardAliases]). It is plain data, so it is extended without touching the matching code.
 *
 * Lookup order, which is what keeps similar names apart:
 *  1. exact: the whole phrase is a name or alias (with or without spaces, "lumber jack" = "lumberjack");
 *  2. a part of a name ("mega", "ice", "skeleton"): one card -> [CardLookup.Close], several -> [CardLookup.Ambiguous];
 *  3. a sound-alike ("valkery"): the best card, unless a second one scores almost as well -> [CardLookup.Ambiguous].
 * When the player has a deck set, a tie is broken in favour of the single card that is in the deck.
 *
 * Pure Kotlin and unit-tested; the Android layer only passes strings in.
 */
class CardDictionary(private val catalog: CardCatalog) {

    /** The 8 deck card ids; used only to break ties. */
    var deckIds: Set<String> = emptySet()

    private class Form(val card: CardInfo, val tokens: List<String>)

    private val exact = HashMap<String, LinkedHashSet<String>>()
    private val forms = ArrayList<Form>()

    init {
        for (c in catalog.all) {
            val phrases = LinkedHashSet<String>()
            phrases += c.name
            phrases += c.id.replace('-', ' ')
            phrases += c.aliases
            for (p in phrases) {
                val tokens = Text.tokenize(p)
                if (tokens.isEmpty()) continue
                forms += Form(c, tokens)
                for (k in keysOf(tokens)) exact.getOrPut(k) { LinkedHashSet() } += c.id
            }
        }
    }

    /** "the log" is also reachable as "log"; spaces never matter. */
    private fun keysOf(tokens: List<String>): List<String> {
        val out = ArrayList<String>()
        val t = if (tokens.size > 1 && tokens[0] == "the") listOf(tokens, tokens.drop(1)) else listOf(tokens)
        for (x in t) { out += x.joinToString(" "); out += x.joinToString("") }
        return out
    }

    fun lookup(spoken: String): CardLookup = lookupTokens(Text.tokenize(spoken), spoken)

    fun lookupTokens(tokens0: List<String>, spoken: String = tokens0.joinToString(" ")): CardLookup {
        val tokens = tokens0.filter { it !in FILLERS }
        if (tokens.isEmpty()) return CardLookup.Unknown(spoken)
        val joined = tokens.joinToString("")

        // 1. exact
        (exact[tokens.joinToString(" ")] ?: exact[joined])?.let { ids ->
            val cards = ids.mapNotNull { catalog.byId(it) }
            return if (cards.size == 1) CardLookup.Exact(cards[0], spoken) else tieBreak(cards, spoken, "in your deck")
        }

        // 2. a part of a name
        if (joined.length >= 3) {
            val partial = forms.filter { containsRun(it.tokens, tokens) }.map { it.card }.distinctBy { it.id }
            when {
                partial.size == 1 -> return CardLookup.Close(partial[0], spoken, 0.86, "short for ${partial[0].name}")
                partial.size >= 2 -> return tieBreak(partial, spoken, "the only one in your deck")
            }
        }

        // 3. a sound-alike. Very short words are too easy to confuse, so they must be exact.
        if (joined.length <= 3) return CardLookup.Unknown(spoken)
        val scored = catalog.all.map { c ->
            val s = forms.filter { it.card.id == c.id }.maxOfOrNull { Text.fuzzyScore(joined, it.tokens.joinToString(""), 0.55) } ?: 0.0
            c to s
        }.sortedByDescending { it.second }
        val best = scored.firstOrNull() ?: return CardLookup.Unknown(spoken)
        if (best.second < MIN_SCORE) return CardLookup.Unknown(spoken)
        val near = scored.filter { it.second >= MIN_SCORE && it.second >= best.second - TIE_MARGIN }.map { it.first }
        if (near.size >= 2) return tieBreak(near, spoken, "the only one in your deck", best.second)
        return CardLookup.Close(best.first, spoken, best.second, "sounds like ${best.first.name}")
    }

    private fun tieBreak(cards: List<CardInfo>, spoken: String, why: String, score: Double = 0.9): CardLookup {
        val inDeck = cards.filter { it.id in deckIds }
        if (inDeck.size == 1 && deckIds.isNotEmpty()) return CardLookup.Close(inDeck[0], spoken, score, why)
        val ordered = cards.sortedWith(compareByDescending<CardInfo> { it.id in deckIds }.thenBy { it.name })
        return CardLookup.Ambiguous(ordered.take(MAX_OPTIONS), spoken)
    }

    private fun containsRun(hay: List<String>, needle: List<String>): Boolean {
        if (needle.size > hay.size) return false
        for (i in 0..hay.size - needle.size) if (hay.subList(i, i + needle.size) == needle) return true
        return false
    }

    /** A readable list for the app: every card name with its aliases. */
    fun describe(card: CardInfo): String = (listOf(card.name) + card.aliases).distinct().joinToString(", ")

    companion object {
        private const val MIN_SCORE = 0.78
        private const val TIE_MARGIN = 0.04
        private const val MAX_OPTIONS = 4
        private val FILLERS = setOf("the", "a", "an", "my", "please", "card")

        /**
         * How these cards are often heard. Extend this (or the player's own list, see [CardAliases]) when a card keeps
         * being misheard. Each entry becomes an alias of the card.
         */
        val PRONUNCIATIONS: Map<String, List<String>> = mapOf(
            "knight" to listOf("night", "nite"),
            "mega-knight" to listOf("mega night", "mega nite", "megaknight"),
            "golden-knight" to listOf("golden night"),
            "pekka" to listOf("peka", "pecka", "pekha"),
            "mini-pekka" to listOf("mini peka", "mini pecka"),
            "valkyrie" to listOf("valkery", "valkerie", "walkerie"),
            "musketeer" to listOf("musketeers", "muscatier", "muskateer"),
            "archers" to listOf("archer"),
            "bats" to listOf("bat"),
            "wizard" to listOf("wizzard"),
            "electro-wizard" to listOf("electric wizard", "electro wiz"),
            "hog-rider" to listOf("hog rider", "hawk rider"),
            "x-bow" to listOf("crossbow", "ex bow", "x bow"),
            "the-log" to listOf("log"),
            "lumberjack" to listOf("lumber jack"),
            "giant-snowball" to listOf("snowball"),
            "goblin-barrel" to listOf("gob barrel"),
            "baby-dragon" to listOf("baby drag"),
            "ice-spirit" to listOf("ice spirits"),
            "elixir-collector" to listOf("collector", "pump"),
            // singular forms of the plain cards: "goblin" means Goblins, not one of the many other Goblin cards
            "goblins" to listOf("goblin"),
            "skeletons" to listOf("skeleton"),
            "barbarians" to listOf("barbarian"),
            "minions" to listOf("minion"),
            "spear-goblins" to listOf("spear goblin"),
            "wall-breakers" to listOf("wall breaker"),
            "guards" to listOf("guard"),
            "zappies" to listOf("zappy"),
        )

        /** [CardData.defaults] plus [PRONUNCIATIONS] plus the player's own aliases (card id -> spoken forms). */
        fun catalog(costOverrides: Map<String, Int> = emptyMap(), extraAliases: Map<String, List<String>> = emptyMap()): CardCatalog {
            val merged = CardData.defaults.map { c ->
                val more = (PRONUNCIATIONS[c.id].orEmpty() + extraAliases[c.id].orEmpty())
                if (more.isEmpty()) c else c.copy(aliases = (c.aliases + more).distinct())
            }
            return CardCatalog(merged, costOverrides)
        }
    }
}

/**
 * The player's own card aliases, typed in the app, one card per line:
 * `mega knight = mega night, big knight` (the card by name or id, then what you say for it).
 */
object CardAliases {
    class Parsed(val aliases: Map<String, List<String>>, val problems: List<String>)

    fun parse(text: String, catalog: CardCatalog = CardCatalog.default()): Parsed {
        val out = LinkedHashMap<String, MutableList<String>>()
        val problems = ArrayList<String>()
        for (line in text.lines()) {
            val l = line.trim()
            if (l.isEmpty() || l.startsWith("#")) continue
            val eq = l.indexOf('=')
            if (eq <= 0) { problems += "Missing \"=\" in: $l"; continue }
            val name = l.substring(0, eq).trim()
            val card = catalog.findExact(name)
            if (card == null) { problems += "Unknown card: $name"; continue }
            val spoken = l.substring(eq + 1).split(',').map { it.trim() }.filter { Text.tokenize(it).isNotEmpty() }
            if (spoken.isEmpty()) { problems += "No alias after \"=\" for ${card.name}"; continue }
            out.getOrPut(card.id) { ArrayList() } += spoken
        }
        return Parsed(out, problems)
    }
}
