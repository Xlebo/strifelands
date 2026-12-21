package com.yourgame.server

import com.yourgame.shared.*
import kotlin.test.*

/** The castle sleeps until a tower falls or it is hit, and has two cannons, each covering the tower on its side but not the other one. */
class CastleTest {
    private fun castle(s: GameState, owner: Int) = s.towers.first { it.owner == owner && it.type == TowerType.CASTLE }
    private fun towerAt(s: GameState, owner: Int, x: Float) = s.towers.first { it.owner == owner && it.type == TowerType.TOWER && it.x == x }

    @Test fun `a castle starts asleep, towers are awake`() {
        val s = GameState()
        assertTrue(s.towers.filter { it.type == TowerType.TOWER }.all { it.active })
        assertTrue(s.towers.filter { it.type == TowerType.CASTLE }.none { it.active })
        assertTrue(s.towers.filter { it.type == TowerType.CASTLE }.none { it.toState().active })
    }

    @Test fun `a sleeping castle does not shoot`() {
        val s = GameState(); s.towers.filter { it.type == TowerType.TOWER }.forEach { it.attackCooldown = 1_000_000 }
        val c = castle(s, 0)
        s.units += UnitData(1, CardType.KNIGHT, c.x, c.y + 300f, 100_000, 100_000, 1, attackCooldown = 1_000_000)
        repeat(100) { GameLogic.tick(s) }
        assertTrue(s.attackEvents.none { it.towerIndex == s.towers.indexOf(c) }, "no shot from the sleeping castle")
    }

    @Test fun `a fallen tower wakes the castle of that side only`() {
        val s = GameState()
        towerAt(s, 0, Arena.TOWER_LEFT_X).hp = 0
        GameLogic.tick(s)
        assertTrue(castle(s, 0).active); assertFalse(castle(s, 1).active)
    }

    @Test fun `damage wakes the castle`() {
        val s = GameState()
        castle(s, 1).hp -= 1
        GameLogic.tick(s)
        assertTrue(castle(s, 1).active); assertFalse(castle(s, 0).active)
    }

    @Test fun `an awake castle shoots with both cannons`() {
        val s = GameState(); castle(s, 0).active = true
        s.towers.filter { it !== castle(s, 0) }.forEach { it.attackCooldown = 1_000_000 }
        val ci = s.towers.indexOf(castle(s, 0))
        s.units += UnitData(1, CardType.KNIGHT, Arena.CASTLE_X, castle(s, 0).y + 300f, 100_000, 100_000, 1)
        var guns = emptySet<Int>()
        repeat(60) { GameLogic.tick(s); guns = guns + s.attackEvents.filter { it.towerIndex == ci }.map { it.gun } }
        assertEquals(setOf(0, 1), guns)
        val dmg = 100_000 - s.units.first().hp
        assertTrue(dmg >= 2 * CASTLE_DAMAGE, "two cannons deal damage")
    }

    private fun shotsAt(distFromFootprint: Float): Boolean {
        val s = GameState(); val c = castle(s, 0); c.active = true
        s.towers.filter { it !== c }.forEach { it.attackCooldown = 1_000_000 }
        val r = Footprints.unitRadius(CardType.RIFLEMAN)
        // a Rifleman of player 1 right in front of the middle of the castle, [distFromFootprint] (edge to edge) from its front edge
        s.units += UnitData(1, CardType.RIFLEMAN, c.x, c.y + Arena.towerHalfH(TowerType.CASTLE) + distFromFootprint + r, 100_000, 100_000, 1, attackCooldown = 1_000_000)
        GameLogic.tick(s)
        return s.attackEvents.any { it.towerIndex == s.towers.indexOf(c) }
    }

    @Test fun `a Rifleman in front of the middle of the castle that shoots it is shot back`() {
        assertTrue(CASTLE_RANGE >= RIFLEMAN_RANGE, "the cannons reach at least as far as a Rifleman")
        assertEquals(RIFLEMAN_RANGE, CardDefs[CardType.RIFLEMAN].range)
        assertTrue(shotsAt(RIFLEMAN_RANGE), "a Rifleman in its own firing position")
        assertFalse(shotsAt(RIFLEMAN_RANGE + 200f), "far away it is left alone")
        assertEquals(740f, CASTLE_RANGE)
    }

    @Test fun `each cannon covers the whole tower on its side`() {
        val c = GameState().towers.first { it.type == TowerType.CASTLE }
        fun farCorner(g: TowerData.Gun, towerX: Float) = listOf(-1, 1).flatMap { sx -> listOf(-1, 1).map { sy ->
            Math.hypot((towerX + sx * 150f - g.x).toDouble(), (Arena.towerY(0) + sy * 150f - g.y).toDouble()).toFloat() } }.max()
        assertTrue(farCorner(c.guns[0], Arena.TOWER_LEFT_X) <= CASTLE_RANGE)
        assertTrue(farCorner(c.guns[1], Arena.TOWER_RIGHT_X) <= CASTLE_RANGE)
    }
}
