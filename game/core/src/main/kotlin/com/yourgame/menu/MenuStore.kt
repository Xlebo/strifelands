package com.yourgame.menu

import com.badlogic.gdx.Gdx

/** Loads and saves [MenuChoices] in the same LibGDX preferences file as the player id. */
object MenuStore {
    private const val FILE = "clash-royale-mvp"

    fun load(): MenuChoices {
        val p = Gdx.app.getPreferences(FILE)
        return MenuChoices(
            deck = DeckModel.decode(p.getString("deck", "")),
            mode = MenuChoices.parseMode(p.getString("mode", "")),
            bot = MenuChoices.parseBot(p.getString("bot", "")),
        )
    }

    fun save(c: MenuChoices) {
        val p = Gdx.app.getPreferences(FILE)
        p.putString("deck", c.deck.encode())
        p.putString("mode", c.mode.name)
        p.putString("bot", c.bot.name)
        p.flush()
    }
}
