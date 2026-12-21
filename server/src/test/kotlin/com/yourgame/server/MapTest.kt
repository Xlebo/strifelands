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
        val u = knight(s, 0, 650f, 1000f)
        var crossed = false
        repeat(1500) {
            GameLogic.tick(s)
            assertFalse(inRiverOffBridge(u), "tick ${s.tick}: knight in the river at (${u.x}, ${u.y})")
            if (u.y > Arena.RIVER_Y1) crossed = true
        }
        assertTrue(crossed, "the knight should get over the river using a bridge")
    }

    @Test fun `a troop in the middle takes the middle bridge`() {
        val s = quiet()
        val u = knight(s, 0, 950f, 1000f)
        var xAtRiver = Float.NaN
        repeat(1500) {
            GameLogic.tick(s)
            if (Arena.side(u.y) == Arena.ON_RIVER && xAtRiver.isNaN()) xAtRiver = u.x
        }
        assertFalse(xAtRiver.isNaN(), "should have reached the river")
        assertTrue(abs(xAtRiver - Arena.CENTER_BRIDGE_X) <= Arena.BRIDGE_HALF, "entered the river band at x=$xAtRiver, not on the middle bridge")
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

    @Test fun `a troop that takes the middle bridge goes for the castle`() {
        val s = quiet()
        val u = knight(s, 0, 950f, 1000f)
        val hit = firstTowerHit(s, 4000)
        assertEquals(com.yourgame.shared.TowerType.CASTLE, hit?.type, "the knight should go for the castle")
        assertTrue(abs(u.x - Arena.CENTER_BRIDGE_X) < 80f, "stayed in the middle lane, x=${u.x}")
    }

    @Test fun `a troop in a side lane goes for that sides tower`() {
        for ((x, towerX) in listOf(Arena.TOWER_LEFT_X to Arena.TOWER_LEFT_X, Arena.TOWER_RIGHT_X to Arena.TOWER_RIGHT_X)) {
            val s = quiet()
            knight(s, 0, x, 1000f)
            val hit = firstTowerHit(s, 4000)
            assertTrue(hit != null && hit.type == com.yourgame.shared.TowerType.TOWER && hit.x == towerX, "lane x=$x hit ${hit?.type} at x=${hit?.x}")
        }
    }

    @Test fun `when the lane tower is down the troop goes for another one`() {
        val s = quiet()
        s.towers.first { it.owner == 1 && it.type == com.yourgame.shared.TowerType.TOWER && it.x == Arena.TOWER_LEFT_X }.hp = 0
        knight(s, 0, Arena.TOWER_LEFT_X, 1000f)
        val hit = firstTowerHit(s, 4000)
        assertNotNull(hit, "should attack a remaining tower")
        assertTrue(hit.alive || hit.hp == 0)
        assertFalse(hit.type == com.yourgame.shared.TowerType.TOWER && hit.x == Arena.TOWER_LEFT_X)
    }

    @Test fun `the route stays on the lane's bridge when the lane's tower has fallen`() {
        for (laneX in listOf(Arena.TOWER_LEFT_X, Arena.TOWER_RIGHT_X)) {
            val s = quiet()
            s.towers.first { it.owner == 1 && it.type == com.yourgame.shared.TowerType.TOWER && it.x == laneX }.hp = 0
            val u = knight(s, 0, laneX, 1000f)
            var xAtRiver = Float.NaN; var maxDrift = 0f
            repeat(1500) {
                GameLogic.tick(s)
                if (u.y < Arena.RIVER_Y0) maxDrift = maxOf(maxDrift, abs(u.x - laneX))
                if (Arena.side(u.y) == Arena.ON_RIVER && xAtRiver.isNaN()) xAtRiver = u.x
            }
            assertTrue(abs(xAtRiver - laneX) <= Arena.BRIDGE_HALF, "crossed at x=$xAtRiver instead of the bridge at $laneX")
            assertTrue(maxDrift < 30f, "no sideways turn on the way to the bridge (drift $maxDrift)")
        }
    }

    @Test fun `the route also stays when the tower falls while the troop is on its way`() {
        val s = quiet()
        val tower = s.towers.first { it.owner == 1 && it.type == com.yourgame.shared.TowerType.TOWER && it.x == Arena.TOWER_LEFT_X }
        val u = knight(s, 0, Arena.TOWER_LEFT_X, 700f)
        repeat(200) { GameLogic.tick(s) }
        tower.hp = 0
        var xAtRiver = Float.NaN
        repeat(1200) { GameLogic.tick(s); if (Arena.side(u.y) == Arena.ON_RIVER && xAtRiver.isNaN()) xAtRiver = u.x }
        assertTrue(abs(xAtRiver - Arena.TOWER_LEFT_X) <= Arena.BRIDGE_HALF, "crossed at x=$xAtRiver")
    }

    @Test fun `the towers stand beside the side bridges`() {
        val s = GameState()
        assertEquals(Arena.towerY(0), s.towers.first { it.owner == 0 && it.type == com.yourgame.shared.TowerType.TOWER }.y)
        assertEquals(Arena.towerY(1), s.towers.first { it.owner == 1 && it.type == com.yourgame.shared.TowerType.TOWER }.y)
        for (t in s.towers.filter { it.type == com.yourgame.shared.TowerType.TOWER }) assertTrue(t.x in Arena.BRIDGES.toList(), "tower x=${t.x} is on a bridge axis")
    }

    @Test fun `a troop on the left takes the left bridge`() {
        val s = quiet()
        val u = knight(s, 0, 450f, 1000f)
        var xAtRiver = Float.NaN
        repeat(1500) {
            GameLogic.tick(s)
            if (Arena.side(u.y) == Arena.ON_RIVER && xAtRiver.isNaN()) xAtRiver = u.x
        }
        assertTrue(abs(xAtRiver - Arena.BRIDGES[0]) <= Arena.BRIDGE_HALF, "entered the river band at x=$xAtRiver")
    }

    @Test fun `player 1 troops cross the river too`() {
        val s = quiet()
        val u = knight(s, 1, 650f, 2000f)
        var crossed = false
        repeat(1500) {
            GameLogic.tick(s)
            assertFalse(inRiverOffBridge(u))
            if (u.y < Arena.RIVER_Y0) crossed = true
        }
        assertTrue(crossed)
    }

    @Test fun `flying troops fly straight over the river`() {
        val s = quiet()
        val u = knight(s, 0, 650f, 1000f, CardType.BATS)
        var offBridgeOverRiver = false
        repeat(900) {
            GameLogic.tick(s)
            if (inRiverOffBridge(u)) offBridgeOverRiver = true
        }
        assertTrue(offBridgeOverRiver, "bats are not tied to the bridges")
        assertTrue(u.y > Arena.RIVER_Y1)
    }

    @Test fun `melee cannot hit across the river but ranged can`() {
        val s = quiet()
        val a = knight(s, 0, 650f, 1360f)                 // off-bridge, facing an enemy on the other bank
        val b = knight(s, 1, 650f, 1640f)
        GameLogic.tick(s)
        assertEquals(CardDefs[CardType.KNIGHT].hp, a.hp)
        assertEquals(CardDefs[CardType.KNIGHT].hp, b.hp)

        val s2 = quiet()
        val archer = knight(s2, 0, 650f, 1360f, CardType.ARCHER)
        val target = knight(s2, 1, 650f, 1650f)
        GameLogic.tick(s2)
        assertTrue(target.hp < CardDefs[CardType.KNIGHT].hp, "archers shoot over the river")
    }

    @Test fun `troops only notice enemies within sight`() {
        // Enemy just inside sight: the knight walks sideways towards it.
        val near = quiet()
        val k1 = knight(near, 0, 950f, 1000f)
        knight(near, 1, 950f + GameLogic.sightRange(CardType.KNIGHT) + 80f - 5f, 1000f)       // hitbox edges 5 inside the sight range
        GameLogic.tick(near)
        assertTrue(k1.x > 950f && k1.y == 1000f, "should head for the enemy (x=${k1.x}, y=${k1.y})")

        // Enemy just out of sight: the knight ignores it and marches up the lane.
        val far = quiet()
        val k2 = knight(far, 0, 950f, 1000f)
        knight(far, 1, 950f + GameLogic.sightRange(CardType.KNIGHT) + 80f + 20f, 1000f)    // 20 outside
        GameLogic.tick(far)
        assertTrue(k2.y > 1000f, "should march towards the enemy towers (y=${k2.y})")
        assertEquals(950f, k2.x, 0.01f)
    }

    @Test fun `sight is three tiles, or the range plus half a tile for ranged troops`() {
        assertEquals(300f, GameLogic.sightRange(CardType.KNIGHT))
        assertEquals(300f, GameLogic.sightRange(CardType.SCAMPS))
        for (c in listOf(CardType.ARCHER, CardType.RIFLEMAN, CardType.SLINGERS, CardType.SHARPSHOOTER))
            assertEquals(maxOf(300f, CardDefs[c].range + 50f), GameLogic.sightRange(c), "$c")
        assertTrue(GameLogic.sightRange(CardType.SHARPSHOOTER) > GameLogic.sightRange(CardType.KNIGHT))
    }

    @Test fun `a ranged troop sees an enemy that a melee troop does not`() {
        // enemy 400 away centre to centre: beyond a knight's 3 tiles, inside an archer's 5
        val s = quiet()
        val knight = knight(s, 0, 600f, 1000f)
        val archer = knight(s, 0, 1300f, 1000f, CardType.ARCHER)
        knight(s, 1, 600f, 1000f + 400f)
        knight(s, 1, 1300f, 1000f + 400f)
        GameLogic.tick(s)
        assertEquals(0, knight.focusUnit, "the knight does not see it")
        assertTrue(archer.focusUnit != 0, "the archer does")
    }

    @Test fun `with nobody in sight only troops close to the middle bridge take it`() {
        fun firstTower(x: Float): TowerData? {
            val s = quiet()
            knight(s, 0, x, 1000f)
            return firstTowerHit(s, 4000)
        }
        // 90 from the middle bridge's centre: middle lane -> castle
        assertEquals(com.yourgame.shared.TowerType.CASTLE, firstTower(860f)?.type)
        assertEquals(com.yourgame.shared.TowerType.CASTLE, firstTower(1040f)?.type)
        // 160 away: side lane -> that side's tower
        val left = firstTower(790f); assertEquals(com.yourgame.shared.TowerType.TOWER, left?.type); assertEquals(Arena.TOWER_LEFT_X, left?.x)
        val right = firstTower(1110f); assertEquals(com.yourgame.shared.TowerType.TOWER, right?.type); assertEquals(Arena.TOWER_RIGHT_X, right?.x)
    }

    @Test fun `lane bridge rule`() {
        assertEquals(950f, Arena.laneBridgeX(950f)); assertEquals(950f, Arena.laneBridgeX(800f)); assertEquals(950f, Arena.laneBridgeX(1100f))
        assertEquals(350f, Arena.laneBridgeX(799f)); assertEquals(1550f, Arena.laneBridgeX(1101f))
        assertEquals(350f, Arena.laneBridgeX(0f)); assertEquals(1550f, Arena.laneBridgeX(1900f))
        // however close to the castle a troop stands, 1.5 tiles away from the middle bridge it takes a side bridge
        assertEquals(350f, Arena.laneBridgeX(Arena.CASTLE_X - 200f)); assertEquals(1550f, Arena.laneBridgeX(Arena.CASTLE_X + 200f))
    }

    @Test fun `troops placed next to the river do not start inside it`() {
        val s = quiet()
        s.elixir[0] = MAX_ELIXIR
        repeat(10) { GameLogic.applyCardPlay(s, 0, CardType.RAIDERS, 650f, Arena.RIVER_Y0) }
        assertTrue(s.units.none { inRiverOffBridge(it) })
    }

    @Test fun `giant walks over a bridge to the towers`() {
        val s = quiet()
        val g = knight(s, 0, 950f, 1000f, CardType.GIANT)
        var hitTower = false
        repeat(2400) {
            GameLogic.tick(s)
            assertFalse(inRiverOffBridge(g))
            if (s.towers.any { it.owner == 1 && it.hp < it.maxHp }) hitTower = true
        }
        assertTrue(g.y > Arena.RIVER_Y1, "the giant should have crossed")
        assertTrue(hitTower || g.y > 2000f)
    }

    @Test fun `a troop shoved off the side of a bridge slides back onto it`() {
        val edge = Arena.BRIDGES[0] + Arena.BRIDGE_HALF
        val p = Pathing.clampGround(edge + 30f, Arena.RIVER_MID - 40f)       // just beside the bridge, inside the river band
        assertEquals(edge, p.x); assertEquals(Arena.RIVER_MID - 40f, p.y)      // progress kept (a point-sized troop)
        val wide = Pathing.clampGround(Arena.BRIDGES[0] + 30f, Arena.RIVER_MID, 28f)     // an archer: its whole hitbox stays on the bridge
        assertEquals(Arena.BRIDGES[0] + Arena.BRIDGE_HALF - 28f, wide.x)
        assertEquals(Arena.BRIDGES[0], Pathing.clampGround(Arena.BRIDGES[0] + 30f, Arena.RIVER_MID, 65f).x, "a giant is wider than the bridge: down the middle line")
        val far = Pathing.clampGround(Arena.BRIDGES[0] + 200f, Arena.RIVER_MID - 40f)   // far from any bridge: back to the bank
        assertTrue(far.y < Arena.RIVER_Y0)
    }

    @Test fun `bridges are one tile wide and end at the centre of a tower`() {
        assertEquals(Arena.TILE, 2 * Arena.BRIDGE_HALF)
        for (b in Arena.BRIDGES) { assertTrue(Arena.onBridge(b - 49f)); assertTrue(Arena.onBridge(b + 49f)); assertFalse(Arena.onBridge(b - 60f)); assertFalse(Arena.onBridge(b + 60f)) }
    }

    @Test fun `tower layout across and along the field`() {
        // across: 2 pad, tower 3, 2 pad, castle 5, 2 pad, tower 3, 2 pad = 19 tiles
        assertEquals(200f, Arena.TOWER_LEFT_X - Arena.towerHalfW(com.yourgame.shared.TowerType.TOWER) - Arena.MIN_X)
        assertEquals(200f, (Arena.CASTLE_X - Arena.towerHalfW(com.yourgame.shared.TowerType.CASTLE)) - (Arena.TOWER_LEFT_X + Arena.towerHalfW(com.yourgame.shared.TowerType.TOWER)))
        assertEquals(200f, (Arena.TOWER_RIGHT_X - Arena.towerHalfW(com.yourgame.shared.TowerType.TOWER)) - (Arena.CASTLE_X + Arena.towerHalfW(com.yourgame.shared.TowerType.CASTLE)))
        assertEquals(200f, Arena.MAX_X - (Arena.TOWER_RIGHT_X + Arena.towerHalfW(com.yourgame.shared.TowerType.TOWER)))
        // along: 1 pad, castle 3, tower 3, 7 tiles to the bridge, 2 tiles river (per side)
        for (p in 0..1) {
            val back = if (p == 0) Arena.MIN_Y else Arena.MAX_Y
            val dir = if (p == 0) 1f else -1f
            assertEquals(100f, (Arena.castleY(p) - dir * 150f - back) * dir)                        // one tile behind the castle
            assertEquals(300f, (Arena.towerY(p) - Arena.castleY(p)) * dir)                       // tower rows follow the castle rows
            val riverEdge = if (p == 0) Arena.RIVER_Y0 else Arena.RIVER_Y1
            assertEquals(700f, (riverEdge - (Arena.towerY(p) + dir * 150f)) * dir)             // 7 tiles to the bridge
        }
        assertEquals(200f, Arena.RIVER_Y1 - Arena.RIVER_Y0)
    }

    @Test fun `field geometry`() {
        assertEquals(1900f, Arena.MAX_X - Arena.MIN_X)
        assertEquals(3000f, Arena.MAX_Y - Arena.MIN_Y)
        assertEquals(3, Arena.BRIDGES.size)
        assertTrue(Arena.CENTER_BRIDGE_X in Arena.BRIDGES.toList(), "a bridge in the middle")
        assertEquals((Arena.MIN_X + Arena.MAX_X) / 2, Arena.CENTER_BRIDGE_X)
        // the castles stand 1 tile+ from the back edge, so there is room behind them
        val castles = GameState().towers.filter { it.type == com.yourgame.shared.TowerType.CASTLE }
        for (k in castles) assertTrue(minOf(k.y - Arena.MIN_Y, Arena.MAX_Y - k.y) >= Arena.TILE, "room behind the castle at y=${k.y}")
        assertTrue(Arena.isTroopPlacement(0, 950f, 0f))
        assertFalse(Arena.isTroopPlacement(0, 950f, Arena.RIVER_MID))
        assertFalse(Arena.isTroopPlacement(1, 950f, 400f))
    }
}
