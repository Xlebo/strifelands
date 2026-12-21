package com.yourgame.input

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.InputAdapter
import com.yourgame.audio.SoundManager
import com.yourgame.network.GameWebSocketClient
import com.yourgame.network.Phase
import com.yourgame.render.ArenaRenderer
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

    /** The draft under the pointer while a card is selected (null when the pointer is over the tray or off the field). */
    var preview: PlacementPreview? = null
        private set

    private var dragging = false          // a press that started on the tray or the field is in progress
    private var pressedOnSelectedCard = false
    private var moved = false

    private fun overTray(screenX: Int, screenY: Int): Boolean =
        ui.hitTest(screenX.toFloat(), Gdx.graphics.height - screenY.toFloat(), Gdx.graphics.width.toFloat()) != null

    private fun updatePreview(screenX: Int, screenY: Int) {
        val card = selectedCard
        val state = GameWebSocketClient.state
        if (card == null || overTray(screenX, screenY)) { preview = null; return }
        val world = arena.pickWorld(screenX.toFloat(), screenY.toFloat())
        preview = if (world == null) null
        else PlacementPreview.of(card, state.playerIndex, world.x, world.y, state.lastUpdate?.towers ?: emptyList())
    }

    override fun mouseMoved(screenX: Int, screenY: Int): Boolean {
        if (selectedCardIndex != null) updatePreview(screenX, screenY)
        return false
    }

    override fun touchDown(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
        val state = GameWebSocketClient.state
        if (state.phase != Phase.IN_GAME || !state.connected) return false   // no plays while the socket is down

        val w = Gdx.graphics.width.toFloat()
        val h = Gdx.graphics.height.toFloat()
        val flippedY = h - screenY   // LibGDX touch Y=0 is top; flip so Y=0 is bottom

        // Card tray press: select (a second tap on the selected card deselects it when released without dragging)
        val tapped = ui.hitTest(screenX.toFloat(), flippedY, w)
        if (tapped != null && ui.isPending(tapped)) return true            // that card was just played: wait for the new one
        if (tapped != null) {
            pressedOnSelectedCard = selectedCardIndex == tapped
            if (!pressedOnSelectedCard) { selectedCardIndex = tapped; SoundManager.sfx("click", 0.7f, 0f) }
            dragging = true; moved = false; preview = null
            return true
        }

        // Field press with a card selected: start aiming; the card is played when the pointer is released
        if (selectedCardIndex == null) return false
        dragging = true; moved = false; pressedOnSelectedCard = false
        updatePreview(screenX, screenY)
        return true
    }

    override fun touchDragged(screenX: Int, screenY: Int, pointer: Int): Boolean {
        if (!dragging) return false
        moved = true
        if (selectedCardIndex != null) updatePreview(screenX, screenY)
        return true
    }

    override fun touchUp(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
        if (!dragging) return false
        dragging = false
        val state = GameWebSocketClient.state
        val sel = selectedCardIndex
        if (sel == null) { preview = null; return true }
        if (overTray(screenX, screenY)) {
            if (pressedOnSelectedCard && !moved) { selectedCardIndex = null; SoundManager.sfx("click", 0.7f, 0f) }
            preview = null
            return true
        }
        updatePreview(screenX, screenY)
        val p = preview
        preview = null
        if (p == null) return true                        // off the field, or no allowed tile within two tiles: nothing is played
        val card = ui.cardAt(sel)
        val elixir = state.lastUpdate?.myElixir ?: 0f
        if (elixir < ui.costOf(card)) { UiFeedback.elixirDenied(); return true }     // stay selected

        GameWebSocketClient.enqueue(PlayCard(card, p.x, p.y))
        ui.markPlayed(sel)
        SoundManager.sfx("place")
        selectedCardIndex = null
        return true
    }
}
