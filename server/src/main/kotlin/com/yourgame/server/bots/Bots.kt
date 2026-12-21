package com.yourgame.server.bots

import com.yourgame.server.CardDefs
import com.yourgame.server.GameState
import com.yourgame.server.CASTLE_RANGE
import com.yourgame.server.TOWER_RANGE
import com.yourgame.shared.*
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random

/** What a player can see: exactly the data of a GAME_STATE_UPDATE, so bots work in-process and over a socket. */
data class BotView(
    val me: Int,
    val elixir: Float,
    val timeRemainingMs: Long,
    val units: List<UnitState>,
    val towers: List<TowerState>,
    /** The four cards that can be played now (empty = unknown, e.g. an old server: then every card of the bot's deck counts). */
    val hand: List<CardType> = emptyList(),
) {
    val enemy get() = 1 - me
    val myUnits get() = units.filter { it.owner == me }
    val enemyUnits get() = units.filter { it.owner == enemy }
    val myTowers get() = towers.filter { it.owner == me && it.alive }
    val enemyTowers get() = towers.filter { it.owner == enemy && it.alive }

    /** Units on my half of the arena are "in my territory". */
    fun inMyHalf(y: Float) = if (me == 0) y < Arena.RIVER_MID else y >= Arena.RIVER_MID

    fun canAfford(card: CardType) = elixir >= CardDefs[card].elixirCost

    /** Y of the centre of the tile `depth` world units (rounded to whole tiles) in front of my back edge, mirrored for both seats. */
    fun myY(depth: Float): Float { val d = Math.round(depth / Arena.TILE) * Arena.TILE; return if (me == 0) Arena.MIN_Y + Arena.TILE / 2 + d else Arena.MAX_Y - Arena.TILE / 2 - d }

    private fun blocked(x: Float, y: Float) = Arena.underTower(x, y, towers)

    /** A troop play on the tile nearest to ([x], [y]) that is legal: whole tile, on my bank, not under a tower. */
    fun troop(card: CardType, x: Float, y: Float): Play {
        val (px, py) = Arena.suggestTroopTile(me, x, y, towers, 500f) ?: Arena.snapTroop(me, x, y)
        return Play(card, px, py)
    }

    companion object {
        fun of(state: GameState, me: Int) = BotView(me, state.elixir[me], state.timeRemainingMs, state.unitStates(), state.towerStates(), state.cycles[me]?.hand?.toList() ?: emptyList())
        fun of(update: GameStateUpdate, me: Int) = BotView(me, update.myElixir, update.timeRemainingMs, update.units, update.towers, update.hand)
    }
}

data class Play(val card: CardType, val x: Float, val y: Float)

/**
 * A simple player with its own deck. Asked at a fixed interval ("reaction time") for at most one play.
 * It must only play cards from [deck]; the server rejects anything else.
 */
interface Bot {
    val name: String
    val deck: List<CardType>
    fun decide(view: BotView): Play?
}

object BotFactory {
    fun create(personality: BotPersonality, seed: Int = Random.nextInt()): Bot = when (personality) {
        BotPersonality.RUSHER   -> RusherBot()
        BotPersonality.DEFENDER -> DefenderBot()
        BotPersonality.CHAOS    -> ChaosBot(seed)
        BotPersonality.COACH    -> CoachBot()
        BotPersonality.MASTER   -> MasterBot()
    }
}

/** A card the bot may play right now: in its deck, in the current hand (when the hand is known) and affordable. */
private fun Bot.canPlay(view: BotView, card: CardType): Boolean = card in deck && (view.hand.isEmpty() || card in view.hand) && view.canAfford(card)

/** With the bar about to overflow: the dearest troop in the hand (so the hand keeps cycling even when the wanted card is not in it). */
private fun Bot.overflowTroop(view: BotView): CardType? =
    if (view.elixir < 9.5f) null else deck.filter { canPlay(view, it) && !CardDefs[it].isSpell }.maxByOrNull { CardDefs[it].elixirCost }

private fun Bot.firstAffordable(view: BotView, vararg preferred: CardType): CardType? =
    preferred.firstOrNull { canPlay(view, it) }

/** Plays a random affordable card from a random deck at a random legal spot, now and then. Unpredictable. */
class ChaosBot(seed: Int) : Bot {
    override val name = "chaos"
    private val rnd = Random(seed)
    override val deck: List<CardType> = CardType.entries.shuffled(rnd).take(Decks.SIZE)
    override fun decide(view: BotView): Play? {
        if (rnd.nextFloat() > 0.35f) return null
        val card = deck.filter { canPlay(view, it) }.randomOrNull(rnd) ?: return null
        val x = rnd.nextFloat() * 1800f + 50f
        return if (CardDefs[card].isSpell) Play(card, x, rnd.nextFloat() * (Arena.MAX_Y - Arena.MIN_Y) + Arena.MIN_Y)
        else view.troop(card, rnd.nextFloat() * 1900f, view.myY(rnd.nextFloat() * 1100f))
    }
}

/** Spends elixir as soon as it can: tanks with escorts down alternating lanes, fireballs weak towers. */
class RusherBot(jitterSeed: Int? = null) : Bot {
    override val name = "rusher"
    override val deck = listOf(
        CardType.GIANT, CardType.BARBARIANS, CardType.MINI_PEKKA, CardType.KNIGHT,
        CardType.MUSKETEER, CardType.MINIONS, CardType.GOBLINS, CardType.FIREBALL,
    )
    /** With a seed the bot sometimes hesitates, so mirror matches are not frame-identical (used by tests). */
    private val rnd = jitterSeed?.let { Random(it) }
    private var step = 0
    private val order = listOf(CardType.GIANT, CardType.MUSKETEER, CardType.KNIGHT, CardType.BARBARIANS, CardType.GOBLINS, CardType.MINI_PEKKA, CardType.MINIONS)
    // tile centres, mirror-symmetric about the middle of the field (so both seats play the same lanes)
    private val LANES = floatArrayOf(350f, 850f, 1550f, 1050f)
    private val tanks = setOf(CardType.GIANT, CardType.KNIGHT, CardType.BARBARIANS, CardType.MINI_PEKKA)

    override fun decide(view: BotView): Play? {
        if (rnd != null && rnd.nextFloat() < 0.25f) return null
        // Finish off a damaged enemy tower with a fireball.
        if (canPlay(view, CardType.FIREBALL)) {
            view.enemyTowers.firstOrNull { it.hp <= CardDefs[CardType.FIREBALL].damage }?.let {
                return Play(CardType.FIREBALL, it.x, it.y)
            }
        }
        // The next card of its rotation that is in the hand (waits for the elixir if it is too expensive right now).
        val card = (0 until order.size).map { order[(step + it) % order.size] }.firstOrNull { view.hand.isEmpty() || it in view.hand } ?: return null
        if (!view.canAfford(card)) return null
        val lane = LANES[(step / order.size) % LANES.size]
        step++
        return view.troop(card, lane, view.myY(if (card in tanks) 1000f else 850f))
    }
}

/**
 * Waits for the enemy to come over, answers with troops next to the threatened tower, zaps/fireballs
 * clusters of enemy troops, and builds a counter push once the elixir bar is full.
 */
class DefenderBot : Bot {
    override val name = "defender"
    override val deck = listOf(
        CardType.KNIGHT, CardType.ARCHER, CardType.MUSKETEER, CardType.SHARPSHOOTER,
        CardType.MINI_PEKKA, CardType.SPEAR_GOBLINS, CardType.ZAP, CardType.FIREBALL,
    )

    override fun decide(view: BotView): Play? {
        // Spells on clusters of three or more enemy units.
        for (spell in listOf(CardType.ZAP, CardType.FIREBALL)) {
            if (!canPlay(view, spell)) continue
            val r = CardDefs[spell].aoeRadius * 0.7f
            val target = view.enemyUnits.firstOrNull { c -> view.enemyUnits.count { dist(it.x, it.y, c.x, c.y) < r } >= 3 }
            if (target != null) return Play(spell, target.x, target.y)
        }
        val threat = view.enemyUnits.filter { view.inMyHalf(it.y) }.minByOrNull { u ->
            view.myTowers.minOfOrNull { dist(u.x, u.y, it.x, it.y) } ?: Float.MAX_VALUE
        }
        if (threat != null) {
            val card = firstAffordable(view, CardType.MINI_PEKKA, CardType.KNIGHT, CardType.SHARPSHOOTER,
                CardType.MUSKETEER, CardType.BARBARIANS, CardType.SPEAR_GOBLINS, CardType.ARCHER, CardType.GOBLINS) ?: return null
            val ys = Arena.placementYRange(view.me)
            return view.troop(card, threat.x, threat.y.coerceIn(ys.start, ys.endInclusive))
        }
        // Nothing to defend: counter push once the elixir bar is full.
        if (view.elixir >= 9f) {
            val tank = firstAffordable(view, CardType.GIANT, CardType.MINI_PEKKA, CardType.KNIGHT) ?: overflowTroop(view) ?: return null
            return view.troop(tank, 850f, view.myY(850f))
        }
        return null
    }

    private fun dist(ax: Float, ay: Float, bx: Float, by: Float) = hypot(ax - bx, ay - by)
}

/** Away from keyboard: never plays a card. A sparring partner for practising (the towers still shoot back). */
class CoachBot : Bot {
    override val name = "coach"
    override val deck: List<CardType> = Decks.DEFAULT
    override fun decide(view: BotView): Play? = null
}

/**
 * The strongest opponent. It plays like a careful human with perfect information:
 *  - never wastes elixir: defends only as much as the threat needs and lets its own troops finish the job;
 *  - spells only where they trade well (cluster value above the cost, or a tower it can finish);
 *  - answers every threat from behind its own tower with the fitting counter (air: Minions/Sharpshooter, ground: Mini PEKKA/Knight);
 *  - attacks only with a full bar: a Giant in the lane of the weakest enemy tower, shooters behind it, then more support.
 */
class MasterBot : Bot {
    override val name = "master"
    override val deck = listOf(
        CardType.GIANT, CardType.MINI_PEKKA, CardType.KNIGHT, CardType.SHARPSHOOTER,
        CardType.MUSKETEER, CardType.MINIONS, CardType.ZAP, CardType.FIREBALL,
    )

    private var pushLane = Arena.TOWER_LEFT_X
    private var lastSpellMs = Long.MAX_VALUE

    private fun value(u: UnitState): Float = CardDefs[u.card].elixirCost.toFloat() / Footprints.spawnCount(u.card) * (u.hp.toFloat() / u.maxHp).coerceAtLeast(0.3f)
    private fun dist(ax: Float, ay: Float, bx: Float, by: Float) = hypot(ax - bx, ay - by)

    override fun decide(view: BotView): Play? {
        val enemies = view.enemyUnits
        // 1. Finish a tower with a fireball.
        if (canPlay(view, CardType.FIREBALL)) {
            view.enemyTowers.filter { it.hp <= CardDefs[CardType.FIREBALL].damage && (it.type == TowerType.TOWER || view.enemyTowers.size == 1) }
                .minByOrNull { it.hp }?.let { return Play(CardType.FIREBALL, it.x, it.y) }
        }
        // 2. Spells where they trade well: what the spell kills counts in full, what it only hurts or stuns counts a little.
        if (lastSpellMs - view.timeRemainingMs > 1_500L || lastSpellMs < view.timeRemainingMs) {
            for ((spell, minValue) in listOf(CardType.FIREBALL to 5.5f, CardType.ZAP to 3.2f)) {
                if (!canPlay(view, spell)) continue
                val r = Footprints.spellRadius(spell) * 0.8f
                val dmg = CardDefs[spell].damage
                fun worth(c: UnitState): Float = enemies.filter { dist(it.x, it.y, c.x, c.y) < r }
                    .sumOf { (if (it.hp <= dmg) value(it) else value(it) * 0.3f).toDouble() }.toFloat()
                val best = enemies.maxByOrNull { worth(it) } ?: continue
                if (worth(best) >= minValue && enemies.count { dist(it.x, it.y, best.x, best.y) < r } >= 2) {
                    lastSpellMs = view.timeRemainingMs
                    return Play(spell, best.x, best.y)
                }
            }
        }
        // 3. Defence: the most dangerous enemy group on my side, or about to reach it.
        val ys = Arena.placementYRange(view.me)
        val danger = enemies.filter { view.inMyHalf(it.y) }
        if (danger.isNotEmpty()) {
            val lead = danger.minByOrNull { u -> view.myTowers.minOfOrNull { dist(u.x, u.y, it.x, it.y) } ?: 0f }!!
            val group = danger.filter { dist(it.x, it.y, lead.x, lead.y) < 400f }
            val threat = group.sumOf { value(it).toDouble() }.toFloat()
            val mine = view.myUnits.filter { dist(it.x, it.y, lead.x, lead.y) < 450f }.sumOf { value(it).toDouble() }.toFloat()
            val towerHelp = if (view.myTowers.any { it.alive && it.active && (if (it.type == TowerType.CASTLE) (0..1).any { g -> dist(Arena.cannonX(g), it.y, lead.x, lead.y) < CASTLE_RANGE } else dist(it.x, it.y, lead.x, lead.y) < TOWER_RANGE) }) 2.5f else 0f   // a tower in range does part of the work
            val held = mine + towerHelp
            if (held < threat * 0.9f) {
                val air = group.count { it.isFlying }
                val tanky = group.any { it.card == CardType.GIANT }
                val order = when {
                    air * 2 > group.size -> listOf(CardType.MINIONS, CardType.SHARPSHOOTER, CardType.MUSKETEER)
                    tanky -> listOf(CardType.MINI_PEKKA, CardType.SHARPSHOOTER, CardType.MUSKETEER, CardType.KNIGHT)
                    threat >= 6f -> listOf(CardType.MINI_PEKKA, CardType.KNIGHT, CardType.SHARPSHOOTER, CardType.MUSKETEER)
                    else -> listOf(CardType.KNIGHT, CardType.MUSKETEER, CardType.MINI_PEKKA, CardType.MINIONS)
                }
                val card = firstAffordable(view, *order.toTypedArray())
                if (card != null) {
                    // ranged units stand back, melee units meet the enemy in front of the tower
                    val back = if (card == CardType.KNIGHT || card == CardType.MINI_PEKKA) 100f else 250f
                    // stand between the enemy and my tower, but no further forward than the defence line (so my tower helps)
                    val line = view.myY(1000f)
                    val py = if (view.me == 0) minOf(lead.y - back, line) else maxOf(lead.y + back, line)
                    return view.troop(card, lead.x, py.coerceIn(ys.start, ys.endInclusive))
                }
            }
            if (held >= threat * 0.9f && view.elixir < 9f) return null    // our troops have it covered: save elixir
        }
        // 4. Attack with a full bar. Support a pushing troop of mine first, otherwise start a new push.
        val pusher = view.myUnits.filter { it.card == CardType.GIANT || it.card == CardType.MINI_PEKKA || it.card == CardType.KNIGHT }
            .filter { view.inMyHalf(it.y) }.maxByOrNull { if (view.me == 0) it.y else -it.y }
        if (pusher != null && view.elixir >= 4f) {
            val sup = firstAffordable(view, CardType.SHARPSHOOTER, CardType.MUSKETEER, CardType.MINIONS)
            if (sup != null && view.myUnits.count { it.card == sup } < 2) {
                val py = if (view.me == 0) pusher.y - 200f else pusher.y + 200f
                return view.troop(sup, pusher.x, py.coerceIn(ys.start, ys.endInclusive))
            }
        }
        if (view.elixir >= 6.0f && canPlay(view, CardType.GIANT) && view.myUnits.none { it.card == CardType.GIANT }) {
            val target = view.enemyTowers.filter { it.type == TowerType.TOWER }.minByOrNull { it.hp }
            pushLane = if (target != null && target.x > Arena.CENTER_BRIDGE_X) Arena.TOWER_RIGHT_X else Arena.TOWER_LEFT_X
            return view.troop(CardType.GIANT, pushLane, view.myY(1000f))
        }
        // Nothing else to do and the bar is full: chip the weakest enemy tower with a fireball (it cannot be defended).
        if (view.elixir >= 9f && canPlay(view, CardType.FIREBALL)) {
            view.enemyTowers.filter { it.type == TowerType.TOWER }.minByOrNull { it.hp }?.let { return Play(CardType.FIREBALL, it.x, it.y) }
        }
        overflowTroop(view)?.let { return view.troop(it, pushLane, view.myY(1000f)) }
        return null
    }
}
