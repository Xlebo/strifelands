package com.yourgame.server

import com.yourgame.shared.Arena
import com.yourgame.shared.CardType
import kotlin.math.hypot
import kotlin.test.*

/** Hitboxes: ground troops block each other and towers, flyers only other flyers. */
class CollisionTest {
    private fun quiet(): GameState = GameState().also { s -> s.towers.forEach { it.attackCooldown = 1_000_000 } }

    private fun unit(s: GameState, owner: Int, x: Float, y: Float, card: CardType): UnitData {
        val def = CardDefs[card]
        return UnitData(s.nextUnitId(), card, x, y, def.hp, def.hp, owner, def.isFlying).also { s.units += it }
    }

    private fun d(a: UnitData, b: UnitData) = hypot(a.x - b.x, a.y - b.y)

    @Test fun `every troop has a hitbox`() {
        CardType.entries.filter { !CardDefs[it].isSpell }.forEach { assertTrue(CardDefs[it].radius > 0f, "$it") }
        assertTrue(CardDefs[CardType.GIANT].radius > CardDefs[CardType.KNIGHT].radius)
        assertTrue(CardDefs[CardType.KNIGHT].radius > CardDefs[CardType.GOBLINS].radius)
    }

    @Test fun `ground troops on the same spot are pushed apart`() {
        val s = quiet()
        val a = unit(s, 0, 300f, 300f, CardType.KNIGHT); val b = unit(s, 0, 300f, 300f, CardType.KNIGHT)
        GameLogic.tick(s)
        assertTrue(d(a, b) >= CardDefs[CardType.KNIGHT].radius * 2 - 1f, "distance ${d(a, b)}")
    }

    @Test fun `a marching crowd never overlaps`() {
        val s = quiet()
        s.elixir[0] = MAX_ELIXIR
        GameLogic.applyCardPlay(s, 0, CardType.BARBARIANS, 350f, 350f)
        GameLogic.applyCardPlay(s, 0, CardType.GOBLINS, 350f, 350f)
        GameLogic.applyCardPlay(s, 1, CardType.KNIGHT, 350f, 1450f)
        repeat(400) {
            GameLogic.tick(s)
            if (s.tick < 10) return@repeat      // seven troops dropped on one tile need a few ticks to spread out
            val ground = s.units.filter { !it.isFlying }
            for (i in ground.indices) for (j in i + 1 until ground.size) {
                val min = ground[i].radius + ground[j].radius
                assertTrue(d(ground[i], ground[j]) >= min - 4f, "tick ${s.tick}: ${ground[i].card}/${ground[j].card} overlap, d=${d(ground[i], ground[j])} min=$min")
            }
        }
    }

    @Test fun `ground troops cannot walk through a tower`() {
        val s = quiet()
        val tower = s.towers.first { it.owner == 1 && it.type == com.yourgame.shared.TowerType.PRINCESS && it.x == Arena.PRINCESS_LEFT_X }
        val u = unit(s, 0, tower.x, tower.y - 300f, CardType.KNIGHT)
        repeat(300) {
            GameLogic.tick(s)
            assertTrue(hypot(u.x - tower.x, u.y - tower.y) >= tower.radius + u.radius - 1f, "tick ${s.tick} inside the tower at (${u.x}, ${u.y})")
        }
    }

    @Test fun `a melee troop attacks a tower from its hitbox edge`() {
        val s = quiet()
        val tower = s.towers.first { it.owner == 1 && it.type == com.yourgame.shared.TowerType.KING }
        s.units += UnitData(s.nextUnitId(), CardType.KNIGHT, tower.x, tower.y - tower.radius - 40f - 5f, 1200, 1200, 0)
        repeat(60) { GameLogic.tick(s) }
        assertTrue(tower.hp < tower.maxHp, "the knight should be hitting the king tower")
    }

    @Test fun `flying troops pass over ground troops and towers`() {
        val s = quiet()
        val g = unit(s, 0, 300f, 300f, CardType.KNIGHT)
        val f = unit(s, 0, 300f, 300f, CardType.MINIONS)
        GameLogic.tick(s)
        assertTrue(d(g, f) < 20f, "a flyer and a ground troop do not push each other (d=${d(g, f)})")

        val tower = s.towers.first { it.owner == 1 && it.type == com.yourgame.shared.TowerType.PRINCESS && it.x == Arena.PRINCESS_LEFT_X }
        val flyer = unit(s, 0, tower.x, tower.y, CardType.MINIONS)
        GameLogic.tick(s)
        assertTrue(hypot(flyer.x - tower.x, flyer.y - tower.y) < tower.radius, "flyers hover above the tower")
    }

    @Test fun `flying troops collide with each other`() {
        val s = quiet()
        val a = unit(s, 0, 300f, 300f, CardType.MINIONS); val b = unit(s, 1, 300f, 300f, CardType.MINIONS)
        GameLogic.tick(s)
        assertTrue(d(a, b) >= CardDefs[CardType.MINIONS].radius * 2 - 1f)
    }

    @Test fun `the lighter troop gives way`() {
        val s = quiet()
        val giant = unit(s, 0, 300f, 300f, CardType.GIANT); val gob = unit(s, 0, 310f, 300f, CardType.GOBLINS)
        val gx = giant.x; val bx = gob.x
        GameLogic.tick(s)
        assertTrue(abs(giant.x - gx) < abs(gob.x - bx), "giant moved ${giant.x - gx}, goblin ${gob.x - bx}")
    }

    @Test fun `collisions never push a ground troop into the river`() {
        val s = quiet()
        repeat(8) { unit(s, 0, 300f + it * 3f, Arena.RIVER_Y0 - 30f, CardType.KNIGHT) }
        repeat(100) { GameLogic.tick(s) }
        assertTrue(s.units.none { Arena.side(it.y) == Arena.ON_RIVER && !Arena.onBridge(it.x, 1f) })
    }

    private fun abs(f: Float) = kotlin.math.abs(f)
}
