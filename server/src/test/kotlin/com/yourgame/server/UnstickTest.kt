package com.yourgame.server

import com.yourgame.shared.*
import kotlin.test.*

/** Troops that lock each other in front of a one-tile bridge squeeze through after a moment. */
class UnstickTest {
    private fun crossingTick(cards: List<CardType>, x: Float, seed: Int = 0): Int {
        val s = GameState(kotlin.random.Random(seed)).also { it.elixir[0] = 10f }
        s.towers.forEach { it.attackCooldown = 1_000_000 }
        for (c in cards) GameLogic.tryPlay(s, 0, c, x, 1350f)
        val us = s.units.toList()
        for (t in 0 until 900) { GameLogic.tick(s); if (us.all { it.y > Arena.RIVER_Y1 }) return t }
        return -1
    }

    @Test fun `two archers placed in front of the middle bridge both cross`() {
        for (x in listOf(900f, 950f, 1000f)) assertTrue(crossingTick(listOf(CardType.ARCHER), x) in 0..400, "archers at x=$x")
    }

    @Test fun `every group crosses the middle and the side bridges`() {
        for (card in listOf(CardType.RAIDERS, CardType.SLINGERS, CardType.SCAMPS, CardType.ARCHER, CardType.KNIGHT, CardType.GIANT))
            for (x in listOf(350f, 950f, 1550f)) for (seed in 1..12) assertTrue(crossingTick(listOf(card), x, seed) >= 0, "$card at x=$x seed=$seed did not cross")
    }

    @Test fun `a crowd of different troops on one tile crosses too`() {
        assertTrue(crossingTick(listOf(CardType.ARCHER, CardType.RAIDERS, CardType.KNIGHT), 950f) >= 0)
    }

    @Test fun `a stuck troop shoulders the other one aside, nobody passes through anybody`() {
        val s = GameState()
        val a = UnitData(1, CardType.ARCHER, 940f, 1350f, 1000, 1000, 0); val b = UnitData(2, CardType.ARCHER, 960f, 1350f, 1000, 1000, 0)
        a.pushTicks = PUSH_TICKS; a.mass = b.mass * 1.4f
        s.units += a; s.units += b
        Collisions.resolve(s)
        val gap = Math.hypot((a.x - b.x).toDouble(), (a.y - b.y).toDouble()).toFloat()
        assertTrue(gap >= a.radius + b.radius - 1f, "still no overlap ($gap)")
        assertTrue(Math.abs(940f - a.x) < Math.abs(960f - b.x), "the heavy one gives way less")
    }

    @Test fun `an enemy does not give way either, a heavy troop does not walk through a blocking enemy`() {
        val s = GameState()
        val a = UnitData(1, CardType.ARCHER, 950f, 1500f, 1000, 1000, 0); val b = UnitData(2, CardType.GIANT, 950f, 1530f, 1000, 1000, 1)
        a.pushTicks = PUSH_TICKS
        s.units += a; s.units += b
        Collisions.resolve(s)
        assertTrue(Math.hypot((a.x - b.x).toDouble(), (a.y - b.y).toDouble()) >= a.radius + b.radius - 1.0, "still no overlap")
    }

    @Test fun `two enemy giants that only want buildings meet head-on on the middle bridge and get past each other`() {
        for (seed in 1..8) {                              // the weights are random, so try several matches
            val s = GameState(kotlin.random.Random(seed)).also { it.elixir[0] = 10f; it.elixir[1] = 10f }
            s.towers.forEach { it.attackCooldown = 1_000_000 }
            GameLogic.tryPlay(s, 0, CardType.GIANT, 950f, 1350f)
            GameLogic.tryPlay(s, 1, CardType.GIANT, 950f, 1650f)
            val g0 = s.units.first { it.owner == 0 }; val g1 = s.units.first { it.owner == 1 }
            var done = -1
            for (t in 0 until 1500) { GameLogic.tick(s); if (g0.y > Arena.RIVER_Y1 + 100 && g1.y < Arena.RIVER_Y0 - 100) { done = t; break } }
            assertTrue(done >= 0, "seed $seed: giants ended at y=${g0.y.toInt()} / ${g1.y.toInt()}")
        }
    }

    @Test fun `on the bridge troops stay on it and go single file, two archers do not squeeze through side by side`() {
        val s = GameState().also { it.elixir[0] = 10f }
        s.towers.forEach { it.attackCooldown = 1_000_000 }
        GameLogic.tryPlay(s, 0, CardType.ARCHER, 950f, 1350f)
        val us = s.units.toList()
        var worstOverlap = 0f; var maxOff = 0f; var onBridgeTogether = 0
        for (t in 0 until 800) {
            GameLogic.tick(s)
            val on = us.filter { Arena.side(it.y) == Arena.ON_RIVER }
            for (u in on) maxOff = maxOf(maxOff, Math.abs(u.x - 950f) - 0f)
            if (on.size == 2) {
                onBridgeTogether++
                worstOverlap = maxOf(worstOverlap, (us[0].radius + us[1].radius) - Math.hypot((us[0].x - us[1].x).toDouble(), (us[0].y - us[1].y).toDouble()).toFloat())
            }
        }
        assertTrue(us.all { it.y > Arena.RIVER_Y1 }, "both crossed")
        assertTrue(maxOff <= Arena.BRIDGE_HALF - us[0].radius + 0.5f, "the whole hitbox stayed on the bridge (centre off by $maxOff)")
        assertTrue(worstOverlap < 4f, "they never overlapped on the bridge ($worstOverlap)")
    }
}
