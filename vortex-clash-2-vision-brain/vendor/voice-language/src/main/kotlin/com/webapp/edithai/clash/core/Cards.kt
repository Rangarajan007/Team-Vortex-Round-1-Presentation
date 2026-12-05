package com.webapp.edithai.clash.core

enum class CardType { TROOP, BUILDING, SPELL }

/**
 * One playable card.
 * @param elixir cost, or 0 when variable/unknown (elixir gating is skipped for the card).
 * @param freePlacement true for cards that may be dropped anywhere on the arena (Miner, Goblin Drill);
 *        spells always behave that way.
 */
data class CardInfo(
    val id: String,
    val name: String,
    val elixir: Int,
    val type: CardType,
    val freePlacement: Boolean = false,
    val aliases: List<String> = emptyList(),
) {
    /** Placement rules: spells and free-placement cards may target the enemy half. */
    val isSpellLike: Boolean get() = type == CardType.SPELL || freePlacement
}

class CardCatalog(cards: List<CardInfo>, costOverrides: Map<String, Int> = emptyMap()) {
    val all: List<CardInfo> = cards.map { c -> costOverrides[c.id]?.let { c.copy(elixir = it) } ?: c }
    private val byId: Map<String, CardInfo> = all.associateBy { it.id }

    fun byId(id: String?): CardInfo? = if (id == null) null else byId[id]

    /** Exact lookup by id, display name or alias (used by settings/UI, not by the fuzzy voice matcher). */
    fun findExact(text: String): CardInfo? {
        val key = Text.tokenize(text).joinToString(" ")
        if (key.isEmpty()) return null
        return all.firstOrNull { c ->
            Text.tokenize(c.name).joinToString(" ") == key ||
                c.id == key.replace(' ', '-') ||
                c.aliases.any { Text.tokenize(it).joinToString(" ") == key }
        }
    }

    companion object {
        fun default(costOverrides: Map<String, Int> = emptyMap()) = CardCatalog(CardData.defaults, costOverrides)
    }
}
