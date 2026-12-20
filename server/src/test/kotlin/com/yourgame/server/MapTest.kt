package com.yourgame.server

import com.yourgame.shared.Arena
import com.yourgame.shared.CardType
import kotlin.math.abs
import kotlin.test.*

/** River, three bridges, line of sight and the wider field. */
class MapTest {

    private fun quiet(): GameState = GameState().also { s -> s.towers.forEach { it.attackCooldown = 1_000_000 } }

    private fun knight(s: GameState, owner: Int, x: Float, y: Float, card: CardType = CardType.KNIGHT): UnitData {
        val def = CardDefs[card]
        return UnitData(s.nextUnitId(), card, x, y, def.hp, def.hp, owner, def.isFlying).also { s.units += it }
    }

    private fun inRiverOffBridge(u: UnitData) = Arena.side(u.y) == Arena.ON_RIVER && !Arena.onBridge(u.x, 1f)

    @Test fun `ground troops cross the river only on a bridge`() {
        val s = quiet()
        // Between two bridges, heading for the other side.
        val u = knight(s, 0, 350f, 700f)
        var crossed = false
        repeat(900) {
            GameLogic.tick(s)
            assertFalse(inRiverOffBridge(u), "tick ${s.tick}: knight in the river at (${u.x}, ${u.y})")
            if (u.y > Arena.RIVER_Y1) crossed = true
        }
        assertTrue(crossed, "the knight should get over the river using a bridge")
    }

    @Test fun `a troop in the middle takes the middle bridge`() {
        val s = quiet()
        val u = knight(s, 0, 500f, 300f)
        var xAtRiver = Float.NaN
        repeat(900) {
            GameLogic.tick(s)
            if (Arena.side(u.y) == Arena.ON_RIVER && xAtRiver.isNaN()) xAtRiver = u.x
        }
        assertFalse(xAtRiver.isNaN(), "should have reached the river")
        assertTrue(abs(xAtRiver - 500f) <= Arena.BRIDGE_HALF, "entered the river band at x=$xAtRiver, not on the middle bridge")
    }

    /** Ticks until the first enemy (player 1) tower takes damage and returns it; null if none does within [maxTicks]. */
    private fun firstTowerHit(s: GameState, maxTicks: Int = 2500): TowerData? {
        val before = s.towers.map { it.hp }
        repeat(maxTicks) {
            GameLogic.tick(s)
            s.towers.indices.firstOrNull { s.towers[it].owner == 1 && s.towers[it].hp < before[it] }?.let { return s.towers[it] }
        }
        return null
    }

    @Test fun `a troop that takes the middle bridge goes for the king tower`() {
        val s = quiet()
        val u = knight(s, 0, 500f, 300f)
        val hit = firstTowerHit(s)
        assertEquals(com.yourgame.shared.TowerType.KING, hit?.type, "the knight should go for the king tower")
        assertTrue(abs(u.x - 500f) < 80f, "stayed in the middle lane, x=${u.x}")
    }

    @Test fun `a troop in a side lane goes for that sides princess tower`() {
        for ((x, towerX) in listOf(Arena.PRINCESS_LEFT_X to Arena.PRINCESS_LEFT_X, Arena.PRINCESS_RIGHT_X to Arena.PRINCESS_RIGHT_X)) {
            val s = quiet()
            knight(s, 0, x, 300f)
            val hit = firstTowerHit(s)
            assertTrue(hit != null && hit.type == com.yourgame.shared.TowerType.PRINCESS && hit.x == towerX, "lane x=$x hit ${hit?.type} at x=${hit?.x}")
        }
    }

    @Test fun `when the lane tower is down the troop goes for another one`() {
        val s = quiet()
        s.towers.first { it.owner == 1 && it.type == com.yourgame.shared.TowerType.PRINCESS && it.x == Arena.PRINCESS_LEFT_X }.hp = 0
        knight(s, 0, Arena.PRINCESS_LEFT_X, 300f)
        val hit = firstTowerHit(s)
        assertNotNull(hit, "should attack a remaining tower")
        assertTrue(hit.alive || hit.hp == 0)
        assertFalse(hit.type == com.yourgame.shared.TowerType.PRINCESS && hit.x == Arena.PRINCESS_LEFT_X)
    }

    @Test fun `the princess towers stand beside the side bridges`() {
        val s = GameState()
        assertEquals(300f, s.towers.first { it.owner == 0 && it.type == com.yourgame.shared.TowerType.PRINCESS }.y)
        assertEquals(1700f, s.towers.first { it.owner == 1 && it.type == com.yourgame.shared.TowerType.PRINCESS }.y)
        for (t in s.towers.filter { it.type == com.yourgame.shared.TowerType.PRINCESS }) assertTrue(t.x in Arena.BRIDGES.toList(), "tower x=${t.x} is on a bridge axis")
    }

    @Test fun `a troop on the left takes the left bridge`() {
        val s = quiet()
        val u = knight(s, 0, 150f, 200f)
        var xAtRiver = Float.NaN
        repeat(900) {
            GameLogic.tick(s)
            if (Arena.side(u.y) == Arena.ON_RIVER && xAtRiver.isNaN()) xAtRiver = u.x
        }
        assertTrue(abs(xAtRiver - Arena.BRIDGES[0]) <= Arena.BRIDGE_HALF, "entered the river band at x=$xAtRiver")
    }

    @Test fun `player 1 troops cross the river too`() {
        val s = quiet()
        val u = knight(s, 1, 650f, 1300f)
        var crossed = false
        repeat(900) {
            GameLogic.tick(s)
            assertFalse(inRiverOffBridge(u))
            if (u.y < Arena.RIVER_Y0) crossed = true
        }
        assertTrue(crossed)
    }

    @Test fun `flying troops fly straight over the river`() {
        val s = quiet()
        val u = knight(s, 0, 350f, 700f, CardType.MINIONS)
        var offBridgeOverRiver = false
        repeat(600) {
            GameLogic.tick(s)
            if (inRiverOffBridge(u)) offBridgeOverRiver = true
        }
        assertTrue(offBridgeOverRiver, "minions are not tied to the bridges")
        assertTrue(u.y > Arena.RIVER_Y1)
    }

    @Test fun `melee cannot hit across the river but ranged can`() {
        val s = quiet()
        val a = knight(s, 0, 350f, 760f)                 // off-bridge, facing an enemy on the other bank
        val b = knight(s, 1, 350f, 1040f)
        GameLogic.tick(s)
        assertEquals(CardDefs[CardType.KNIGHT].hp, a.hp)
        assertEquals(CardDefs[CardType.KNIGHT].hp, b.hp)

        val s2 = quiet()
        val archer = knight(s2, 0, 350f, 760f, CardType.ARCHER)
        val target = knight(s2, 1, 350f, 1100f)
        GameLogic.tick(s2)
        assertTrue(target.hp < CardDefs[CardType.KNIGHT].hp, "archers shoot over the river")
    }

    @Test fun `troops only notice enemies within sight`() {
        // Enemy just inside sight: the knight walks sideways towards it.
        val near = quiet()
        val k1 = knight(near, 0, 100f, 100f)
        knight(near, 1, 100f + GameLogic.sightRange(CardType.KNIGHT) + 80f - 5f, 100f)       // hitbox edges 5 inside the sight range
        GameLogic.tick(near)
        assertTrue(k1.x > 100f && k1.y == 100f, "should head for the enemy (x=${k1.x}, y=${k1.y})")

        // Enemy just out of sight: the knight ignores it and marches up the lane.
        val far = quiet()
        val k2 = knight(far, 0, 100f, 100f)
        knight(far, 1, 100f + GameLogic.sightRange(CardType.KNIGHT) + 80f + 20f, 100f)    // 20 outside
        GameLogic.tick(far)
        assertTrue(k2.y > 100f, "should march towards the enemy towers (y=${k2.y})")
        assertEquals(100f, k2.x, 0.01f)
    }

    @Test fun `sight is three tiles, or the range plus half a tile for ranged troops`() {
        assertEquals(300f, GameLogic.sightRange(CardType.KNIGHT))
        assertEquals(300f, GameLogic.sightRange(CardType.GOBLINS))
        for (c in listOf(CardType.ARCHER, CardType.MUSKETEER, CardType.SPEAR_GOBLINS, CardType.SHARPSHOOTER))
            assertEquals(maxOf(300f, CardDefs[c].range + 50f), GameLogic.sightRange(c), "$c")
        assertTrue(GameLogic.sightRange(CardType.SHARPSHOOTER) > GameLogic.sightRange(CardType.KNIGHT))
    }

    @Test fun `a ranged troop sees an enemy that a melee troop does not`() {
        // enemy 400 away centre to centre: beyond a knight's 3 tiles, inside an archer's 5
        val s = quiet()
        val knight = knight(s, 0, 300f, 100f)
        val archer = knight(s, 0, 700f, 100f, CardType.ARCHER)
        knight(s, 1, 300f, 100f + 400f)
        knight(s, 1, 700f, 100f + 400f)
        GameLogic.tick(s)
        assertEquals(0, knight.focusUnit, "the knight does not see it")
        assertTrue(archer.focusUnit != 0, "the archer does")
    }

    @Test fun `with nobody in sight only troops close to the middle bridge take it`() {
        fun firstTower(x: Float): TowerData? {
            val s = quiet()
            knight(s, 0, x, 120f)
            return firstTowerHit(s, 2800)
        }
        // 190 from the middle bridge's centre: middle lane -> king tower
        assertEquals(com.yourgame.shared.TowerType.KING, firstTower(310f)?.type)
        assertEquals(com.yourgame.shared.TowerType.KING, firstTower(690f)?.type)
        // 210 away: side lane -> that side's princess tower
        val left = firstTower(290f); assertEquals(com.yourgame.shared.TowerType.PRINCESS, left?.type); assertEquals(Arena.PRINCESS_LEFT_X, left?.x)
        val right = firstTower(710f); assertEquals(com.yourgame.shared.TowerType.PRINCESS, right?.type); assertEquals(Arena.PRINCESS_RIGHT_X, right?.x)
    }

    @Test fun `lane bridge rule`() {
        assertEquals(500f, Arena.laneBridgeX(500f)); assertEquals(500f, Arena.laneBridgeX(300f)); assertEquals(500f, Arena.laneBridgeX(700f))
        assertEquals(100f, Arena.laneBridgeX(299f)); assertEquals(900f, Arena.laneBridgeX(701f))
        assertEquals(100f, Arena.laneBridgeX(-100f)); assertEquals(900f, Arena.laneBridgeX(1100f))
    }

    @Test fun `troops placed next to the river do not start inside it`() {
        val s = quiet()
        s.elixir[0] = MAX_ELIXIR
        repeat(10) { GameLogic.applyCardPlay(s, 0, CardType.BARBARIANS, 350f, Arena.RIVER_Y0) }
        assertTrue(s.units.none { inRiverOffBridge(it) })
    }

    @Test fun `giant walks over a bridge to the towers`() {
        val s = quiet()
        val g = knight(s, 0, 500f, 500f, CardType.GIANT)
        var hitTower = false
        repeat(1800) {
            GameLogic.tick(s)
            assertFalse(inRiverOffBridge(g))
            if (s.towers.any { it.owner == 1 && it.hp < it.maxHp }) hitTower = true
        }
        assertTrue(g.y > Arena.RIVER_Y1, "the giant should have crossed")
        assertTrue(hitTower || g.y > 1300f)
    }

    @Test fun `a troop shoved off the side of a bridge slides back onto it`() {
        val edge = Arena.BRIDGES[0] + Arena.BRIDGE_HALF
        val p = Pathing.clampGround(edge + 30f, Arena.RIVER_MID - 40f)       // just beside the bridge, inside the river band
        assertEquals(edge, p.x); assertEquals(Arena.RIVER_MID - 40f, p.y)      // progress kept
        val far = Pathing.clampGround(Arena.BRIDGES[0] + 200f, Arena.RIVER_MID - 40f)   // far from any bridge: back to the bank
        assertTrue(far.y < Arena.RIVER_Y0)
    }

    @Test fun `field geometry`() {
        assertEquals(1200f, Arena.MAX_X - Arena.MIN_X)
        assertEquals(2200f, Arena.MAX_Y - Arena.MIN_Y)
        assertEquals(3, Arena.BRIDGES.size)
        assertTrue(500f in Arena.BRIDGES.toList(), "a bridge in the middle")
        // the king towers stand 1 tile+ from the back edge, so there is room behind them
        val kings = GameState().towers.filter { it.type == com.yourgame.shared.TowerType.KING }
        for (k in kings) assertTrue(minOf(k.y - Arena.MIN_Y, Arena.MAX_Y - k.y) >= Arena.TILE, "room behind the king at y=${k.y}")
        assertTrue(Arena.isTroopPlacement(0, 500f, 0f))
        assertFalse(Arena.isTroopPlacement(0, 500f, Arena.RIVER_MID))
        assertFalse(Arena.isTroopPlacement(1, 500f, 400f))
    }
}
