package com.yourgame.server

import com.yourgame.shared.Arena
import com.yourgame.shared.AttackEvent
import com.yourgame.shared.CardType
import com.yourgame.shared.Footprints
import com.yourgame.shared.SpellEvent
import com.yourgame.shared.TowerType
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

object GameLogic {

    /** Attacks from further than this are drawn as projectiles (archers, rifleman, bats, towers). */
    private const val RANGED_THRESHOLD = 150f

    /** Every troop sees at least this far (3 tiles, hitbox edge to hitbox edge); ranged troops see their range + half a tile. */
    const val MIN_SIGHT = 300f

    /** How far a troop of [card] notices enemy troops. Anything further away is ignored until it comes closer. */
    fun sightRange(card: CardType): Float = max(MIN_SIGHT, CardDefs[card].range + Arena.TILE / 2)

    private fun sees(unit: UnitData, other: UnitData): Boolean =
        dist(unit.x, unit.y, other.x, other.y) - unit.radius - other.radius <= sightRange(unit.card)

    /** Elixir regeneration multiplier: 1x for the first two minutes, 2x for the last minute and in overtime. */
    fun elixirRate(state: GameState): Float =
        if (state.overtime || state.timeRemainingMs <= DOUBLE_ELIXIR_REMAINING_MS) ELIXIR_DOUBLE_RATE else 1f

    // ── Main tick ─────────────────────────────────────────────────────────────

    fun tick(state: GameState) {
        state.tick++

        // Advance elixir for both players
        for (i in state.elixir.indices) {
            state.elixir[i] = minOf(MAX_ELIXIR, state.elixir[i] + ELIXIR_REGEN * elixirRate(state))
        }

        // Countdown timer
        state.timeRemainingMs -= TICK_MS
        // Level towers at the end of regular time: one more minute of sudden death.
        if (!state.overtime && state.timeRemainingMs <= 0 && state.timerWinner() == DRAW) {
            state.overtime = true
            state.timeRemainingMs = OVERTIME_MS
        }

        // Decrease all cooldowns first so units/towers that just finished
        // their cooldown this tick can act immediately
        for (u in state.units)  { if (u.attackCooldown > 0) u.attackCooldown--; if (u.pushTicks > 0) u.pushTicks-- }
        for (t in state.towers) for (g in t.guns) if (g.cooldown > 0) g.cooldown--
        wakeCastles(state)

        // Everything below is decided from the state at the start of the tick and applied afterwards,
        // so list order (= which player's units come first) can never give anyone a free hit.
        val moves = ArrayList<Move>()
        val hits  = ArrayList<Hit>()

        // Units: pick a target, then attack or advance
        for (unit in state.units) {
            if (!unit.alive) continue
            val target = findUnitTarget(unit, state) ?: continue
            val tx = tx(target); val ty = ty(target)
            val def  = CardDefs[unit.card]
            // Melee cannot hit across the river even when the other bank is within reach; ranged attacks can.
            val inReach = edgeDist(unit, target) <= def.range && (unit.isFlying || def.range > RANGED_THRESHOLD || Pathing.canMeleeReach(unit.y, ty))
            // Focus: lock on the first troop chosen, and on a tower once the troop starts hitting it.
            if (target is UnitData) { unit.focusUnit = target.id; unit.focusTower = -1 }
            else if (inReach && target is TowerData) unit.focusTower = state.towers.indexOf(target)

            if (inReach) {
                if (unit.attackCooldown == 0) {
                    hits += Hit(target, def.damage)
                    unit.attackCooldown = def.attackSpeedTicks
                    state.attackEvents += AttackEvent(
                        attackerId = unit.id, card = unit.card, owner = unit.owner,
                        fromX = unit.x, fromY = unit.y, toX = tx, toY = ty,
                        ranged = def.range > RANGED_THRESHOLD,
                    )
                }
                // In range but on cooldown — stand still
            } else {
                if (unit.isFlying) moves += stepToward(unit, tx, ty, def.speed / 20f)
                else {
                    // Marching on a tower: keep to the lane's bridge, also when the tower of that lane has fallen.
                    val wp = Pathing.waypoint(unit.x, unit.y, tx, ty, if (target is TowerData) Arena.laneBridgeX(unit.x) else null, unit.radius)
                    moves += wiggle(unit, stepToward(unit, wp.x, wp.y, def.speed / 20f))
                }
            }
        }
        val before = moves.map { floatArrayOf(it.unit.x, it.unit.y) }
        val start = state.units.filter { it.alive }.associate { it.id to floatArrayOf(it.x, it.y) }      // for the placement check below
        for (m in moves) {
            val p = if (m.unit.isFlying) Pathing.clampFlying(m.x, m.y) else Pathing.clampGround(m.x, m.y, m.unit.radius)
            m.unit.x = p.x; m.unit.y = p.y
        }
        Collisions.resolve(state)
        keepValid(state, start)
        trackStuck(state, moves, before)

        // Tower auto-attack — targets nearest enemy unit in range
        for ((towerIndex, tower) in state.towers.withIndex()) {
            if (!tower.alive || !tower.active) continue
            for ((gunIndex, gun) in tower.guns.withIndex()) {
                if (gun.cooldown > 0) continue
                val target = towerTarget(tower, gun, state) ?: continue
                gun.focusUnit = target.id
                hits += Hit(target, tower.damage)
                gun.cooldown = TOWER_ATTACK_TICKS
                state.attackEvents += AttackEvent(
                    towerIndex = towerIndex, owner = tower.owner,
                    fromX = gun.x, fromY = gun.y, toX = target.x, toY = target.y, ranged = true, gun = gunIndex,
                )
            }
        }

        for (h in hits) dealDamage(h.target, h.damage)

        // Spells that land this tick hit whatever of the enemy is inside the circle right now
        val landing = state.pendingSpells.iterator()
        while (landing.hasNext()) {
            val sp = landing.next()
            if (--sp.ticksLeft <= 0) {
                applyAoe(state, 1 - sp.owner, sp.x, sp.y, sp.radius, sp.damage, sp.stunTicks)
                landing.remove()
            }
        }

        // Remove dead units
        state.units.removeAll { !it.alive }

        // Win condition: opponent's castle destroyed
        checkWin(state)
    }

    // ── Card play ─────────────────────────────────────────────────────────────

    /** Validates a play and, if allowed, charges the elixir and applies it. The one path used by rooms and simulations. */
    fun tryPlay(state: GameState, playerIndex: Int, card: CardType, x: Float, y: Float): CardValidator.Result {
        val result = CardValidator.validate(state, playerIndex, card, x, y)
        if (result is CardValidator.Result.Ok) {
            state.elixir[playerIndex] -= CardDefs[card].elixirCost
            val (px, py) = CardValidator.landingPoint(card, playerIndex, x, y, state.towerStates())
            applyCardPlay(state, playerIndex, card, px, py)
            state.cycles[playerIndex]?.play(card)
        }
        return result
    }

    fun applyCardPlay(state: GameState, playerIndex: Int, card: CardType, x: Float, y: Float) {
        val def = CardDefs[card]

        if (def.isSpell) {
            // The spell flies for a while; its damage is applied in tick() when it lands.
            state.pendingSpells += PendingSpell(playerIndex, x, y, def.aoeRadius, def.damage, def.flightTicks.coerceAtLeast(1), def.stunTicks)
            state.spellEvents += SpellEvent(card, playerIndex, x, y, def.aoeRadius, flightMs = (def.flightTicks * TICK_MS).toInt())
            return
        }

        // The formation is mirrored for player 1 (its "forward" is towards low y), so both seats get the same one.
        for ((dx, rawDy) in spawnOffsets(def.spawnCount)) {
            val dy = if (playerIndex == 0) rawDy else -rawDy
            // Ground troops spawned next to the river must not start inside it.
            val p = if (def.isFlying) Pathing.clampFlying(x + dx, y + dy) else Pathing.clampGround(x + dx, y + dy, Footprints.unitRadius(card))
            state.units += UnitData(
                id       = state.nextUnitId(),
                card     = card,
                x        = p.x,
                y        = p.y,
                maxHp    = def.hp,
                hp       = def.hp,
                owner    = playerIndex,
                isFlying = def.isFlying,
            ).also { it.mass *= 1f + (state.rnd.nextFloat() * 2f - 1f) * Footprints.MASS_SPREAD }   // the weight deviates from the class weight, the hitbox does not
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    // Returns the nearest valid target for this unit (enemy unit or tower).
    // Giant only targets buildings; ground-targeting units ignore flying units.
    private fun findUnitTarget(unit: UnitData, state: GameState): Any? {
        val opp = 1 - unit.owner
        val def = CardDefs[unit.card]

        // Focus: keep the current target while it is alive and (for troops) still in sight.
        if (unit.focusUnit != 0) {
            val f = state.units.firstOrNull { it.id == unit.focusUnit && it.owner == opp && it.alive }
            if (f != null && sees(unit, f)) return f
            unit.focusUnit = 0
        }
        if (unit.focusTower >= 0) {
            val t = state.towers.getOrNull(unit.focusTower)
            if (t != null && t.owner == opp && t.alive) return t
            unit.focusTower = -1
        }

        val candidateUnits: List<UnitData> = when (def.targets) {
            TargetType.BUILDINGS -> emptyList()
            TargetType.GROUND    -> state.units.filter { it.owner == opp && it.alive && !it.isFlying }
            TargetType.ALL       -> state.units.filter { it.owner == opp && it.alive }
        }

        // Line of sight: only enemies within the troop's sight range are noticed; otherwise it marches on the towers.
        val seen = candidateUnits.filter { sees(unit, it) }
        val nearestUnit = seen.minByOrNull { Pathing.distance(unit.x, unit.y, it.x, it.y, unit.isFlying) }
        if (nearestUnit != null) return nearestUnit

        val towers = state.towers.filter { it.owner == opp && it.alive }
        // Ground troops follow their lane (Arena.laneBridgeX): the middle bridge leads to the castle, a side bridge to that side's tower.
        if (!unit.isFlying) laneTower(unit.x, towers)?.let { return it }
        // The lane's tower is down (or the unit flies): the nearest remaining tower, still by way of the lane's bridge for ground troops.
        val bridge = if (unit.isFlying) null else Arena.laneBridgeX(unit.x)
        return towers.minByOrNull { Pathing.distance(unit.x, unit.y, it.x, it.y, unit.isFlying, bridge) }
    }

    /** The tower a ground unit standing at [x] heads for, or null when that lane's tower is already down. */
    private fun laneTower(x: Float, towers: List<TowerData>): TowerData? {
        val lane = Arena.laneBridgeX(x)
        return if (lane == Arena.CENTER_BRIDGE_X) towers.firstOrNull { it.type == TowerType.CASTLE }
        else towers.filter { it.type == TowerType.TOWER }.minByOrNull { abs(it.x - lane) }?.takeIf { abs(it.x - lane) < Arena.TILE }
    }

    private fun inTowerRange(tower: TowerData, gun: TowerData.Gun, u: UnitData) = dist(gun.x, gun.y, u.x, u.y) - u.radius <= tower.range

    /** A castle wakes up (for good) when a tower of its side has fallen or it has been damaged. */
    private fun wakeCastles(state: GameState) {
        for (c in state.towers) {
            if (c.type != TowerType.CASTLE || c.active || !c.alive) continue
            if (c.hp < c.maxHp || state.towers.any { it.owner == c.owner && it.type == TowerType.TOWER && !it.alive }) c.active = true
        }
    }

    /**
     * A troop that cannot be pushed to a valid place does not move: when, after the collisions of this tick, two troops of one layer
     * overlap more than they did when the tick began, both go back to where they stood (a giant on a bridge with a crowd of
     * skeletons pressing on it from behind, and more troops behind them: the crowd waits instead of stacking up). A pair that already overlapped at
     * the start (a freshly played crowd) is left to the collisions as long as it does not get worse.
     */
    private fun keepValid(state: GameState, start: Map<Int, FloatArray>) {
        val units = state.units.filter { it.alive && it.id in start }
        repeat(4) {
            val revert = LinkedHashMap<Int, UnitData>()
            for (i in units.indices) for (j in i + 1 until units.size) {
                val a = units[i]; val b = units[j]
                if (a.isFlying != b.isFlying) continue
                val min = a.radius + b.radius
                val now = min - dist(a.x, a.y, b.x, b.y)
                if (now <= OVERLAP_TOLERANCE) continue
                val sa = start.getValue(a.id); val sb = start.getValue(b.id)
                if (now <= min - dist(sa[0], sa[1], sb[0], sb[1]) + 0.3f) continue   // it did not get worse (a crowd that is being separated)
                // Only the one that moved into the other goes back (the leader of a column that walks away is not held up by the follower).
                val d = dist(a.x, a.y, b.x, b.y).coerceAtLeast(0.001f)
                val ux = (b.x - a.x) / d; val uy = (b.y - a.y) / d
                val intoB = (a.x - sa[0]) * ux + (a.y - sa[1]) * uy            // how far a moved towards b
                val intoA = -((b.x - sb[0]) * ux + (b.y - sb[1]) * uy)         // how far b moved towards a
                if (intoB >= intoA) revert[a.id] = a
                if (intoA >= intoB) revert[b.id] = b
            }
            if (revert.isEmpty()) return
            for (u in revert.values) {
                val p = start.getValue(u.id); u.x = p[0]; u.y = p[1]
                if (u.pushTicks > 0) u.wiggleFlip = !u.wiggleFlip      // its veer ran into somebody: try the other side next tick
            }
        }
    }

    /** Unstick, second part: a troop that is shoving (see [trackStuck]) also veers 35 degrees off its course, to the side its id picks, so two that meet head-on slip past each other on open ground. */
    private fun wiggle(unit: UnitData, m: Move): Move {
        if (unit.pushTicks <= 0) return m
        val dx = m.x - unit.x; val dy = m.y - unit.y
        val a = if ((unit.id % 2 == 0) != unit.wiggleFlip) 0.6f else -0.6f
        val c = kotlin.math.cos(a); val sn = kotlin.math.sin(a)
        return Move(unit, unit.x + dx * c - dy * sn, unit.y + dx * sn + dy * c)
    }

    /**
     * Unstick: a ground troop that wants to walk but ends the tick (after collisions) hardly anywhere closer to where it
     * went for [STUCK_TICKS] ticks in a row (two archers locked side by side in front of a one-tile bridge, a crowd at its mouth)
     * gets [PUSH_BOOST] times heavier for [PUSH_TICKS] (see [Collisions]), so it shoulders the others aside and breaks a lock.
     */
    private fun trackStuck(state: GameState, moves: List<Move>, before: List<FloatArray>) {
        val moving = HashSet<UnitData>()
        for ((i, m) in moves.withIndex()) {
            val u = m.unit
            if (u.isFlying || !u.alive) continue
            moving += u
            val intended = dist(before[i][0], before[i][1], m.x, m.y)
            val moved = dist(before[i][0], before[i][1], u.x, u.y)
            if (intended > 0.5f && moved < 0.35f * intended) {
                if (++u.stuckTicks >= STUCK_TICKS) { u.pushTicks = PUSH_TICKS; u.stuckTicks = 0 }
            } else u.stuckTicks = 0
        }
        for (u in state.units) if (u !in moving) u.stuckTicks = 0
    }

    /** The troop a gun shoots: its focus while that is alive and in range, otherwise the nearest enemy troop in range. */
    private fun towerTarget(tower: TowerData, gun: TowerData.Gun, state: GameState): UnitData? {
        if (gun.focusUnit != 0) {
            val f = state.units.firstOrNull { it.id == gun.focusUnit && it.owner != tower.owner && it.alive }
            if (f != null && inTowerRange(tower, gun, f)) return f
            gun.focusUnit = 0
        }
        return state.units
            .filter { it.owner != tower.owner && it.alive && inTowerRange(tower, gun, it) }
            .minByOrNull { distSq(gun.x, gun.y, it.x, it.y) }
    }

    private fun dealDamage(target: Any, damage: Int) {
        when (target) {
            is UnitData  -> target.hp = max(0, target.hp - damage)
            is TowerData -> target.hp = max(0, target.hp - damage)
        }
    }

    /** Gap between the hitbox of [unit] and its [target] (a troop's circle or a tower's footprint); 0 or less when touching. */
    private fun edgeDist(unit: UnitData, target: Any): Float = when (target) {
        is UnitData  -> dist(unit.x, unit.y, target.x, target.y) - unit.radius - target.radius
        is TowerData -> target.distTo(unit.x, unit.y) - unit.radius
        else -> Float.MAX_VALUE
    }

    private fun tx(target: Any): Float = when (target) { is UnitData -> target.x; is TowerData -> target.x; else -> 0f }
    private fun ty(target: Any): Float = when (target) { is UnitData -> target.y; is TowerData -> target.y; else -> 0f }

    private class Hit(val target: Any, val damage: Int)
    private class Move(val unit: UnitData, val x: Float, val y: Float)

    private fun stepToward(unit: UnitData, tx: Float, ty: Float, speedPerTick: Float): Move {
        val dx = tx - unit.x; val dy = ty - unit.y
        val d = sqrt(dx * dx + dy * dy)
        return if (d <= speedPerTick) Move(unit, tx, ty)
        else Move(unit, unit.x + dx / d * speedPerTick, unit.y + dy / d * speedPerTick)
    }

    /** Spell damage to everything owned by [victim] inside the circle; the caster's own side is never hit. */
    private fun applyAoe(state: GameState, victim: Int, cx: Float, cy: Float, radius: Float, damage: Int, stunTicks: Int = 0) {
        // A troop or tower is hit when its hitbox touches the blast circle.
        state.units.filter  { it.owner == victim && within(cx, cy, it.x, it.y, radius + it.radius) }.forEach {
            it.hp = max(0, it.hp - damage); if (stunTicks > 0) { it.attackCooldown = max(it.attackCooldown, stunTicks); it.focusUnit = 0; it.focusTower = -1 }
        }
        state.towers.filter { it.owner == victim && it.distTo(cx, cy) <= radius }.forEach {
            it.hp = max(0, it.hp - damage); if (stunTicks > 0) { it.guns.forEach { g -> g.cooldown = max(g.cooldown, stunTicks); g.focusUnit = 0 } }
        }
    }

    private fun checkWin(state: GameState) {
        val p0CastleDead = state.towers.any { it.owner == 0 && it.type == TowerType.CASTLE && !it.alive }
        val p1CastleDead = state.towers.any { it.owner == 1 && it.type == TowerType.CASTLE && !it.alive }
        when {
            p0CastleDead && p1CastleDead -> state.winner = DRAW
            p1CastleDead -> state.winner = 0
            p0CastleDead -> state.winner = 1
        }
    }

    private fun dist(x1: Float, y1: Float, x2: Float, y2: Float): Float {
        val dx = x1 - x2; val dy = y1 - y2
        return sqrt(dx * dx + dy * dy)
    }

    private fun within(x1: Float, y1: Float, x2: Float, y2: Float, r: Float) = distSq(x1, y1, x2, y2) <= r * r

    private fun distSq(x1: Float, y1: Float, x2: Float, y2: Float): Float {
        val dx = x1 - x2; val dy = y1 - y2
        return dx * dx + dy * dy
    }
}
