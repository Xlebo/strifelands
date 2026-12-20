package com.yourgame.screen

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.InputAdapter
import com.badlogic.gdx.ScreenAdapter
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.glutils.ShapeRenderer
import com.yourgame.StrifelandsGame
import com.yourgame.audio.SoundManager
import com.yourgame.network.GameWebSocketClient
import com.yourgame.shared.GameEndReason
import com.yourgame.ui.drawCentered
import com.yourgame.ui.setUiScale

/** Result of a match, with PLAY AGAIN (same mode and deck) and MENU (back to the home screen). */
class ResultScreen(private val game: StrifelandsGame) : ScreenAdapter() {

    private val sr = ShapeRenderer()

    private val btnW get() = minOf(Gdx.graphics.width * 0.7f, 300f)
    private val btnH get() = maxOf(56f, Gdx.graphics.height * 0.075f)
    private val btnX get() = Gdx.graphics.width / 2f - btnW / 2f
    private val againY get() = Gdx.graphics.height / 2f - btnH - 40f
    private val menuY get() = againY - btnH - 20f

    private fun inside(fx: Float, fy: Float, y: Float) = fx >= btnX && fx <= btnX + btnW && fy >= y && fy <= y + btnH

    override fun show() {
        val gs = GameWebSocketClient.state
        SoundManager.stinger(if (gs.gameEnded?.winner == gs.playerIndex) "win" else "lose", thenMusic = "menu")   // a draw plays the "lose" stinger
        Gdx.input.inputProcessor = object : InputAdapter() {
            override fun touchDown(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
                val fx = screenX.toFloat()
                val fy = Gdx.graphics.height - screenY.toFloat()
                if (inside(fx, fy, againY) && GameWebSocketClient.serverStatus.canPlay) {
                    SoundManager.sfx("click", 0.8f, 0f)
                    GameWebSocketClient.joinQueue()
                    game.setScreen(MatchmakingScreen(game))
                } else if (inside(fx, fy, menuY)) {
                    SoundManager.sfx("click", 0.8f, 0f)
                    game.setScreen(MenuScreen(game))
                }
                return true
            }
        }
    }

    override fun render(delta: Float) {
        Gdx.gl.glClearColor(0.05f, 0.05f, 0.05f, 1f)
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT)

        val gs = GameWebSocketClient.state
        val w = Gdx.graphics.width.toFloat()
        val h = Gdx.graphics.height.toFloat()

        sr.projectionMatrix = game.camera.combined
        sr.begin(ShapeRenderer.ShapeType.Filled)
        sr.color = Color(0.18f, 0.38f, 0.72f, 1f)
        sr.rect(btnX, againY, btnW, btnH)
        sr.color = Color(0.17f, 0.19f, 0.26f, 1f)
        sr.rect(btnX, menuY, btnW, btnH)
        sr.end()

        game.batch.projectionMatrix = game.camera.combined
        game.batch.begin()
        gs.gameEnded?.let { e ->
            val isWin = e.winner == gs.playerIndex
            val draw = e.reason == GameEndReason.DRAW
            val abandoned = e.winner < 0 && !draw
            game.font.setUiScale(3f)
            game.font.color = if (isWin) Color.YELLOW else if (abandoned || draw) Color.LIGHT_GRAY else Color(1f, 0.3f, 0.3f, 1f)
            game.font.drawCentered(game.batch, if (isWin) "YOU WIN!" else if (draw) "DRAW" else if (abandoned) "MATCH ENDED" else "YOU LOSE", w / 2f, h / 2f + 100f)
            val note = when {
                abandoned -> "The match was lost (server restarted)"
                e.reason == GameEndReason.FORFEIT -> if (isWin) "Opponent left the match" else "You left or lost connection"
                else -> null
            }
            if (note != null) {
                game.font.setUiScale(1.1f)
                game.font.color = Color.WHITE
                game.font.drawCentered(game.batch, note, w / 2f, h / 2f + 40f)
            }
        }
        game.font.setUiScale(1.5f)
        game.font.color = Color.WHITE
        game.font.color = if (GameWebSocketClient.serverStatus.canPlay) Color.WHITE else Color.GRAY
        game.font.drawCentered(game.batch, "PLAY AGAIN", w / 2f, againY + btnH / 2f)
        game.font.color = Color.WHITE
        game.font.drawCentered(game.batch, "MENU", w / 2f, menuY + btnH / 2f)
        game.batch.end()
        System.getProperty("resultshot")?.let { if (++frames == 10) { shot(it); Gdx.app.exit() } }
    }

    private var frames = 0

    private fun shot(path: String) {
        val w = Gdx.graphics.backBufferWidth; val h = Gdx.graphics.backBufferHeight
        val pm = com.badlogic.gdx.graphics.Pixmap(w, h, com.badlogic.gdx.graphics.Pixmap.Format.RGBA8888)
        val px = com.badlogic.gdx.utils.ScreenUtils.getFrameBufferPixels(0, 0, w, h, true)
        com.badlogic.gdx.utils.BufferUtils.copy(px, 0, pm.pixels, px.size)
        com.badlogic.gdx.graphics.PixmapIO.writePNG(Gdx.files.absolute(path), pm)
        pm.dispose()
    }

    override fun hide() {
        Gdx.input.inputProcessor = null
    }

    override fun dispose() = sr.dispose()
}
