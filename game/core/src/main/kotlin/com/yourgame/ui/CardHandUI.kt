package com.yourgame.ui

import com.badlogic.gdx.Gdx
import com.yourgame.ui.setUiScale
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.g2d.GlyphLayout
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.SpriteBatch
import com.badlogic.gdx.graphics.glutils.ShapeRenderer
import com.badlogic.gdx.math.Matrix4
import com.yourgame.shared.CardType
import com.yourgame.shared.Decks

/**
 * The card tray: the four cards that can be played now, and a small preview of the one that comes next (the server
 * cycles the deck: a played card goes to the back of the queue, the first queued card takes its slot).
 */
class CardHandUI(private val font: BitmapFont, private val deck: List<CardType> = Decks.DEFAULT) {

    private val sr = ShapeRenderer()
    private val layout = GlyphLayout()

    /** The four playable cards (slot order is stable: a played card's slot gets the next card) and the next one in the queue. */
    private var hand: List<CardType> = deck.take(SLOTS)
    var next: CardType? = deck.getOrNull(SLOTS); private set

    /** A slot that was just played and has not been refreshed by the server yet (greyed out, not selectable). */
    private var pendingSlot = -1
    private var pendingCard: CardType? = null
    private var pendingSince = 0L

    // Card art rendered from the 3D models (see CardArtScreen); mip-mapped because it is drawn far smaller than its source.
    private val art: Map<CardType, Texture> = deck.associateWith {
        Texture(Gdx.files.internal("cards/${it.name.lowercase()}.png"), true).apply {
            setFilter(Texture.TextureFilter.MipMapLinearLinear, Texture.TextureFilter.Linear)
        }
    }

    // All dimensions in screen pixels; updated in resize().
    var trayH   = 100f; private set
    private var cardW     = 56f
    private var cardH     = 84f
    private var nextW     = 34f
    private var gap       = 4f
    private var slotY     = 8f
    private var fontScale = 0.9f

    /** Call whenever the screen size changes (before ArenaRenderer.resize). */
    fun resize(screenW: Float, screenH: Float = Float.MAX_VALUE) {
        gap       = maxOf(3f, screenW * 0.007f)
        cardW     = minOf((screenW - (SLOTS + 2) * gap) / (SLOTS + NEXT_RATIO), screenH * 0.105f)
        cardH     = cardW * 1.45f
        nextW     = cardW * NEXT_RATIO
        slotY     = gap
        trayH     = cardH + slotY * 2f
        fontScale = (cardW / 78f).coerceIn(0.75f, 3f)
    }

    /** Takes the hand from the latest server update (an empty hand = an old server: the first four cards of the deck). */
    fun update(newHand: List<CardType>, newNext: CardType?) {
        if (newHand.size == SLOTS) { hand = newHand; next = newNext } else { hand = deck.take(SLOTS); next = deck.getOrNull(SLOTS) }
        if (pendingSlot >= 0 && (hand.getOrNull(pendingSlot) != pendingCard || System.currentTimeMillis() - pendingSince > 1500)) pendingSlot = -1
    }

    /** Called when a card was sent to the server: its slot is greyed out until the server's new hand arrives. */
    fun markPlayed(index: Int) { pendingSlot = index; pendingCard = hand.getOrNull(index); pendingSince = System.currentTimeMillis() }
    fun isPending(index: Int) = index == pendingSlot

    fun costOf(card: CardType): Int = COSTS.getValue(card)
    fun cardAt(index: Int): CardType = hand[index]

    private fun totalW() = nextW + gap + SLOTS * cardW + (SLOTS - 1) * gap
    private fun nextX(screenW: Float) = (screenW - totalW()) / 2f
    private fun slotX(screenW: Float, i: Int) = nextX(screenW) + nextW + gap + i * (cardW + gap)

    fun hitTest(touchX: Float, flippedY: Float, screenW: Float): Int? {
        if (flippedY > trayH) return null
        for (i in 0 until SLOTS) {
            val x = slotX(screenW, i)
            if (touchX >= x - gap / 2 && touchX <= x + cardW + gap / 2) return i
        }
        return null
    }

    fun renderShapes(proj: Matrix4, screenW: Float, elixir: Float, selectedIndex: Int?) {
        sr.projectionMatrix = proj
        sr.begin(ShapeRenderer.ShapeType.Filled)

        sr.color = Color(0.08f, 0.08f, 0.10f, 1f)
        sr.rect(0f, 0f, screenW, trayH)

        // The next card: a smaller, dimmer card on the left
        val nh = nextW * 1.45f
        sr.color = Color(0.14f, 0.20f, 0.34f, 1f)
        sr.rect(nextX(screenW), slotY + (cardH - nh) / 2f - gap, nextW, nh)

        for (i in 0 until SLOTS) {
            val cost = COSTS.getValue(hand[i])
            sr.color = when {
                i == pendingSlot   -> Color(0.12f, 0.12f, 0.15f, 1f)
                i == selectedIndex -> Color(0.95f, 0.82f, 0.08f, 1f)
                elixir < cost      -> Color(0.18f, 0.18f, 0.22f, 1f)
                else               -> Color(0.18f, 0.38f, 0.72f, 1f)
            }
            sr.rect(slotX(screenW, i), slotY, cardW, cardH)
            // Cost badge, bottom centre: a gold coin (dull when it cannot be afforded)
            val on = elixir >= cost && i != pendingSlot
            val bx = slotX(screenW, i) + cardW / 2f
            sr.color = if (on) GOLD_RIM else Color(0.16f, 0.13f, 0.07f, 1f)
            sr.circle(bx, badgeCy(), badgeR() + 2f, 18)
            sr.color = if (on) GOLD_COLOR else Color(0.42f, 0.35f, 0.18f, 1f)
            sr.circle(bx, badgeCy(), badgeR(), 18)
            sr.color = if (on) GOLD_EDGE else Color(0.34f, 0.28f, 0.14f, 1f)
            sr.circle(bx, badgeCy(), badgeR() * 0.80f, 18)
            sr.color = if (on) GOLD_COLOR else Color(0.42f, 0.35f, 0.18f, 1f)
            sr.circle(bx, badgeCy(), badgeR() * 0.70f, 18)
        }

        sr.end()
    }

    private fun badgeR() = cardW * 0.17f
    private fun badgeCy() = slotY + badgeR() + gap * 0.6f

    fun drawGlyphs(batch: SpriteBatch, screenW: Float, elixir: Float, selectedIndex: Int?) {
        val prevX = font.data.scaleX
        val prevY = font.data.scaleY
        font.setUiScale(fontScale)

        val lineH = font.lineHeight
        val artBottom = badgeCy() + badgeR() + gap * 0.4f
        val artTop = slotY + cardH - lineH - gap * 0.6f
        val artSize = minOf(cardW - gap, artTop - artBottom)

        for (i in 0 until SLOTS) {
            val card = hand[i]
            val cost = COSTS.getValue(card)
            val x = slotX(screenW, i)
            val affordable = elixir >= cost && i != pendingSlot

            // Art, tinted down when the card can't be afforded
            val tint = if (affordable) 1f else 0.4f
            batch.setColor(tint, tint, tint, 1f)
            batch.draw(art.getValue(card), x + (cardW - artSize) / 2f, artBottom + (artTop - artBottom - artSize) / 2f, artSize, artSize)
            batch.setColor(Color.WHITE)

            // Name, near the top
            font.color = if (affordable) Color.WHITE else Color(0.55f, 0.55f, 0.55f, 1f)
            layout.setText(font, LABELS.getValue(card))
            font.draw(batch, layout, x + cardW / 2f - layout.width / 2f, slotY + cardH - gap * 0.6f)

            // Cost, centred in the coin
            font.color = GOLD_TEXT
            font.setUiScale(fontScale * 0.9f)
            layout.setText(font, cost.toString())
            font.draw(batch, layout, x + cardW / 2f - layout.width / 2f, badgeCy() + layout.height / 2f)
            font.setUiScale(fontScale)
        }

        // The next card: small art, its cost and a "NEXT" caption
        next?.let { card ->
            val nx = nextX(screenW)
            val nh = nextW * 1.45f
            val ny = slotY + (cardH - nh) / 2f - gap
            val size = nextW - gap
            batch.setColor(0.8f, 0.8f, 0.8f, 1f)
            batch.draw(art.getValue(card), nx + (nextW - size) / 2f, ny + nh * 0.30f, size, size)
            batch.setColor(Color.WHITE)
            font.setUiScale(fontScale * 0.62f)
            font.color = Color(0.75f, 0.85f, 1f, 1f)
            layout.setText(font, "NEXT")
            font.draw(batch, layout, nx + nextW / 2f - layout.width / 2f, ny + nh - gap * 0.5f)
            font.color = Color(1f, 0.85f, 0.3f, 1f)
            layout.setText(font, COSTS.getValue(card).toString())
            font.draw(batch, layout, nx + nextW / 2f - layout.width / 2f, ny + nh * 0.27f)
            font.setUiScale(fontScale)
        }

        font.data.setScale(prevX, prevY)
    }

    fun dispose() {
        sr.dispose()
        art.values.forEach { it.dispose() }
    }

    companion object {
        /** Cards that can be played at a time, and the width of the "next" preview relative to a card. */
        const val SLOTS = 4
        private const val NEXT_RATIO = 0.62f
        private val GOLD_COLOR = Color(1f, 0.80f, 0.15f, 1f)
        private val GOLD_EDGE = Color(0.74f, 0.50f, 0.06f, 1f)
        private val GOLD_RIM = Color(0.30f, 0.19f, 0.02f, 1f)
        private val GOLD_TEXT = Color(0.33f, 0.19f, 0.0f, 1f)

        val COSTS = mapOf(
            CardType.KNIGHT     to 3,
            CardType.ARCHER     to 3,
            CardType.GIANT      to 5,
            CardType.FIREBALL   to 4,
            CardType.BATS    to 3,
            CardType.RAIDERS to 5,
            CardType.RIFLEMAN  to 4,
            CardType.IRONCLAD to 4,
            CardType.SHOCK           to 2,
            CardType.SCAMPS       to 2,
            CardType.SLINGERS to 2,
            CardType.SHARPSHOOTER  to 5,
            CardType.SKELETONS to 3,
        )

        val LABELS = mapOf(
            CardType.KNIGHT     to "Knight",
            CardType.ARCHER     to "Archer",
            CardType.GIANT      to "Giant",
            CardType.FIREBALL   to "Fire",
            CardType.BATS to "Bats",
            CardType.RAIDERS to "Raiders",
            CardType.RIFLEMAN  to "Rifleman",
            CardType.IRONCLAD to "Ironclad",
            CardType.SHOCK           to "Shock",
            CardType.SCAMPS       to "Scamps",
            CardType.SLINGERS to "Slingers",
            CardType.SHARPSHOOTER  to "Sharp",
            CardType.SKELETONS to "Skeletons",
        )
    }
}
