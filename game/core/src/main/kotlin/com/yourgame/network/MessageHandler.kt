package com.yourgame.network

import com.yourgame.render.BattleEvents
import com.yourgame.shared.*
import java.util.concurrent.atomic.AtomicReference

object MessageHandler {

    fun handle(msg: ServerMessage, stateRef: AtomicReference<ClientGameState>) {
        val cur = stateRef.get()
        val next = when (msg) {
            is MatchFound -> {
                println("[Network] MATCH_FOUND roomId=${msg.roomId} playerIndex=${msg.playerIndex}")
                cur.copy(phase = Phase.IN_GAME, playerIndex = msg.playerIndex, roomId = msg.roomId, connected = true)
            }
            is GameStateUpdate -> {
                if (msg.tick % 20 == 0) {
                    println("[Network] tick=${msg.tick} timeMs=${msg.timeRemainingMs} elixir=${"%.1f".format(msg.myElixir)} units=${msg.units.size}")
                }
                BattleEvents.attacks.addAll(msg.attacks)
                BattleEvents.spells.addAll(msg.spells)
                cur.copy(lastUpdate = msg, connected = true)
            }
            is GameEnded -> {
                println("[Network] GAME_ENDED winner=${msg.winner} reason=${msg.reason}")
                cur.copy(phase = Phase.GAME_OVER, gameEnded = msg, connected = true)
            }
            is CardPlayRejected -> {
                println("[Network] CARD_PLAY_REJECTED reason=${msg.reason}")
                if (msg.reason == RejectionReason.NOT_ENOUGH_ELIXIR) com.yourgame.ui.UiFeedback.elixirDenied()
                cur
            }
        }
        stateRef.set(next)
    }
}
