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
    fun inMyHalf(y: Float) = if (me == 0) y < 900f else y >= 900f

    fun canAfford(card: CardType) = elixir >= CardDefs[card].elixirCost

    /** Y for a troop placed `depth` world units from my back edge, always inside my own half. */
    fun myY(depth: Float) = if (me == 0) 100f + depth else 1700f - depth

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
        return if (CardDefs[card].isSpell) Play(card, x, rnd.nextFloat() * 1800f)
        else Play(card, x, view.myY(rnd.nextFloat() * 650f))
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
    private val LANES = floatArrayOf(200f, 500f, 800f, 500f)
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
        return Play(card, lane, view.myY(if (card in tanks) 600f else 400f))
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
            val x = threat.x.coerceIn(50f, 950f)
            val y = threat.y.coerceIn(if (view.me == 0) 100f else 950f, if (view.me == 0) 850f else 1700f)
            return Play(card, x, y)
        }
        // Nothing to defend: counter push once the elixir bar is full.
        if (view.elixir >= 9f) {
            val tank = firstAffordable(view, CardType.GIANT, CardType.MINI_PEKKA, CardType.KNIGHT) ?: return null
            return Play(tank, 500f, view.myY(500f))
        }
        return null
    }

    private fun dist(ax: Float, ay: Float, bx: Float, by: Float) = hypot(ax - bx, ay - by)
}
