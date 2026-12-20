package com.yourgame.server.bots

fun allBots(seed: Int): List<Bot> = listOf(CoachBot(), ChaosBot(seed), RusherBot(), DefenderBot(), MasterBot())
