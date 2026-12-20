package com.yourgame.server.bots

import com.yourgame.shared.CardType
import com.yourgame.shared.Decks

/** Never plays. The baseline every other bot must beat (test only). */
class IdleBot : Bot {
    override val name = "idle"
    override val deck: List<CardType> = Decks.DEFAULT
    override fun decide(view: BotView): Play? = null
}

fun allBots(seed: Int): List<Bot> = listOf(IdleBot(), ChaosBot(seed), RusherBot(), DefenderBot())
