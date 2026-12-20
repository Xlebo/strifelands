package com.yourgame.server

import com.yourgame.shared.*

const val TICK_MS        = 50L
const val GAME_DURATION_MS = 180_000L
const val MAX_ELIXIR     = 10f
const val ELIXIR_REGEN   = 2.8f / 20f   // per tick, at the normal rate
const val DOUBLE_ELIXIR_REMAINING_MS = 60_000L   // final minute of regular time: elixir regenerates at ELIXIR_DOUBLE_RATE x
const val ELIXIR_DOUBLE_RATE = 2f
const val ELIXIR_SLOW_RATE = 0.25f                // first two minutes: a quarter of the base rate
const val OVERTIME_MS = 60_000L                   // sudden death when the towers are level at the end of regular time

/** Value of [GameState.winner] / timerWinner() for a draw (both kings fell together, or equal towers at the timer). */
const val DRAW = 2

const val PRINCESS_RANGE  = 700f
const val KING_RANGE      = 900f
const val PRINCESS_DAMAGE = 75
const val KING_DAMAGE     = 60
const val TOWER_ATTACK_TICKS = 20       // 1 attack / sec

data class UnitData(
    val id: Int,
    val card: CardType,
    var x: Float,
    var y: Float,
    val maxHp: Int,
    var hp: Int,
    val owner: Int,
    val isFlying: Boolean = false,
    var attackCooldown: Int = 0,
) {
    val alive: Boolean get() = hp > 0
    fun toState() = UnitState(id, card, x, y, hp, maxHp, owner, isFlying)
}

data class TowerData(
    val type: TowerType,
    val x: Float,
    val y: Float,
    val maxHp: Int,
    var hp: Int,
    val owner: Int,
    var attackCooldown: Int = 0,
) {
    val alive: Boolean get() = hp > 0
    val range:  Float get() = if (type == TowerType.KING) KING_RANGE  else PRINCESS_RANGE
    val damage: Int   get() = if (type == TowerType.KING) KING_DAMAGE else PRINCESS_DAMAGE
    fun toState() = TowerState(type, x, y, hp, maxHp, owner, alive)
}

/** A spell in flight: its damage lands when [ticksLeft] reaches 0. */
class PendingSpell(val owner: Int, val x: Float, val y: Float, val radius: Float, val damage: Int, var ticksLeft: Int, val stunTicks: Int = 0)

class GameState {
    @Volatile var tick = 0
    /** Time left in the current phase: regular time, or the overtime minute once [overtime] is set. */
    @Volatile var timeRemainingMs = GAME_DURATION_MS
    @Volatile var overtime = false           // sudden death: the first tower to fall decides, otherwise a draw
    @Volatile var winner = -1               // -1 = ongoing, 0/1 = that player won, DRAW = nobody won

    val elixir = floatArrayOf(5f, 5f)       // [player0, player1]
    val units  = mutableListOf<UnitData>()
    val towers = mutableListOf<TowerData>()
    val pendingSpells = mutableListOf<PendingSpell>()

    /** Cards each player may play. Defaults to every card so simulations and old tests need no setup. */
    val decks: Array<Set<CardType>> = arrayOf(CardType.entries.toSet(), CardType.entries.toSet())

    // Cosmetic events produced since the last broadcast; GameRoom drains them after each send.
    val attackEvents = mutableListOf<AttackEvent>()
    val spellEvents  = mutableListOf<SpellEvent>()

    private var _nextId = 0
    fun nextUnitId() = ++_nextId

    init {
        // Tower layout from CLAUDE.md (Y=0 = player 0 side)
        towers += listOf(
            TowerData(TowerType.PRINCESS, 200f,  200f, 1400, 1400, owner = 0),
            TowerData(TowerType.KING,     500f,  100f, 2400, 2400, owner = 0),
            TowerData(TowerType.PRINCESS, 800f,  200f, 1400, 1400, owner = 0),
            TowerData(TowerType.PRINCESS, 200f, 1600f, 1400, 1400, owner = 1),
            TowerData(TowerType.KING,     500f, 1700f, 2400, 2400, owner = 1),
            TowerData(TowerType.PRINCESS, 800f, 1600f, 1400, 1400, owner = 1),
        )
    }

    fun isOver() = winner >= 0 || timeRemainingMs <= 0 || (overtime && timerWinner() != DRAW)

    fun towerStates(): List<TowerState> = towers.map { it.toState() }
    fun unitStates():  List<UnitState>  = units.map  { it.toState() }

    /** Result when the timer runs out: most towers standing wins, equal towers is a draw. */
    fun timerWinner(): Int {
        val a0 = towers.count { it.owner == 0 && it.alive }
        val a1 = towers.count { it.owner == 1 && it.alive }
        return when { a0 > a1 -> 0; a1 > a0 -> 1; else -> DRAW }
    }
}
