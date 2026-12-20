package com.yourgame.server.bots

import com.yourgame.server.CardDefs
import com.yourgame.server.GameState
import com.yourgame.shared.*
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

    /** y of the front line a player defends: units on my half are "in my territory". */
    fun inMyHalf(y: Float) = if (me == 0) y < 900f else y >= 900f

    companion object {
        fun of(state: GameState, me: Int) = BotView(
            me, state.elixir[me], state.timeRemainingMs, state.unitStates(), state.towerStates(),
        )
        fun of(update: GameStateUpdate, me: Int) = BotView(
            me, update.myElixir, update.timeRemainingMs, update.units, update.towers,
        )
    }
}

data class Play(val card: CardType, val x: Float, val y: Float)

/** A deliberately simple player. Asked at a fixed interval ("reaction time") for at most one play. */
interface Bot {
    val name: String
    fun decide(view: BotView): Play?
}

private fun BotView.cost(card: CardType) = CardDefs[card].elixirCost
private fun BotView.canAfford(card: CardType) = elixir >= cost(card)

/** Y for a troop placed `depth` world units behind the front, always inside my own half. */
private fun BotView.myY(depth: Float) = if (me == 0) 100f + depth else 1700f - depth

/** Never plays. The baseline every other bot must beat. */
class IdleBot : Bot {
    override val name = "idle"
    override fun decide(view: BotView): Play? = null
}

/** Plays a random affordable card at a random legal spot, now and then. Good for shaking out crashes. */
class RandomBot(seed: Int) : Bot {
    override val name = "random"
    private val rnd = Random(seed)
    override fun decide(view: BotView): Play? {
        if (rnd.nextFloat() > 0.35f) return null
        val card = CardType.entries.filter { view.canAfford(it) }.randomOrNull(rnd) ?: return null
        val x = rnd.nextFloat() * 900f + 50f
        return if (card == CardType.FIREBALL) Play(card, x, rnd.nextFloat() * 1800f)
        else Play(card, x, view.myY(rnd.nextFloat() * 650f))
    }
}

/** Spends elixir as soon as it can on a Giant with escorts, pushing down alternating lanes. */
class RusherBot(jitterSeed: Int? = null) : Bot {
    override val name = "rusher"
    /** With a seed the bot sometimes hesitates, so mirror matches are not frame-identical. */
    private val rnd = jitterSeed?.let { Random(it) }
    private var step = 0
    private val order = listOf(CardType.GIANT, CardType.MUSKETEER, CardType.KNIGHT, CardType.BARBARIANS, CardType.ARCHER)
    override fun decide(view: BotView): Play? {
        if (rnd != null && rnd.nextFloat() < 0.25f) return null
        val card = order[step % order.size]
        if (!view.canAfford(card)) return null
        val lane = if ((step / order.size) % 2 == 0) 200f else 800f
        val depth = if (card == CardType.GIANT || card == CardType.KNIGHT || card == CardType.BARBARIANS) 600f else 400f
        step++
        return Play(card, lane, view.myY(depth))
    }
}

/**
 * Waits for the enemy to come over, answers with troops next to the threatened tower and
 * fireballs clusters of enemy troops that are on the enemy's own side (never near its own units).
 */
class DefenderBot : Bot {
    override val name = "defender"
    override fun decide(view: BotView): Play? {
        // Spell: three or more enemy units close together, nowhere near my own units.
        if (view.canAfford(CardType.FIREBALL)) {
            val target = view.enemyUnits.firstOrNull { c ->
                view.enemyUnits.count { dist(it, c) < 250f } >= 3 && view.myUnits.none { dist(it, c) < 450f }
            }
            if (target != null) return Play(CardType.FIREBALL, target.x, target.y)
        }
        val threat = view.enemyUnits.filter { view.inMyHalf(it.y) }.minByOrNull { u ->
            view.towers.filter { it.owner == view.me && it.alive }.minOfOrNull { dist(u, it) } ?: Float.MAX_VALUE
        }
        if (threat != null) {
            val card = listOf(CardType.MINI_PEKKA, CardType.KNIGHT, CardType.MUSKETEER, CardType.BARBARIANS, CardType.ARCHER)
                .firstOrNull { view.canAfford(it) } ?: return null
            val x = threat.x.coerceIn(50f, 950f)
            val y = threat.y.coerceIn(if (view.me == 0) 100f else 950f, if (view.me == 0) 850f else 1700f)
            return Play(card, x, y)
        }
        // Nothing to defend: build up a counter push once the elixir bar is full.
        if (view.elixir >= 9f) return Play(CardType.GIANT, 500f, view.myY(500f))
        return null
    }

    private fun dist(a: UnitState, b: UnitState) = kotlin.math.hypot(a.x - b.x, a.y - b.y)
    private fun dist(a: UnitState, b: TowerState) = kotlin.math.hypot(a.x - b.x, a.y - b.y)
}

fun allBots(seed: Int): List<Bot> = listOf(IdleBot(), RandomBot(seed), RusherBot(), DefenderBot())
