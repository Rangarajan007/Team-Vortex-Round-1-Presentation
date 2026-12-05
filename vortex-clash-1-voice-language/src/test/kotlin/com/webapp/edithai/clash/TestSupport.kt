package com.webapp.edithai.clash

import com.webapp.edithai.clash.core.*

val catalog: CardCatalog = CardCatalog.default()

fun deckIds(vararg names: String): List<String> = names.map { n ->
    requireNotNull(catalog.findExact(n)) { "unknown card in test: $n" }.id
}

fun matcherFor(vararg deck: String): CardMatcher = CardMatcher(catalog).also { it.deckIds = deckIds(*deck).toSet() }

fun parserFor(vararg deck: String): CommandParser = CommandParser(matcherFor(*deck))

fun parse(text: String, vararg deck: String): List<ParsedItem> = parserFor(*deck).parse(Text.tokenize(text))

val DECK = arrayOf("Valkyrie", "Fireball", "Zap", "Hog Rider", "Musketeer", "Ice Spirit", "Cannon", "The Log")
