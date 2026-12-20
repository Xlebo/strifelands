package com.yourgame.shared

import kotlin.math.abs

/**
 * The shape of the battlefield, shared by the server (pathing, placement rules), the bots and the client
 * (drawing, tap validation). World units; one tile is [TILE] units.
 *
 * Player 0 is at the low-y end, player 1 at the high-y end. A river crosses the middle; ground units can only get
 * over it on one of the three [BRIDGES] (the middle one leads straight to the king towers).
 */
object Arena {
    const val TILE = 100f

    // The field is 12 x 20 tiles: one tile wider on each side than the tower layout needs, and one tile behind each king.
    const val MIN_X = -100f
    const val MAX_X = 1100f
    const val MIN_Y = -100f
    const val MAX_Y = 1900f

    // River (impassable for ground units except on a bridge)
    const val RIVER_Y0 = 850f
    const val RIVER_Y1 = 950f
    const val RIVER_MID = 900f

    val BRIDGES = floatArrayOf(200f, 500f, 800f)
    const val BRIDGE_HALF = 50f
    /** The middle bridge: troops that take it go straight for the king tower. */
    const val CENTER_BRIDGE_X = 500f

    // Towers. The princess towers stand 2.5 tiles closer to the river than the kings' backyard, so their range reaches well over it.
    const val KING_X = 500f
    const val PRINCESS_LEFT_X = 200f
    const val PRINCESS_RIGHT_X = 800f
    fun kingY(player: Int) = if (player == 0) 100f else 1700f
    fun princessY(player: Int) = if (player == 0) 450f else 1350f

    // Troop placement: a half-tile margin at the edges, the whole own half (including behind the king tower).
    private const val PLACE_MARGIN = 50f
    const val PLACE_MIN_X = MIN_X + PLACE_MARGIN
    const val PLACE_MAX_X = MAX_X - PLACE_MARGIN
    fun placementYRange(player: Int): ClosedFloatingPointRange<Float> =
        if (player == 0) (MIN_Y + PLACE_MARGIN)..RIVER_Y0 else RIVER_Y1..(MAX_Y - PLACE_MARGIN)

    fun inBounds(x: Float, y: Float) = x in MIN_X..MAX_X && y in MIN_Y..MAX_Y

    fun isTroopPlacement(player: Int, x: Float, y: Float) =
        x in PLACE_MIN_X..PLACE_MAX_X && y in placementYRange(player)

    /** Spells may be cast anywhere on the field. */
    fun isSpellTarget(x: Float, y: Float) = inBounds(x, y)

    /** 0 = player 0's bank, 1 = player 1's bank, [ON_RIVER] while y is inside the river band (on a bridge). */
    const val ON_RIVER = 2
    fun side(y: Float): Int = if (y < RIVER_Y0) 0 else if (y > RIVER_Y1) 1 else ON_RIVER

    fun nearestBridgeX(x: Float): Float = BRIDGES.minByOrNull { abs(it - x) }!!
    fun onBridge(x: Float, slack: Float = 0f) = BRIDGES.any { abs(it - x) <= BRIDGE_HALF + slack }
}
