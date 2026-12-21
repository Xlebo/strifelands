package com.yourgame.screen

import com.badlogic.gdx.Gdx
import com.yourgame.ui.setUiScale
import com.yourgame.ui.drawCentered
import com.badlogic.gdx.ScreenAdapter
import com.badlogic.gdx.graphics.GL20
import com.yourgame.StrifelandsGame
import com.yourgame.audio.SoundManager
import com.yourgame.input.CardPlacementController
import com.yourgame.network.GameWebSocketClient
import com.yourgame.network.Phase
import com.yourgame.render.ArenaRenderer
import com.yourgame.ui.CardHandUI

class GameScreen(private val game: StrifelandsGame) : ScreenAdapter() {

    private val arena = ArenaRenderer()
    private val cardUI = CardHandUI(game.font, GameWebSocketClient.currentDeck)
    private val timer = com.yourgame.ui.MatchTimerUI(game.font)
    private val timerSr = com.badlogic.gdx.graphics.glutils.ShapeRenderer()
    private val controller = CardPlacementController(cardUI, arena)

    override fun show() {
        SoundManager.playMusic("battle")
        doResize(Gdx.graphics.width, Gdx.graphics.height)
        Gdx.input.inputProcessor = controller
    }

    override fun resize(width: Int, height: Int) {
        doResize(width, height)
    }

    private fun doResize(w: Int, h: Int) {
        cardUI.resize(w.toFloat(), h.toFloat())
        timer.resize(w.toFloat(), h.toFloat())
        arena.resize(w, h, cardUI.trayH)
    }

    override fun render(delta: Float) {
        val gs = GameWebSocketClient.state
        if (gs.phase == Phase.GAME_OVER) {
            game.setScreen(ResultScreen(game))
            return
        }

        Gdx.gl.glClearColor(0.05f, 0.05f, 0.05f, 1f)
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT)

        cardUI.update(gs.lastUpdate?.hand ?: emptyList(), gs.lastUpdate?.nextCard)
        val elixir = gs.lastUpdate?.myElixir ?: 0f
        val sel = controller.selectedCardIndex
        val w = Gdx.graphics.width.toFloat()
        val h = Gdx.graphics.height.toFloat()

        arena.render(gs, game.camera.combined, delta)
        if (sel != null) {
            val spell = controller.selectedCard?.let { com.yourgame.shared.Footprints.isSpell(it) } ?: false
            arena.renderSelectionOverlay(gs.playerIndex, game.camera.combined, spell, gs.lastUpdate?.towers ?: emptyList())
            controller.preview?.let { arena.renderPlacementPreview(it, game.camera.combined, gs.playerIndex) }
        }
        cardUI.renderShapes(game.camera.combined, w, elixir, sel)

        gs.lastUpdate?.let { timer.drawShapes(game.camera.combined, timerSr, it) }
        game.batch.projectionMatrix = game.camera.combined
        game.batch.begin()
        game.font.color = com.badlogic.gdx.graphics.Color.WHITE
        game.font.setUiScale(1.5f)
        gs.lastUpdate?.let { timer.drawText(game.batch, it) }
        cardUI.drawGlyphs(game.batch, w, elixir, sel)
        gs.lastUpdate?.let { arena.drawElixirText(game.batch, game.font, it.myElixir, it.elixirRate) }
        val banner = when {
            !gs.connected -> "Connection lost - reconnecting..."
            gs.lastUpdate?.opponentConnected == false ->
                "Opponent disconnected (${((gs.lastUpdate?.opponentGraceMs ?: 0L) + 999) / 1000}s to return)"
            else -> null
        }
        if (banner != null) {
            game.font.setUiScale(1.2f)
            game.font.color = com.badlogic.gdx.graphics.Color.ORANGE
            game.font.drawCentered(game.batch, banner, w / 2f, h * 0.62f)
        }
        game.batch.end()
    }

    override fun hide() {
        Gdx.input.inputProcessor = null
    }

    override fun dispose() {
        timerSr.dispose()
        arena.dispose()
        cardUI.dispose()
    }
}
