package com.webapp.edithai.clash.core

data class Pt(val x: Float, val y: Float)

/**
 * Where things are on THIS phone's screen. All values are pixels and come from the one-time calibration
 * overlay (two bridge markers fix the arena grid; four card markers and two elixir-bar markers fix the HUD).
 *
 * The arena is an 18 x 32 tile grid. The bridges sit at columns 3.5 and 14.5 on the river centre line
 * (row 16.0), i.e. exactly 11 tiles apart, which gives the tile size and the screen position of any tile.
 */
data class ScreenLayout(
    val screenW: Int,
    val screenH: Int,
    val bridgeLeft: Pt,
    val bridgeRight: Pt,
    val slots: List<Pt>,
    val nextCard: Pt?,
    val elixirLeft: Pt,
    val elixirRight: Pt,
    /** Vertical stretch if tiles are not square on screen (1.0 = square). */
    val tileAspect: Float = 1f,
    val calibrated: Boolean = false,
) {
    init { require(slots.size == 4) { "need exactly 4 hand slots" } }

    val tileW: Float get() = (bridgeRight.x - bridgeLeft.x) / (ArenaGeometry.RIGHT_COL - ArenaGeometry.LEFT_COL)
    val tileH: Float get() = tileW * tileAspect
    val riverY: Float get() = (bridgeLeft.y + bridgeRight.y) / 2f

    fun tileToScreen(col: Float, row: Float): Pt = Pt(
        bridgeLeft.x + (col - ArenaGeometry.LEFT_COL) * tileW,
        riverY + (row - ArenaGeometry.RIVER_ROW) * tileH,
    )

    /** Spacing between neighbouring hand slots in px, used to size the card crops. */
    val slotSpacing: Float get() = (slots[3].x - slots[0].x) / 3f

    companion object {
        /**
         * Rough placeholder for a tall phone in portrait. NOT accurate: it only exists so the calibration
         * overlay starts with its markers somewhere sensible. [calibrated] stays false until the user saves.
         */
        fun placeholder(w: Int, h: Int): ScreenLayout {
            val tile = w / 18f
            val riverY = h * 0.43f
            val cardY = h * 0.885f
            return ScreenLayout(
                screenW = w, screenH = h,
                bridgeLeft = Pt(w / 2f - 5.5f * tile, riverY),
                bridgeRight = Pt(w / 2f + 5.5f * tile, riverY),
                slots = listOf(0.31f, 0.46f, 0.61f, 0.76f).map { Pt(w * it, cardY) },
                nextCard = Pt(w * 0.11f, h * 0.915f),
                elixirLeft = Pt(w * 0.20f, h * 0.975f),
                elixirRight = Pt(w * 0.97f, h * 0.975f),
                calibrated = false,
            )
        }
    }
}

data class Resolved(val col: Float, val row: Float, val note: String? = null)

object ArenaGeometry {
    const val LEFT_COL = 3.5f
    const val RIGHT_COL = 14.5f
    const val CENTER_COL = 9.0f
    const val RIVER_ROW = 16.0f
    private const val POCKET_LEFT = 6.0f
    private const val POCKET_RIGHT = 12.0f
    private const val FIRST_OWN_ROW = 17.6f

    /**
     * Converts a spoken target into arena tile coordinates, or null if it cannot be placed
     * (for example "bridge" with no left/right). Troops can only be dropped on your half, so an
     * enemy-side troop target is pulled back to just behind the river and flagged in [Resolved.note].
     */
    fun resolve(spec: TargetSpec, spellLike: Boolean): Resolved? {
        val h = spec.horiz
        val attack = spec.intent == Intent.ATTACK
        val defend = spec.intent == Intent.DEFEND
        // "push left": troops go to the bridge on that side (they walk on to the tower), spells hit the enemy tower.
        // "defend left": troops go to the pocket in front of your tower, spells hit that lane on your side.
        val feature = spec.feature ?: when {
            h == Horiz.CENTER || h == null -> Feature.MIDDLE
            attack -> if (spellLike) Feature.TOWER else Feature.BRIDGE
            defend -> if (spellLike) Feature.LANE else Feature.POCKET
            else -> if (spellLike) Feature.TOWER else Feature.LANE
        }
        val needsSide = feature == Feature.BRIDGE || feature == Feature.TOWER || feature == Feature.LANE || feature == Feature.POCKET
        if (needsSide && (h == null || h == Horiz.CENTER)) return null

        val x = when (h) {
            Horiz.LEFT -> LEFT_COL
            Horiz.RIGHT -> RIGHT_COL
            else -> CENTER_COL
        }
        val px = when (h) { Horiz.LEFT -> POCKET_LEFT; Horiz.RIGHT -> POCKET_RIGHT; else -> CENTER_COL }

        val defaultSide = when (feature) {
            Feature.BACK -> Side.OWN
            Feature.BRIDGE, Feature.RIVER -> null
            else -> when {
                defend -> Side.OWN
                attack -> Side.ENEMY
                else -> if (spellLike) Side.ENEMY else Side.OWN
            }
        }
        val side = spec.side ?: defaultSide

        if (spellLike) {
            val enemy = side == Side.ENEMY
            val r = when (feature) {
                Feature.BRIDGE, Feature.RIVER -> Resolved(x, RIVER_ROW)
                Feature.TOWER -> Resolved(x, if (enemy) 6.5f else 25.5f)
                Feature.KING -> Resolved(CENTER_COL, if (enemy) 3.0f else 29.0f)
                Feature.LANE -> Resolved(x, if (enemy) 11.5f else 20.0f)
                Feature.POCKET -> Resolved(px, if (enemy) 12.5f else 19.5f)
                Feature.MIDDLE -> Resolved(CENTER_COL, if (enemy) 10.0f else 21.5f)
                Feature.BACK -> Resolved(x, if (enemy) 5.0f else 26.0f)
            }
            return r
        }

        // Troops and buildings: own half only.
        val wantsEnemy = side == Side.ENEMY
        val behind = spec.depth == Depth.BEHIND
        val base = when (feature) {
            Feature.BRIDGE, Feature.RIVER -> Resolved(x, if (behind) 19.5f else FIRST_OWN_ROW)
            Feature.TOWER -> Resolved(x, if (behind) 28.0f else 22.5f)
            Feature.KING -> Resolved(CENTER_COL, 25.0f)
            Feature.LANE -> Resolved(x, 20.0f)
            Feature.POCKET -> Resolved(px, 19.5f)
            Feature.MIDDLE -> Resolved(CENTER_COL, 21.5f)
            Feature.BACK -> Resolved(x, 26.0f)
        }
        // Asking to attack is not a mistake: the troop is placed at your bridge and walks on by itself.
        return if (wantsEnemy) {
            Resolved(base.col, FIRST_OWN_ROW, if (attack) null else "troops can't be dropped on the enemy side; used your side of the river")
        } else base
    }

    fun toScreen(layout: ScreenLayout, r: Resolved): Pt {
        val col = r.col.coerceIn(0.5f, 17.5f)
        val row = r.row.coerceIn(0.5f, 31.5f)
        val p = layout.tileToScreen(col, row)
        return Pt(p.x.coerceIn(0f, layout.screenW - 1f), p.y.coerceIn(0f, layout.screenH - 1f))
    }
}
