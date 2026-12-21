package com.yourgame.server

import com.yourgame.shared.Arena
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Ground movement around the river. A ground unit on one bank whose target is on the other bank walks to the bridge
 * that makes the shortest trip, crosses it in a straight line and then goes for the target. Flying units ignore all of this.
 */
object Pathing {
    /** How far from the river the entry/exit points of a bridge lie. */
    private const val MARGIN = 15f
    /** A unit pushed this far (or less) beside a bridge, inside the river band, slides back onto the bridge instead of being put on the bank. */
    private const val EDGE_SLIDE = 80f
    private const val EDGE_DEPTH = 25f
    /** At the mouth a troop is let onto the bridge only when its centre is (almost) in the lane, so the snap into the lane is a few units, not a jump. */
    private const val ENTRY_SLACK = 18f

    class Waypoint(val x: Float, val y: Float)

    private fun bridgeFor(x: Float, tx: Float): Float =
        Arena.BRIDGES.minByOrNull { abs(x - it) + abs(it - tx) }!!

    /**
     * The next point a ground unit at ([x], [y]) should walk to on its way to ([tx], [ty]). A unit that marches on the towers
     * passes its lane's bridge as [bridgeX], so its route stays the same when the tower it was heading for falls.
     */
    fun waypoint(x: Float, y: Float, tx: Float, ty: Float, bridgeX: Float? = null, radius: Float = 0f): Waypoint {
        // The lane of a bridge for a troop of this size: where its centre may be so that the whole hitbox stays on the bridge.
        val lane = maxOf(0f, Arena.BRIDGE_HALF - radius)
        val mine = Arena.side(y)
        val theirs = Arena.side(ty)

        if (mine == Arena.ON_RIVER) {
            // On a bridge: keep going to the bank the target is on (the one we came from, if the target is on the river).
            val towardsHigh = ty > Arena.RIVER_MID
            val cx = Arena.nearestBridgeX(x).let { bx -> x.coerceIn(bx - lane, bx + lane) }
            return Waypoint(cx, if (towardsHigh) Arena.RIVER_Y1 + MARGIN else Arena.RIVER_Y0 - MARGIN)
        }
        if (theirs == mine || theirs == Arena.ON_RIVER) return Waypoint(tx, ty)

        val bx = bridgeX ?: bridgeFor(x, tx)
        val entryY = if (mine == 0) Arena.RIVER_Y0 - MARGIN else Arena.RIVER_Y1 + MARGIN
        val exitY = if (mine == 0) Arena.RIVER_Y1 + MARGIN else Arena.RIVER_Y0 - MARGIN
        // Every troop (a giant, wider than the bridge, has a lane of zero width: the middle line) stands in the bridge's lane or is brought
        // there with as little sideways movement as possible: one that already fits does not move sideways at all, one beside the bridge
        // only brings its near edge level with the bridge's edge (right of the bridge: right edge to right edge).
        val laneX = x.coerceIn(bx - lane, bx + lane)
        // It walks on while it is still a little off the lane (within what the mouth lets through, see clampGround), sliding in as it goes,
        // so two wide troops that cannot stand abreast do not wait at the mouth for each other.
        return if (abs(x - bx) > lane + entrySlack(radius)) Waypoint(laneX, entryY) else Waypoint(laneX, exitY)
    }

    /** How far outside the lane a troop's centre may be and still be let onto the bridge from its mouth (the snap into the lane is at most this). */
    fun entrySlack(radius: Float) = maxOf(ENTRY_SLACK, 0.7f * radius)

    /** Walking distance from ([x], [y]) to ([tx], [ty]): straight for flyers, around the river via the best bridge for ground units. */
    fun distance(x: Float, y: Float, tx: Float, ty: Float, flying: Boolean, bridgeX: Float? = null): Float {
        val straight = hypot(tx - x, ty - y)
        if (flying) return straight
        val mine = Arena.side(y); val theirs = Arena.side(ty)
        if (mine == theirs || mine == Arena.ON_RIVER || theirs == Arena.ON_RIVER) return straight
        val bx = bridgeX ?: bridgeFor(x, tx)
        val entryY = if (mine == 0) Arena.RIVER_Y0 - MARGIN else Arena.RIVER_Y1 + MARGIN
        val exitY = if (mine == 0) Arena.RIVER_Y1 + MARGIN else Arena.RIVER_Y0 - MARGIN
        return hypot(bx - x, entryY - y) + abs(exitY - entryY) + hypot(tx - bx, ty - exitY)
    }

    /** A melee unit cannot hit across the river: its target must be on its own bank, or one of them on the river (a bridge). */
    fun canMeleeReach(y: Float, ty: Float): Boolean {
        val a = Arena.side(y); val b = Arena.side(ty)
        return a == b || a == Arena.ON_RIVER || b == Arena.ON_RIVER
    }

    /** Pushes a ground unit that ended up in the river away from a bridge-less spot to the nearest bank; keeps everyone in bounds. */
    fun clampGround(x: Float, y: Float, radius: Float = 0f): Waypoint {
        var cx = x.coerceIn(Arena.MIN_X, Arena.MAX_X)
        var cy = y.coerceIn(Arena.MIN_Y, Arena.MAX_Y)
        if (Arena.side(cy) == Arena.ON_RIVER) {
            val bx = Arena.nearestBridgeX(cx)
            // Only a troop that is really on the bridge (a bit inside the river) slides back onto it; one that is pushed against the
            // bank beside the mouth just stops at the bank, it must not be teleported sideways onto the bridge.
            val depth = minOf(cy - Arena.RIVER_Y0, Arena.RIVER_Y1 - cy)
            val lane = maxOf(0f, Arena.BRIDGE_HALF - radius)
            val onIt = if (depth > EDGE_DEPTH) abs(cx - bx) <= Arena.BRIDGE_HALF + EDGE_SLIDE else abs(cx - bx) <= lane + entrySlack(radius)
            if (onIt) {
                // On (or shoved off the side of) a bridge: the whole hitbox stays on it, so the centre stays within the bridge's
                // half width minus the troop's radius (a troop wider than the bridge walks down its middle line). Keeps the progress made.
                val lim = maxOf(0f, Arena.BRIDGE_HALF - radius)
                cx = cx.coerceIn(bx - lim, bx + lim)
            } else {
                cy = if (cy < Arena.RIVER_MID) Arena.RIVER_Y0 - 1f else Arena.RIVER_Y1 + 1f
            }
        }
        return Waypoint(cx, cy)
    }

    fun clampFlying(x: Float, y: Float) = Waypoint(x.coerceIn(Arena.MIN_X, Arena.MAX_X), y.coerceIn(Arena.MIN_Y, Arena.MAX_Y))
}
