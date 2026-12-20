package com.yourgame.server

import com.yourgame.shared.*
import io.ktor.client.plugins.websocket.*
import io.ktor.server.testing.*
import io.ktor.websocket.*
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlin.test.*

/** End-to-end tests over real (in-memory) WebSockets: disconnects must not freeze the match. */
class ReconnectTest {

    private suspend fun DefaultClientWebSocketSession.sendMsg(m: ClientMessage) =
        send(Frame.Text(GameJson.encodeToString(m)))

    private suspend fun DefaultClientWebSocketSession.next(): ServerMessage = withTimeout(5_000) {
        while (true) {
            val f = incoming.receive()
            if (f is Frame.Text) return@withTimeout GameJson.decodeFromString<ServerMessage>(f.readText())
        }
        @Suppress("UNREACHABLE_CODE") error("unreachable")
    }

    private suspend inline fun <reified T : ServerMessage> DefaultClientWebSocketSession.nextOf(
        crossinline accept: (T) -> Boolean = { true },
    ): T {
        while (true) { val m = next(); if (m is T && accept(m)) return m }
    }

    private fun matchTest(block: suspend ApplicationTestBuilder.(a: DefaultClientWebSocketSession, b: DefaultClientWebSocketSession, ids: Pair<String, String>, aIndex: Int) -> Unit) =
        testApplication {
            application { module() }
            val client = createClient { install(WebSockets) }
            val tag = System.nanoTime().toString()
            val ids = "pa-$tag" to "pb-$tag"
            val a = client.webSocketSession("/ws"); a.sendMsg(JoinQueue(ids.first))
            val b = client.webSocketSession("/ws"); b.sendMsg(JoinQueue(ids.second))
            // Both JOIN_QUEUEs race on the server, so either of them may become player 0.
            val aIndex = a.nextOf<MatchFound>().playerIndex
            assertEquals(1 - aIndex, b.nextOf<MatchFound>().playerIndex)
            block(a, b, ids, aIndex)
        }

    @Test fun `game keeps running for the remaining player after an opponent disconnects`() = matchTest { a, b, _, aIndex ->
        b.close()
        val t0 = a.nextOf<GameStateUpdate>().tick
        val u = a.nextOf<GameStateUpdate> { !it.opponentConnected }
        assertTrue(u.tick >= t0)
        assertTrue(u.opponentGraceMs in 1..GameRoom.DISCONNECT_GRACE_MS)
        val later = a.nextOf<GameStateUpdate>()
        assertTrue(later.tick > u.tick, "ticks must keep advancing")
        a.sendMsg(LeaveMatch)
    }

    @Test fun `a disconnected player can rejoin the same match`() = matchTest { a, b, ids, aIndex ->
        b.close()
        a.nextOf<GameStateUpdate> { !it.opponentConnected }

        val client = createClient { install(WebSockets) }
        val b2 = client.webSocketSession("/ws")
        b2.sendMsg(JoinQueue(ids.second, resume = true))
        val mf = b2.nextOf<MatchFound>()
        assertEquals(1 - aIndex, mf.playerIndex)
        assertTrue(mf.roomId.isNotEmpty())
        b2.nextOf<GameStateUpdate>()
        a.nextOf<GameStateUpdate> { it.opponentConnected }
        a.sendMsg(LeaveMatch)
    }

    @Test fun `leaving the match forfeits to the opponent`() = matchTest { a, b, _, aIndex ->
        b.sendMsg(LeaveMatch)
        val end = a.nextOf<GameEnded>()
        assertEquals(aIndex, end.winner)
        assertEquals(GameEndReason.FORFEIT, end.reason)
    }

    @Test fun `staying away longer than the grace period forfeits`() {
        MatchmakingService.graceMs = 1_000
        try {
            matchTest { a, b, _, aIndex ->
                b.close()
                val end = a.nextOf<GameEnded>()
                assertEquals(aIndex, end.winner)
                assertEquals(GameEndReason.FORFEIT, end.reason)
            }
        } finally { MatchmakingService.graceMs = GameRoom.DISCONNECT_GRACE_MS }
    }

    @Test fun `resuming a finished match reports its result instead of queueing`() = matchTest { a, b, ids, aIndex ->
        a.sendMsg(LeaveMatch)                    // a forfeits -> b wins
        assertEquals(1 - aIndex, b.nextOf<GameEnded>().winner)
        val client = createClient { install(WebSockets) }
        val s = client.webSocketSession("/ws")
        s.sendMsg(JoinQueue(ids.first, resume = true))
        val end = s.nextOf<GameEnded>()
        assertEquals(1 - aIndex, end.winner)
        assertEquals(GameEndReason.FORFEIT, end.reason)
    }

    @Test fun `resuming an unknown match reports it as abandoned`() = testApplication {
        application { module() }
        val s = createClient { install(WebSockets) }.webSocketSession("/ws")
        s.sendMsg(JoinQueue("nobody-${System.nanoTime()}", resume = true))
        assertEquals(GameEnded(-1, GameEndReason.ABANDONED), s.nextOf<GameEnded>())
    }
}
