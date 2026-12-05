package com.webapp.edithai.clash.core

enum class Horiz { LEFT, RIGHT, CENTER }
enum class Feature { BRIDGE, TOWER, KING, LANE, POCKET, MIDDLE, BACK, RIVER }
enum class Side { OWN, ENEMY }
enum class Depth { FRONT, BEHIND }

/** "attack left tower" / "push right" (go for the enemy) and "defend left" (protect your own side). */
enum class Intent { NONE, ATTACK, DEFEND }

/**
 * A spoken arena location, e.g. "right bridge", "behind the left tower", "their king".
 * Any part may be missing; [ArenaGeometry.resolve] fills the gaps from the card type.
 */
data class TargetSpec(
    val horiz: Horiz? = null,
    val feature: Feature? = null,
    val side: Side? = null,
    val depth: Depth? = null,
    val intent: Intent = Intent.NONE,
) {
    /**
     * True once the phrase reads as finished ("right bridge"). A bare "right" might still become
     * "right bridge", so the assembler waits a little longer before acting on it.
     */
    val isDefinite: Boolean
        get() = when (feature) {
            Feature.BRIDGE, Feature.TOWER, Feature.LANE, Feature.POCKET -> horiz != null
            Feature.KING, Feature.MIDDLE, Feature.BACK, Feature.RIVER -> true
            null -> horiz == Horiz.CENTER
        }

    fun describe(): String {
        val parts = ArrayList<String>()
        if (intent != Intent.NONE) parts += intent.name.lowercase()
        side?.let { parts += if (it == Side.ENEMY) "enemy" else "your" }
        depth?.let { parts += it.name.lowercase() }
        horiz?.let { parts += it.name.lowercase() }
        feature?.let { parts += it.name.lowercase() }
        return parts.joinToString(" ").ifEmpty { "?" }
    }
}

object TargetVocab {
    private val left = setOf("left")
    private val right = setOf("right", "write", "rite", "wright")
    private val center = setOf("middle", "center", "centre", "mid", "central")
    private val bridge = setOf("bridge", "bridges")
    private val tower = setOf("tower", "towers")
    private val king = setOf("king")
    private val lane = setOf("lane", "lanes")
    private val pocket = setOf("pocket", "pockets")
    private val river = setOf("river", "water")
    private val back = setOf("back")
    private val behind = setOf("behind", "rear")
    private val front = setOf("front", "forward", "ahead")
    private val enemy = setOf("enemy", "enemys", "their", "theirs", "opponent", "opponents", "opposing", "opposite")
    private val own = setOf("my", "our", "own", "mine", "ours", "your")
    private val attack = setOf(
        "attack", "attacks", "attacking", "push", "pushing", "rush", "assault", "siege", "destroy", "kill", "raid", "charge",
    )
    private val defend = setOf("defend", "defending", "defence", "defense", "protect", "guard", "counter")
    private val fillers = setOf(
        "the", "a", "an", "in", "on", "at", "to", "onto", "into", "of", "near", "by", "over", "up", "down",
        "toward", "towards", "from", "for", "just", "side", "sides", "it", "that", "there", "crown",
    )

    /** "left princess tower": the parser skips "princess" when a tower word follows (it is also a card). */
    val towerWords: Set<String> get() = tower
    val attackWords: Set<String> get() = attack
    val defendWords: Set<String> get() = defend

    /** Every word that can be part of a target phrase (used to keep the card matcher from stealing them). */
    val keywords: Set<String> =
        left + right + center + bridge + tower + king + lane + pocket + river + back + behind + front + enemy + own +
            attack + defend

    val allWords: Set<String> = keywords + fillers

    class Parsed(val spec: TargetSpec, val start: Int, val endExclusive: Int)

    /** "left princess tower": the word "princess" belongs to the phrase when a tower word follows it. */
    private fun isPrincessBeforeTower(tokens: List<String>, i: Int) =
        tokens[i] == "princess" && i + 1 < tokens.size && tokens[i + 1] in tower

    /** Reads one target phrase starting at [from]; returns null if no meaningful word is found there. */
    fun parse(tokens: List<String>, from: Int): Parsed? {
        var i = from
        // Skip leading fillers, but only if a real keyword follows them.
        while (i < tokens.size && tokens[i] in fillers) i++
        if (i >= tokens.size || tokens[i] !in keywords) return null
        val start = i
        var h: Horiz? = null
        var f: Feature? = null
        var sd: Side? = null
        var dp: Depth? = null
        var sawBack = false
        var sawCenterWord = false
        var intent = Intent.NONE
        var end = i
        while (i < tokens.size && (tokens[i] in allWords || isPrincessBeforeTower(tokens, i))) {
            val w = tokens[i]
            when {
                w in left -> if (h == null) h = Horiz.LEFT
                w in right -> if (h == null) h = Horiz.RIGHT
                w in center -> { sawCenterWord = true; if (h == null) h = Horiz.CENTER }
                w in bridge -> if (f == null) f = Feature.BRIDGE
                w in tower -> if (f == null) f = Feature.TOWER
                w in king -> if (f == null) f = Feature.KING
                w in lane -> if (f == null) f = Feature.LANE
                w in pocket -> if (f == null) f = Feature.POCKET
                w in river -> if (f == null) f = Feature.RIVER
                w in back -> sawBack = true
                w in behind -> dp = Depth.BEHIND
                w in front -> dp = Depth.FRONT
                w in enemy -> sd = Side.ENEMY
                w in own -> sd = Side.OWN
                w in attack -> if (intent == Intent.NONE) intent = Intent.ATTACK
                w in defend -> if (intent == Intent.NONE) intent = Intent.DEFEND
            }
            if (w in keywords) end = i + 1
            i++
        }
        if (f == null) {
            f = when {
                sawBack || dp == Depth.BEHIND -> Feature.BACK
                sawCenterWord && h == Horiz.CENTER -> Feature.MIDDLE
                else -> null
            }
        }
        // "push" / "defend" alone is still a target: the brain picks the lane (the one you used last).
        if (h == null && f == null && intent == Intent.NONE) return null
        return Parsed(TargetSpec(h, f, sd, dp, intent), start, end)
    }
}
