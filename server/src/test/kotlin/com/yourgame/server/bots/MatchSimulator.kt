package com.yourgame.server.bots

import com.yourgame.server.*
import com.yourgame.shared.Arena
import com.yourgame.shared.RejectionReason

data class MatchResult(
    val winner: Int,                              // 0, 1 or DRAW
    val byCastle: Boolean,
    val ticks: Int,
    val plays: IntArray,                          // accepted plays per player
    val rejected: Map<RejectionReason, Int>,
    val towersAlive: IntArray,
    val violations: List<String>,                 // broken invariants (empty = clean)
)

/**
 * Plays a whole match in-process, as fast as the CPU allows: the same tick loop and play validation
 * as GameRoom, with the bots asked every [reactionTicks] ticks (10 = every half second).
 */
object MatchSimulator {
    private const val MAX_TICKS = 5_000          // 3 min + 1 min overtime is 4800 ticks; anything beyond means the loop never ended

    fun run(bot0: Bot, bot1: Bot, reactionTicks: Int = 10, checkInvariants: Boolean = true, seed: Int = 0): MatchResult {
        val state = GameState(kotlin.random.Random(seed * 7919 + 13))   // the weights of the troops are random per match
        val bots = arrayOf(bot0, bot1)
        val plays = IntArray(2)
        val rejected = mutableMapOf<RejectionReason, Int>()
        val violations = mutableListOf<String>()
        for (p in 0..1) state.setDeck(p, bots[p].deck, kotlin.random.Random(seed * 2 + p))   // the hand order is random per match

        while (!state.isOver() && state.tick < MAX_TICKS) {
            if (state.tick % reactionTicks == 0) {
                for (p in 0..1) {
                    val play = bots[p].decide(BotView.of(state, p)) ?: continue
                    when (val r = GameLogic.tryPlay(state, p, play.card, play.x, play.y)) {
                        is CardValidator.Result.Ok -> plays[p]++
                        is CardValidator.Result.Rejected -> rejected.merge(r.reason, 1, Int::plus)
                    }
                }
            }
            GameLogic.tick(state)
            state.attackEvents.clear(); state.spellEvents.clear()   // GameRoom drains these after each broadcast
            if (checkInvariants && violations.size < 20) violations += invariantViolations(state)
        }
        if (!state.isOver()) violations += "match did not finish within $MAX_TICKS ticks"

        val byCastle = state.winner >= 0
        return MatchResult(
            winner = if (byCastle) state.winner else state.timerWinner(),   // 0, 1 or DRAW
            byCastle = byCastle,
            ticks = state.tick,
            plays = plays,
            rejected = rejected,
            towersAlive = IntArray(2) { p -> state.towers.count { it.owner == p && it.alive } },
            violations = violations,
        )
    }

    private fun invariantViolations(s: GameState): List<String> {
        val v = mutableListOf<String>()
        val t = s.tick
        for (p in 0..1) if (s.elixir[p] < 0f || s.elixir[p] > MAX_ELIXIR + 1e-3f) v += "t$t: elixir[$p]=${s.elixir[p]} out of 0..$MAX_ELIXIR"
        val ids = HashSet<Int>()
        for (u in s.units) {
            if (!ids.add(u.id)) v += "t$t: duplicate unit id ${u.id}"
            if (u.hp <= 0) v += "t$t: dead unit ${u.id} (${u.card}) left in the list"
            if (u.hp > u.maxHp) v += "t$t: unit ${u.id} hp ${u.hp} > max ${u.maxHp}"
            if (u.x.isNaN() || u.y.isNaN()) v += "t$t: unit ${u.id} has NaN position"
            else if (!Arena.inBounds(u.x, u.y)) v += "t$t: unit ${u.id} (${u.card}) left the arena at (${u.x}, ${u.y})"
            else if (!u.isFlying && Arena.side(u.y) == Arena.ON_RIVER && !Arena.onBridge(u.x, 1f)) v += "t$t: ground unit ${u.id} (${u.card}) is in the river at (${u.x}, ${u.y})"
        }
        for (tw in s.towers) if (tw.hp < 0 || tw.hp > tw.maxHp) v += "t$t: tower ${tw.type}/${tw.owner} hp ${tw.hp} out of 0..${tw.maxHp}"
        return v
    }
}
