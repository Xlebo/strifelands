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
        for (maker in listOf({ RusherBot() as Bot }, { DefenderBot() as Bot })) for (seed in seeds) {
            val asP0 = MatchSimulator.run(maker(), IdleBot())
            val asP1 = MatchSimulator.run(IdleBot(), maker())
            assertEquals(0, asP0.winner, "${maker().name} as player 0 should beat idle (seed $seed)")
            assertEquals(1, asP1.winner, "${maker().name} as player 1 should beat idle (seed $seed)")
        }
    }

    @Test fun `idle against idle plays regular time plus overtime and ends in a draw`() {
        val r = MatchSimulator.run(IdleBot(), IdleBot())
        assertFalse(r.byKing)
        assertEquals(3_600 + 1_200, r.ticks)      // 3 min + 1 min overtime at 20 ticks/s
        assertEquals(DRAW, r.winner)
    }
}
