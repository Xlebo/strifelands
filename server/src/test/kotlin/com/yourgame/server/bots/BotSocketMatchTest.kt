package com.yourgame.server.bots

import com.yourgame.server.module
import com.yourgame.shared.*
import io.ktor.client.plugins.websocket.*
import io.ktor.server.testing.*
import io.ktor.websocket.*
import kotlinx.coroutines.*
import kotlinx.serialization.encodeToString
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

/** Two bots play each other through the real WebSocket endpoint, in real time, for a few seconds. */
class BotSocketMatchTest {

    private class Report {
        val updates = AtomicInteger(); val plays = AtomicInteger(); val rejections = AtomicInteger()
        @Volatile var maxUnits = 0
        @Volatile var lastTick = 0
        @Volatile var ended: GameEnded? = null
        @Volatile var playerIndex = -1
    }

    /** Joins the queue, then feeds every N-th state update to the bot and sends its plays. */
    private suspend fun runBot(session: DefaultClientWebSocketSession, id: String, bot: Bot, report: Report, durationMs: Long) {
        session.send(Frame.Text(GameJson.encodeToString<ClientMessage>(JoinQueue(id, deck = bot.deck))))
        val deadline = System.currentTimeMillis() + durationMs
        while (System.currentTimeMillis() < deadline && report.ended == null) {
            val frame = withTimeoutOrNull(2_000) { session.incoming.receive() } ?: continue
            if (frame !is Frame.Text) continue
            when (val msg = GameJson.decodeFromString<ServerMessage>(frame.readText())) {
                is MatchFound -> report.playerIndex = msg.playerIndex
                is GameStateUpdate -> {
                    report.updates.incrementAndGet(); report.lastTick = msg.tick
                    report.maxUnits = maxOf(report.maxUnits, msg.units.size)
                    if (msg.tick % 10 == 0) bot.decide(BotView.of(msg, report.playerIndex))?.let {
                        report.plays.incrementAndGet()
                        session.send(Frame.Text(GameJson.encodeToString<ClientMessage>(PlayCard(it.card, it.x, it.y))))
                    }
                }
                is CardPlayRejected -> report.rejections.incrementAndGet()
                is GameEnded -> report.ended = msg
            }
        }
    }

    @Test fun `two bots can play each other over real sockets`() = testApplication {
        application { module() }
        val client = createClient { install(WebSockets) }
        val tag = System.nanoTime()
        val r0 = Report(); val r1 = Report()
        val s0 = client.webSocketSession("/ws"); val s1 = client.webSocketSession("/ws")

        withContext(Dispatchers.Default) {
            val a = async { runBot(s0, "bot-a-$tag", RusherBot(), r0, 6_000) }
            val b = async { runBot(s1, "bot-b-$tag", DefenderBot(), r1, 6_000) }
            a.await(); b.await()
        }

        assertEquals(setOf(0, 1), setOf(r0.playerIndex, r1.playerIndex), "both seats must be filled")
        assertTrue(r0.updates.get() > 60 && r1.updates.get() > 60, "~20 updates/s expected: ${r0.updates} / ${r1.updates}")
        assertTrue(r0.plays.get() + r1.plays.get() >= 1, "bots should have played cards: ${r0.plays} / ${r1.plays}")
        assertTrue(r0.maxUnits > 0 && r1.maxUnits > 0, "played cards must show up as units on both clients")
        assertEquals(0, r0.rejections.get() + r1.rejections.get(), "legal bots must not be rejected")
        assertEquals(r0.lastTick / 100, r1.lastTick / 100, "both clients must see (roughly) the same tick")
        s0.close(); s1.close()
    }
}
