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

    @Test fun `a stuck troop shoulders the other one aside, nobody passes through anybody`() {
        val s = GameState()
        val a = UnitData(1, CardType.ARCHER, 940f, 1350f, 1000, 1000, 0); val b = UnitData(2, CardType.ARCHER, 960f, 1350f, 1000, 1000, 0)
        a.pushTicks = PUSH_TICKS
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
}
