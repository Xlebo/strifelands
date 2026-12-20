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
        scale = (screenH - trayH) / 1800f
        arenaLeft = (screenW - 1000f * scale) / 2f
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

    /** Highlights the half of the arena where the local player may drop troops. */
    fun renderSelectionOverlay(playerIndex: Int, proj: Matrix4, spell: Boolean = false) {
        val (yMin, yMax) = when {
            spell            -> 0f to 1800f           // spells can target the whole arena
            playerIndex == 0 -> 100f to 850f
            else             -> 950f to 1700f
        }
        val a = scene.project(50f, yMin, 1.5f, Vector3())
        val b = scene.project(950f, yMin, 1.5f, Vector3())
        val c = scene.project(950f, yMax, 1.5f, Vector3())
        val d = scene.project(50f, yMax, 1.5f, Vector3())
        Gdx.gl.glEnable(GL20.GL_BLEND)
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)
        sr.projectionMatrix = proj
        sr.begin(ShapeRenderer.ShapeType.Filled)
        sr.color = if (spell) Color(1f, 0.45f, 0.2f, 0.14f) else Color(1f, 1f, 0.3f, 0.16f)
        sr.triangle(a.x, a.y, b.x, b.y, c.x, c.y)
        sr.triangle(a.x, a.y, c.x, c.y, d.x, d.y)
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
        if (rate != 1f) {
            font.setUiScale(badgeR / 12f)
            font.color = if (rate > 1f) Color(1f, 0.85f, 1f, 1f) else Color(0.75f, 0.80f, 0.95f, 0.9f)
            layout.setText(font, if (rate > 1f) "x${rate.toInt()}" else "x1/${(1f / rate).toInt()}")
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
