package com.yourgame.server

import com.yourgame.shared.*
import kotlin.test.*

/** A destroyed enemy tower unlocks the strip of the enemy bank on its side for the player who destroyed it. */
class PocketTest {
    private fun rich() = GameState().also { it.elixir[0] = 10f; it.elixir[1] = 10f }
    private fun ok(s: GameState, p: Int, x: Float, y: Float) = CardValidator.validPlacement(s, p, x, y)
    private fun tower(s: GameState, owner: Int, x: Float) = s.towers.first { it.owner == owner && it.type == TowerType.TOWER && it.x == x }

    @Test fun `the enemy bank is closed while the towers stand`() {
        val s = rich()
        assertFalse(ok(s, 0, 350f, 2050f)); assertFalse(ok(s, 1, 350f, 1050f))
    }

    @Test fun `a fallen tower opens its side of the enemy bank up to the back of the tower`() {
        val s = rich(); tower(s, 1, Arena.TOWER_LEFT_X).hp = 0
        assertTrue(ok(s, 0, 350f, 1650f), "right behind the river")
        assertTrue(ok(s, 0, 350f, 2250f), "up to three tiles short of the castle")
        assertTrue(ok(s, 0, 850f, 2000f), "everything up to the middle column, also in front of the castle")
        assertFalse(ok(s, 0, 350f, 2350f), "not closer than three tiles to the castle")
        assertFalse(ok(s, 0, 950f, 2000f), "not the middle column")
        assertFalse(ok(s, 0, 1050f, 2000f), "not the other side")
        assertFalse(ok(s, 0, 1550f, 2000f), "not the other side")
        assertFalse(ok(s, 1, 350f, 1050f), "the other player gets nothing from it")
    }

    @Test fun `the pocket of player 1 lies on the bank of player 0`() {
        val s = rich(); tower(s, 0, Arena.TOWER_RIGHT_X).hp = 0
        assertTrue(ok(s, 1, 1550f, 1350f)); assertTrue(ok(s, 1, 1550f, 750f))
        assertFalse(ok(s, 1, 1550f, 650f)); assertTrue(ok(s, 1, 1050f, 1000f)); assertFalse(ok(s, 1, 950f, 1000f)); assertFalse(ok(s, 1, 350f, 1350f))
    }

    @Test fun `with both towers down the pocket is the whole width, the middle road included`() {
        val s = rich(); tower(s, 1, Arena.TOWER_LEFT_X).hp = 0; tower(s, 1, Arena.TOWER_RIGHT_X).hp = 0
        for (x in listOf(50f, 350f, 850f, 950f, 1050f, 1550f, 1850f)) assertTrue(ok(s, 0, x, 2050f), "x=$x")
        assertFalse(ok(s, 0, 950f, 2350f), "still three tiles short of the castle")
        val one = rich(); tower(one, 1, Arena.TOWER_LEFT_X).hp = 0
        assertFalse(ok(one, 0, 950f, 2050f), "with one tower down the middle stays out")
    }

    @Test fun `a troop is put on the tile centre in a pocket and costs gold, an outside tile is refused`() {
        val s = rich(); tower(s, 1, Arena.TOWER_LEFT_X).hp = 0
        assertEquals(CardValidator.Result.Ok, GameLogic.tryPlay(s, 0, CardType.KNIGHT, 333f, 2033f))
        val k = s.units.single()
        assertEquals(350f to 2050f, k.x to k.y)
        assertEquals(CardValidator.Result.Rejected(RejectionReason.INVALID_PLACEMENT), GameLogic.tryPlay(s, 0, CardType.KNIGHT, 1550f, 2050f))
    }

    @Test fun `the suggested tile can be in a pocket`() {
        val s = rich(); tower(s, 1, Arena.TOWER_LEFT_X).hp = 0
        val p = Arena.suggestTroopTile(0, 350f, 1700f, s.towerStates())
        assertEquals(350f to 1750f, p)
        assertNull(Arena.suggestTroopTile(0, 1550f, 2050f, GameState().towerStates(), 10f))
    }

    @Test fun `nothing can be put anywhere near the enemy castle even with both towers down`() {
        val s = rich(); tower(s, 1, Arena.TOWER_LEFT_X).hp = 0; tower(s, 1, Arena.TOWER_RIGHT_X).hp = 0
        for (x in listOf(350f, 650f, 1250f, 1550f)) for (y in listOf(2350f, 2650f, 2850f)) assertFalse(ok(s, 0, x, y), "($x, $y) is too close to the castle")
        val castle = s.towers.first { it.owner == 1 && it.type == TowerType.CASTLE }
        for (row in 0..9) for (col in 0..18) { val y = 1650f + row * 100f; val x = 50f + col * 100f
            if (ok(s, 0, x, y)) assertTrue(Arena.distToTower(TowerType.CASTLE, castle.x, castle.y, x, y) >= 3 * Arena.TILE, "($x, $y) is within three tiles of the castle") }
    }

    @Test fun `a troop in the pocket fights on, towards the castle, without going back over the river`() {
        val s = rich(); tower(s, 1, Arena.TOWER_LEFT_X).hp = 0
        s.towers.filter { it.owner == 1 && it.alive }.forEach { it.attackCooldown = 1_000_000 }
        GameLogic.tryPlay(s, 0, CardType.KNIGHT, 350f, 1750f)
        val k = s.units.single()
        var back = false
        repeat(1200) { GameLogic.tick(s); if (k.y < Arena.RIVER_Y1) back = true }
        assertFalse(back, "stays on the enemy bank")
        assertTrue(s.towers.any { it.owner == 1 && it.hp < it.maxHp }, "it has hit a standing enemy tower")
    }
}
