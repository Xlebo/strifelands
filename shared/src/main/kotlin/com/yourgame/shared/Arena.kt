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
    const val MAX_Y = 2100f

    // River, two tiles wide and on the tile grid (impassable for ground units except on a bridge)
    const val RIVER_Y0 = 900f
    const val RIVER_Y1 = 1100f
    const val RIVER_MID = 1000f

    /** Bridge centres; each bridge is two tiles wide (x 0-200, 400-600, 800-1000). */
    val BRIDGES = floatArrayOf(100f, 500f, 900f)
    const val BRIDGE_HALF = 100f
    /** The middle bridge: troops that take it go straight for the king tower. */
    const val CENTER_BRIDGE_X = 500f

    // Towers. The princess towers stand a tile from the side edge, 5 tiles from the river; each side bridge ends at its princess tower.
    const val KING_X = 500f
    const val PRINCESS_LEFT_X = 100f
    const val PRINCESS_RIGHT_X = 900f
    fun kingY(player: Int) = if (player == 0) 100f else 1900f
    fun princessY(player: Int) = if (player == 0) 300f else 1700f

    // Troop placement: whole tiles, the entire own bank (including behind the king tower).
    const val PLACE_MIN_X = MIN_X
    const val PLACE_MAX_X = MAX_X
    fun placementYRange(player: Int): ClosedFloatingPointRange<Float> =
        if (player == 0) MIN_Y..RIVER_Y0 else RIVER_Y1..MAX_Y

    /** Troops always land on the centre of a tile: the centre of the tile containing ([x], [y]), kept inside the own bank. */
    fun snapTroop(player: Int, x: Float, y: Float): Pair<Float, Float> {
        val minCol = 0; val maxCol = ((MAX_X - MIN_X) / TILE).toInt() - 1
        val ys = placementYRange(player)
        val minRow = Math.round((ys.start - MIN_Y) / TILE); val maxRow = Math.round((ys.endInclusive - MIN_Y) / TILE) - 1
        val col = Math.floor(((x - MIN_X) / TILE).toDouble()).toInt().coerceIn(minCol, maxCol)
        val row = Math.floor(((y - MIN_Y) / TILE).toDouble()).toInt().coerceIn(minRow, maxRow)
        return (MIN_X + col * TILE + TILE / 2) to (MIN_Y + row * TILE + TILE / 2)
    }

    fun inBounds(x: Float, y: Float) = x in MIN_X..MAX_X && y in MIN_Y..MAX_Y

    fun isTroopPlacement(player: Int, x: Float, y: Float) =
        x in PLACE_MIN_X..PLACE_MAX_X && y in placementYRange(player)

    /** Spells may be cast anywhere on the field. */
    fun isSpellTarget(x: Float, y: Float) = inBounds(x, y)

    /** 0 = player 0's bank, 1 = player 1's bank, [ON_RIVER] while y is inside the river band (on a bridge). */
    const val ON_RIVER = 2
    fun side(y: Float): Int = if (y < RIVER_Y0) 0 else if (y > RIVER_Y1) 1 else ON_RIVER

    /** Centre of the tile containing ([x], [y]) (any tile of the field, no ownership rules). */
    fun tileCenter(x: Float, y: Float): Pair<Float, Float> {
        val col = Math.floor(((x - MIN_X) / TILE).toDouble()).toInt()
        val row = Math.floor(((y - MIN_Y) / TILE).toDouble()).toInt()
        return (MIN_X + col * TILE + TILE / 2) to (MIN_Y + row * TILE + TILE / 2)
    }

    /** True when the tile centred at ([cx], [cy]) lies under a standing tower. */
    fun underTower(cx: Float, cy: Float, towers: List<TowerState>): Boolean = towers.any {
        it.alive && Math.hypot((cx - it.x).toDouble(), (cy - it.y).toDouble()) < (if (it.type == TowerType.KING) KING_RADIUS else PRINCESS_RADIUS)
    }

    /** True when a troop may be put on the tile centred at ([cx], [cy]): on the player's own bank and not under a standing tower. */
    fun isFreeTroopTile(player: Int, cx: Float, cy: Float, towers: List<TowerState>): Boolean =
        isTroopPlacement(player, cx, cy) && !underTower(cx, cy, towers)

    /**
     * The tile a troop lands on when the player aims at ([x], [y]): that tile if it is allowed, otherwise the nearest
     * allowed tile whose centre is at most [maxDistance] (default two tiles) from the aimed tile's centre, otherwise null.
     * Ties go to the tile closest to the exact aimed point.
     */
    fun suggestTroopTile(player: Int, x: Float, y: Float, towers: List<TowerState>, maxDistance: Float = 2 * TILE): Pair<Float, Float>? {
        val (ax, ay) = tileCenter(x, y)
        if (isFreeTroopTile(player, ax, ay, towers)) return ax to ay
        val reach = Math.ceil((maxDistance / TILE).toDouble()).toInt()
        var best: Pair<Float, Float>? = null
        var bestKey = Double.MAX_VALUE
        for (dc in -reach..reach) for (dr in -reach..reach) {
            val cx = ax + dc * TILE; val cy = ay + dr * TILE
            val d = Math.hypot((cx - ax).toDouble(), (cy - ay).toDouble())
            if (d > maxDistance + 0.01 || !isFreeTroopTile(player, cx, cy, towers)) continue
            val key = d * 1000.0 + Math.hypot((cx - x).toDouble(), (cy - y).toDouble()) / 1000.0   // nearest first, then closest to the pointer
            if (key < bestKey) { bestKey = key; best = cx to cy }
        }
        return best
    }

    /** Collision footprint (circle) of a tower: its two-tile base, a bit tighter for the princess towers. */
    const val PRINCESS_RADIUS = 90f
    const val KING_RADIUS = 110f

    /** Only troops standing within this distance (2 tiles) of the middle bridge's centre use it when marching on the towers. */
    const val CENTER_LANE_REACH = 2 * TILE

    /**
     * The bridge a troop with nothing to fight marches to from x = [x]: the middle one only when it is close
     * ([CENTER_LANE_REACH]), otherwise the side bridge on its own side.
     */
    fun laneBridgeX(x: Float): Float =
        if (abs(x - CENTER_BRIDGE_X) <= CENTER_LANE_REACH) CENTER_BRIDGE_X else if (x < CENTER_BRIDGE_X) BRIDGES.first() else BRIDGES.last()

    fun nearestBridgeX(x: Float): Float = BRIDGES.minByOrNull { abs(it - x) }!!
    fun onBridge(x: Float, slack: Float = 0f) = BRIDGES.any { abs(it - x) <= BRIDGE_HALF + slack }
}
