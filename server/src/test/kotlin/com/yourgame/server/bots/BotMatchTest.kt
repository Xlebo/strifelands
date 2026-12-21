package com.yourgame.server.bots

import com.yourgame.server.DRAW
import com.yourgame.shared.RejectionReason
import kotlin.test.*

/** Full 3-minute matches between simple bots, simulated in-process (milliseconds each). */
class BotMatchTest {
    private val seeds = 0 until 25

    @Test fun `every pairing finishes without breaking an invariant`() {
        val names = allBots(0).map { it.name }
        for (a in names.indices) for (b in names.indices) for (seed in seeds) {
            val r = MatchSimulator.run(allBots(seed)[a], allBots(seed + 1000)[b], seed = seed)
            assertTrue(r.violations.isEmpty(), "${names[a]} vs ${names[b]} seed $seed: ${r.violations.take(5)}")
            assertTrue(r.ticks <= 4_800 + 1, "${names[a]} vs ${names[b]} seed $seed ran ${r.ticks} ticks")
        }
    }

    @Test fun `matches are deterministic for a given seed`() {
        repeat(5) { seed ->
            val a = MatchSimulator.run(ChaosBot(seed), ChaosBot(seed + 1), seed = seed)
            val b = MatchSimulator.run(ChaosBot(seed), ChaosBot(seed + 1), seed = seed)
            assertEquals(a.winner, b.winner); assertEquals(a.ticks, b.ticks)
            assertContentEquals(a.plays, b.plays); assertContentEquals(a.towersAlive, b.towersAlive)
        }
    }

    @Test fun `bots never make illegal plays`() {
        // They check affordability and place legally, so the server must not reject anything they send.
        for (seed in seeds) for (bot in listOf(RusherBot(), DefenderBot(), ChaosBot(seed))) {
            val r = MatchSimulator.run(bot, ChaosBot(seed), seed = seed)
            assertEquals(0, r.rejected[RejectionReason.INVALID_PLACEMENT] ?: 0, "${bot.name} seed $seed placed illegally")
            assertEquals(0, r.rejected[RejectionReason.INVALID_CARD] ?: 0)
        }
    }

    @Test fun `an active bot beats the idle bot from either side`() {
        for (maker in listOf({ RusherBot() as Bot }, { DefenderBot() as Bot }, { MasterBot() as Bot })) for (seed in seeds) {
            val asP0 = MatchSimulator.run(maker(), CoachBot(), seed = seed)
            val asP1 = MatchSimulator.run(CoachBot(), maker(), seed = seed)
            assertEquals(0, asP0.winner, "${maker().name} as player 0 should beat the coach (seed $seed)")
            assertEquals(1, asP1.winner, "${maker().name} as player 1 should beat the coach (seed $seed)")
        }
    }

    @Test fun `coach against coach plays regular time plus overtime and ends in a draw`() {
        val r = MatchSimulator.run(CoachBot(), CoachBot())
        assertFalse(r.byCastle)
        assertEquals(3_600 + 1_200, r.ticks)      // 3 min + 1 min overtime at 20 ticks/s
        assertEquals(DRAW, r.winner)
    }

    @Test fun `the master beats every other bot from either seat`() {
        // The hand order is random per match, so this is a statistic: clearly more wins than losses against every bot, in both seats.
        val others = listOf<Pair<String, (Int) -> Bot>>("rusher" to { RusherBot(it) }, "defender" to { DefenderBot() }, "chaos" to { ChaosBot(it) })
        for ((name, make) in others) for (seat in 0..1) {
            var wins = 0; var losses = 0
            for (seed in 0 until 30) {
                val r = if (seat == 0) MatchSimulator.run(MasterBot(), make(seed), seed = seed) else MatchSimulator.run(make(seed), MasterBot(), seed = seed)
                if (r.winner == seat) wins++ else if (r.winner == 1 - seat) losses++
            }
            assertTrue(wins >= 15 && wins >= losses * 1.3, "master as player $seat vs $name: $wins wins, $losses losses of 30")
        }
    }

    @Test fun `the coach never plays and a bot match against it is won by whoever plays`() {
        val r = MatchSimulator.run(CoachBot(), MasterBot(), seed = 1)
        assertEquals(0, r.plays[0]); assertEquals(1, r.winner)
    }
}
