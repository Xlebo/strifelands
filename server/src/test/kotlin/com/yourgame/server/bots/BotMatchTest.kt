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
            val r = MatchSimulator.run(allBots(seed)[a], allBots(seed + 1000)[b])
            assertTrue(r.violations.isEmpty(), "${names[a]} vs ${names[b]} seed $seed: ${r.violations.take(5)}")
            assertTrue(r.ticks <= 4_800 + 1, "${names[a]} vs ${names[b]} seed $seed ran ${r.ticks} ticks")
        }
    }

    @Test fun `matches are deterministic for a given seed`() {
        repeat(5) { seed ->
            val a = MatchSimulator.run(ChaosBot(seed), ChaosBot(seed + 1))
            val b = MatchSimulator.run(ChaosBot(seed), ChaosBot(seed + 1))
            assertEquals(a.winner, b.winner); assertEquals(a.ticks, b.ticks)
            assertContentEquals(a.plays, b.plays); assertContentEquals(a.towersAlive, b.towersAlive)
        }
    }

    @Test fun `bots never make illegal plays`() {
        // They check affordability and place legally, so the server must not reject anything they send.
        for (seed in seeds) for (bot in listOf(RusherBot(), DefenderBot(), ChaosBot(seed))) {
            val r = MatchSimulator.run(bot, ChaosBot(seed))
            assertEquals(0, r.rejected[RejectionReason.INVALID_PLACEMENT] ?: 0, "${bot.name} seed $seed placed illegally")
            assertEquals(0, r.rejected[RejectionReason.INVALID_CARD] ?: 0)
        }
    }

    @Test fun `an active bot beats the idle bot from either side`() {
        for (maker in listOf({ RusherBot() as Bot }, { DefenderBot() as Bot }, { MasterBot() as Bot })) for (seed in seeds) {
            val asP0 = MatchSimulator.run(maker(), CoachBot())
            val asP1 = MatchSimulator.run(CoachBot(), maker())
            assertEquals(0, asP0.winner, "${maker().name} as player 0 should beat the coach (seed $seed)")
            assertEquals(1, asP1.winner, "${maker().name} as player 1 should beat the coach (seed $seed)")
        }
    }

    @Test fun `coach against coach plays regular time plus overtime and ends in a draw`() {
        val r = MatchSimulator.run(CoachBot(), CoachBot())
        assertFalse(r.byKing)
        assertEquals(3_600 + 1_200, r.ticks)      // 3 min + 1 min overtime at 20 ticks/s
        assertEquals(DRAW, r.winner)
    }

    @Test fun `the master beats every other bot from either seat`() {
        for (other in listOf({ RusherBot() as Bot }, { DefenderBot() as Bot })) {
            val asP0 = MatchSimulator.run(MasterBot(), other()); val asP1 = MatchSimulator.run(other(), MasterBot())
            assertEquals(0, asP0.winner, "master as player 0 vs ${other().name}")
            assertEquals(1, asP1.winner, "master as player 1 vs ${other().name}")
        }
        var wins = 0; var games = 0
        for (seed in seeds) {
            if (MatchSimulator.run(MasterBot(), ChaosBot(seed)).winner == 0) wins++
            if (MatchSimulator.run(ChaosBot(seed), MasterBot()).winner == 1) wins++
            games += 2
        }
        assertTrue(wins >= games * 0.9, "master won only $wins of $games against chaos")
    }

    @Test fun `the coach never plays and a bot match against it is won by whoever plays`() {
        val r = MatchSimulator.run(CoachBot(), MasterBot())
        assertEquals(0, r.plays[0]); assertEquals(1, r.winner)
    }
}
