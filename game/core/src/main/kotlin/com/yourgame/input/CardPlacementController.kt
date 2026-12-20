package com.yourgame.input

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.InputAdapter
import com.yourgame.audio.SoundManager
import com.yourgame.network.GameWebSocketClient
import com.yourgame.network.Phase
import com.yourgame.render.ArenaRenderer
import com.yourgame.shared.Arena
import com.yourgame.shared.CardType
import com.yourgame.shared.PlayCard
import com.yourgame.ui.CardHandUI
import com.yourgame.ui.UiFeedback

class CardPlacementController(
    private val ui: CardHandUI,
    private val arena: ArenaRenderer,
) : InputAdapter() {

    var selectedCardIndex: Int? = null
        private set

    /** The card currently selected for placement (null if none). */
    val selectedCard: CardType? get() = selectedCardIndex?.let { ui.cardAt(it) }

    override fun touchDown(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
        val state = GameWebSocketClient.state
        if (state.phase != Phase.IN_GAME || !state.connected) return false   // no plays while the socket is down

        val w = Gdx.graphics.width.toFloat()
        val h = Gdx.graphics.height.toFloat()
        val flippedY = h - screenY   // LibGDX touch Y=0 is top; flip so Y=0 is bottom

        // Card tray tap
        val tapped = ui.hitTest(screenX.toFloat(), flippedY, w)
        if (tapped != null) {
            selectedCardIndex = if (selectedCardIndex == tapped) null else tapped
            SoundManager.sfx("click", 0.7f, 0f)
            return true
        }

        // Arena placement — only if a card is selected
        val sel = selectedCardIndex ?: return false
        val card = ui.cardAt(sel)
        val elixir = state.lastUpdate?.myElixir ?: 0f
        if (elixir < ui.costOf(card)) { UiFeedback.elixirDenied(); return true }  // pre-check; stay selected

        val world = arena.pickWorld(screenX.toFloat(), screenY.toFloat())
        if (world == null || !Arena.inBounds(world.x, world.y)) {
            selectedCardIndex = null
            return false
        }
        val wx = world.x
        val wy = world.y

        val pi = state.playerIndex
        val allowed = if (card == CardType.FIREBALL || card == CardType.ZAP) Arena.isSpellTarget(wx, wy) else Arena.isTroopPlacement(pi, wx, wy)
        if (!allowed) return true   // spells may target either half  // wrong half, stay selected so the player can try again

        GameWebSocketClient.enqueue(PlayCard(card, wx, wy))
        SoundManager.sfx("place")
        selectedCardIndex = null
        return true
    }
}
