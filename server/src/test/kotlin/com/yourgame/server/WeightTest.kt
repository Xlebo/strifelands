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
        assertTrue(back >= overlap * 0.95f, "pushed clear of the giant ($back vs $overlap)")
        assertTrue(Math.abs(scamp.x - 800f) > 0.5f, "and to the side (x=${scamp.x})")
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

/** The skeleton horde and side-by-side walking of the slim classes on a one-tile bridge. */
class HordeTest {
    @Test fun `skeletons are a horde of eight tiny troops that do not start on top of each other`() {
        val s = GameState(Random(3)).also { it.elixir[0] = 10f }
        GameLogic.tryPlay(s, 0, CardType.SKELETONS, 950f, 1050f)
        val us = s.units.filter { it.card == CardType.SKELETONS }
        assertEquals(8, us.size)
        assertEquals(Footprints.WeightClass.TINY.radius, us.first().radius)
        for (i in us.indices) for (j in i + 1 until us.size) assertTrue(Math.hypot((us[i].x - us[j].x).toDouble(), (us[i].y - us[j].y).toDouble()) >= 2 * us[i].radius - 1.0)
    }

    @Test fun `two tiny or two light troops fit side by side in the lane of a bridge, wider ones do not`() {
        for (card in listOf(CardType.SCAMPS, CardType.ARCHER)) {
            val s = GameState(Random(1))
            val a = UnitData(1, card, 940f, 1500f, 100, 100, 0); val b = UnitData(2, card, 960f, 1500f, 100, 100, 0)
            s.units += a; s.units += b
            repeat(4) { Collisions.resolve(s) }
            assertTrue(Math.abs(a.x - b.x) >= a.radius + b.radius - 0.6f && Math.abs(a.y - b.y) < 6f, "$card abreast: ${a.x},${a.y} / ${b.x},${b.y}")
            assertTrue(a.x in 900f..1000f && b.x in 900f..1000f, "both still on the bridge")
        }
        val s = GameState(Random(1))
        val a = UnitData(1, CardType.RAIDERS, 940f, 1500f, 100, 100, 0); val b = UnitData(2, CardType.RAIDERS, 960f, 1500f, 100, 100, 0)
        s.units += a; s.units += b
        repeat(4) { Collisions.resolve(s) }
        assertTrue(Math.abs(a.y - b.y) > 40f && Math.hypot((a.x - b.x).toDouble(), (a.y - b.y).toDouble()) >= a.radius + b.radius - 1.0, "raiders queue single file")
    }

    @Test fun `a horde of skeletons crosses the middle bridge without jumps`() {
        for (seed in 1..6) {
            val s = GameState(Random(seed)).also { it.elixir[0] = 10f }
            s.towers.forEach { it.attackCooldown = 1_000_000 }
            GameLogic.tryPlay(s, 0, CardType.SKELETONS, 950f, 1250f)
            val us = s.units.toList(); val prev = HashMap<Int, FloatArray>()
            var done = -1
            for (t in 0 until 500) {
                GameLogic.tick(s)
                for (u in us) {
                    val p = prev[u.id]
                    if (p != null && t >= 10) assertTrue(Math.hypot((u.x - p[0]).toDouble(), (u.y - p[1]).toDouble()) <= CardDefs[u.card].speed / 20f * 1.6 + 24, "seed $seed t=$t ${u.card} ${u.id} jumped from ${p[0]},${p[1]} to ${u.x},${u.y}")
                    prev[u.id] = floatArrayOf(u.x, u.y)
                }
                if (us.all { it.y > Arena.RIVER_Y1 }) { done = t; break }
            }
            assertTrue(done in 0..400, "seed $seed: the horde crossed in $done ticks")
        }
    }

    @Test fun `two archers or two scamps placed on one tile cross the bridge side by side`() {
        for ((card, x) in listOf(CardType.ARCHER to 950f, CardType.SCAMPS to 950f, CardType.ARCHER to 350f, CardType.SLINGERS to 1550f)) {
            for (seed in 1..4) {
                val s = GameState(Random(seed)).also { it.elixir[0] = 10f }
                s.towers.forEach { it.attackCooldown = 1_000_000 }
                GameLogic.tryPlay(s, 0, card, x, 1250f)
                val us = s.units.toList()
                var abreast = 0
                for (t in 0 until 500) {
                    GameLogic.tick(s)
                    val on = us.filter { it.y in 1420f..1580f }
                    for (i in on.indices) for (j in i + 1 until on.size) if (Math.abs(on[i].y - on[j].y) < 12f && Math.abs(on[i].x - on[j].x) >= on[i].radius + on[j].radius - 2f) abreast++
                    if (us.all { it.y > Arena.RIVER_Y1 }) break
                }
                assertTrue(abreast > 5, "$card at x=$x seed=$seed: crossed abreast for $abreast ticks")
                assertTrue(us.all { it.y > Arena.RIVER_Y1 }, "$card at x=$x seed=$seed crossed")
            }
        }
    }

    @Test fun `a troop that fits the lane keeps its x, one beside the bridge only brings its near edge to the bridge's edge, giants use the middle`() {
        fun wp(x: Float, r: Float) = Pathing.waypoint(x, 1300f, 950f, 1700f, 950f, r).x
        assertEquals(955f, wp(955f, 38f), 0.01f)                 // knight (lane +-12) already fits
        assertEquals(930f, wp(930f, 25f), 0.01f)                 // archer inside its lane (+-25)
        assertEquals(962f, wp(1100f, 38f), 0.01f)                // right of the bridge: right edge to the bridge's right edge (950 + 50 - 38)
        assertEquals(925f, wp(800f, 25f), 0.01f)                 // left of the bridge: left edge to the bridge's left edge
        assertEquals(950f, wp(1010f, 65f), 0.01f)                // giant: wider than the bridge, the middle line
    }

    @Test fun `a giant on the bridge with skeletons, raiders and archers queued behind it, nobody stacks and everybody gets across`() {
        for (seed in 1..20) {
            val s = GameState(Random(seed)).also { it.elixir[0] = 10f }
            s.towers.forEach { it.attackCooldown = 1_000_000 }
            for ((card, y) in listOf(CardType.GIANT to 1350f, CardType.SKELETONS to 1150f, CardType.RAIDERS to 950f, CardType.ARCHER to 750f)) {
                s.elixir[0] = 10f; GameLogic.tryPlay(s, 0, card, 950f, y)
            }
            val us = s.units.toList()
            var worst = 0.0; var done = -1
            for (t in 0 until 900) {
                GameLogic.tick(s)
                if (t >= 15) for (i in us.indices) for (j in i + 1 until us.size) {
                    val ov = us[i].radius + us[j].radius - Math.hypot((us[i].x - us[j].x).toDouble(), (us[i].y - us[j].y).toDouble())
                    if (ov > worst) worst = ov
                }
                if (us.all { it.y > Arena.RIVER_Y1 }) { done = t; break }
            }
            assertTrue(worst < 16.0, "seed $seed: troops stacked up, overlap $worst")
            assertTrue(done >= 0, "seed $seed: the queue never got across (a unit that cannot be placed must wait, not freeze for good)")
        }
    }
}
