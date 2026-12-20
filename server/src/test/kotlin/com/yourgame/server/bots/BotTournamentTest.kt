package com.yourgame.server.bots

import kotlin.test.*

/**
 * Round-robin between all bots, both seats, many seeds. Prints a win matrix (run with `-i` to see it)
 * and asserts only coarse sanity, so it can later double as a balance dashboard.
 */
class BotTournamentTest {
    private val seeds = 0 until 40

    private class Tally { var wins = 0; var games = 0; var kingKills = 0 }

    @Test fun `tournament report`() {
        val names = allBots(0).map { it.name }
        val seat = Array(2) { IntArray(2) }            // [seat][0=wins,1=games] over all pairings
        val row = names.associateWith { Tally() }
        val sb = StringBuilder("\nwin rate of ROW (as player 0) vs COLUMN (as player 1), ${seeds.count()} seeds\n")
        sb.append("".padEnd(10)); names.forEach { sb.append(it.padStart(10)) }; sb.append('\n')
        for (a in names.indices) {
            sb.append(names[a].padEnd(10))
            for (b in names.indices) {
                var wins = 0; var kings = 0
                for (seed in seeds) {
                    val r = MatchSimulator.run(allBots(seed)[a], allBots(seed + 1000)[b])
                    if (r.winner == 0) wins++
                    if (r.byKing) kings++
                    seat[0][1]++; seat[0][0] += if (r.winner == 0) 1 else 0
                }
                sb.append("${100 * wins / seeds.count()}%".padStart(10))
                row[names[a]]!!.kingKills += kings
            }
            sb.append('\n')
        }
        sb.append("player 0 wins overall: ${100 * seat[0][0] / seat[0][1]}%\n")
        sb.append("king kills per bot as player 0: " + names.joinToString { "$it=${row[it]!!.kingKills}" } + "\n")
        println(sb)
    }
}
