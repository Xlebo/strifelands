package com.yourgame.server

import com.yourgame.server.bots.BotFactory
import com.yourgame.shared.*
import io.ktor.server.websocket.*
import io.ktor.websocket.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import org.slf4j.LoggerFactory
import java.util.concurrent.ConcurrentHashMap

object MatchmakingService {
    private val log = LoggerFactory.getLogger(MatchmakingService::class.java)

    private data class WaitingPlayer(
        val playerId: String,
        val deck: List<CardType>,
        val session: DefaultWebSocketServerSession,
        val matched: CompletableDeferred<Pair<Int, GameRoom>>,
    )

    private data class Finished(val result: GameEnded, val at: Long)

    private const val RESULT_KEEP_MS = 10 * 60_000L

    /** How long a disconnected player may take to return; tests shorten it. */
    @Volatile internal var graceMs = GameRoom.DISCONNECT_GRACE_MS

    private val mutex = Mutex()
    private var waiting: WaitingPlayer? = null

    /** playerId -> the running match they belong to (also while they are disconnected). */
    private val activeRooms = ConcurrentHashMap<String, GameRoom>()
    /** Result of recently finished matches, so a player who was offline at the end still learns it. */
    private val finished = ConcurrentHashMap<String, Finished>()

    /**
     * Handles JOIN_QUEUE. A player that already has a running match is put back into it
     * (the playerId acts as the session token); otherwise they join the matchmaking queue.
     */
    suspend fun join(playerId: String, session: DefaultWebSocketServerSession, request: JoinQueue) {
        val resume = request.resume
        activeRooms[playerId]?.let { room ->
            room.reattach(playerId, session)
            return
        }
        if (resume) {
            // The client believes it is mid-match but the room is gone: tell it how it ended.
            val result = finished[playerId]?.result ?: GameEnded(-1, GameEndReason.ABANDONED)
            log.info("Player $playerId resumed a finished match: $result")
            runCatching {
                session.send(GameJson.encodeToString<ServerMessage>(result))
                session.close(CloseReason(CloseReason.Codes.NORMAL, "Match over"))
            }
            return
        }
        finished.remove(playerId)
        // An invalid or missing deck (older clients) falls back to the original 8 cards instead of failing the join.
        val deck = request.deck?.takeIf { Decks.isValid(it) } ?: Decks.DEFAULT
        when (request.mode) {
            GameMode.PVP -> enqueue(playerId, deck, session)
            GameMode.BOT -> startBotMatch(playerId, deck, session, request.bot ?: BotPersonality.entries.random())
        }
    }

    private suspend fun startBotMatch(playerId: String, deck: List<CardType>, session: DefaultWebSocketServerSession, personality: BotPersonality) {
        val bot = BotFactory.create(personality)
        val room = GameRoom(
            listOf(Seat(playerId, session, deck), Seat("bot:${personality.name.lowercase()}", null, bot.deck, bot)),
            ::roomFinished, graceMs,
        )
        activeRooms[playerId] = room
        log.info("Bot match: $playerId vs ${bot.name} → room ${room.roomId}")
        room.run(0, session)
    }

    private suspend fun enqueue(playerId: String, deck: List<CardType>, session: DefaultWebSocketServerSession) {
        log.info("Player $playerId joined queue")
        val myDeferred = CompletableDeferred<Pair<Int, GameRoom>>()
        val me = WaitingPlayer(playerId, deck, session, myDeferred)

        mutex.withLock {
            val w = waiting
            when {
                w == null -> {
                    waiting = me
                    log.info("Player $playerId is waiting for an opponent")
                }
                w.playerId == playerId -> {
                    // Same player on a new socket (the old one is dead): keep their place in the queue.
                    w.matched.cancel()
                    waiting = me
                }
                else -> {
                    waiting = null
                    val room = GameRoom(
                        listOf(Seat(w.playerId, w.session, w.deck), Seat(playerId, session, deck)), ::roomFinished, graceMs,
                    )
                    activeRooms[w.playerId] = room
                    activeRooms[playerId] = room
                    log.info("Match found: ${w.playerId} vs $playerId → room ${room.roomId}")
                    w.matched.complete(Pair(0, room))
                    myDeferred.complete(Pair(1, room))
                }
            }
        }

        try {
            val (playerIndex, room) = coroutineScope {
                // Do not hand a dead socket to a later opponent: leave the queue when it closes.
                val watcher = launch {
                    runCatching { session.closeReason.await() }
                    myDeferred.cancel()
                }
                try { myDeferred.await() } finally { watcher.cancel() }
            }
            room.run(playerIndex, session)
        } finally {
            withContext(NonCancellable) {
                mutex.withLock { if (waiting === me) waiting = null }
            }
        }
    }

    private fun roomFinished(room: GameRoom, result: GameEnded) {
        val now = System.currentTimeMillis()
        finished.values.removeIf { now - it.at > RESULT_KEEP_MS }
        for (id in room.playerIds) {
            if (id.startsWith("bot:")) continue
            activeRooms.remove(id, room)
            finished[id] = Finished(result, now)
        }
        log.info("Room ${room.roomId} finished: $result")
    }
}
