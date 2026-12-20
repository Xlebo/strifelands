package com.yourgame.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.glutils.ShapeRenderer
import com.badlogic.gdx.math.Matrix4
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
    private var arenaLeft = 0f

    fun resize(screenW: Int, screenH: Int, trayH: Float) {
        scale = (screenH - trayH) / 1800f
        arenaLeft = (screenW - 1000f * scale) / 2f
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

        scene.setViewer(state.playerIndex)
        scene.update(delta, u)
        scene.render()

        sr.projectionMatrix = proj
        sr.begin(ShapeRenderer.ShapeType.Filled)

        scene.forEachHealthBar { cx, y, w, h, hp, maxHp -> drawHpBar(cx, y, w, h, hp, maxHp) }

        // ── Elixir bar (overlaid at bottom of arena) ───────────────────────────
        val barW = ws(700f)
        val barH = ws(28f)
        val barX = arenaLeft + (ws(1000f) - barW) / 2f
        val barY = ws(20f)
        sr.color = Color.DARK_GRAY
        sr.rect(barX, barY, barW, barH)
        sr.color = COLOR_ELIXIR
        sr.rect(barX, barY, barW * (u.myElixir / 10f).coerceIn(0f, 1f), barH)
        sr.color = Color(0.1f, 0.1f, 0.1f, 1f)
        for (i in 1..9) {
            sr.rect(barX + barW * i / 10f - ws(1f), barY, ws(2f), barH)
        }

        sr.end()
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
