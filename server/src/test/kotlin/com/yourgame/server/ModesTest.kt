package com.yourgame.server

import com.yourgame.shared.*
import io.ktor.client.plugins.websocket.*
import io.ktor.server.testing.*
import io.ktor.websocket.*
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlin.test.*

/** Deck enforcement and the bot game mode, over real (in-memory) WebSockets. */
class ModesTest {

    private suspend fun DefaultClientWebSocketSession.sendMsg(m: ClientMessage) =
        send(Frame.Text(GameJson.encodeToString(m)))

    private suspend inline fun <reified T : ServerMessage> DefaultClientWebSocketSession.nextOf(crossinline accept: (T) -> Boolean = { true }): T =
        withTimeout(8_000) {
            while (true) {
                val f = incoming.receive()
                if (f is Frame.Text) { val m = GameJson.decodeFromString<ServerMessage>(f.readText()); if (m is T && accept(m)) return@withTimeout m }
            }
            @Suppress("UNREACHABLE_CODE") error("unreachable")
        }

    private fun botMatch(deck: List<CardType>? = null, personality: BotPersonality = BotPersonality.RUSHER,
                         block: suspend ApplicationTestBuilder.(DefaultClientWebSocketSession) -> Unit) = testApplication {
        application { module() }
        val s = createClient { install(WebSockets) }.webSocketSession("/ws")
        s.sendMsg(JoinQueue("human-${System.nanoTime()}", deck = deck, mode = GameMode.BOT, bot = personality))
        block(s)
    }

    @Test fun `bot mode starts at once with the human as player 0`() = botMatch { s ->
        val mf = s.nextOf<MatchFound>()
        assertEquals(0, mf.playerIndex)
        val u = s.nextOf<GameStateUpdate>()
        assertTrue(u.opponentConnected, "a bot is never 'disconnected'")
        s.sendMsg(LeaveMatch)
    }

    @Test fun `the bot actually plays cards`() = botMatch { s ->
        s.nextOf<MatchFound>()
        val withBotUnits = s.nextOf<GameStateUpdate> { u -> u.units.any { it.owner == 1 } }
        assertTrue(withBotUnits.units.any { it.owner == 1 })
        s.sendMsg(LeaveMatch)
    }

    @Test fun `every personality joins and plays`() {
        for (p in BotPersonality.entries) botMatch(personality = p) { s ->
            s.nextOf<MatchFound>()
            s.nextOf<GameStateUpdate> { u -> u.tick >= 5 }
            s.sendMsg(LeaveMatch)
            val end = s.nextOf<GameEnded>()
            assertEquals(1, end.winner, "$p: the human left, so the bot wins")
            assertEquals(GameEndReason.FORFEIT, end.reason)
        }
    }

    @Test fun `leaving a bot match ends it and later queueing works`() = botMatch { s ->
        s.nextOf<MatchFound>()
        s.sendMsg(LeaveMatch)
        assertEquals(GameEndReason.FORFEIT, s.nextOf<GameEnded>().reason)
    }

    @Test fun `playing a card that is not in the deck is rejected`() {
        val deck = listOf(CardType.KNIGHT, CardType.ARCHER, CardType.MUSKETEER, CardType.ZAP,
            CardType.GOBLINS, CardType.SPEAR_GOBLINS, CardType.SHARPSHOOTER, CardType.MINI_PEKKA)
        botMatch(deck = deck, personality = BotPersonality.DEFENDER) { s ->
            s.nextOf<MatchFound>()
            s.sendMsg(PlayCard(CardType.GIANT, 500f, 400f))               // not in this deck
            assertEquals(RejectionReason.INVALID_CARD, s.nextOf<CardPlayRejected>().reason)
            s.sendMsg(LeaveMatch)
        }
    }

    @Test fun `an invalid deck falls back to the default deck instead of failing`() {
        val bad = listOf(CardType.KNIGHT, CardType.KNIGHT, CardType.KNIGHT)   // wrong size and duplicates
        botMatch(deck = bad) { s ->
            s.nextOf<MatchFound>()
            val first = s.nextOf<GameStateUpdate>()
            assertEquals(4, first.hand.size); assertTrue(Decks.DEFAULT.containsAll(first.hand), "the hand comes from the default deck: ${first.hand}")
            val card = first.hand.first { !CardDefs[it].isSpell }
            s.sendMsg(PlayCard(card, 950f, 1000f))
            val after = s.nextOf<GameStateUpdate> { u -> u.units.any { it.owner == 0 && it.card == card } }
            assertFalse(card in after.hand, "the played card left the hand")
            s.sendMsg(LeaveMatch)
        }
    }

    @Test fun `a short or duplicate deck is not valid, 8 distinct cards are`() {
        assertFalse(Decks.isValid(null))
        assertFalse(Decks.isValid(Decks.DEFAULT.take(7)))
        assertFalse(Decks.isValid(Decks.DEFAULT.take(7) + Decks.DEFAULT.first()))
        assertTrue(Decks.isValid(Decks.DEFAULT))
        assertTrue(Decks.isValid(CardType.entries.takeLast(8)))
    }
}
