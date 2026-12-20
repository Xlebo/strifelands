package com.yourgame.server.bots

import com.yourgame.server.CardDefs
import com.yourgame.server.GameState
import com.yourgame.shared.*
import kotlin.math.hypot
import kotlin.random.Random

/** What a player can see: exactly the data of a GAME_STATE_UPDATE, so bots work in-process and over a socket. */
data class BotView(
    val me: Int,
    val elixir: Float,
    val timeRemainingMs: Long,
    val units: List<UnitState>,
    val towers: List<TowerState>,
) {
    val enemy get() = 1 - me
    val myUnits get() = units.filter { it.owner == me }
    val enemyUnits get() = units.filter { it.owner == enemy }
    val myTowers get() = towers.filter { it.owner == me && it.alive }
    val enemyTowers get() = towers.filter { it.owner == enemy && it.alive }

    /** Units on my half of the arena are "in my territory". */
    fun inMyHalf(y: Float) = if (me == 0) y < Arena.RIVER_MID else y >= Arena.RIVER_MID

    fun canAfford(card: CardType) = elixir >= CardDefs[card].elixirCost

    /** Y for a troop placed `depth` world units from my back edge, always inside my own half. */
    fun myY(depth: Float) = if (me == 0) 100f + depth else Arena.kingY(1) - depth

    private fun blocked(x: Float, y: Float) = towers.any {
        it.alive && hypot(x - it.x, y - it.y) < (if (it.type == TowerType.KING) Arena.KING_RADIUS else Arena.PRINCESS_RADIUS)
    }

    /** A troop play on the tile nearest to ([x], [y]) that is legal: whole tile, on my bank, not under a tower. */
    fun troop(card: CardType, x: Float, y: Float): Play {
        val (cx, cy) = Arena.snapTroop(me, x, y)
        val f = if (me == 0) 1f else -1f   // towards the river
        val tries = listOf(0f to 0f, 0f to 100f, 0f to -100f, 100f to 0f, -100f to 0f, 100f to 100f, -100f to 100f, 100f to -100f, -100f to -100f, 0f to 200f, 0f to -200f)
        for ((dx, rawDy) in tries) {
            val dy = rawDy * f
            val (px, py) = Arena.snapTroop(me, cx + dx, cy + dy)
            if (!blocked(px, py)) return Play(card, px, py)
        }
        return Play(card, cx, cy)
    }

    companion object {
        fun of(state: GameState, me: Int) = BotView(me, state.elixir[me], state.timeRemainingMs, state.unitStates(), state.towerStates())
        fun of(update: GameStateUpdate, me: Int) = BotView(me, update.myElixir, update.timeRemainingMs, update.units, update.towers)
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
    }
}

private fun Bot.firstAffordable(view: BotView, vararg preferred: CardType): CardType? =
    preferred.firstOrNull { it in deck && view.canAfford(it) }

/** Plays a random affordable card from a random deck at a random legal spot, now and then. Unpredictable. */
class ChaosBot(seed: Int) : Bot {
    override val name = "chaos"
    private val rnd = Random(seed)
    override val deck: List<CardType> = CardType.entries.shuffled(rnd).take(Decks.SIZE)
    override fun decide(view: BotView): Play? {
        if (rnd.nextFloat() > 0.35f) return null
        val card = deck.filter { view.canAfford(it) }.randomOrNull(rnd) ?: return null
        val x = rnd.nextFloat() * 900f + 50f
        return if (CardDefs[card].isSpell) Play(card, x, rnd.nextFloat() * (Arena.MAX_Y - Arena.MIN_Y) + Arena.MIN_Y)
        else view.troop(card, rnd.nextFloat() * 1200f - 100f, view.myY(rnd.nextFloat() * 650f))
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
    private val LANES = floatArrayOf(150f, 450f, 850f, 550f)
    private val tanks = setOf(CardType.GIANT, CardType.KNIGHT, CardType.BARBARIANS, CardType.MINI_PEKKA)

    override fun decide(view: BotView): Play? {
        if (rnd != null && rnd.nextFloat() < 0.25f) return null
        // Finish off a damaged enemy tower with a fireball.
        if (view.canAfford(CardType.FIREBALL)) {
            view.enemyTowers.firstOrNull { it.hp <= CardDefs[CardType.FIREBALL].damage }?.let {
                return Play(CardType.FIREBALL, it.x, it.y)
            }
        }
        val card = order[step % order.size]
        if (!view.canAfford(card)) return null
        val lane = LANES[(step / order.size) % LANES.size]
        step++
        return view.troop(card, lane, view.myY(if (card in tanks) 650f else 450f))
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
            if (spell !in deck || !view.canAfford(spell)) continue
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
            val tank = firstAffordable(view, CardType.GIANT, CardType.MINI_PEKKA, CardType.KNIGHT) ?: return null
            return view.troop(tank, 450f, view.myY(450f))
        }
        return null
    }

    private fun dist(ax: Float, ay: Float, bx: Float, by: Float) = hypot(ax - bx, ay - by)
}
