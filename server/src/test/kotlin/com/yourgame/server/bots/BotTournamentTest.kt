package com.yourgame.server.bots

import kotlin.test.*

/**
 * Round-robin between all bots, both seats, many seeds. Prints a win matrix (run with `-i` to see it)
 * and asserts only coarse sanity, so it can later double as a balance dashboard.
 */
class BotTournamentTest {
    private val seeds = 0 until 40

    private class Tally { var wins = 0; var games = 0; var castleKills = 0 }

    @Test fun `tournament report`() {
        val names = allBots(0).map { it.name }
        val seat = Array(2) { IntArray(2) }            // [seat][0=wins,1=games] over all pairings
        val row = names.associateWith { Tally() }
        val sb = StringBuilder("\nwin rate of ROW (as player 0) vs COLUMN (as player 1), ${seeds.count()} seeds\n")
        sb.append("".padEnd(10)); names.forEach { sb.append(it.padStart(10)) }; sb.append('\n')
        for (a in names.indices) {
            sb.append(names[a].padEnd(10))
            for (b in names.indices) {
                var wins = 0; var castles = 0
                for (seed in seeds) {
                    val r = MatchSimulator.run(allBots(seed)[a], allBots(seed + 1000)[b], seed = seed)
                    if (r.winner == 0) wins++
                    if (r.byCastle) castles++
                    seat[0][1]++; seat[0][0] += if (r.winner == 0) 1 else 0
                }
                sb.append("${100 * wins / seeds.count()}%".padStart(10))
                row[names[a]]!!.castleKills += castles
            }
            sb.append('\n')
        }
        sb.append("player 0 wins overall: ${100 * seat[0][0] / seat[0][1]}%\n")
        sb.append("castle kills per bot as player 0: " + names.joinToString { "$it=${row[it]!!.castleKills}" } + "\n")
        println(sb)
    }

    /** Same strategy on both seats, a little randomness: neither seat may have an edge. */
    @Test fun `mirror matches are fair to both seats`() {
        val makers = mapOf<String, (Int) -> Bot>(
            "chaos" to { ChaosBot(it) },
            "rusher (jittered)" to { RusherBot(it) },
        )
        for ((name, make) in makers) {
            var p0 = 0; var p1 = 0; var draws = 0
            val n = (System.getProperty("mirror.n") ?: "400").toInt()
            for (seed in 0 until n) {
                when (MatchSimulator.run(make(seed), make(seed + 7919), seed = seed).winner) { 0 -> p0++; 1 -> p1++; else -> draws++ }
            }
            println("mirror $name: player0=$p0 player1=$p1 draws=$draws")
            // Binomial noise: with p=0.5 over p0+p1 decided games, 4 sigma is a very safe margin.
            val decided = p0 + p1
            val sigma = kotlin.math.sqrt(decided * 0.25)
            assertTrue(kotlin.math.abs(p0 - decided / 2.0) <= 4 * sigma, "$name: seat bias, player0=$p0 player1=$p1 draws=$draws")
        }
    }
}
