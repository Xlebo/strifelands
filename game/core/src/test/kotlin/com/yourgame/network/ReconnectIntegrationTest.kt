package com.yourgame.network

import com.yourgame.server.module
import com.yourgame.shared.*
import io.ktor.client.*
import io.ktor.client.plugins.websocket.*
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import io.ktor.websocket.*
import kotlinx.coroutines.*
import kotlinx.serialization.encodeToString
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Drives the real [GameWebSocketClient] against a real server through a TCP proxy that can cut
 * the connection, like a phone losing Wi-Fi mid-match.
 */
class ReconnectIntegrationTest {

    /** Minimal TCP forwarder whose connections can all be cut at once. */
    private class CuttableProxy(private val targetPort: Int) {
        private val server = ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
        val port get() = server.localPort
        private val open = CopyOnWriteArrayList<Socket>()

        init {
            Thread {
                while (!server.isClosed) {
                    val c = try { server.accept() } catch (e: Exception) { break }
                    val t = Socket("127.0.0.1", targetPort)
                    open += c; open += t
                    pump(c, t); pump(t, c)
                }
            }.apply { isDaemon = true }.start()
        }

        private fun pump(from: Socket, to: Socket) = Thread {
            try { from.getInputStream().copyTo(to.getOutputStream()) } catch (_: Exception) {}
            runCatching { from.close() }; runCatching { to.close() }
        }.apply { isDaemon = true }.start()

        fun cut() { open.forEach { runCatching { it.close() } }; open.clear() }
        fun close() { cut(); runCatching { server.close() } }
    }

    private suspend fun waitFor(what: String, timeoutMs: Long = 15_000, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!cond()) {
            check(System.currentTimeMillis() < deadline) { "timed out waiting for: $what (state=${GameWebSocketClient.state})" }
            delay(20)
        }
    }

    private suspend fun joinAsOpponent(http: HttpClient, port: Int, id: String): DefaultClientWebSocketSession {
        val s = http.webSocketSession("ws://127.0.0.1:$port/ws")
        s.send(Frame.Text(GameJson.encodeToString<ClientMessage>(JoinQueue(id))))
        s.launch { for (f in s.incoming) { /* a real client keeps reading */ } }
        return s
    }

    @Test
    fun `client keeps the match across a dropped connection and can play again afterwards`() {
        // The result is decided when the last assertion has run. Teardown (closing sockets, stopping the server)
        // runs on its own and is not awaited: in CI a ktor websocket session kept the scenario scope open for
        // ever although everything had been asserted. A stuck step still fails the test after 60s.
        val done = CompletableDeferred<Unit>()
        CoroutineScope(Dispatchers.IO).launch {
            try { scenario(done) } catch (e: Throwable) { done.completeExceptionally(e) }
        }
        try { runBlocking { withTimeout(60_000) { done.await() } } }
        catch (e: TimeoutCancellationException) { throw AssertionError("scenario hung; state=${GameWebSocketClient.state}") }
    }

    private suspend fun scenario(done: CompletableDeferred<Unit>) = coroutineScope {
        val serverPort = ServerSocket(0).use { it.localPort }
        val server = embeddedServer(Netty, port = serverPort, module = { module() }).start(wait = false)
        val proxy = CuttableProxy(serverPort)
        val http = HttpClient { install(io.ktor.client.plugins.websocket.WebSockets) }
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            GameWebSocketClient.start("ws://127.0.0.1:${proxy.port}/ws", scope)
            GameWebSocketClient.joinQueue()
            val opponent = joinAsOpponent(http, serverPort, "opponent-1")
            waitFor("first match") { GameWebSocketClient.state.phase == Phase.IN_GAME && GameWebSocketClient.state.lastUpdate != null }

            val before = GameWebSocketClient.state
            val roomId = before.roomId
            val myIndex = before.playerIndex
            val tickAtDrop = before.lastUpdate!!.tick

            // ── network blip ──
            proxy.cut()
            waitFor("client notices the drop") { !GameWebSocketClient.state.connected }
            val during = GameWebSocketClient.state
            assertEquals(Phase.IN_GAME, during.phase, "match must stay on screen while reconnecting")
            assertNotNull(during.lastUpdate, "last known game state must be kept")

            waitFor("client is back in the same match") {
                val s = GameWebSocketClient.state
                s.connected && s.phase == Phase.IN_GAME && (s.lastUpdate?.tick ?: 0) > tickAtDrop
            }
            val after = GameWebSocketClient.state
            assertEquals(roomId, after.roomId)
            assertEquals(myIndex, after.playerIndex)

            // ── opponent leaves: the client wins ──
            opponent.send(Frame.Text(GameJson.encodeToString<ClientMessage>(LeaveMatch)))
            waitFor("game over") { GameWebSocketClient.state.phase == Phase.GAME_OVER }
            val ended = GameWebSocketClient.state.gameEnded!!
            assertEquals(myIndex, ended.winner)
            assertEquals(GameEndReason.FORFEIT, ended.reason)

            // The result stays available (the server closes the socket after the game) and nothing re-queues by itself.
            delay(4_500)
            assertEquals(Phase.GAME_OVER, GameWebSocketClient.state.phase)
            assertNotNull(GameWebSocketClient.state.gameEnded)

            // ── PLAY AGAIN ──
            GameWebSocketClient.joinQueue()
            val opponent2 = joinAsOpponent(http, serverPort, "opponent-2")
            waitFor("second match") { GameWebSocketClient.state.phase == Phase.IN_GAME && GameWebSocketClient.state.lastUpdate != null }
            assertNotEquals(roomId, GameWebSocketClient.state.roomId)
            assertTrue(GameWebSocketClient.state.connected)
            done.complete(Unit)
            opponent2.close()
        } finally {
            scope.cancel(); http.close(); proxy.close(); server.stop(0, 0)
        }
    }
}
