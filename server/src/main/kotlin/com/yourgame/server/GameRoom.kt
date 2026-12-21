package com.yourgame.server

import com.yourgame.server.bots.Bot
import com.yourgame.server.bots.BotView
import com.yourgame.shared.*
import io.ktor.server.websocket.*
import io.ktor.websocket.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.encodeToString
import org.slf4j.LoggerFactory
import java.util.UUID
import java.util.concurrent.atomic.AtomicReferenceArray

/**
 * One running match. A player disconnecting does NOT stop the game: their side keeps
 * simulating (elixir regenerates, towers fight) and they get [DISCONNECT_GRACE_MS] to
 * come back via [reattach] before they forfeit.
 */
/** One side of a match: a connected human, or a server-side [bot] (then [session] is null and never changes). */
class Seat(val id: String, val session: DefaultWebSocketServerSession?, val deck: List<CardType>, val bot: Bot? = null)

class GameRoom(
    seats: List<Seat>,
    private val onFinished: (GameRoom, GameEnded) -> Unit = { _, _ -> },
    private val graceMs: Long = DISCONNECT_GRACE_MS,
) {
    init { require(seats.size == 2) }
    val roomId: String = UUID.randomUUID().toString().take(8)
    val playerIds = seats.map { it.id }
    private val bots = seats.map { it.bot }
    private val vsBot = bots.any { it != null }
    private val log = LoggerFactory.getLogger(GameRoom::class.java)
    private val state = GameState().also { s -> seats.forEachIndexed { i, seat -> s.setDeck(i, seat.deck) } }
    private val scope = CoroutineScope(Dispatchers.Default)

    // Current socket per player; null while disconnected.
    private val sessions = AtomicReferenceArray<DefaultWebSocketServerSession?>(2).also {
        it.set(0, seats[0].session); it.set(1, seats[1].session)
    }
    private val tracker = DisconnectTracker(graceMs)
    @Volatile private var endedBy: GameEndReason? = null

    // Card plays arrive from WebSocket coroutines and are drained at the start of each tick.
    private val cardPlays = Channel<Pair<Int, PlayCard>>(capacity = Channel.UNLIMITED)

    // ── Entry points ──────────────────────────────────────────────────────────

    /** Called by each player's handler right after matchmaking; returns when that socket closes. */
    suspend fun run(playerIndex: Int, session: DefaultWebSocketServerSession) {
        // A PvP match starts when the second player arrives; a bot match as soon as its human is here.
        if (playerIndex == 1 || vsBot) {
            sendMatchFound()
            startGameLoop()
        }
        listen(playerIndex, session)
    }

    /** A known player connected again (new socket, possibly while the old one is still half-open). */
    suspend fun reattach(playerId: String, session: DefaultWebSocketServerSession) {
        val p = playerIds.indexOf(playerId)
        if (p < 0) return
        val old = sessions.getAndSet(p, session)
        tracker.markConnected(p)
        log.info("[$roomId] Player $playerId (index $p) reconnected")
        if (old != null && old !== session) {
            runCatching { old.close(CloseReason(CloseReason.Codes.NORMAL, "Replaced by a new connection")) }
        }
        send(p, session, MatchFound(roomId, p))
        listen(p, session)
    }

    private suspend fun listen(playerIndex: Int, session: DefaultWebSocketServerSession) {
        try {
            for (frame in session.incoming) {
                if (frame !is Frame.Text) continue
                val text = frame.readText()
                val msg = try {
                    GameJson.decodeFromString<ClientMessage>(text)
                } catch (e: Exception) {
                    log.warn("[$roomId] Bad message from player $playerIndex: $text")
                    continue
                }
                onClientMessage(playerIndex, msg)
            }
        } finally {
            onDisconnected(playerIndex, session)
        }
    }

    // Ignored when the socket was already replaced by a reconnect.
    private fun onDisconnected(playerIndex: Int, session: DefaultWebSocketServerSession) {
        if (!sessions.compareAndSet(playerIndex, session, null)) return
        if (state.isOver()) return
        tracker.markDisconnected(playerIndex, System.currentTimeMillis())
        log.info("[$roomId] Player ${playerIds[playerIndex]} (index $playerIndex) disconnected; " +
            "${graceMs / 1000}s to return")
    }

    // ── Game loop ─────────────────────────────────────────────────────────────

    private fun startGameLoop() {
        scope.launch {
            var result: GameEnded? = null
            try {
                runLoop()
                result = sendGameEnded()
            } finally {
                withContext(NonCancellable) {
                    closeAll()
                    onFinished(this@GameRoom, result ?: GameEnded(-1, GameEndReason.ABANDONED))
                }
            }
        }
    }

    private suspend fun runLoop() {
        var nextTick = System.currentTimeMillis() + TICK_MS
        while (!state.isOver()) {
            checkForfeit()
            runBots()
            processCardPlays()
            GameLogic.tick(state)
            broadcastState()
            val wait = nextTick - System.currentTimeMillis()
            if (wait > 0) delay(wait)
            nextTick += TICK_MS
        }
    }

    // Bots play through the same queue and validation as humans, and react every BOT_REACTION_TICKS.
    private fun runBots() {
        if (!vsBot || state.tick % BOT_REACTION_TICKS != 0) return
        for (p in 0..1) {
            val play = bots[p]?.decide(BotView.of(state, p)) ?: continue
            cardPlays.trySend(p to PlayCard(play.card, play.x, play.y))
        }
    }

    private fun checkForfeit() {
        val loser = tracker.expired(System.currentTimeMillis())
        if (loser >= 0 && state.winner < 0) forfeit(loser)
    }

    private fun forfeit(loser: Int) {
        log.info("[$roomId] Player ${playerIds[loser]} forfeits")
        endedBy = GameEndReason.FORFEIT   // set before winner: the loop reads winner first
        state.winner = 1 - loser
    }

    // ── Card play processing ──────────────────────────────────────────────────

    // Drains the card play channel at the start of each tick, validating and
    // spawning units. Runs inside the game loop coroutine so state access is safe.
    private suspend fun processCardPlays() {
        while (true) {
            val (playerIndex, play) = cardPlays.tryReceive().getOrNull() ?: break
            when (val r = GameLogic.tryPlay(state, playerIndex, play.card, play.x, play.y)) {
                is CardValidator.Result.Ok ->
                    log.info("[$roomId] Player $playerIndex played ${play.card} at (${play.x}, ${play.y})")
                is CardValidator.Result.Rejected -> sendRejection(playerIndex, r.reason)
            }
        }
    }

    private fun onClientMessage(playerIndex: Int, msg: ClientMessage) {
        when (msg) {
            is PlayCard   -> cardPlays.trySend(playerIndex to msg)
            is LeaveMatch -> if (state.winner < 0) forfeit(playerIndex)
            else          -> {}
        }
    }

    // ── Broadcast helpers ─────────────────────────────────────────────────────

    private suspend fun broadcastState() {
        val towers = state.towerStates()
        val units  = state.unitStates()
        val attacks = state.attackEvents.toList()
        val spells  = state.spellEvents.toList()
        state.attackEvents.clear()
        state.spellEvents.clear()
        val now = System.currentTimeMillis()
        for (p in 0..1) {
            val session = sessions.get(p) ?: continue   // disconnected: the game goes on without them
            send(p, session, GameStateUpdate(
                tick              = state.tick,
                timeRemainingMs   = state.timeRemainingMs,
                myElixir          = state.elixir[p],
                opponentElixir    = state.elixir[1 - p],
                elixirRate        = GameLogic.elixirRate(state),
                overtime          = state.overtime,
                units             = units,
                towers            = towers,
                attacks           = attacks,
                spells            = spells,
                opponentConnected = tracker.isConnected(1 - p),
                opponentGraceMs   = tracker.graceLeftMs(1 - p, now),
                hand              = state.cycles[p]?.hand?.toList() ?: emptyList(),
                nextCard          = state.cycles[p]?.next,
            ))
        }
    }

    // A failed send means the socket is dead even if its close has not been noticed yet.
    private suspend fun send(p: Int, session: DefaultWebSocketServerSession, msg: ServerMessage) {
        try {
            // A stalled client must never block the game loop (and with it the other player).
            withTimeout(SEND_TIMEOUT_MS) { session.send(GameJson.encodeToString<ServerMessage>(msg)) }
        } catch (e: TimeoutCancellationException) {
            log.warn("[$roomId] Player ${playerIds[p]} is not reading; dropping their connection")
            onDisconnected(p, session)
            runCatching { session.close(CloseReason(CloseReason.Codes.TRY_AGAIN_LATER, "Too slow")) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onDisconnected(p, session)
        }
    }

    private suspend fun sendMatchFound() {
        for (p in 0..1) sessions.get(p)?.let { send(p, it, MatchFound(roomId, p)) }
        log.info("[$roomId] MATCH_FOUND sent to both players")
    }

    private suspend fun sendGameEnded(): GameEnded {
        val decided = if (state.winner >= 0) state.winner else state.timerWinner()
        val (winner, reason) = when {
            decided == DRAW -> -1 to GameEndReason.DRAW
            state.winner >= 0 -> decided to (endedBy ?: GameEndReason.CASTLE_DESTROYED)
            else -> decided to GameEndReason.TIMER_EXPIRED
        }
        log.info("[$roomId] Game over — winner=$winner reason=$reason")
        val ended = GameEnded(winner, reason)
        for (p in 0..1) sessions.get(p)?.let { send(p, it, ended) }
        return ended
    }

    private suspend fun sendRejection(playerIndex: Int, reason: RejectionReason) {
        sessions.get(playerIndex)?.let { send(playerIndex, it, CardPlayRejected(reason)) }
    }

    private suspend fun closeAll() {
        val reason = CloseReason(CloseReason.Codes.NORMAL, "Game over")
        for (p in 0..1) sessions.get(p)?.let { runCatching { it.close(reason) } }
    }

    companion object {
        /** How long a disconnected player may take to come back before forfeiting. */
        const val DISCONNECT_GRACE_MS = 30_000L
        private const val SEND_TIMEOUT_MS = 2_000L
        private const val BOT_REACTION_TICKS = 10
    }
}
