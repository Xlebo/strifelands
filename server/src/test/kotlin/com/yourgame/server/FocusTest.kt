package com.yourgame.server

import com.yourgame.shared.CardType
import com.yourgame.shared.TowerType
import kotlin.test.*

/** Towers and troops stay on their first target until it dies, leaves range/sight, or they are stunned. */
class FocusTest {
    private fun add(s: GameState, owner: Int, x: Float, y: Float, card: CardType, hp: Int = CardDefs[card].hp) =
        UnitData(s.nextUnitId(), card, x, y, CardDefs[card].hp, hp, owner, CardDefs[card].isFlying).also { s.units += it }

    private fun lonelyTower(s: GameState): TowerData {
        val t = s.towers.first { it.owner == 1 && it.type == TowerType.PRINCESS }
        s.towers.filter { it !== t }.forEach { it.attackCooldown = 1_000_000 }
        return t
    }

    @Test fun `a tower keeps shooting its first target although a nearer one arrives`() {
        val s = GameState(); val t = lonelyTower(s)
        val first = add(s, 0, t.x - 400f, t.y - 300f, CardType.KNIGHT)    // ~500 away
        GameLogic.tick(s)
        assertTrue(first.hp < first.maxHp)
        assertEquals(first.id, t.focusUnit)
        val nearer = add(s, 0, t.x, t.y - 200f, CardType.KNIGHT)
        t.attackCooldown = 0
        val hpBefore = first.hp
        GameLogic.tick(s)
        assertEquals(hpBefore - t.damage, first.hp, "still hitting the first target")
        assertEquals(nearer.maxHp, nearer.hp)
    }

    @Test fun `a tower switches to another troop when its target dies`() {
        val s = GameState(); val t = lonelyTower(s)
        val first = add(s, 0, t.x - 400f, t.y - 300f, CardType.KNIGHT, hp = 1)
        GameLogic.tick(s)
        assertEquals(first.id, t.focusUnit)
        assertFalse(first.alive)
        s.units.removeAll { !it.alive }
        val next = add(s, 0, t.x, t.y - 300f, CardType.KNIGHT)
        t.attackCooldown = 0
        GameLogic.tick(s)
        assertEquals(next.id, t.focusUnit)
        assertTrue(next.hp < next.maxHp)
    }

    @Test fun `a tower switches when its target leaves the range`() {
        val s = GameState(); val t = lonelyTower(s)
        val first = add(s, 0, t.x - 400f, t.y - 300f, CardType.KNIGHT)
        GameLogic.tick(s)
        assertEquals(first.id, t.focusUnit)
        first.x = t.x + 3000f
        val hpAfterFirstShot = first.hp
        val spare = add(s, 0, t.x, t.y - 300f, CardType.KNIGHT)
        t.attackCooldown = 0
        GameLogic.tick(s)
        assertEquals(spare.id, t.focusUnit)
        assertEquals(hpAfterFirstShot, first.hp, "no more shots at the target that left")
    }

    @Test fun `a tower does not stall on a far focus while another troop is in range`() {
        val s = GameState(); val t = lonelyTower(s)
        add(s, 0, t.x, t.y - 5000f, CardType.KNIGHT)                  // far away, can never be a target
        val near = add(s, 0, t.x, t.y - 300f, CardType.KNIGHT)
        GameLogic.tick(s)
        assertTrue(near.hp < near.maxHp, "shoots the troop that is actually in range")
    }

    @Test fun `a troop keeps its target when a nearer enemy appears`() {
        val s = GameState(); s.towers.forEach { it.attackCooldown = 1_000_000 }
        val knight = add(s, 0, 300f, 300f, CardType.KNIGHT)
        val first = add(s, 1, 300f, 650f, CardType.KNIGHT)             // 350 away (hitbox edges 270), in sight
        GameLogic.tick(s)
        assertEquals(first.id, knight.focusUnit)
        val nearer = add(s, 1, 300f, 450f, CardType.ARCHER)
        repeat(15) { GameLogic.tick(s) }
        assertEquals(first.id, knight.focusUnit, "not distracted by the newcomer")
        assertTrue(knight.y > 300f)
        assertEquals(nearer.maxHp, nearer.hp.coerceAtMost(nearer.maxHp))
    }

    @Test fun `a troop lets go of a target that leaves its sight`() {
        val s = GameState(); s.towers.forEach { it.attackCooldown = 1_000_000 }
        val knight = add(s, 0, 300f, 300f, CardType.KNIGHT)
        val first = add(s, 1, 300f, 650f, CardType.KNIGHT)
        GameLogic.tick(s)
        assertEquals(first.id, knight.focusUnit)
        first.x = 300f; first.y = 1500f
        GameLogic.tick(s)
        assertEquals(0, knight.focusUnit)
    }

    @Test fun `a troop hitting a tower is not distracted by a passing enemy`() {
        val s = GameState(); s.towers.forEach { it.attackCooldown = 1_000_000 }
        val tower = s.towers.first { it.owner == 1 && it.type == TowerType.KING }
        val knight = add(s, 0, tower.x, tower.y - tower.radius - 60f, CardType.KNIGHT)
        repeat(30) { GameLogic.tick(s) }
        val idx = s.towers.indexOf(tower)
        assertEquals(idx, knight.focusTower)
        add(s, 1, knight.x + 150f, knight.y, CardType.KNIGHT)
        val hp = tower.hp
        repeat(60) { GameLogic.tick(s) }
        assertTrue(tower.hp < hp, "keeps hitting the tower")
    }

    @Test fun `zap resets the focus of what it stuns`() {
        val s = GameState(); s.towers.forEach { it.attackCooldown = 1_000_000 }
        val knight = add(s, 1, 300f, 1100f, CardType.KNIGHT)
        val enemy = add(s, 0, 300f, 850f, CardType.KNIGHT)
        GameLogic.tick(s)
        assertEquals(enemy.id, knight.focusUnit)
        s.elixir[0] = MAX_ELIXIR
        GameLogic.tryPlay(s, 0, CardType.ZAP, 300f, 1100f)
        repeat(3) { GameLogic.tick(s) }
        assertTrue(knight.attackCooldown > 0)
    }
}
