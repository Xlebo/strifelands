package com.yourgame.ui

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.SpriteBatch
import com.badlogic.gdx.graphics.glutils.ShapeRenderer
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.utils.TimeUtils
import com.yourgame.shared.GameStateUpdate
import kotlin.math.sin

/** "m:ss", rounded up so the clock never shows 0:00 while time is left. */
fun clockText(timeRemainingMs: Long): String {
    val secs = ((timeRemainingMs.coerceAtLeast(0L) + 999L) / 1000L).toInt()
    return "${secs / 60}:${"%02d".format(secs % 60)}"
}

/** What the clock tells the player besides the time. */
enum class ClockPhase { NORMAL, DOUBLE, OVERTIME }

fun clockPhase(u: GameStateUpdate): ClockPhase = when {
    u.overtime -> ClockPhase.OVERTIME
    u.elixirRate > 1f -> ClockPhase.DOUBLE
    else -> ClockPhase.NORMAL
}

/** Match clock pill in the top right corner, with the current elixir phase under it. */
class MatchTimerUI(private val font: BitmapFont) {
    private val layout = com.badlogic.gdx.graphics.g2d.GlyphLayout()
    private var unit = 34f
    private var pillW = 0f; private var pillH = 0f; private var pillX = 0f; private var pillY = 0f

    fun resize(screenW: Float, screenH: Float) {
        unit = maxOf(28f, screenH * 0.036f)
        pillH = unit * 1.6f                 // clock on the top line, the phase label under it
        pillW = unit * 4.6f
        pillX = screenW - pillW - screenW * 0.015f     // top right corner: leaves the king tower and its HP bar visible
        pillY = screenH - pillH - screenH * 0.008f
    }

    private fun pulse() = 0.5f + 0.5f * sin(TimeUtils.millis() * 0.008f)

    fun drawShapes(proj: Matrix4, sr: ShapeRenderer, u: GameStateUpdate) {
        val phase = clockPhase(u)
        sr.projectionMatrix = proj
        com.badlogic.gdx.Gdx.gl.glEnable(com.badlogic.gdx.graphics.GL20.GL_BLEND)
        sr.begin(ShapeRenderer.ShapeType.Filled)
        sr.color = Color(0.03f, 0.03f, 0.06f, 0.82f)
        sr.rect(pillX - 2f, pillY - 2f, pillW + 4f, pillH + 4f)
        sr.color = when (phase) {
            ClockPhase.OVERTIME -> Color(0.55f + 0.2f * pulse(), 0.08f, 0.10f, 0.95f)
            ClockPhase.DOUBLE   -> Color(0.38f, 0.10f, 0.50f, 0.95f)
            ClockPhase.NORMAL   -> Color(0.13f, 0.16f, 0.24f, 0.95f)
        }
        sr.rect(pillX, pillY, pillW, pillH)
        sr.end()
    }

    fun drawText(batch: SpriteBatch, u: GameStateUpdate) {
        val prevX = font.data.scaleX; val prevY = font.data.scaleY
        font.color = Color.WHITE
        font.setUiScale(unit / 22f)
        font.drawCentered(batch, clockText(u.timeRemainingMs), pillX + pillW / 2f, pillY + pillH * 0.66f)
        val (label, color) = when (clockPhase(u)) {
            ClockPhase.OVERTIME -> "SUDDEN DEATH" to Color(1f, 0.85f, 0.45f, 1f)
            ClockPhase.DOUBLE   -> "DOUBLE ELIXIR" to Color(1f, 0.75f, 1f, 1f)
            ClockPhase.NORMAL   -> "ELIXIR x1" to Color(0.75f, 0.80f, 0.95f, 0.85f)
        }
        font.setUiScale(unit / 36f)
        font.color = color
        font.drawCentered(batch, label, pillX + pillW / 2f, pillY + pillH * 0.22f)
        font.color = Color.WHITE
        font.data.setScale(prevX, prevY)
    }
}
