package com.yourgame.shared

import kotlin.math.abs

/**
 * The shape of the battlefield, shared by the server (pathing, placement rules), the bots and the client
 * (drawing, tap validation). World units; one tile is [TILE] units.
 *
 * Player 0 is at the low-y end, player 1 at the high-y end. A river crosses the middle; ground units can only get
 * over it on one of the three [BRIDGES] (the middle one leads straight to the castles).
 */
object Arena {
    const val TILE = 100f

    // The field is 19 x 30 tiles. Across: 2 pad, tower (3), 2 pad, castle (5), 2 pad, tower (3), 2 pad.
    // Along (per side, from the back edge): 1 pad, castle (3), tower (3), 7 tiles to the bridge; then the two-tile river.
    const val MIN_X = 0f
    const val MAX_X = 1900f
    const val MIN_Y = 0f
    const val MAX_Y = 3000f

    // River, two tiles wide and on the tile grid (impassable for ground units except on a bridge)
    const val RIVER_Y0 = 1400f
    const val RIVER_Y1 = 1600f
    const val RIVER_MID = 1500f

    /** Bridge centres; each bridge is one tile wide and lines up with the centre of a tower (x 300-400, 900-1000, 1500-1600). */
    val BRIDGES = floatArrayOf(350f, 950f, 1550f)
    const val BRIDGE_HALF = 50f
    /** The middle bridge: troops that take it go straight for the castle. */
    const val CENTER_BRIDGE_X = 950f

    // Towers: the towers are 3 x 3 tiles, the castle 5 wide x 3 deep; each bridge ends at the centre of a tower.
    const val CASTLE_X = 950f
    const val TOWER_LEFT_X = 350f
    const val TOWER_RIGHT_X = 1550f
    fun castleY(player: Int) = if (player == 0) 250f else 2750f
    fun towerY(player: Int) = if (player == 0) 550f else 2450f

    /**
     * The castle's two cannons stand [CANNON_DX] to the left and right of its centre, in its front half.
     * Each covers the tower on its own side but misses the tower on the other side (`CASTLE_RANGE` in the server).
     */
    const val CANNON_DX = 240f
    /** ... and [CANNON_DY] towards the enemy (the front half of the castle). */
    const val CANNON_DY = 100f
    fun cannonY(player: Int) = castleY(player) + (if (player == 0) CANNON_DY else -CANNON_DY)
    fun cannonX(gun: Int) = if (gun == 0) CASTLE_X - CANNON_DX else CASTLE_X + CANNON_DX

    /** Half the width (x) and half the depth (y) of a tower's footprint. */
    fun towerHalfW(type: TowerType) = if (type == TowerType.CASTLE) 250f else 150f
    fun towerHalfH(@Suppress("UNUSED_PARAMETER") type: TowerType) = 150f

    /** Distance from the point ([px], [py]) to the footprint of a tower of [type] centred at ([tx], [ty]); 0 inside it. */
    fun distToTower(type: TowerType, tx: Float, ty: Float, px: Float, py: Float): Float {
        val dx = maxOf(abs(px - tx) - towerHalfW(type), 0f)
        val dy = maxOf(abs(py - ty) - towerHalfH(type), 0f)
        return Math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
    }

    // Troop placement: whole tiles, the entire own bank (including behind the castle).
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

    /** True when the tile centred at ([cx], [cy]) lies under (inside the footprint of) a standing tower. */
    fun underTower(cx: Float, cy: Float, towers: List<TowerState>): Boolean = towers.any {
        it.alive && abs(cx - it.x) < towerHalfW(it.type) && abs(cy - it.y) < towerHalfH(it.type)
    }

    /**
     * The part of the enemy bank that [player] has unlocked for troops: when an enemy tower falls, the strip on its side
     * (everything but the middle column, the road to the castle), from the river up to [POCKET_CASTLE_GAP] tiles short of
     * the enemy castle's front edge. When both towers of that side are down the pocket is the whole width, middle included.
     * Never right under the enemy castle. Each rectangle is (x0, y0, x1, y1).
     */
    fun unlockedPockets(player: Int, towers: List<TowerState>): List<FloatArray> {
        val fallen = towers.filter { it.type == TowerType.TOWER && !it.alive && it.owner != player }
        if (fallen.isEmpty()) return emptyList()
        val gap = POCKET_CASTLE_GAP * TILE + towerHalfH(TowerType.CASTLE)
        fun rect(x0: Float, x1: Float) =
            if (player == 0) floatArrayOf(x0, RIVER_Y1, x1, castleY(1) - gap) else floatArrayOf(x0, castleY(0) + gap, x1, RIVER_Y0)
        if (fallen.size >= 2) return listOf(rect(MIN_X, MAX_X))
        val inner = TILE / 2                                              // the middle column (one tile) stays out of a single pocket
        return fallen.map { t -> if (t.x < CASTLE_X) rect(MIN_X, CASTLE_X - inner) else rect(CASTLE_X + inner, MAX_X) }
    }

    /** Tiles between an unlocked pocket and the front edge of the enemy castle. */
    const val POCKET_CASTLE_GAP = 3

    /** True when the tile centred at ([cx], [cy]) is inside a pocket that [player] has unlocked. */
    fun isPocketTile(player: Int, cx: Float, cy: Float, towers: List<TowerState>): Boolean =
        inBounds(cx, cy) && unlockedPockets(player, towers).any { cx > it[0] && cx < it[2] && cy > it[1] && cy < it[3] }

    /** The tile centre a troop aimed at ([x], [y]) lands on, or null when that is neither on the own bank nor in an unlocked pocket (towers are not checked). */
    fun troopTile(player: Int, x: Float, y: Float, towers: List<TowerState>): Pair<Float, Float>? {
        if (isTroopPlacement(player, x, y)) return snapTroop(player, x, y)
        val (tx, ty) = tileCenter(x, y)
        return if (isPocketTile(player, tx, ty, towers)) tx to ty else null
    }

    /** True when a troop may be put on the tile centred at ([cx], [cy]): on the player's own bank or an unlocked pocket, and not under a standing tower. */
    fun isFreeTroopTile(player: Int, cx: Float, cy: Float, towers: List<TowerState>): Boolean =
        (isTroopPlacement(player, cx, cy) || isPocketTile(player, cx, cy, towers)) && !underTower(cx, cy, towers)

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
        val rows = if (player == 0) (reach downTo -reach) else (-reach..reach)       // ties go to the tile towards the river
        for (dc in -reach..reach) for (dr in rows) {
            val cx = ax + dc * TILE; val cy = ay + dr * TILE
            val d = Math.hypot((cx - ax).toDouble(), (cy - ay).toDouble())
            if (d > maxDistance + 0.01 || !isFreeTroopTile(player, cx, cy, towers)) continue
            val key = d * 1000.0 + Math.hypot((cx - x).toDouble(), (cy - y).toDouble()) / 1000.0   // nearest first, then closest to the pointer
            if (key < bestKey) { bestKey = key; best = cx to cy }
        }
        return best
    }

    /** Only troops standing within this distance (1.5 tiles) of the middle bridge's centre use it when marching on the towers. */
    const val CENTER_LANE_REACH = 1.5f * TILE

    /**
     * The bridge a troop with nothing to fight marches to from x = [x]: the middle one only when it is close
     * ([CENTER_LANE_REACH]), otherwise the side bridge on its own side.
     */
    fun laneBridgeX(x: Float): Float =
        if (abs(x - CENTER_BRIDGE_X) <= CENTER_LANE_REACH) CENTER_BRIDGE_X else if (x < CENTER_BRIDGE_X) BRIDGES.first() else BRIDGES.last()

    fun nearestBridgeX(x: Float): Float = BRIDGES.minByOrNull { abs(it - x) }!!
    fun onBridge(x: Float, slack: Float = 0f) = BRIDGES.any { abs(it - x) <= BRIDGE_HALF + slack }
}
