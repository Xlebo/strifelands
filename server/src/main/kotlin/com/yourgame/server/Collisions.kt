package com.yourgame.server

import com.yourgame.shared.Arena
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * Hitboxes. Every troop is a circle. Ground troops cannot overlap each other or a standing tower; flying troops cannot
 * overlap each other but pass over ground troops and towers (and ground troops pass under them). Heavier troops
 * (bigger circles) give way less than light ones, so a giant ploughs through a crowd of scamps.
 */
object Collisions {
    private const val ITERATIONS = 4

    /** A troop that has been stuck counts heavier by its pseudo-random [UnitData.pushMass]; between two such troops the heavier one wins (the lower id when exactly equal). */
    private fun pushWeight(u: UnitData, other: UnitData) = if (u.pushTicks > 0) u.pushMass else 1f

    fun resolve(state: GameState) {
        val units = state.units.filter { it.alive }
        if (units.isEmpty()) return
        val dx = FloatArray(units.size); val dy = FloatArray(units.size)
        repeat(ITERATIONS) {
            dx.fill(0f); dy.fill(0f)
            // Separation of overlapping pairs on the same layer. Displacements are collected first and applied together
            // so the list order (= player seat) never decides who gets pushed.
            for (i in units.indices) for (j in i + 1 until units.size) {
                val a = units[i]; val b = units[j]
                if (a.isFlying != b.isFlying) continue
                var ex = b.x - a.x; var ey = b.y - a.y
                var d = sqrt(ex * ex + ey * ey)
                val min = a.radius + b.radius
                if (d >= min) continue
                if (!a.isFlying && Arena.side(a.y) == Arena.ON_RIVER && Arena.side(b.y) == Arena.ON_RIVER) {
                    // On a bridge nobody can step aside, so troops queue single file: they are pushed apart along the bridge only.
                    val need = sqrt(maxOf(0f, min * min - ex * ex))
                    val along = if (abs(ey) > 0.001f) sign(ey) else if (a.id < b.id) 1f else -1f
                    val overlapY = need - abs(ey)
                    if (overlapY <= 0f) continue
                    val ma = a.radius * a.radius * pushWeight(a, b); val mb = b.radius * b.radius * pushWeight(b, a)
                    dy[i] -= along * overlapY * mb / (ma + mb); dy[j] += along * overlapY * ma / (ma + mb)
                    continue
                }
                if (d < 0.001f) {   // exactly on top of each other: split along an axis that does not depend on the order
                    val k = (a.id + b.id) % 4
                    ex = if (k % 2 == 0) 1f else 0f; ey = if (k % 2 == 0) 0f else 1f; d = 1f
                    if (a.id > b.id) { ex = -ex; ey = -ey }
                }
                val overlap = min - d
                // Unstick: a troop that has been stuck counts heavier, so it shoulders the other one aside.
                val ma = a.radius * a.radius * pushWeight(a, b); val mb = b.radius * b.radius * pushWeight(b, a)
                val shareA = mb / (ma + mb); val shareB = ma / (ma + mb)   // the lighter one moves more
                val nx = ex / d; val ny = ey / d
                dx[i] -= nx * overlap * shareA; dy[i] -= ny * overlap * shareA
                dx[j] += nx * overlap * shareB; dy[j] += ny * overlap * shareB
            }
            for (i in units.indices) {
                val u = units[i]
                var x = u.x + dx[i]; var y = u.y + dy[i]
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
