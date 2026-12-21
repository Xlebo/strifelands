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

    @Test fun `each cannon covers the tower on its side but just misses the other`() {
        val c = GameState().towers.first { it.type == TowerType.CASTLE }
        val left = c.guns[0]; val right = c.guns[1]
        fun reach(g: TowerData.Gun, towerX: Float) = Arena.distToTower(TowerType.TOWER, towerX, Arena.towerY(0), g.x, g.y)
        // The farthest corner of the near tower is still in range, the nearest point of the far one is not (but only just).
        fun farCorner(g: TowerData.Gun, towerX: Float) = listOf(-1, 1).flatMap { sx -> listOf(-1, 1).map { sy ->
            Math.hypot((towerX + sx * 150f - g.x).toDouble(), (Arena.towerY(0) + sy * 150f - g.y).toDouble()).toFloat() } }.max()
        assertTrue(farCorner(left, Arena.TOWER_LEFT_X) <= CASTLE_RANGE, "left cannon covers the left tower")
        assertTrue(farCorner(right, Arena.TOWER_RIGHT_X) <= CASTLE_RANGE, "right cannon covers the right tower")
        assertTrue(reach(left, Arena.TOWER_RIGHT_X) > CASTLE_RANGE, "left cannon does not reach the right tower")
        assertTrue(reach(right, Arena.TOWER_LEFT_X) > CASTLE_RANGE, "right cannon does not reach the left tower")
        assertTrue(reach(left, Arena.TOWER_RIGHT_X) - CASTLE_RANGE < 60f, "it misses only narrowly")
        assertEquals(CardDefs[CardType.RIFLEMAN].range, CASTLE_RANGE, "same reach as a Rifleman")
    }
}
