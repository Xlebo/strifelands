package com.yourgame.server

import com.yourgame.shared.*

const val TICK_MS        = 50L
const val GAME_DURATION_MS = 180_000L
const val MAX_ELIXIR     = 10f
const val ELIXIR_REGEN   = 0.7f / 20f   // per tick, at the normal rate (0.7 elixir/sec)
const val DOUBLE_ELIXIR_REMAINING_MS = 60_000L   // final minute of regular time and overtime: elixir regenerates at ELIXIR_DOUBLE_RATE x (1.4/sec)
const val ELIXIR_DOUBLE_RATE = 2f
const val OVERTIME_MS = 60_000L                   // sudden death when the towers are level at the end of regular time

/** Value of [GameState.winner] / timerWinner() for a draw (both castles fell together, or equal towers at the timer). */
const val DRAW = 2

/** A tower reaches half a tile less than the walk to the nearest end of the bridge in front of it (so not onto the bridge itself). */
val TOWER_RANGE: Float = Arena.RIVER_Y0 - Arena.towerY(0) - Arena.TILE / 2
/** A Rifleman reaches a tower reach minus one and a half tiles. */
val RIFLEMAN_RANGE: Float = TOWER_RANGE - 1.5f * Arena.TILE
/**
 * A castle cannon (measured from the cannon, to the edge of the target's hitbox) must reach a Rifleman that stands right in
 * front of the middle of the castle and shoots at it (rounded up to 10). That is further than the Rifleman itself shoots,
 * because the cannons stand to the sides; it also reaches troops that attack the tower on the other side from the inside.
 */
val CASTLE_RANGE: Float = run {
    val r = Footprints.unitRadius(CardType.RIFLEMAN)
    val rifleY = Arena.castleY(0) + Arena.towerHalfH(TowerType.CASTLE) + RIFLEMAN_RANGE + r
    val need = Math.hypot((Arena.CASTLE_X - Arena.cannonX(0)).toDouble(), (rifleY - Arena.cannonY(0)).toDouble()).toFloat() - r
    Math.ceil(need / 10.0).toFloat() * 10f
}
const val TOWER_DAMAGE = 75
const val CASTLE_DAMAGE     = 60
const val TOWER_ATTACK_TICKS = 20       // 1 attack / sec
const val STUCK_TICKS = 10               // a troop that wanted to move but did not get anywhere for this long (0.5 s) ...
const val PUSH_TICKS = 30                // ... shoulders the others aside for this long (1.5 s): its weight counts ...
const val PUSH_BOOST = 2.5f              // ... this many times
const val OVERLAP_TOLERANCE = 3f         // an overlap bigger than this that got worse during a tick sends both troops back to where they stood (GameLogic.keepValid)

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
    /** Unstick: ticks in a row this troop wanted to move but hardly got anywhere (crowded at a bridge, locked in a symmetric push). */
    var stuckTicks: Int = 0
    /** While > 0 this troop counts [PUSH_BOOST] times heavier in collisions (see [Collisions]), so it shoulders others aside; set when it has been stuck for [STUCK_TICKS]. */
    var pushTicks: Int = 0
    /** Flips the side this troop veers to while shoving (see GameLogic.wiggle) when the veer ran into somebody. */
    var wiggleFlip: Boolean = false
    /** The weight in collisions: the class weight ([Footprints.WeightClass]) times a random factor picked at spawn (the hitbox does not change). */
    var mass: Float = Footprints.unitMass(card)
    /** Focus: the target this troop is locked on until it dies, leaves its sight or the troop is stunned (0 / -1 = none). */
    var focusUnit: Int = 0
    var focusTower: Int = -1
    val radius: Float get() = CardDefs[card].radius
    fun toState() = UnitState(id, card, x, y, hp, maxHp, owner, isFlying)
}

data class TowerData(
    val type: TowerType,
    val x: Float,
    val y: Float,
    val maxHp: Int,
    var hp: Int,
    val owner: Int,
) {
    val alive: Boolean get() = hp > 0

    /** One barrel: a tower has one (at its centre), the castle two ([Arena.cannonX]). Focus: the troop it keeps shooting until it dies, leaves the range or the gun is stunned (0 = none). */
    class Gun(val x: Float, val y: Float) { var cooldown = 0; var focusUnit = 0 }
    val guns: List<Gun> = if (type == TowerType.CASTLE) listOf(Gun(Arena.cannonX(0), Arena.cannonY(owner)), Gun(Arena.cannonX(1), Arena.cannonY(owner))) else listOf(Gun(x, y))
    var attackCooldown: Int
        get() = guns.maxOf { it.cooldown }
        set(v) { guns.forEach { it.cooldown = v } }
    var focusUnit: Int
        get() = guns.first().focusUnit
        set(v) { guns.forEach { it.focusUnit = v } }
    /** A castle sleeps until a tower of its side has fallen or it has taken damage (then it stays awake); towers are always awake. */
    var active: Boolean = type != TowerType.CASTLE
    val range:  Float get() = if (type == TowerType.CASTLE) CASTLE_RANGE  else TOWER_RANGE
    val damage: Int   get() = if (type == TowerType.CASTLE) CASTLE_DAMAGE else TOWER_DAMAGE
    /** Distance from ([px], [py]) to this tower's footprint (3 x 3 tiles, the castle 5 x 3); ground troops cannot walk through it. */
    fun distTo(px: Float, py: Float): Float = Arena.distToTower(type, x, y, px, py)
    fun toState() = TowerState(type, x, y, hp, maxHp, owner, alive, active)
}

/** A spell in flight: its damage lands when [ticksLeft] reaches 0. */
class PendingSpell(val owner: Int, val x: Float, val y: Float, val radius: Float, val damage: Int, var ticksLeft: Int, val stunTicks: Int = 0)

/** The random source of a match: unpredictable, unless the `game.seed` system property is set (the test task sets it). */
private fun defaultRandom(): kotlin.random.Random = System.getProperty("game.seed")?.toIntOrNull()?.let { kotlin.random.Random(it) } ?: kotlin.random.Random.Default

class GameState(val rnd: kotlin.random.Random = defaultRandom()) {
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

    /** The hand/queue cycle of each player; null (tests, simulations without a deck) = every card of [decks] is playable at any time. */
    val cycles: Array<CardCycle?> = arrayOfNulls(2)

    /** Gives [player] this deck of 8 in a random order: the first four are the hand, the other four wait in the queue. */
    fun setDeck(player: Int, deck: List<CardType>, rnd: kotlin.random.Random = kotlin.random.Random.Default) {
        decks[player] = deck.toSet()
        cycles[player] = CardCycle(deck, rnd)
    }

    // Cosmetic events produced since the last broadcast; GameRoom drains them after each send.
    val attackEvents = mutableListOf<AttackEvent>()
    val spellEvents  = mutableListOf<SpellEvent>()

    private var _nextId = 0
    fun nextUnitId() = ++_nextId

    init {
        // Tower layout from CLAUDE.md (Y=0 = player 0 side)
        towers += listOf(
            TowerData(TowerType.TOWER, Arena.TOWER_LEFT_X,  Arena.towerY(0), 1400, 1400, owner = 0),
            TowerData(TowerType.CASTLE,     Arena.CASTLE_X,  Arena.castleY(0), 2400, 2400, owner = 0),
            TowerData(TowerType.TOWER, Arena.TOWER_RIGHT_X,  Arena.towerY(0), 1400, 1400, owner = 0),
            TowerData(TowerType.TOWER, Arena.TOWER_LEFT_X, Arena.towerY(1), 1400, 1400, owner = 1),
            TowerData(TowerType.CASTLE,     Arena.CASTLE_X, Arena.castleY(1), 2400, 2400, owner = 1),
            TowerData(TowerType.TOWER, Arena.TOWER_RIGHT_X, Arena.towerY(1), 1400, 1400, owner = 1),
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

/**
 * A player's cards in play: four in the [hand], the rest waiting in the [queue]. Playing a card
 * puts it at the back of the queue and the first queued card takes its slot in the hand.
 */
class CardCycle(deck: List<CardType>, rnd: kotlin.random.Random = kotlin.random.Random.Default) {
    val hand: MutableList<CardType>
    val queue: ArrayDeque<CardType>

    init {
        require(deck.size > HAND_SIZE) { "a deck needs more than $HAND_SIZE cards" }
        val order = deck.shuffled(rnd)
        hand = order.take(HAND_SIZE).toMutableList()
        queue = ArrayDeque(order.drop(HAND_SIZE))
    }

    /** The card that will enter the hand next. */
    val next: CardType get() = queue.first()

    fun canPlay(card: CardType) = card in hand

    /** Plays [card] from the hand; false (and nothing changes) when it is not in the hand. */
    fun play(card: CardType): Boolean {
        val slot = hand.indexOf(card)
        if (slot < 0) return false
        hand[slot] = queue.removeFirst()
        queue.addLast(card)
        return true
    }

    companion object { const val HAND_SIZE = 4 }
}
