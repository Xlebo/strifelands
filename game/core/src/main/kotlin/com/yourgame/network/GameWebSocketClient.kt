package com.yourgame.network

import com.badlogic.gdx.Application
import com.badlogic.gdx.Gdx
import com.yourgame.shared.*
import io.ktor.client.*
import io.ktor.client.plugins.websocket.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.websocket.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.encodeToString
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

object GameWebSocketClient {

    private val _state = AtomicReference(ClientGameState())
    val state: ClientGameState get() = _state.get()

    /**
     * Identifies this player to the server and doubles as the session token for rejoining a running match.
     * On Android it is stored on the device, so it survives restarts. On desktop it is random per launch
     * (two windows on one PC must stay different players); override with -Dplayer.id=<id> to test rejoining.
     */
    val playerId: String by lazy { loadPlayerId() }

    private fun loadPlayerId(): String {
        System.getProperty("player.id")?.takeIf { it.isNotBlank() }?.let { return it }
        val app = Gdx.app ?: return UUID.randomUUID().toString()
        if (app.type != Application.ApplicationType.Android) return UUID.randomUUID().toString()
        val prefs = app.getPreferences("strifelands")
        var id = prefs.getString("playerId", "")
        if (id.isEmpty()) {
            id = UUID.randomUUID().toString()
            prefs.putString("playerId", id)
            prefs.flush()
        }
        return id
    }

    private val httpClient = HttpClient {
        install(WebSockets)
    }

    private val txQueue = Channel<String>(capacity = Channel.UNLIMITED)

    // Set to true when the user explicitly presses PLAY.
    // The connect loop waits on this before sending JOIN_QUEUE, so a second
    // player who hasn't tapped PLAY yet never enters the matchmaking queue.
    private val wantsToQueue = AtomicBoolean(false)
    private val joinSignal   = Channel<Unit>(Channel.CONFLATED)

    /** Dev only (-Presultshot): shows a finished match without a server. */
    fun debugShowResult(ended: GameEnded, playerIndex: Int) { _state.set(ClientGameState(phase = Phase.GAME_OVER, playerIndex = playerIndex, gameEnded = ended)) }

    @Volatile var serverStatus = ServerStatus.CHECKING
        private set

    fun start(serverUrl: String, scope: CoroutineScope) {
        scope.launch { wakeServer(serverUrl) }
        scope.launch { connectLoop(serverUrl) }
    }

    /**
     * Pings GET /health for as long as the client runs. At launch it wakes a sleeping free-tier server while the
     * player is still in the menu; afterwards it keeps watching, so PLAY is only available while the server answers
     * (see [ServerStatus.canPlay]).
     */
    private suspend fun wakeServer(serverUrl: String) {
        val url = try { healthUrlFor(serverUrl) } catch (e: Exception) { serverStatus = ServerStatus.READY; return }
        var downSince = -1L
        while (true) {
            val ok = try {
                withTimeout(20_000L) { httpClient.get(url).status.value in 200..299 }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { false }
            val now = System.currentTimeMillis()
            if (ok) downSince = -1L else if (downSince < 0) downSince = now
            val before = serverStatus
            serverStatus = nextServerStatus(before, ok, if (downSince < 0) 0L else now - downSince)
            if (ok && before != ServerStatus.READY) println("[Network] Server is up ($url)")
            delay(if (serverStatus == ServerStatus.READY) 10_000L else 2_000L)
        }
    }

    /** Call when the user taps PLAY (or PLAY AGAIN). Safe to call before the WebSocket connects. */
    /** What the last PLAY chose; "PLAY AGAIN" reuses it. */
    @Volatile private var join = JoinChoice()
    private data class JoinChoice(val deck: List<CardType>? = null, val mode: GameMode = GameMode.PVP, val bot: BotPersonality? = null)

    /** The deck of the current/last match, for the card tray. */
    val currentDeck: List<CardType> get() = join.deck?.takeIf { Decks.isValid(it) } ?: Decks.DEFAULT

    fun joinQueue(deck: List<CardType>, mode: GameMode, bot: BotPersonality?) {
        join = JoinChoice(deck, mode, bot)
        joinQueue()
    }

    fun joinQueue() {
        if (_state.get().phase == Phase.GAME_OVER) _state.set(ClientGameState(phase = Phase.CONNECTING))
        wantsToQueue.set(true)
        joinSignal.trySend(Unit)
    }

    fun enqueue(msg: ClientMessage) {
        txQueue.trySend(GameJson.encodeToString(msg))
    }

    private suspend fun connectLoop(serverUrl: String) {
        while (true) {
            // Keep the match on screen across a dropped connection; only a fresh start resets the state.
            val cur = _state.get()
            when (cur.phase) {
                Phase.IN_GAME   -> _state.set(cur.copy(connected = false))
                Phase.GAME_OVER -> {}                       // keep the result until the player starts a new game
                else            -> _state.set(ClientGameState(phase = Phase.CONNECTING))
            }
            println("[Network] Connecting to $serverUrl ...")
            try {
                httpClient.webSocket(serverUrl) {
                    val inMatch = _state.get().phase == Phase.IN_GAME

                    // Wait until the user has pressed PLAY before joining the queue. Never wait while in a
                    // match (we must rejoin at once), and never queue on our own after a finished game.
                    if (!inMatch) {
                        if (_state.get().phase == Phase.GAME_OVER) wantsToQueue.set(false)
                        if (!wantsToQueue.get()) joinSignal.receive() else joinSignal.tryReceive()
                        _state.set(ClientGameState(phase = Phase.MATCHMAKING))
                    }
                    while (txQueue.tryReceive().isSuccess) { /* drop plays queued while offline */ }

                    println("[Network] Connected. Sending JOIN_QUEUE playerId=$playerId resume=$inMatch")
                    send(Frame.Text(GameJson.encodeToString<ClientMessage>(JoinQueue(playerId, deck = join.deck, mode = join.mode, bot = join.bot, resume = inMatch))))

                    val senderJob = launch {
                        while (true) send(Frame.Text(txQueue.receive()))
                    }

                    for (frame in incoming) {
                        if (frame !is Frame.Text) continue
                        val text = frame.readText()
                        val msg = try {
                            GameJson.decodeFromString<ServerMessage>(text)
                        } catch (e: Exception) {
                            println("[Network] Unparseable frame: ${e.message}")
                            continue
                        }
                        MessageHandler.handle(msg, _state)
                        if (msg is GameEnded) {
                            wantsToQueue.set(false)
                            // Do not wait for the server to close the socket: behind Render's proxy that takes ~20 s, and PLAY AGAIN
                            // could not start before. Close from our side and reconnect at once.
                            runCatching { close() }
                            break
                        }
                    }

                    senderJob.cancel()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                println("[Network] Connection error: ${e.message}")
            }
            // Flag the loss right away (not after the retry delay) so the UI can show "reconnecting".
            _state.get().let { if (it.phase == Phase.IN_GAME) _state.set(it.copy(connected = false)) }
            // The server closes the socket after every finished match: that is normal, so reconnect at once (PLAY AGAIN
            // then finds an open connection). A dropped connection retries after 1 s in a match, 3 s otherwise. Pressing
            // PLAY / PLAY AGAIN while waiting skips the rest of the delay.
            val retryMs = when (_state.get().phase) { Phase.IN_GAME -> 1_000L; Phase.GAME_OVER -> 150L; else -> 3_000L }
            println("[Network] Disconnected. Reconnecting in ${retryMs} ms...")
            withTimeoutOrNull(retryMs) { joinSignal.receive() }
        }
    }
}
