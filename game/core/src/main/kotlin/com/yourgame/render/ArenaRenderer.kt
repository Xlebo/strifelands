package com.yourgame.render

import com.badlogic.gdx.Gdx
import com.yourgame.ui.setUiScale
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.glutils.ShapeRenderer
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.GlyphLayout
import com.badlogic.gdx.graphics.g2d.SpriteBatch
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Rectangle
import com.badlogic.gdx.utils.TimeUtils
import com.yourgame.audio.SoundManager
import com.yourgame.shared.Arena
import com.yourgame.ui.UiFeedback
import kotlin.math.max
import kotlin.math.sin
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.math.Vector3
import com.yourgame.network.ClientGameState

/**
 * Draws the battlefield: the 3D scene ([BattleScene]) plus the 2D overlay (health bars, placement zone, elixir bar).
 */
class ArenaRenderer {

    val scene = BattleScene()
    private val sr = ShapeRenderer()
    private val tmp = Vector3()

    private var scale = 1f
    private val bar = Rectangle()
    private var badgeR = 14f
    private val layout = GlyphLayout()
    private var lastRate = 0f
    private var bannerUntilMs = 0L
    private var arenaLeft = 0f

    fun resize(screenW: Int, screenH: Int, trayH: Float) {
        scale = (screenH - trayH) / (Arena.MAX_Y - Arena.MIN_Y)
        arenaLeft = (screenW - (Arena.MAX_X - Arena.MIN_X) * scale) / 2f
        // Elixir bar sits just above the card tray, with a numbered badge on its left end.
        val barH = max(14f, screenH * 0.021f)
        bar.set(screenW * 0.19f, trayH + 8f, screenW * 0.64f, barH)
        badgeR = barH * 1.05f
        scene.resize(screenW, screenH, trayH)
    }

    private fun ws(s: Float) = s * scale

    /** Screen tap (LibGDX touch coordinates, origin top-left) -> server world coords, or null if off the ground. */
    fun pickWorld(screenX: Float, screenY: Float): Vector2? {
        val out = Vector2()
        return if (scene.pickWorld(screenX, screenY, out)) out else null
    }

    private val tmpA = Vector3(); private val tmpB = Vector3(); private val tmpC = Vector3(); private val tmpD = Vector3()

    private fun fillGround(x0: Float, y0: Float, x1: Float, y1: Float, color: Color) {
        val a = scene.project(x0, y0, 1.5f, tmpA); val b = scene.project(x1, y0, 1.5f, tmpB)
        val c = scene.project(x1, y1, 1.5f, tmpC); val d = scene.project(x0, y1, 1.5f, tmpD)
        sr.color = color
        sr.triangle(a.x, a.y, b.x, b.y, c.x, c.y)
        sr.triangle(a.x, a.y, c.x, c.y, d.x, d.y)
    }

    private fun groundLine(x0: Float, y0: Float, x1: Float, y1: Float, width: Float, color: Color) {
        val a = scene.project(x0, y0, 1.6f, tmpA); val b = scene.project(x1, y1, 1.6f, tmpB)
        sr.color = color
        sr.rectLine(a.x, a.y, b.x, b.y, width)
    }

    /**
     * Shows where a card may go. Troops: bright tiles on the player's own bank (including behind the king tower),
     * red everywhere else (enemy bank, river, edge margin). Spells may go anywhere, so the whole field is tinted.
     */
    fun renderSelectionOverlay(playerIndex: Int, proj: Matrix4, spell: Boolean = false) {
        Gdx.gl.glEnable(GL20.GL_BLEND)
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)
        sr.projectionMatrix = proj
        sr.begin(ShapeRenderer.ShapeType.Filled)
        if (spell) {
            fillGround(Arena.MIN_X, Arena.MIN_Y, Arena.MAX_X, Arena.MAX_Y, Color(1f, 0.45f, 0.2f, 0.20f))
        } else {
            val ys = Arena.placementYRange(playerIndex)
            val x0 = Arena.PLACE_MIN_X; val x1 = Arena.PLACE_MAX_X
            val red = Color(0.95f, 0.08f, 0.08f, 0.30f)                                                              // no-go: around the allowed area
            fillGround(Arena.MIN_X, Arena.MIN_Y, Arena.MAX_X, ys.start, red)
            fillGround(Arena.MIN_X, ys.endInclusive, Arena.MAX_X, Arena.MAX_Y, red)
            fillGround(Arena.MIN_X, ys.start, x0, ys.endInclusive, red)
            fillGround(x1, ys.start, Arena.MAX_X, ys.endInclusive, red)
            fillGround(x0, ys.start, x1, ys.endInclusive, Color(0.80f, 1f, 0.45f, 0.22f))                           // allowed
            // tile grid inside the allowed area
            val line = Color(1f, 1f, 1f, 0.38f)
            var gx = Arena.MIN_X + Arena.TILE
            while (gx < Arena.MAX_X) { if (gx in x0..x1) groundLine(gx, ys.start, gx, ys.endInclusive, 1.2f, line); gx += Arena.TILE }
            var gy = Arena.MIN_Y + Arena.TILE
            while (gy < Arena.MAX_Y) { if (gy in ys.start..ys.endInclusive) groundLine(x0, gy, x1, gy, 1.2f, line); gy += Arena.TILE }
            // border of the allowed area
            val border = Color(1f, 1f, 0.45f, 0.95f)
            groundLine(x0, ys.start, x1, ys.start, 2.5f, border); groundLine(x0, ys.endInclusive, x1, ys.endInclusive, 2.5f, border)
            groundLine(x0, ys.start, x0, ys.endInclusive, 2.5f, border); groundLine(x1, ys.start, x1, ys.endInclusive, 2.5f, border)
        }
        sr.end()
        Gdx.gl.glDisable(GL20.GL_BLEND)
    }

    fun render(state: ClientGameState, proj: Matrix4, delta: Float) {
        val u = state.lastUpdate ?: return

        UiFeedback.poll()
        if (lastRate > 0f && u.elixirRate > lastRate) {      // regeneration just sped up
            bannerUntilMs = TimeUtils.millis() + 3200L
            SoundManager.sfx("double")
        }
        lastRate = u.elixirRate
        scene.setViewer(state.playerIndex)
        scene.update(delta, u)
        scene.render()

        sr.projectionMatrix = proj
        sr.begin(ShapeRenderer.ShapeType.Filled)

        scene.forEachHealthBar { cx, y, w, h, hp, maxHp -> drawHpBar(cx, y, w, h, hp, maxHp) }

        drawElixirBar(u.myElixir, u.elixirRate)

        sr.end()
    }

    private fun drawElixirBar(elixir: Float, rate: Float) {
        val now = TimeUtils.millis()
        val denied = UiFeedback.deniedAmount()
        val x = bar.x + sin(now * 0.06f) * denied * 5f
        val double = rate > 1f
        val glow = if (double) 0.5f + 0.5f * sin(now * 0.008f) else 0f

        sr.color = Color(0.05f, 0.02f, 0.08f, 1f)
        sr.rect(x - 3f, bar.y - 3f, bar.width + 6f, bar.height + 6f)
        sr.color = Color(0.20f, 0.12f, 0.26f, 1f)
        sr.rect(x, bar.y, bar.width, bar.height)

        val fill = Color(COLOR_ELIXIR).lerp(Color(1f, 0.55f, 1f, 1f), glow * 0.55f).lerp(Color(0.95f, 0.15f, 0.15f, 1f), denied)
        sr.color = fill
        sr.rect(x, bar.y, bar.width * (elixir / 10f).coerceIn(0f, 1f), bar.height)
        // whole-elixir dividers
        sr.color = Color(0.08f, 0.03f, 0.12f, 1f)
        for (i in 1..9) sr.rect(x + bar.width * i / 10f - 1f, bar.y, 2f, bar.height)

        // numbered badge
        val cx = x
        val cy = bar.y + bar.height / 2f
        sr.color = Color(0.05f, 0.02f, 0.08f, 1f)
        sr.circle(cx, cy, badgeR + 3f, 24)
        sr.color = Color(COLOR_ELIXIR).lerp(Color(1f, 0.55f, 1f, 1f), glow * 0.45f).lerp(Color(0.95f, 0.15f, 0.15f, 1f), denied)
        sr.circle(cx, cy, badgeR, 24)
    }

    /** Elixir number, "x2" tag and the double-elixir banner. Call inside a SpriteBatch begin/end. */
    fun drawElixirText(batch: SpriteBatch, font: BitmapFont, elixir: Float, rate: Float) {
        val prevX = font.data.scaleX
        val prevY = font.data.scaleY
        val cy = bar.y + bar.height / 2f
        font.color = Color.WHITE
        font.setUiScale(badgeR / 9.5f)
        layout.setText(font, elixir.toInt().coerceIn(0, 10).toString())
        font.draw(batch, layout, bar.x - layout.width / 2f, cy + layout.height / 2f)
        if (rate > 1f) {
            font.setUiScale(badgeR / 12f)
            font.color = Color(1f, 0.85f, 1f, 1f)
            layout.setText(font, "x${rate.toInt()}")
            font.draw(batch, layout, bar.x + bar.width + 8f, cy + layout.height / 2f)
        }
        if (TimeUtils.millis() < bannerUntilMs) {
            val k = ((bannerUntilMs - TimeUtils.millis()) / 3200f).coerceIn(0f, 1f)
            font.setUiScale(badgeR / 6.5f)
            font.color = Color(1f, 0.85f, 0.3f, (k * 3f).coerceAtMost(1f))
            layout.setText(font, "DOUBLE ELIXIR!")
            font.draw(batch, layout, (bar.x * 2f + bar.width) / 2f - layout.width / 2f, bar.y + bar.height + badgeR * 5f)
        }
        font.color = Color.WHITE
        font.data.setScale(prevX, prevY)
    }

    private fun drawHpBar(cx: Float, y: Float, w: Float, h: Float, hp: Int, maxHp: Int) {
        val frac = (hp.toFloat() / maxHp).coerceIn(0f, 1f)
        sr.color = Color(0f, 0f, 0f, 1f)
        sr.rect(cx - w / 2 - 1f, y - 1f, w + 2f, h + 2f)
        sr.color = Color.DARK_GRAY
        sr.rect(cx - w / 2, y, w, h)
        sr.color = when {
            frac > 0.5f  -> Color.GREEN
            frac > 0.25f -> Color.YELLOW
            else         -> Color.RED
        }
        sr.rect(cx - w / 2, y, w * frac, h)
    }

    fun dispose() {
        sr.dispose()
        scene.dispose()
    }

    companion object {
        private val COLOR_ELIXIR = Color(0.65f, 0.10f, 0.85f, 1f)
    }
}
