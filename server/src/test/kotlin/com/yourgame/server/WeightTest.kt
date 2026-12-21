package com.yourgame.server

import com.yourgame.shared.*
import kotlin.random.Random
import kotlin.test.*

/** Five weight classes: hitbox and default weight by class, a random deviation of the weight at spawn, and a heavier troop that shoves a lighter one. */
class WeightTest {
    private val troops = CardType.entries.filter { !Footprints.isSpell(it) }

    @Test fun `every troop is in one of five classes with a radius and a weight, spells are in none`() {
        assertEquals(5, Footprints.WeightClass.entries.size)
        for (c in troops) {
            val w = Footprints.weightClass(c)!!
            assertEquals(w.radius, Footprints.unitRadius(c)); assertEquals(w.mass, Footprints.unitMass(c)); assertEquals(w.radius, CardDefs[c].radius)
        }
        assertTrue(CardType.entries.filter { Footprints.isSpell(it) }.all { Footprints.weightClass(it) == null })
        val cls = Footprints.WeightClass.entries
        assertTrue(cls.zipWithNext().all { (a, b) -> a.radius < b.radius && a.mass < b.mass }, "ordered by size and weight")
        assertTrue(cls.zipWithNext().all { (a, b) -> a.mass * (1 + Footprints.MASS_SPREAD) < b.mass * (1 - Footprints.MASS_SPREAD) }, "the random deviation never lets a class overlap the next")
        assertTrue(troops.map { Footprints.weightClass(it) }.toSet().size == 5, "every class is used")
    }

    private fun spawn(card: CardType, n: Int, seed: Int = 1): List<UnitData> {
        val s = GameState(Random(seed)).also { it.elixir[0] = 10f }
        repeat(n) { s.elixir[0] = 10f; GameLogic.tryPlay(s, 0, card, 950f, 1000f) }
        return s.units.toList()
    }

    @Test fun `a troop's weight deviates from its class weight at spawn, its hitbox does not`() {
        for (card in troops) {
            val us = spawn(card, 30)
            val base = Footprints.unitMass(card)
            assertTrue(us.all { it.mass in base * (1 - Footprints.MASS_SPREAD)..base * (1 + Footprints.MASS_SPREAD) }, "$card within the band")
            assertTrue(us.map { it.mass }.toSet().size > us.size * 0.9, "$card: the weights differ")
            assertTrue(us.all { it.radius == Footprints.unitRadius(card) }, "$card: the hitbox is the class hitbox")
        }
    }

    @Test fun `the weights are random from match to match but the same for the same seed`() {
        assertEquals(spawn(CardType.ARCHER, 6, 5).map { it.mass }, spawn(CardType.ARCHER, 6, 5).map { it.mass })
        assertNotEquals(spawn(CardType.ARCHER, 6, 5).map { it.mass }, spawn(CardType.ARCHER, 6, 6).map { it.mass })
    }

    private fun clash(a: UnitData, b: UnitData): GameState = GameState().also { it.units += a; it.units += b; Collisions.resolve(it) }

    @Test fun `of two troops of one class the heavier one wins the collision`() {
        val a = UnitData(1, CardType.KNIGHT, 800f, 1000f, 100, 100, 0).also { it.mass = 4.5f }
        val b = UnitData(2, CardType.KNIGHT, 800f, 1050f, 100, 100, 1).also { it.mass = 3.6f }
        val (ax, ay, bx, by) = listOf(a.x, a.y, b.x, b.y)
        clash(a, b)
        val moveA = Math.hypot((a.x - ax).toDouble(), (a.y - ay).toDouble()); val moveB = Math.hypot((b.x - bx).toDouble(), (b.y - by).toDouble())
        assertTrue(moveB > 1.4 * moveA, "the lighter knight is shoved further ($moveA vs $moveB)")
    }

    @Test fun `a lighter troop is shoved back and aside, much further than it would be by a plain overlap split`() {
        val giant = UnitData(1, CardType.GIANT, 800f, 1000f, 100, 100, 0)
        val scamp = UnitData(2, CardType.SCAMPS, 800f, 1050f, 100, 100, 1)     // right in front of the giant, overlapping it
        val overlap = giant.radius + scamp.radius - 50f
        clash(giant, scamp)
        val back = scamp.y - 1050f
        assertTrue(back > overlap, "pushed back by more than the overlap itself ($back vs $overlap)")
        assertTrue(Math.abs(scamp.x - 800f) > 5f, "and to the side (x=${scamp.x})")
        assertTrue(Math.abs(giant.y - 1000f) < overlap * 0.2f, "the giant hardly moves")
        assertTrue(Math.hypot((giant.x - scamp.x).toDouble(), (giant.y - scamp.y).toDouble()) >= giant.radius + scamp.radius - 1.0, "no overlap left")
    }

    @Test fun `the same class with equal weights is not shoved, only separated`() {
        val a = UnitData(1, CardType.ARCHER, 800f, 1000f, 100, 100, 0); val b = UnitData(2, CardType.ARCHER, 800f, 1040f, 100, 100, 1)
        a.mass = 2f; b.mass = 2f
        clash(a, b)
        assertEquals(800f, a.x, 0.01f); assertEquals(800f, b.x, 0.01f)
    }
}
