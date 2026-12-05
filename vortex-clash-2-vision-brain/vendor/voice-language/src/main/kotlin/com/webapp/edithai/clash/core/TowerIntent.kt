package com.webapp.edithai.clash.core

enum class TowerOwner { ENEMY, FRIENDLY }
enum class TowerKind { LEFT_PRINCESS, RIGHT_PRINCESS, KING }

/**
 * Which tower the player means: "enemy left Princess Tower", "my king tower". This is a **meaning**, not a game
 * control: Clash Royale has no way to select a tower, and no app can order a troop to "target" one. What the
 * controller can really do with a tower intent is place a card on the screen near that tower (a spell lands on it,
 * a troop is put at the bridge of that lane and walks on), and that is all [toTarget] describes.
 */
data class TowerIntent(val owner: TowerOwner, val tower: TowerKind, val ownerWasImplied: Boolean = false) {
    val label: String
        get() = (if (owner == TowerOwner.ENEMY) "Enemy " else "Your ") + when (tower) {
            TowerKind.LEFT_PRINCESS -> "left Princess Tower"
            TowerKind.RIGHT_PRINCESS -> "right Princess Tower"
            TowerKind.KING -> "King Tower"
        }

    /** The screen position this intent stands for, in the vocabulary the [Brain] already uses to place cards. */
    fun toTarget(): TargetSpec {
        val side = if (owner == TowerOwner.ENEMY) Side.ENEMY else Side.OWN
        return when (tower) {
            TowerKind.KING -> TargetSpec(Horiz.CENTER, Feature.KING, side)
            TowerKind.LEFT_PRINCESS -> TargetSpec(Horiz.LEFT, Feature.TOWER, side, intent = if (owner == TowerOwner.ENEMY) Intent.ATTACK else Intent.NONE)
            TowerKind.RIGHT_PRINCESS -> TargetSpec(Horiz.RIGHT, Feature.TOWER, side, intent = if (owner == TowerOwner.ENEMY) Intent.ATTACK else Intent.NONE)
        }
    }
}

/** The result of looking for a tower in a sentence. */
sealed interface TowerParse {
    data class Found(val intent: TowerIntent) : TowerParse
    /** A tower was named without saying whose ("left princess tower"). */
    data class NeedsOwner(val tower: TowerKind) : TowerParse
    object None : TowerParse
}

object TowerIntents {
    private val princessOnly = TargetVocab.towerWords

    /** Reads a tower from a target the parser already understood. */
    fun fromSpec(spec: TargetSpec): TowerParse {
        val tower = when {
            spec.feature == Feature.KING -> TowerKind.KING
            spec.feature == Feature.TOWER && spec.horiz == Horiz.LEFT -> TowerKind.LEFT_PRINCESS
            spec.feature == Feature.TOWER && spec.horiz == Horiz.RIGHT -> TowerKind.RIGHT_PRINCESS
            else -> return TowerParse.None
        }
        val owner = when {
            spec.side == Side.ENEMY || spec.intent == Intent.ATTACK -> TowerOwner.ENEMY
            spec.side == Side.OWN || spec.intent == Intent.DEFEND -> TowerOwner.FRIENDLY
            else -> return TowerParse.NeedsOwner(tower)
        }
        return TowerParse.Found(TowerIntent(owner, tower, ownerWasImplied = spec.side == null))
    }

    /** Reads a tower from words such as "enemy left princess tower" or "my king". */
    fun parse(tokens: List<String>): TowerParse {
        var i = 0
        while (i < tokens.size) {
            val p = TargetVocab.parse(tokens, i)
            if (p == null) { i++; continue }
            val r = fromSpec(p.spec)
            if (r != TowerParse.None) return r
            i = p.endExclusive.coerceAtLeast(i + 1)
        }
        return TowerParse.None
    }

    /** The tower named by any location in the parsed items (card + tower, or a lone tower). */
    fun fromItems(items: List<ParsedItem>): TowerParse {
        var needs: TowerParse? = null
        for (item in items) {
            val spec = when (item) {
                is PlayItem -> item.target
                is OrphanTarget -> item.target
                else -> null
            } ?: continue
            when (val r = fromSpec(spec)) {
                is TowerParse.Found -> return r
                is TowerParse.NeedsOwner -> if (needs == null) needs = r
                TowerParse.None -> {}
            }
        }
        return needs ?: TowerParse.None
    }

    /** True when the sentence is about picking a tower itself ("select the enemy left tower"), which is not possible. */
    fun mentionsTower(tokens: List<String>): Boolean = tokens.any { it in princessOnly || it == "king" }
}
