package com.yourgame.server

import com.yourgame.shared.Arena
import com.yourgame.shared.CardType
import com.yourgame.shared.TowerType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GameLogicTest {
    private fun isolate(state: GameState, tower: TowerData) = state.towers.filter { it !== tower }.forEach { it.attackCooldown = 1_000_000 }

    private companion object { const val ISOLATED_X = 350f; const val ISOLATED_Y = 1800f }


    // All towers are disabled so tower auto-attack doesn't interfere with unit-only tests.
    private fun stateWithoutTowers(): GameState =
        GameState().also { s -> s.towers.forEach { it.hp = 0 } }

    // ── Elixir & timer ────────────────────────────────────────────────────────

    @Test fun `elixir regenerates each tick at the base rate in the first two minutes`() {
        val state = GameState().also { it.elixir[0] = 5f; it.elixir[1] = 3f }
        assertEquals(1f, GameLogic.elixirRate(state))
        GameLogic.tick(state)
        assertEquals(5f + ELIXIR_REGEN, state.elixir[0], 0.001f)
        assertEquals(3f + ELIXIR_REGEN, state.elixir[1], 0.001f)
        assertEquals(0.7f, ELIXIR_REGEN * 20f, 0.0001f)                       // elixir per second
        assertEquals(1.4f, ELIXIR_REGEN * ELIXIR_DOUBLE_RATE * 20f, 0.0001f)  // double elixir is 2x of that
    }

    @Test fun `elixir regenerates at double rate in the final minute`() {
        val state = GameState().also { it.elixir[0] = 5f; it.timeRemainingMs = DOUBLE_ELIXIR_REMAINING_MS }
        assertEquals(ELIXIR_DOUBLE_RATE, GameLogic.elixirRate(state))
        GameLogic.tick(state)
        assertEquals(5f + ELIXIR_REGEN * ELIXIR_DOUBLE_RATE, state.elixir[0], 0.001f)
    }

    @Test fun `elixir is still at the base rate just before the final minute`() {
        val state = GameState().also { it.elixir[0] = 5f; it.timeRemainingMs = DOUBLE_ELIXIR_REMAINING_MS + TICK_MS }
        assertEquals(1f, GameLogic.elixirRate(state))
        GameLogic.tick(state)
        assertEquals(5f + ELIXIR_REGEN, state.elixir[0], 0.001f)
    }

    @Test fun `level towers at the end of regular time start a minute of overtime`() {
        val state = GameState().also { it.timeRemainingMs = TICK_MS }
        GameLogic.tick(state)
        assertTrue(state.overtime)
        assertEquals(OVERTIME_MS, state.timeRemainingMs)
        assertFalse(state.isOver())
        assertEquals(ELIXIR_DOUBLE_RATE, GameLogic.elixirRate(state))
    }

    @Test fun `unequal towers at the end of regular time end the match without overtime`() {
        val state = GameState().also { it.timeRemainingMs = TICK_MS }
        state.towers.first { it.owner == 1 && it.type == TowerType.PRINCESS }.hp = 0
        GameLogic.tick(state)
        assertFalse(state.overtime)
        assertTrue(state.isOver())
        assertEquals(0, state.timerWinner())
    }

    @Test fun `the first tower to fall in overtime decides the match`() {
        val state = GameState().also { it.overtime = true; it.timeRemainingMs = OVERTIME_MS }
        assertFalse(state.isOver())
        state.towers.first { it.owner == 0 && it.type == TowerType.PRINCESS }.hp = 0
        assertTrue(state.isOver())
        assertEquals(1, state.timerWinner())
    }

    @Test fun `overtime that ends with level towers is a draw`() {
        val state = GameState().also { it.overtime = true; it.timeRemainingMs = TICK_MS }
        GameLogic.tick(state)
        assertTrue(state.isOver())
        assertEquals(DRAW, state.timerWinner())
    }

    @Test fun `a tower falling on each side in the same tick keeps overtime going`() {
        val state = GameState().also { it.overtime = true; it.timeRemainingMs = OVERTIME_MS }
        state.towers.first { it.owner == 0 && it.type == TowerType.PRINCESS }.hp = 0
        state.towers.first { it.owner == 1 && it.type == TowerType.PRINCESS }.hp = 0
        assertFalse(state.isOver())
    }

    @Test fun `elixir caps at MAX_ELIXIR`() {
        val state = GameState().also { it.elixir[0] = MAX_ELIXIR - 0.01f }
        GameLogic.tick(state)
        assertEquals(MAX_ELIXIR, state.elixir[0], 0.001f)
    }

    @Test fun `timer decrements by one tick interval`() {
        val state = GameState()
        val before = state.timeRemainingMs
        GameLogic.tick(state)
        assertEquals(before - TICK_MS, state.timeRemainingMs)
    }

    // ── Unit spawning ─────────────────────────────────────────────────────────

    @Test fun `applyCardPlay spawns knight at given position`() {
        val state = GameState()
        GameLogic.applyCardPlay(state, 0, CardType.KNIGHT, 500f, 400f)
        assertEquals(1, state.units.size)
        with(state.units[0]) {
            assertEquals(CardType.KNIGHT, card)
            assertEquals(500f, x)
            assertEquals(400f, y)
            assertEquals(1200, maxHp)
            assertEquals(1200, hp)
            assertEquals(0, owner)
            assertFalse(isFlying)
        }
    }

    @Test fun `archer spawns exactly 2 units`() {
        val state = GameState()
        GameLogic.applyCardPlay(state, 0, CardType.ARCHER, 500f, 400f)
        assertEquals(2, state.units.size)
        assertTrue(state.units.all { it.card == CardType.ARCHER && it.owner == 0 })
    }

    @Test fun `barbarians spawn exactly 4 units`() {
        val state = GameState()
        GameLogic.applyCardPlay(state, 1, CardType.BARBARIANS, 500f, 1000f)
        assertEquals(4, state.units.size)
        assertTrue(state.units.all { it.owner == 1 })
    }

    @Test fun `minions spawn 3 flying units`() {
        val state = GameState()
        GameLogic.applyCardPlay(state, 0, CardType.MINIONS, 500f, 400f)
        assertEquals(3, state.units.size)
        assertTrue(state.units.all { it.isFlying })
    }

    @Test fun `multi-spawn units do not all share the same position`() {
        val state = GameState()
        GameLogic.applyCardPlay(state, 0, CardType.BARBARIANS, 500f, 400f)
        val positions = state.units.map { it.x to it.y }.toSet()
        assertTrue(positions.size > 1, "Barbarians should spread across multiple positions")
    }

    // ── Fireball ──────────────────────────────────────────────────────────────

    /** Towers and units stay passive, so the only damage in a test is the spell's. */
    private fun quiet(state: GameState) {
        state.towers.forEach { it.attackCooldown = 100_000 }
        state.units.forEach { it.attackCooldown = 100_000 }
    }

    /** Ticks until every spell in flight has landed. */
    private fun landSpells(state: GameState) {
        quiet(state)
        var guard = 0
        while (state.pendingSpells.isNotEmpty() && guard++ < 200) GameLogic.tick(state)
    }

    @Test fun `fireball does nothing until it lands`() {
        val state = GameState()
        state.units += UnitData(state.nextUnitId(), CardType.KNIGHT, 500f, 900f, 1200, 1200, owner = 1)
        GameLogic.applyCardPlay(state, 0, CardType.FIREBALL, 500f, 900f)
        quiet(state)
        repeat(CardDefs[CardType.FIREBALL].flightTicks - 1) { GameLogic.tick(state) }
        assertEquals(1200, state.units[0].hp, "still in the air")
        GameLogic.tick(state)
        assertEquals(1200 - 600, state.units[0].hp, "lands after exactly flightTicks ticks")
        assertTrue(state.pendingSpells.isEmpty())
    }

    @Test fun `a unit that walks out of the circle before impact is not hit`() {
        val state = GameState().also { it.towers.forEach { t -> t.hp = 0 } }
        GameLogic.applyCardPlay(state, 1, CardType.KNIGHT, 500f, 900f)
        GameLogic.applyCardPlay(state, 0, CardType.FIREBALL, 500f, 900f)
        // Before the impact it moves out of the 350 wu circle.
        state.units[0].y = 900f + 400f
        landSpells(state)
        assertEquals(CardDefs[CardType.KNIGHT].hp, state.units.first().hp)
    }

    @Test fun `fireball spell event carries the flight time`() {
        val state = GameState()
        GameLogic.applyCardPlay(state, 0, CardType.FIREBALL, 400f, 900f)
        assertEquals(1200, state.spellEvents.single().flightMs)
    }

    @Test fun `fireball deals damage to unit inside aoe`() {
        val state = GameState()
        state.units += UnitData(state.nextUnitId(), CardType.KNIGHT, 500f, 900f, 1200, 1200, owner = 1)
        GameLogic.applyCardPlay(state, 0, CardType.FIREBALL, 500f, 900f)
        landSpells(state)
        assertEquals(1200 - 600, state.units[0].hp)
    }

    @Test fun `fireball does not damage unit outside aoe`() {
        val state = GameState()
        val radius = CardDefs[CardType.FIREBALL].aoeRadius
        state.units += UnitData(state.nextUnitId(), CardType.KNIGHT, 500f + radius + CardDefs[CardType.KNIGHT].radius + 1f, 900f, 1200, 1200, owner = 1)
        GameLogic.applyCardPlay(state, 0, CardType.FIREBALL, 500f, 900f)
        landSpells(state)
        assertEquals(1200, state.units[0].hp)
    }

    @Test fun `fireball damages tower inside aoe`() {
        val state = GameState()
        val tower = state.towers.first { it.owner == 1 && it.type == TowerType.PRINCESS }
        GameLogic.applyCardPlay(state, 0, CardType.FIREBALL, tower.x, tower.y)
        landSpells(state)
        assertEquals(1400 - 600, tower.hp)
    }

    @Test fun `fireball does not spawn a unit`() {
        val state = GameState()
        GameLogic.applyCardPlay(state, 0, CardType.FIREBALL, 500f, 900f)
        assertTrue(state.units.isEmpty())
    }

    // ── Unit movement ─────────────────────────────────────────────────────────

    @Test fun `player 0 unit moves toward player 1 side`() {
        val state = GameState()
        GameLogic.applyCardPlay(state, 0, CardType.KNIGHT, 500f, 500f)
        val unit = state.units[0]
        GameLogic.tick(state)
        assertTrue(unit.y > 500f, "P0 knight should advance toward P1 side (higher Y)")
    }

    @Test fun `player 1 unit moves toward player 0 side`() {
        val state = GameState()
        GameLogic.applyCardPlay(state, 1, CardType.KNIGHT, 500f, 1300f)
        val unit = state.units[0]
        GameLogic.tick(state)
        assertTrue(unit.y < 1300f, "P1 knight should advance toward P0 side (lower Y)")
    }

    // ── Unit combat ───────────────────────────────────────────────────────────

    @Test fun `unit attacks target in melee range`() {
        val state = GameState()
        // Two opposing knights within melee range (100 wu < range 120 wu)
        state.units += UnitData(state.nextUnitId(), CardType.KNIGHT, 500f, 500f,  1200, 1200, owner = 0)
        state.units += UnitData(state.nextUnitId(), CardType.KNIGHT, 500f, 600f,  1200, 1200, owner = 1)
        val (k0, k1) = state.units
        GameLogic.tick(state)
        assertTrue(k0.hp < 1200, "k0 should have taken damage")
        assertTrue(k1.hp < 1200, "k1 should have taken damage")
    }

    @Test fun `unit does not attack when on cooldown`() {
        // Towers disabled so only unit-vs-unit combat occurs.
        val state = stateWithoutTowers()
        state.units += UnitData(state.nextUnitId(), CardType.KNIGHT, 500f, 500f, 1200, 1200, owner = 0, attackCooldown = 10)
        state.units += UnitData(state.nextUnitId(), CardType.KNIGHT, 500f, 600f, 1200, 1200, owner = 1)
        val (k0, k1) = state.units
        GameLogic.tick(state)
        assertEquals(1200, k1.hp, "k1 should not have taken damage — k0 is on cooldown")
        assertTrue(k0.hp < 1200, "k1 (no cooldown) should still attack k0")
    }

    @Test fun `giant ignores enemy troops and targets tower`() {
        val state = GameState()
        // Enemy troop directly in path
        state.units += UnitData(state.nextUnitId(), CardType.KNIGHT, 500f, 1400f, 1200, 1200, owner = 1)
        // Giant for player 0
        GameLogic.applyCardPlay(state, 0, CardType.GIANT, 500f, 500f)
        val giant = state.units.first { it.card == CardType.GIANT }
        val yBefore = giant.y

        GameLogic.tick(state)

        // Giant should still be moving toward a tower, not attacking the troop
        assertEquals(1200, state.units.first { it.card == CardType.KNIGHT }.hp,
            "Giant should ignore troops")
        assertTrue(giant.y > yBefore, "Giant should still be advancing")
    }

    // ── Tower combat ──────────────────────────────────────────────────────────

    @Test fun `tower attacks nearest enemy unit in range`() {
        val state = GameState()
        val p1Princess = state.towers.first { it.owner == 1 && it.type == TowerType.PRINCESS }
        isolate(state, p1Princess)
        // (350, 1800) is inside the left P1 princess' range (650 wu away); the other towers are switched off by isolate(),
        // so only this tower fires.
        state.units += UnitData(state.nextUnitId(), CardType.KNIGHT, ISOLATED_X, ISOLATED_Y, 1200, 1200, owner = 0)
        val unit = state.units[0]

        GameLogic.tick(state)

        assertEquals(1200 - PRINCESS_DAMAGE, unit.hp, "Tower should deal exactly PRINCESS_DAMAGE")
        assertEquals(TOWER_ATTACK_TICKS, p1Princess.attackCooldown, "Tower cooldown should reset")
    }

    @Test fun `tower does not attack unit outside range`() {
        val state = GameState()
        val p1Princess = state.towers.first { it.owner == 1 && it.type == TowerType.PRINCESS }
        isolate(state, p1Princess)
        // Place unit outside range (1000 wu > 800 range)
        state.units += UnitData(state.nextUnitId(), CardType.KNIGHT, p1Princess.x, p1Princess.y - 1000f, 1200, 1200, owner = 0)

        GameLogic.tick(state)

        assertEquals(1200, state.units[0].hp, "Tower should not reach unit outside range")
    }

    @Test fun `tower does not attack on cooldown`() {
        val state = GameState()
        val p1Princess = state.towers.first { it.owner == 1 && it.type == TowerType.PRINCESS }
        isolate(state, p1Princess)
        p1Princess.attackCooldown = 5  // mid-cooldown
        // Same isolated position as the attack test — only this princess in range.
        state.units += UnitData(state.nextUnitId(), CardType.KNIGHT, ISOLATED_X, ISOLATED_Y, 1200, 1200, owner = 0)

        GameLogic.tick(state)

        assertEquals(1200, state.units[0].hp, "Tower should not attack while on cooldown")
        assertEquals(4, p1Princess.attackCooldown, "Cooldown should decrement by 1")
    }

    // ── Dead unit removal ─────────────────────────────────────────────────────

    @Test fun `dead units are removed after tick`() {
        val state = GameState()
        state.units += UnitData(state.nextUnitId(), CardType.KNIGHT, 500f, 500f, 1200, 0, owner = 0)
        GameLogic.tick(state)
        assertTrue(state.units.isEmpty(), "Unit with hp=0 should be removed after tick")
    }

    @Test fun `unit killed this tick is removed same tick`() {
        val state = GameState()
        // Knight with 1 HP in melee range of a Mini PEKKA (380 dmg)
        state.units += UnitData(state.nextUnitId(), CardType.KNIGHT,    500f, 500f, 1200, 1,    owner = 0)
        state.units += UnitData(state.nextUnitId(), CardType.MINI_PEKKA, 500f, 600f, 1200, 1200, owner = 1)
        GameLogic.tick(state)
        assertFalse(state.units.any { it.card == CardType.KNIGHT }, "Killed knight should be removed")
    }

    // ── Attack / spell events (drive client animations + projectiles) ─────────

    @Test fun `melee attack emits a non-ranged event`() {
        val state = stateWithoutTowers()
        state.units += UnitData(state.nextUnitId(), CardType.KNIGHT, 500f, 500f, 1200, 1200, owner = 0)
        state.units += UnitData(state.nextUnitId(), CardType.KNIGHT, 500f, 600f, 1200, 1200, owner = 1)
        GameLogic.tick(state)
        assertEquals(2, state.attackEvents.size)
        with(state.attackEvents[0]) {
            assertEquals(state.units[0].id, attackerId)
            assertEquals(CardType.KNIGHT, card)
            assertFalse(ranged)
            assertEquals(600f, toY)
        }
    }

    @Test fun `archer attack emits a ranged event`() {
        val state = stateWithoutTowers()
        state.units += UnitData(state.nextUnitId(), CardType.ARCHER, 500f, 500f, 340, 340, owner = 0)
        state.units += UnitData(state.nextUnitId(), CardType.KNIGHT, 500f, 800f, 1200, 1200, owner = 1)
        GameLogic.tick(state)
        assertTrue(state.attackEvents.single { it.card == CardType.ARCHER }.ranged)
    }

    @Test fun `tower attack emits an event carrying the tower index`() {
        val state = GameState()
        val p1Princess = state.towers.first { it.owner == 1 && it.type == TowerType.PRINCESS }
        isolate(state, p1Princess)
        state.units += UnitData(state.nextUnitId(), CardType.KNIGHT, ISOLATED_X, ISOLATED_Y, 1200, 1200, owner = 0)
        GameLogic.tick(state)
        val ev = state.attackEvents.single()
        assertEquals(state.towers.indexOf(p1Princess), ev.towerIndex)
        assertEquals(-1, ev.attackerId)
        assertTrue(ev.ranged)
    }

    @Test fun `no event is emitted while on cooldown`() {
        val state = stateWithoutTowers()
        state.units += UnitData(state.nextUnitId(), CardType.KNIGHT, 500f, 500f, 1200, 1200, owner = 0, attackCooldown = 10)
        state.units += UnitData(state.nextUnitId(), CardType.KNIGHT, 500f, 800f, 1200, 1200, owner = 1, attackCooldown = 10)
        GameLogic.tick(state)
        assertTrue(state.attackEvents.isEmpty())
    }

    @Test fun `fireball emits a spell event`() {
        val state = GameState()
        GameLogic.applyCardPlay(state, 0, CardType.FIREBALL, 400f, 900f)
        val ev = state.spellEvents.single()
        assertEquals(CardType.FIREBALL, ev.card)
        assertEquals(400f, ev.x)
        assertEquals(350f, ev.radius)
    }

    // ── Win condition ─────────────────────────────────────────────────────────

    @Test fun `destroying p1 king tower sets winner to 0`() {
        val state = GameState()
        state.towers.first { it.owner == 1 && it.type == TowerType.KING }.hp = 0
        GameLogic.tick(state)
        assertEquals(0, state.winner)
    }

    @Test fun `destroying p0 king tower sets winner to 1`() {
        val state = GameState()
        state.towers.first { it.owner == 0 && it.type == TowerType.KING }.hp = 0
        GameLogic.tick(state)
        assertEquals(1, state.winner)
    }

    @Test fun `princess tower death alone does not end the game`() {
        val state = GameState()
        state.towers.first { it.owner == 1 && it.type == TowerType.PRINCESS }.hp = 0
        GameLogic.tick(state)
        assertEquals(-1, state.winner, "Only king destruction ends the game")
    }

    // ── Fairness: spells, simultaneity and draws (found by the bot tournaments) ──

    @Test fun `fireball does not hurt the casters own units or towers`() {
        val state = GameState()
        GameLogic.applyCardPlay(state, 0, CardType.KNIGHT, 200f, 200f)       // own knight, next to own princess tower
        GameLogic.applyCardPlay(state, 1, CardType.KNIGHT, 200f, 200f)       // enemy knight in the same spot
        val ownTowerHp = state.towers.first { it.owner == 0 && it.type == TowerType.PRINCESS && it.x == Arena.PRINCESS_LEFT_X }.hp
        state.elixir[0] = 10f
        GameLogic.tryPlay(state, 0, CardType.FIREBALL, 200f, 200f)
        landSpells(state)
        assertEquals(CardDefs[CardType.KNIGHT].hp, state.units.first { it.owner == 0 }.hp)
        assertEquals(CardDefs[CardType.KNIGHT].hp - CardDefs[CardType.FIREBALL].damage, state.units.first { it.owner == 1 }.hp)
        assertEquals(ownTowerHp, state.towers.first { it.owner == 0 && it.type == TowerType.PRINCESS && it.x == Arena.PRINCESS_LEFT_X }.hp)
    }

    @Test fun `fireball still damages enemy towers`() {
        val state = GameState()
        val enemy = state.towers.first { it.owner == 1 && it.type == TowerType.PRINCESS && it.x == Arena.PRINCESS_LEFT_X }
        state.elixir[0] = 10f
        GameLogic.tryPlay(state, 0, CardType.FIREBALL, enemy.x, enemy.y)
        landSpells(state)
        assertEquals(enemy.maxHp - CardDefs[CardType.FIREBALL].damage, enemy.hp)
    }

    @Test fun `two identical units facing each other kill each other on the same tick`() {
        val state = stateWithoutTowers()
        GameLogic.applyCardPlay(state, 0, CardType.MINI_PEKKA, 500f, 880f)
        GameLogic.applyCardPlay(state, 1, CardType.MINI_PEKKA, 500f, 920f)   // 40 apart: in melee range of each other
        state.units.forEach { it.hp = 100 }                                  // either hit is lethal
        GameLogic.tick(state)
        assertTrue(state.units.isEmpty(), "both must die: the first unit in the list must not get a free kill")
    }

    @Test fun `timer ending with equal towers is a draw`() {
        val state = GameState().also { it.timeRemainingMs = 0 }
        assertEquals(DRAW, state.timerWinner())
    }

    @Test fun `timer ending decides by tower count`() {
        val state = GameState().also { it.timeRemainingMs = 0 }
        state.towers.first { it.owner == 1 && it.type == TowerType.PRINCESS }.hp = 0
        assertEquals(0, state.timerWinner())
        state.towers.first { it.owner == 0 && it.type == TowerType.PRINCESS }.hp = 0
        state.towers.filter { it.owner == 0 && it.type == TowerType.PRINCESS }.last().hp = 0
        assertEquals(1, state.timerWinner())
    }

    @Test fun `both kings falling on the same tick is a draw`() {
        val state = GameState()
        state.towers.filter { it.type == TowerType.KING }.forEach { it.hp = 0 }
        GameLogic.tick(state)
        assertEquals(DRAW, state.winner)
    }

    // ── Card pool (12 cards) ──────────────────────────────────────────────────

    @Test fun `every card has a definition`() {
        for (c in CardType.entries) CardDefs[c]   // getValue throws for a missing card
    }

    @Test fun `new troop cards spawn their group`() {
        val state = stateWithoutTowers()
        GameLogic.applyCardPlay(state, 0, CardType.GOBLINS, 500f, 500f)
        GameLogic.applyCardPlay(state, 0, CardType.SPEAR_GOBLINS, 300f, 500f)
        GameLogic.applyCardPlay(state, 0, CardType.SHARPSHOOTER, 700f, 500f)
        assertEquals(3, state.units.count { it.card == CardType.GOBLINS })
        assertEquals(3, state.units.count { it.card == CardType.SPEAR_GOBLINS })
        assertEquals(1, state.units.count { it.card == CardType.SHARPSHOOTER })
    }

    @Test fun `sharpshooter outranges every other troop`() {
        val sharp = CardDefs[CardType.SHARPSHOOTER].range
        for (c in CardType.entries) if (c != CardType.SHARPSHOOTER && !CardDefs[c].isSpell) assertTrue(sharp > CardDefs[c].range, "$c")
    }

    @Test fun `tower ranges follow the map`() {
        // princess: half a tile less than the distance to the bridge; king: a tile less than the princess
        assertEquals(Arena.RIVER_Y0 - Arena.princessY(0) - Arena.TILE / 2, PRINCESS_RANGE)
        assertEquals(PRINCESS_RANGE - Arena.TILE, KING_RANGE)
        assertEquals(800f, PRINCESS_RANGE); assertEquals(700f, KING_RANGE)
    }

    @Test fun `ranged troops are tuned against the princess tower range`() {
        assertEquals(PRINCESS_RANGE + Arena.TILE, CardDefs[CardType.SHARPSHOOTER].range)
        assertEquals(PRINCESS_RANGE - Arena.TILE, CardDefs[CardType.ARCHER].range)
        assertEquals(PRINCESS_RANGE - 1.5f * Arena.TILE, CardDefs[CardType.MUSKETEER].range)
        assertEquals(PRINCESS_RANGE - 2 * Arena.TILE, CardDefs[CardType.SPEAR_GOBLINS].range)
    }

    @Test fun `goblins are fast and cheap, spear goblins shoot from range`() {
        assertEquals(2, CardDefs[CardType.GOBLINS].elixirCost)
        assertTrue(CardDefs[CardType.GOBLINS].speed > CardDefs[CardType.KNIGHT].speed)
        assertTrue(CardDefs[CardType.SPEAR_GOBLINS].range > 300f)
    }

    @Test fun `zap hits enemies in its circle, delays their attacks, and spares the casters side`() {
        val state = GameState().also { it.towers.forEach { t -> t.attackCooldown = 100_000 } }
        GameLogic.applyCardPlay(state, 1, CardType.KNIGHT, 500f, 900f)
        GameLogic.applyCardPlay(state, 0, CardType.KNIGHT, 500f + 600f, 900f)   // own unit far away, also outside
        GameLogic.applyCardPlay(state, 0, CardType.KNIGHT, 500f, 900f + 200f)   // own unit inside the 250 circle, out of melee reach
        val enemy = state.units.first { it.owner == 1 }
        val own = state.units.first { it.owner == 0 && it.x == 500f }
        state.units.filter { it.owner == 0 }.forEach { it.attackCooldown = 100_000 }   // own knights stay passive
        enemy.attackCooldown = 0
        state.elixir[0] = 10f
        GameLogic.tryPlay(state, 0, CardType.ZAP, 500f, 900f)
        repeat(CardDefs[CardType.ZAP].flightTicks) { GameLogic.tick(state) }
        assertEquals(CardDefs[CardType.KNIGHT].hp - CardDefs[CardType.ZAP].damage, enemy.hp)
        assertTrue(enemy.attackCooldown > 0, "stunned: cannot attack right away")
        assertEquals(CardDefs[CardType.KNIGHT].hp, own.hp, "own units are never hit")
    }
}
