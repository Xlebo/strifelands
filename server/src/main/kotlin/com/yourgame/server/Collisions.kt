package com.yourgame.server

import com.yourgame.shared.Arena
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * Hitboxes. Every troop is a circle (its radius comes from its weight class). Ground troops cannot overlap each other or a
 * standing tower; flying troops cannot overlap each other but pass over ground troops and towers (and ground troops pass
 * under them). The heavier troop (its own weight: class weight times a random factor from its spawn) gives way less, and
 * the lighter one is also shoved: it is pushed back along the contact line and to the side, more the bigger the weight
 * difference, so a giant ploughs through a crowd of scamps and an archer that meets a knight head-on is shouldered aside.
 */
object Collisions {
    private const val ITERATIONS = 4
    /** How much further than the plain overlap the lighter troop is pushed back (times the weight difference 0..1). */
    private const val SHOVE_BACK = 1.0f
    /** ... and sideways (the side is picked by the lighter troop's id, so it does not flip-flop). */
    private const val SHOVE_SIDE = 0.8f
    /** The shove (the part on top of plain separation) one troop gets per pass, so it is a quick slide over several ticks and not a jump. */
    private const val SHOVE_STEP = 2.2f

    /**
     * 0..1: how decisively the heavier one wins. Grows fast with the weight ratio and saturates, so even two troops of one class
     * (weights within +-20%) have a clear winner while a giant against a scamp is (nearly) 1.
     */
    private fun shoveStrength(ma: Float, mb: Float): Float {
        val r = maxOf(ma, mb) / minOf(ma, mb)
        return if (r <= 1.0001f) 0f else 1f - 1f / (1f + 6f * (r - 1f))
    }

    /**
     * The two weights in a collision. A troop that has been stuck counts [PUSH_BOOST] times heavier for a moment; when both of
     * them are stuck (a head-on lock) only the heavier one gets it, so even two troops of almost equal weight end up clearly unequal.
     */
    private fun weights(a: UnitData, b: UnitData): Pair<Float, Float> {
        var ma = a.mass; var mb = b.mass
        val ba = a.pushTicks > 0; val bb = b.pushTicks > 0
        if (ba && bb) { if (ma > mb || (ma == mb && a.id < b.id)) ma *= PUSH_BOOST else mb *= PUSH_BOOST }
        else { if (ba) ma *= PUSH_BOOST; if (bb) mb *= PUSH_BOOST }
        return ma to mb
    }

    fun resolve(state: GameState) {
        val units = state.units.filter { it.alive }
        if (units.isEmpty()) return
        val dx = FloatArray(units.size); val dy = FloatArray(units.size)
        val sx = FloatArray(units.size); val sy = FloatArray(units.size)      // the shove part of each troop's push, capped below
        for (iteration in 0 until ITERATIONS) {
            dx.fill(0f); dy.fill(0f); sx.fill(0f); sy.fill(0f)
            val shove = iteration < ITERATIONS - 1      // the last pass only separates, so nobody is left overlapping the one they were shoved into
            // Separation of overlapping pairs on the same layer. Displacements are collected first and applied together
            // so the list order (= player seat) never decides who gets pushed.
            for (i in units.indices) for (j in i + 1 until units.size) {
                val a = units[i]; val b = units[j]
                if (a.isFlying != b.isFlying) continue
                var ex = b.x - a.x; var ey = b.y - a.y
                var d = sqrt(ex * ex + ey * ey)
                val min = a.radius + b.radius
                if (d >= min) continue
                val (ma, mb) = weights(a, b)
                if (!a.isFlying && Arena.side(a.y) == Arena.ON_RIVER && Arena.side(b.y) == Arena.ON_RIVER) {
                    // Two troops that are slim enough to stand side by side in the lane (together at most a bridge wide: tiny and light
                    // ones) are pushed apart across the bridge, so they walk abreast. Anything wider queues single file: the pair is pushed
                    // apart along the bridge only (the lighter one gives way more, so it is the one that backs off).
                    if (a.radius + b.radius <= 2 * Arena.BRIDGE_HALF - (a.radius + b.radius) + 0.5f) {
                        val overlapX = sqrt(maxOf(0f, min * min - ey * ey)) - abs(ex)       // how far apart across the bridge they must get to stop touching
                        if (overlapX <= 0f) continue
                        val across = if (abs(ex) > 0.01f) sign(ex) else if (a.id < b.id) 1f else -1f
                        dx[i] -= across * overlapX * mb / (ma + mb); dx[j] += across * overlapX * ma / (ma + mb)
                        continue
                    }
                    val need = sqrt(maxOf(0f, min * min - ex * ex))
                    val along = if (abs(ey) > 0.001f) sign(ey) else if (a.id < b.id) 1f else -1f
                    val overlapY = need - abs(ey)
                    if (overlapY <= 0f) continue
                    val diff = shoveStrength(ma, mb)
                    val aLight = ma < mb || (ma == mb && a.id > b.id)
                    val extra = overlapY * SHOVE_BACK * diff
                    dy[i] -= along * overlapY * mb / (ma + mb); dy[j] += along * overlapY * ma / (ma + mb)
                    if (shove) { if (aLight) sy[i] -= along * extra else sy[j] += along * extra }
                    continue
                }
                if (d < 0.001f) {   // exactly on top of each other: split along an axis that does not depend on the order
                    val k = (a.id + b.id) % 4
                    ex = if (k % 2 == 0) 1f else 0f; ey = if (k % 2 == 0) 0f else 1f; d = 1f
                    if (a.id > b.id) { ex = -ex; ey = -ey }
                }
                val overlap = min - d
                val shareA = mb / (ma + mb); val shareB = ma / (ma + mb)   // the lighter one moves more
                val nx = ex / d; val ny = ey / d
                dx[i] -= nx * overlap * shareA; dy[i] -= ny * overlap * shareA
                dx[j] += nx * overlap * shareB; dy[j] += ny * overlap * shareB
                // Shove: on top of that the lighter one is pushed back (away from the heavier) and to the side, the more the lighter it is.
                val diff = shoveStrength(ma, mb)
                if (shove && diff > 0f) {
                    val aLight = ma < mb || (ma == mb && a.id > b.id)
                    val fx = if (aLight) -nx else nx; val fy = if (aLight) -ny else ny      // from the heavier towards the lighter
                    val light = if (aLight) a else b
                    val side = if (light.id % 2 == 0) 1f else -1f
                    val back = overlap * SHOVE_BACK * diff; val aside = overlap * SHOVE_SIDE * diff * side
                    val ox = fx * back - fy * aside; val oy = fy * back + fx * aside
                    if (aLight) { sx[i] += ox; sy[i] += oy } else { sx[j] += ox; sy[j] += oy }
                }
            }
            for (i in units.indices) {
                val u = units[i]
                val sl = sqrt(sx[i] * sx[i] + sy[i] * sy[i]); val k = if (sl > SHOVE_STEP) SHOVE_STEP / sl else 1f
                var x = u.x + dx[i] + sx[i] * k; var y = u.y + dy[i] + sy[i] * k
                if (!u.isFlying) {
                    // Towers are solid (rectangular footprints) for ground troops.
                    for (t in state.towers) {
                        if (!t.alive) continue
                        val hw = Arena.towerHalfW(t.type); val hh = Arena.towerHalfH(t.type)
                        val qx = x.coerceIn(t.x - hw, t.x + hw); val qy = y.coerceIn(t.y - hh, t.y + hh)   // nearest point of the footprint
                        val ex = x - qx; val ey = y - qy
                        val d = sqrt(ex * ex + ey * ey)
                        if (d >= u.radius) continue
                        if (d > 0.001f) {
                            val pen = u.radius - d
                            val nx = ex / d; val ny = ey / d
                            x += nx * pen; y += ny * pen
                            // Slide along the face instead of stalling head-on: nudge sideways, away from the tower's axis
                            // (towards the middle of the field when exactly lined up).
                            if (abs(ny) > abs(nx)) x += (if (abs(x - t.x) > 1f) sign(x - t.x) else if (t.x < Arena.CASTLE_X) 1f else -1f) * pen
                            else y += (if (abs(y - t.y) > 1f) sign(y - t.y) else if (u.owner == 0) 1f else -1f) * pen
                        } else {
                            // The centre is inside the footprint: leave through the nearest face.
                            val left = x - (t.x - hw); val right = (t.x + hw) - x; val down = y - (t.y - hh); val up = (t.y + hh) - y
                            val m = minOf(left, right, down, up)
                            when (m) {
                                left -> x = t.x - hw - u.radius
                                right -> x = t.x + hw + u.radius
                                down -> y = t.y - hh - u.radius
                                else -> y = t.y + hh + u.radius
                            }
                        }
                    }
                }
                val p = if (u.isFlying) Pathing.clampFlying(x, y) else Pathing.clampGround(x, y, u.radius)
                u.x = p.x; u.y = p.y
            }
        }
    }
}
