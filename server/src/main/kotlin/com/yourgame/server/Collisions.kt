package com.yourgame.server

import com.yourgame.shared.Arena
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * Hitboxes. Every troop is a circle. Ground troops cannot overlap each other or a standing tower; flying troops cannot
 * overlap each other but pass over ground troops and towers (and ground troops pass under them). Heavier troops
 * (bigger circles) give way less than light ones, so a giant ploughs through a crowd of goblins.
 */
object Collisions {
    private const val ITERATIONS = 4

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
                if (d < 0.001f) {   // exactly on top of each other: split along an axis that does not depend on the order
                    val k = (a.id + b.id) % 4
                    ex = if (k % 2 == 0) 1f else 0f; ey = if (k % 2 == 0) 0f else 1f; d = 1f
                    if (a.id > b.id) { ex = -ex; ey = -ey }
                }
                val overlap = min - d
                val ma = a.radius * a.radius; val mb = b.radius * b.radius
                val shareA = mb / (ma + mb); val shareB = ma / (ma + mb)   // the lighter one moves more
                val nx = ex / d; val ny = ey / d
                dx[i] -= nx * overlap * shareA; dy[i] -= ny * overlap * shareA
                dx[j] += nx * overlap * shareB; dy[j] += ny * overlap * shareB
            }
            for (i in units.indices) {
                val u = units[i]
                var x = u.x + dx[i]; var y = u.y + dy[i]
                if (!u.isFlying) {
                    // Towers are solid for ground troops.
                    for (t in state.towers) {
                        if (!t.alive) continue
                        val ex = x - t.x; val ey = y - t.y
                        val d = sqrt(ex * ex + ey * ey)
                        val min = t.radius + u.radius
                        if (d < min) {
                            if (d < 0.001f) { x = t.x; y = t.y + min * (if (u.owner == 0) 1f else -1f); continue }   // dead centre: step out towards the field
                            val pen = min - d
                            x = t.x + ex / d * min; y = t.y + ey / d * min
                            // Slide round the tower instead of stalling head-on: nudge sideways, away from the tower's axis
                            // (towards the middle of the field when exactly lined up).
                            val side = if (abs(ex) > 1f) sign(ex) else if (t.x < Arena.KING_X) 1f else -1f
                            x += side * pen
                        }
                    }
                }
                val p = if (u.isFlying) Pathing.clampFlying(x, y) else Pathing.clampGround(x, y)
                u.x = p.x; u.y = p.y
            }
        }
    }
}
