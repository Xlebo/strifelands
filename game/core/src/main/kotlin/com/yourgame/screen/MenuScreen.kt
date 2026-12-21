package com.yourgame.screen

import com.badlogic.gdx.Gdx
import com.yourgame.ui.setUiScale
import com.badlogic.gdx.InputAdapter
import com.badlogic.gdx.ScreenAdapter
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.g2d.GlyphLayout
import com.badlogic.gdx.graphics.glutils.ShapeRenderer
import com.yourgame.StrifelandsGame
import com.yourgame.audio.SoundManager
import com.yourgame.menu.MenuChoices
import com.yourgame.menu.MenuStore
import com.yourgame.network.GameWebSocketClient
import com.yourgame.network.ServerStatus
import com.yourgame.shared.BotPersonality
import com.yourgame.shared.CardType
import com.yourgame.shared.GameMode
import com.yourgame.ui.CardHandUI

/**
 * Home screen with a bottom tab bar:
 *  - BATTLE: pick PvP or a bot (and its personality), then PLAY
 *  - DECK: pick which 8 of the 13 cards you take into battle (tap a deck slot, then a card from the collection)
 * Choices are saved on every change.
 */
class MenuScreen(private val game: StrifelandsGame) : ScreenAdapter() {

    private enum class Tab { BATTLE, DECK }

    private class Hit(val x: Float, val y: Float, val w: Float, val h: Float, val onTap: () -> Unit) {
        fun contains(px: Float, py: Float) = px >= x && px <= x + w && py >= y && py <= y + h
    }

    private val sr = ShapeRenderer()
    private val layout = GlyphLayout()
    private var choices = MenuChoices()
    private var tab = Tab.BATTLE
    private var selectedSlot: Int? = null          // deck slot waiting for a replacement
    private var selectedCard: CardType? = null     // collection card waiting for a slot
    private val hits = mutableListOf<Hit>()
    private val art = mutableMapOf<CardType, Texture?>()

    private val bg = Color(0.06f, 0.07f, 0.10f, 1f)
    private val panel = Color(0.13f, 0.15f, 0.21f, 1f)
    private val accent = Color(0.18f, 0.42f, 0.80f, 1f)
    private val gold = Color(0.95f, 0.78f, 0.25f, 1f)
    private val elixir = Color(1f, 0.80f, 0.15f, 1f)   // gold

    private fun artOf(card: CardType): Texture? = art.getOrPut(card) {
        try {
            Texture(Gdx.files.internal("cards/${card.name.lowercase()}.png"), true).apply {
                setFilter(Texture.TextureFilter.MipMapLinearLinear, Texture.TextureFilter.Linear)
            }
        } catch (e: Exception) { null }   // missing art must not crash the menu
    }

    override fun show() {
        choices = MenuStore.load()
        System.getProperty("menutab")?.let { t -> Tab.entries.firstOrNull { it.name == t }?.let { tab = it } }
        System.getProperty("menumode")?.let { choices = choices.copy(mode = MenuChoices.parseMode(it)) }
        SoundManager.playMusic("menu")
        Gdx.input.inputProcessor = object : InputAdapter() {
            override fun touchDown(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
                val fx = screenX.toFloat()
                val fy = Gdx.graphics.height - screenY.toFloat()   // flip: Y=0 at bottom
                hits.lastOrNull { it.contains(fx, fy) }?.let {
                    SoundManager.sfx("click", 0.8f, 0f)
                    it.onTap()
                }
                return true
            }
        }
    }

    private var frames = 0

    /** Dev only (see game/desktop/build.gradle.kts): writes the current frame to a PNG. */
    private fun screenshot(path: String) {
        val w = Gdx.graphics.backBufferWidth; val h = Gdx.graphics.backBufferHeight
        val pm = com.badlogic.gdx.graphics.Pixmap(w, h, com.badlogic.gdx.graphics.Pixmap.Format.RGBA8888)
        val px = com.badlogic.gdx.utils.ScreenUtils.getFrameBufferPixels(0, 0, w, h, true)
        com.badlogic.gdx.utils.BufferUtils.copy(px, 0, pm.pixels, px.size)
        com.badlogic.gdx.graphics.PixmapIO.writePNG(Gdx.files.absolute(path), pm)
        pm.dispose()
    }

    private fun save() = MenuStore.save(choices)

    private fun play() {
        val bot = if (choices.mode == GameMode.BOT) choices.bot else null
        GameWebSocketClient.joinQueue(choices.deck.deck, choices.mode, bot)
        game.setScreen(MatchmakingScreen(game))
    }

    // ── Rendering ─────────────────────────────────────────────────────────────

    override fun render(delta: Float) {
        Gdx.gl.glClearColor(bg.r, bg.g, bg.b, 1f)
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT)
        hits.clear()
        val w = Gdx.graphics.width.toFloat()
        val h = Gdx.graphics.height.toFloat()
        val u = minOf(w, h * 0.62f)            // layout unit: the narrower of the screen and a portrait column
        val tabH = maxOf(64f, h * 0.085f)

        sr.projectionMatrix = game.camera.combined
        game.batch.projectionMatrix = game.camera.combined
        // Shapes and text/textures are drawn in separate begin/end blocks (LibGDX cannot mix them).
        val texts = mutableListOf<() -> Unit>()
        sr.begin(ShapeRenderer.ShapeType.Filled)
        drawTabBar(w, tabH, texts)
        when (tab) {
            Tab.BATTLE -> drawBattle(w, h, u, tabH, texts)
            Tab.DECK   -> drawDeck(w, h, u, tabH, texts)
        }
        sr.end()
        game.batch.begin()
        texts.forEach { it() }
        game.batch.end()
        System.getProperty("menushot")?.let { if (++frames == 10) { screenshot(it); Gdx.app.exit() } }
    }

    private fun text(s: String, cx: Float, cy: Float, scale: Float, color: Color = Color.WHITE) {
        val f = game.font
        f.setUiScale(scale)
        f.color = color
        layout.setText(f, s)
        f.draw(game.batch, s, cx - layout.width / 2f, cy + layout.height / 2f)
    }

    private fun button(x: Float, y: Float, bw: Float, bh: Float, color: Color, onTap: () -> Unit) {
        sr.color = color
        sr.rect(x, y, bw, bh)
        hits += Hit(x, y, bw, bh, onTap)
    }

    private fun drawTabBar(w: Float, tabH: Float, texts: MutableList<() -> Unit>) {
        sr.color = Color(0.03f, 0.04f, 0.06f, 1f)
        sr.rect(0f, 0f, w, tabH)
        for ((i, t) in Tab.entries.withIndex()) {
            val x = i * w / 2f
            val on = t == tab
            button(x, 0f, w / 2f, tabH, if (on) panel else Color(0.03f, 0.04f, 0.06f, 1f)) {
                tab = t; selectedSlot = null; selectedCard = null
            }
            if (on) { sr.color = gold; sr.rect(x, tabH - 4f, w / 2f, 4f) }
            texts += { text(if (t == Tab.BATTLE) "BATTLE" else "DECK", x + w / 4f, tabH / 2f, tabH / 52f, if (on) gold else Color.LIGHT_GRAY) }
        }
    }

    // ── BATTLE tab ────────────────────────────────────────────────────────────

    private fun drawBattle(w: Float, h: Float, u: Float, tabH: Float, texts: MutableList<() -> Unit>) {
        val top = h - u * 0.12f
        texts += { text("STRIFELANDS", w / 2f, top, u / 230f) }
        texts += { text("choose how you want to fight", w / 2f, top - u * 0.09f, u / 520f, Color.LIGHT_GRAY) }

        // Mode selector: two big buttons side by side.
        val mw = u * 0.42f; val mh = u * 0.30f; val gapX = u * 0.04f
        val my = top - u * 0.16f - mh
        for ((i, m) in GameMode.entries.withIndex()) {
            val x = w / 2f - mw - gapX / 2f + i * (mw + gapX)
            val on = choices.mode == m
            button(x, my, mw, mh, if (on) accent else panel) { choices = choices.copy(mode = m); save() }
            if (on) { sr.color = gold; sr.rect(x, my, mw, 4f) }
            texts += { text(if (m == GameMode.PVP) "PLAYER" else "BOT", x + mw / 2f, my + mh * 0.62f, u / 300f) }
            texts += { text(if (m == GameMode.PVP) "vs a real opponent" else "instant match", x + mw / 2f, my + mh * 0.28f, u / 450f, Color.LIGHT_GRAY) }
        }

        var y = my - u * 0.05f
        if (choices.mode == GameMode.BOT) {
            val headY = y - u * 0.02f
            texts += { text("OPPONENT STYLE", w / 2f, headY, u / 480f, gold) }
            y -= u * 0.06f
            val few = BotPersonality.entries.size <= 3
            val ch = if (few) u * 0.14f else u * 0.10f
            for (p in BotPersonality.entries) {
                val on = choices.bot == p
                val bx = w / 2f - u * 0.45f
                val by = y - ch
                button(bx, by, u * 0.9f, ch, if (on) accent else panel) { choices = choices.copy(bot = p); save() }
                if (on) { sr.color = gold; sr.rect(bx, by, 6f, ch) }
                val (name, blurb) = botInfo(p)
                texts += { text(name, w / 2f, by + ch * 0.66f, u / 400f) }
                texts += { text(blurb, w / 2f, by + ch * 0.28f, u / 500f, Color.LIGHT_GRAY) }
                y = by - (if (few) u * 0.025f else u * 0.012f)
            }
        } else {
            val infoY = y - u * 0.05f
            texts += { text("Matched with another player online.", w / 2f, infoY, u / 520f, Color.LIGHT_GRAY) }
            y -= u * 0.12f
        }

        // PLAY button, above the tab bar.
        val pw = u * 0.62f; val ph = u * 0.17f
        val py = tabH + u * 0.07f
        val status = GameWebSocketClient.serverStatus
        if (status.canPlay) button(w / 2f - pw / 2f, py, pw, ph, Color(0.20f, 0.62f, 0.30f, 1f), ::play)
        else { sr.color = Color(0.25f, 0.27f, 0.30f, 1f); sr.rect(w / 2f - pw / 2f, py, pw, ph) }     // disabled: no tap target
        texts += { text("PLAY", w / 2f, py + ph / 2f, u / 220f, if (status.canPlay) Color.WHITE else Color(0.55f, 0.57f, 0.60f, 1f)) }
        if (!status.canPlay) {
            val warnY = py + ph + u * 0.09f
            val msg = when (status) {
                ServerStatus.WAKING -> "Server is waking up (free hosting, ~1 min)..."
                ServerStatus.UNAVAILABLE -> "Server unavailable - still trying..."
                else -> "Contacting the server..."
            }
            texts += { text(msg, w / 2f, warnY, u / 480f, gold) }
        }
        texts += { text("deck avg ${"%.1f".format(choices.deck.averageElixir(CardHandUI.COSTS::getValue))} gold", w / 2f, py + ph + u * 0.035f, u / 480f, Color.LIGHT_GRAY) }
    }

    private fun botInfo(p: BotPersonality) = when (p) {
        BotPersonality.RUSHER   -> "RUSHER" to "pushes lanes non-stop"
        BotPersonality.DEFENDER -> "DEFENDER" to "waits, counters, then strikes"
        BotPersonality.CHAOS    -> "CHAOS" to "random deck, random plays"
        BotPersonality.COACH    -> "COACH" to "away from keyboard, never plays"
        BotPersonality.MASTER   -> "MASTER" to "very strong, hard to beat"
    }

    // ── DECK tab ──────────────────────────────────────────────────────────────

    private fun drawDeck(w: Float, h: Float, u: Float, tabH: Float, texts: MutableList<() -> Unit>) {
        val deck = choices.deck
        val avg = deck.averageElixir(CardHandUI.COSTS::getValue)
        val top = h - u * 0.07f
        texts += { text("YOUR DECK", w / 2f - u * 0.2f, top, u / 330f) }
        texts += { text("avg ${"%.1f".format(avg)}", w / 2f + u * 0.3f, top, u / 400f, Color(1f, 0.82f, 0.25f, 1f)) }

        val cols = 4
        val gap = u * 0.025f
        val cw = (minOf(w, u) - gap * (cols + 1)) / cols
        // Card rows (2 for the deck + as many as the collection needs) plus the headings must fit between the tab bar and the top.
        val rows = 2 + (CardType.entries.size + cols - 1) / cols
        val headings = u * 0.22f
        val ch = minOf(cw * 1.3f, (h - tabH - headings - u * 0.07f - (rows - 1) * gap) / rows)
        val left = (w - (cols * cw + (cols - 1) * gap)) / 2f

        fun cell(i: Int) = left + (i % cols) * (cw + gap)
        // Deck slots: 2 rows of 4.
        val deckTop = top - u * 0.06f
        for ((i, card) in deck.deck.withIndex()) {
            val x = cell(i); val y = deckTop - (i / cols + 1) * ch - (i / cols) * gap
            val sel = selectedSlot == i
            button(x, y, cw, ch, if (sel) accent else panel) { onSlotTap(i) }
            if (sel) { sr.color = gold; sr.rect(x, y, cw, 4f) }
            texts += { drawCardFace(card, x, y, cw, ch, 1f) }

        }

        val colTop = deckTop - 2 * ch - gap - u * 0.06f
        texts += { text("COLLECTION", w / 2f, colTop + u * 0.03f, u / 420f, Color.LIGHT_GRAY) }
        val hint = when {
            selectedSlot != null -> "now tap the card to put there"
            selectedCard != null -> "now tap the deck slot to replace"
            else -> "tap a deck slot, then a card"
        }
        texts += { text(hint, w / 2f, tabH + u * 0.03f, u / 480f, gold) }
        for ((i, card) in CardType.entries.withIndex()) {
            val x = cell(i); val y = colTop - (i / cols + 1) * ch - (i / cols) * gap
            val inDeck = card in deck
            val sel = selectedCard == card
            button(x, y, cw, ch, if (sel) accent else panel) { onCollectionTap(card) }
            if (sel) { sr.color = gold; sr.rect(x, y, cw, 4f) }
            texts += { drawCardFace(card, x, y, cw, ch, if (inDeck) 0.35f else 1f) }
        }
    }

    private fun Color.cpy() = Color(this)

    private fun drawCardFace(card: CardType, x: Float, y: Float, cw: Float, ch: Float, alpha: Float) {
        val b = game.batch
        b.setColor(1f, 1f, 1f, alpha)
        val side = minOf(cw * 0.88f, ch * 0.72f)
        artOf(card)?.let { b.draw(it, x + (cw - side) / 2f, y + ch * 0.2f, side, side) }
        b.setColor(1f, 1f, 1f, 1f)
        text(CardHandUI.LABELS[card] ?: card.name, x + cw / 2f, y + ch * 0.12f, cw / 112f, Color(1f, 1f, 1f, alpha))
        text("${CardHandUI.COSTS[card]}", x + cw * 0.17f, y + ch - cw * 0.17f, cw / 120f, Color(1f, 0.85f, 0.3f, alpha))
    }

    private fun onSlotTap(slot: Int) {
        val card = selectedCard
        if (card != null) { applyPlace(slot, card); return }
        selectedSlot = if (selectedSlot == slot) null else slot
    }

    private fun onCollectionTap(card: CardType) {
        val slot = selectedSlot
        if (slot != null) { applyPlace(slot, card); return }
        selectedCard = if (selectedCard == card) null else card
    }

    private fun applyPlace(slot: Int, card: CardType) {
        if (choices.deck.place(slot, card)) save()
        selectedSlot = null; selectedCard = null
    }

    override fun hide() {
        Gdx.input.inputProcessor = null
    }

    override fun dispose() {
        sr.dispose()
        art.values.forEach { it?.dispose() }
    }
}
