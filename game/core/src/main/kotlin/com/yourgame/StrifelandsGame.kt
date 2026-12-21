package com.yourgame

import com.badlogic.gdx.Game
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Screen
import com.badlogic.gdx.graphics.OrthographicCamera
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.SpriteBatch
import com.yourgame.network.GameWebSocketClient
import com.yourgame.screen.MenuScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel

class StrifelandsGame(
    private val serverUrl: String = "wss://strifelands-dev.onrender.com/ws",
    private val preview: Boolean = false,   // dev: scripted battle, no server (see ModelPreviewScreen)
) : Game() {

    lateinit var batch: SpriteBatch
    lateinit var font: BitmapFont
    lateinit var camera: OrthographicCamera
    private val scope = CoroutineScope(Dispatchers.IO)

    override fun create() {
        batch = SpriteBatch()
        font = com.yourgame.ui.UiFont.load()
        camera = OrthographicCamera()
        resize(Gdx.graphics.width, Gdx.graphics.height)
        val cardArtDir = System.getProperty("cardart")
        if (cardArtDir != null) {
            setScreen(com.yourgame.screen.CardArtScreen(this, cardArtDir))
        } else if (System.getProperty("resultshot") != null) {
            GameWebSocketClient.debugShowResult(com.yourgame.shared.GameEnded(0, com.yourgame.shared.GameEndReason.CASTLE_DESTROYED), 0)
            setScreen(com.yourgame.screen.ResultScreen(this))
        } else if (preview) {
            setScreen(com.yourgame.screen.ModelPreviewScreen(this))
        } else {
            GameWebSocketClient.start(serverUrl, scope)
            setScreen(MenuScreen(this))
        }
    }

    override fun resize(width: Int, height: Int) {
        camera.setToOrtho(false, width.toFloat(), height.toFloat())
        camera.update()
        super.resize(width, height)
    }

    // Dispose the departing screen automatically so each screen can clean up its GL resources.
    override fun setScreen(screen: Screen?) {
        val old = this.screen
        super.setScreen(screen)
        old?.dispose()
    }

    override fun dispose() {
        screen?.dispose()
        batch.dispose()
        font.dispose()
        com.yourgame.audio.SoundManager.dispose()
        scope.cancel()
    }
}
