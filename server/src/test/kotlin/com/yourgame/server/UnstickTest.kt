package com.yourgame.server

import com.yourgame.shared.*
import kotlin.test.*

/** Troops that lock each other in front of a one-tile bridge squeeze through after a moment. */
class UnstickTest {
    private fun crossingTick(cards: List<CardType>, x: Float): Int {
        val s = GameState().also { it.elixir[0] = 10f }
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
            for (x in listOf(350f, 950f, 1550f)) assertTrue(crossingTick(listOf(card), x) >= 0, "$card at x=$x did not cross")
    }

    @Test fun `a crowd of different troops on one tile crosses too`() {
        assertTrue(crossingTick(listOf(CardType.ARCHER, CardType.RAIDERS, CardType.KNIGHT), 950f) >= 0)
    }

    @Test fun `ghosts only pass their own side, an enemy blocking the bridge still blocks`() {
        val s = GameState().also { it.elixir[0] = 10f; it.elixir[1] = 10f }
        s.towers.forEach { it.attackCooldown = 1_000_000 }
        val a = UnitData(1, CardType.GIANT, 950f, 1500f, 100_000, 100_000, 1, attackCooldown = 1_000_000)
        val b = UnitData(2, CardType.KNIGHT, 950f, 1500f + 5f, 100_000, 100_000, 0, attackCooldown = 1_000_000)
        a.ghostTicks = 100; b.ghostTicks = 100
        s.units += a; s.units += b
        Collisions.resolve(s)
        assertTrue(Math.hypot((a.x - b.x).toDouble(), (a.y - b.y).toDouble()) >= (a.radius + b.radius) - 1f - 0.1f * 0, "enemies still push each other apart")
    }
}
