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

class CardHandUI(private val font: BitmapFont, deck: List<CardType> = Decks.DEFAULT) {

    private val sr = ShapeRenderer()
    private val cards = deck.toList()
    private val layout = GlyphLayout()

    // Card art rendered from the 3D models (see CardArtScreen); mip-mapped because it is drawn far smaller than its source.
    private val art: Map<CardType, Texture> = cards.associateWith {
        Texture(Gdx.files.internal("cards/${it.name.lowercase()}.png"), true).apply {
            setFilter(Texture.TextureFilter.MipMapLinearLinear, Texture.TextureFilter.Linear)
        }
    }

    // All dimensions in screen pixels; updated in resize().
    var trayH   = 100f; private set
    private var cardW     = 56f
    private var cardH     = 84f
    private var gap       = 4f
    private var slotY     = 8f
    private var fontScale = 0.9f

    /** Call whenever the screen size changes (before ArenaRenderer.resize). */
    fun resize(screenW: Float) {
        gap       = maxOf(3f, screenW * 0.007f)
        cardW     = (screenW - (cards.size + 1) * gap) / cards.size
        cardH     = cardW * 1.45f
        slotY     = gap
        trayH     = cardH + slotY * 2f
        fontScale = (cardW / 52f).coerceIn(0.75f, 3f)
    }

    fun costOf(card: CardType): Int = COSTS.getValue(card)
    fun cardAt(index: Int): CardType = cards[index]

    private fun slotX(screenW: Float, i: Int): Float {
        val totalW = cards.size * cardW + (cards.size - 1) * gap
        return (screenW - totalW) / 2f + i * (cardW + gap)
    }

    fun hitTest(touchX: Float, flippedY: Float, screenW: Float): Int? {
        if (flippedY > trayH) return null
        for (i in cards.indices) {
            val x = slotX(screenW, i)
            if (touchX >= x && touchX <= x + cardW) return i
        }
        return null
    }

    fun renderShapes(proj: Matrix4, screenW: Float, elixir: Float, selectedIndex: Int?) {
        sr.projectionMatrix = proj
        sr.begin(ShapeRenderer.ShapeType.Filled)

        sr.color = Color(0.08f, 0.08f, 0.10f, 1f)
        sr.rect(0f, 0f, screenW, trayH)

        for (i in cards.indices) {
            val cost = COSTS.getValue(cards[i])
            sr.color = when {
                i == selectedIndex -> Color(0.95f, 0.82f, 0.08f, 1f)
                elixir < cost      -> Color(0.18f, 0.18f, 0.22f, 1f)
                else               -> Color(0.18f, 0.38f, 0.72f, 1f)
            }
            sr.rect(slotX(screenW, i), slotY, cardW, cardH)
            // Elixir cost badge, bottom centre
            sr.color = if (elixir < cost) Color(0.30f, 0.12f, 0.36f, 1f) else ELIXIR_COLOR
            sr.circle(slotX(screenW, i) + cardW / 2f, badgeCy(), badgeR(), 18)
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

        for (i in cards.indices) {
            val card = cards[i]
            val cost = COSTS.getValue(card)
            val x = slotX(screenW, i)
            val affordable = elixir >= cost

            // Art, tinted down when the card can't be afforded
            val tint = if (affordable) 1f else 0.4f
            batch.setColor(tint, tint, tint, 1f)
            batch.draw(art.getValue(card), x + (cardW - artSize) / 2f, artBottom + (artTop - artBottom - artSize) / 2f, artSize, artSize)
            batch.setColor(Color.WHITE)

            // Name, near the top
            font.color = if (affordable) Color.WHITE else Color(0.55f, 0.55f, 0.55f, 1f)
            layout.setText(font, LABELS.getValue(card))
            font.draw(batch, layout, x + cardW / 2f - layout.width / 2f, slotY + cardH - gap * 0.6f)

            // Cost, centred in the badge
            font.color = Color.WHITE
            font.setUiScale(fontScale * 0.9f)
            layout.setText(font, cost.toString())
            font.draw(batch, layout, x + cardW / 2f - layout.width / 2f, badgeCy() + layout.height / 2f)
            font.setUiScale(fontScale)
        }

        font.data.setScale(prevX, prevY)
    }

    fun dispose() {
        sr.dispose()
        art.values.forEach { it.dispose() }
    }

    companion object {
        private val ELIXIR_COLOR = Color(0.65f, 0.10f, 0.85f, 1f)

        val COSTS = mapOf(
            CardType.KNIGHT     to 3,
            CardType.ARCHER     to 3,
            CardType.GIANT      to 5,
            CardType.FIREBALL   to 4,
            CardType.MINIONS    to 3,
            CardType.BARBARIANS to 5,
            CardType.MUSKETEER  to 4,
            CardType.MINI_PEKKA to 4,
            CardType.ZAP           to 2,
            CardType.GOBLINS       to 2,
            CardType.SPEAR_GOBLINS to 2,
            CardType.SHARPSHOOTER  to 5,
        )

        val LABELS = mapOf(
            CardType.KNIGHT     to "Knight",
            CardType.ARCHER     to "Archer",
            CardType.GIANT      to "Giant",
            CardType.FIREBALL   to "Fire",
            CardType.MINIONS    to "Minion",
            CardType.BARBARIANS to "Barbs",
            CardType.MUSKETEER  to "Musk",
            CardType.MINI_PEKKA to "M.Pkka",
            CardType.ZAP           to "Zap",
            CardType.GOBLINS       to "Gobs",
            CardType.SPEAR_GOBLINS to "Spears",
            CardType.SHARPSHOOTER  to "Sharp",
        )
    }
}
