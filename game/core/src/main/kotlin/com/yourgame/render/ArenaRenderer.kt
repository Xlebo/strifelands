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
import com.yourgame.input.PlacementPreview
import com.yourgame.shared.Arena
import com.yourgame.shared.Footprints
import com.yourgame.shared.TowerState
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
        // The gold meter sits just above the card tray, with a numbered coin on its left end.
        val barH = max(22f, screenH * 0.034f)
        bar.set(screenW * 0.19f, trayH + 8f, screenW * 0.64f, barH)
        badgeR = barH * 1.05f
        // The battlefield gets what is left above the meter (its coin sticks out a little above the bar), so the two never overlap.
        val reserved = bar.y + bar.height + (badgeR - barH / 2f) + 6f
        scale = (screenH - reserved) / (Arena.MAX_Y - Arena.MIN_Y)
        arenaLeft = (screenW - (Arena.MAX_X - Arena.MIN_X) * scale) / 2f
        scene.resize(screenW, screenH, reserved)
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
     * Shows where a card may go. Troops: bright tiles on the player's own bank (including behind the castle),
     * red everywhere else (enemy bank, river, edge margin). Spells may go anywhere, so the whole field is tinted.
     */
    fun renderSelectionOverlay(playerIndex: Int, proj: Matrix4, spell: Boolean = false, towers: List<TowerState> = emptyList()) {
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
            // tiles under a standing tower are not allowed either
            for (t in towers) if (t.alive) {
                var tx = Arena.MIN_X + Arena.TILE / 2
                while (tx < Arena.MAX_X) {
                    var ty = ys.start + Arena.TILE / 2
                    while (ty < ys.endInclusive) {
                        if (Arena.underTower(tx, ty, listOf(t))) fillGround(tx - 50f, ty - 50f, tx + 50f, ty + 50f, Color(0.95f, 0.08f, 0.08f, 0.42f))
                        ty += Arena.TILE
                    }
                    tx += Arena.TILE
                }
            }
            // border of the allowed area
            val border = Color(1f, 1f, 0.45f, 0.95f)
            groundLine(x0, ys.start, x1, ys.start, 2.5f, border); groundLine(x0, ys.endInclusive, x1, ys.endInclusive, 2.5f, border)
            groundLine(x0, ys.start, x0, ys.endInclusive, 2.5f, border); groundLine(x1, ys.start, x1, ys.endInclusive, 2.5f, border)
            // pockets of the enemy bank unlocked by fallen enemy towers: allowed too (grid, border), tiles under standing towers stay red
            val line2 = Color(1f, 1f, 1f, 0.38f)
            for (p in Arena.unlockedPockets(playerIndex, towers)) {
                fillGround(p[0], p[1], p[2], p[3], Color(0.80f, 1f, 0.45f, 0.30f))
                var gx = Arena.MIN_X + Arena.TILE; while (gx < Arena.MAX_X) { if (gx > p[0] && gx < p[2]) groundLine(gx, p[1], gx, p[3], 1.2f, line2); gx += Arena.TILE }
                var gy = Arena.MIN_Y + Arena.TILE; while (gy < Arena.MAX_Y) { if (gy > p[1] && gy < p[3]) groundLine(p[0], gy, p[2], gy, 1.2f, line2); gy += Arena.TILE }
                groundLine(p[0], p[1], p[2], p[1], 2.5f, border); groundLine(p[0], p[3], p[2], p[3], 2.5f, border)
                groundLine(p[0], p[1], p[0], p[3], 2.5f, border); groundLine(p[2], p[1], p[2], p[3], 2.5f, border)
            }
        }
        sr.end()
        Gdx.gl.glDisable(GL20.GL_BLEND)
    }

    private fun groundCircle(cx: Float, cy: Float, r: Float, fill: Color?, line: Color?, lineW: Float = 2f) {
        val n = 40
        val pts = FloatArray(n * 2)
        for (i in 0 until n) {
            val a = i * (2 * Math.PI / n).toFloat()
            val p = scene.project(cx + kotlin.math.cos(a) * r, cy + kotlin.math.sin(a) * r, 1.8f, tmpA)
            pts[i * 2] = p.x; pts[i * 2 + 1] = p.y
        }
        if (fill != null) {
            val c = scene.project(cx, cy, 1.8f, tmpB)
            sr.color = fill
            for (i in 0 until n) { val j = (i + 1) % n; sr.triangle(c.x, c.y, pts[i * 2], pts[i * 2 + 1], pts[j * 2], pts[j * 2 + 1]) }
        }
        if (line != null) {
            sr.color = line
            for (i in 0 until n) { val j = (i + 1) % n; sr.rectLine(pts[i * 2], pts[i * 2 + 1], pts[j * 2], pts[j * 2 + 1], lineW) }
        }
    }

    /**
     * The draft of a play: for a troop card the tile it would land on (green; when the aimed tile is not allowed the aimed tile is
     * crossed out in red with a line to the suggested one) and a footprint
     * circle for each troop of the card at its spawn spot; for a spell the blast circle around the aimed point.
     */
    fun renderPlacementPreview(p: PlacementPreview, proj: Matrix4, player: Int) {
        Gdx.gl.glEnable(GL20.GL_BLEND)
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)
        sr.projectionMatrix = proj
        sr.begin(ShapeRenderer.ShapeType.Filled)
        val pulse = 0.75f + 0.25f * sin(TimeUtils.millis() / 160f)
        if (p.spell) {
            val r = Footprints.spellRadius(p.card)
            groundCircle(p.x, p.y, r, Color(1f, 0.45f, 0.15f, 0.26f * pulse), Color(1f, 0.85f, 0.3f, 0.95f), 3f)
            groundCircle(p.x, p.y, r * 0.5f, null, Color(1f, 0.85f, 0.3f, 0.45f), 1.5f)
            groundLine(p.x - 30f, p.y, p.x + 30f, p.y, 2.5f, Color(1f, 1f, 1f, 0.95f)); groundLine(p.x, p.y - 30f, p.x, p.y + 30f, 2.5f, Color(1f, 1f, 1f, 0.95f))
        } else {
            val h = Arena.TILE / 2
            val ok = true
            if (p.suggested) {
                // The aimed tile is not allowed: show it crossed out in red, with a line to the tile the troop will use instead.
                val red = Color(1f, 0.25f, 0.25f, 0.95f)
                fillGround(p.aimX - h, p.aimY - h, p.aimX + h, p.aimY + h, Color(1f, 0.15f, 0.15f, 0.30f))
                groundLine(p.aimX - h, p.aimY - h, p.aimX + h, p.aimY + h, 3f, red); groundLine(p.aimX - h, p.aimY + h, p.aimX + h, p.aimY - h, 3f, red)
                groundLine(p.aimX, p.aimY, p.x, p.y, 3f, Color(1f, 1f, 0.6f, 0.9f))
            }
            fillGround(p.x - h, p.y - h, p.x + h, p.y + h, Color(0.35f, 1f, 0.35f, 0.45f * pulse))
            val edge = Color(0.85f, 1f, 0.6f, 1f)
            groundLine(p.x - h, p.y - h, p.x + h, p.y - h, 3f, edge); groundLine(p.x - h, p.y + h, p.x + h, p.y + h, 3f, edge)
            groundLine(p.x - h, p.y - h, p.x - h, p.y + h, 3f, edge); groundLine(p.x + h, p.y - h, p.x + h, p.y + h, 3f, edge)
            val r = Footprints.unitRadius(p.card)
            val flip = if (player == 0) 1f else -1f
            for ((dx, dy) in Footprints.spawnOffsets(Footprints.spawnCount(p.card))) {
                groundCircle(p.x + dx, p.y + dy * flip, r, if (ok) Color(1f, 1f, 1f, 0.50f) else Color(1f, 0.3f, 0.3f, 0.5f), if (ok) Color(0.2f, 0.6f, 0.2f, 1f) else Color(0.7f, 0.05f, 0.05f, 1f), 2f)
            }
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

    /**
     * The gold meter: ten small stacks of coins in a row. Each stack holds three coins and fills one coin at a time
     * (the coin that is being earned grows), so the whole row shows the amount from 0 to 10. A numbered gold coin sits at its left end.
     */
    private fun drawElixirBar(elixir: Float, rate: Float) {
        val now = TimeUtils.millis()
        val denied = UiFeedback.deniedAmount()
        val x = bar.x + sin(now * 0.06f) * denied * 5f
        val double = rate > 1f
        val glow = if (double) 0.5f + 0.5f * sin(now * 0.008f) else 0f

        // dark tray under the stacks
        sr.color = Color(0.10f, 0.07f, 0.02f, 1f)
        sr.rect(x - 3f, bar.y - 3f, bar.width + 6f, bar.height + 6f)
        sr.color = Color(0.20f, 0.14f, 0.05f, 1f)
        sr.rect(x, bar.y, bar.width, bar.height)

        val cell = bar.width / 10f
        val cw = cell * 0.78f                       // coin width
        val ch = bar.height * 0.30f                 // coin face height (the ellipse)
        val th = bar.height * 0.17f                 // coin thickness
        val top = Color(GOLD_TOP).lerp(Color(1f, 0.95f, 0.6f, 1f), glow * 0.5f).lerp(Color(0.95f, 0.2f, 0.15f, 1f), denied)
        val side = Color(GOLD_SIDE).lerp(Color(0.95f, 0.45f, 0.1f, 1f), glow * 0.4f).lerp(Color(0.6f, 0.08f, 0.05f, 1f), denied)
        for (i in 0 until 10) {
            val cx = x + cell * (i + 0.5f)
            val base = bar.y + bar.height * 0.10f
            val fill = (elixir - i).coerceIn(0f, 1f) * 3f      // 0..3 coins in this stack
            // empty places for the coins, so the capacity is visible
            sr.color = Color(0.30f, 0.22f, 0.08f, 1f)
            for (k in 0 until 3) sr.ellipse(cx - cw / 2f, base + k * th, cw, ch)
            for (k in 0 until 3) {
                val part = (fill - k).coerceIn(0f, 1f)
                if (part <= 0f) continue
                val w = cw * (0.35f + 0.65f * part)                  // a coin that is being earned grows to full size
                val y = base + k * th
                sr.color = side; sr.rect(cx - w / 2f, y + ch / 2f, w, th); sr.ellipse(cx - w / 2f, y, w, ch)   // edge of the coin
                sr.color = top; sr.ellipse(cx - w / 2f, y + th, w, ch)                                         // its face
                sr.color = Color(top).lerp(Color(1f, 1f, 0.8f, 1f), 0.45f); sr.ellipse(cx - w * 0.28f, y + th + ch * 0.22f, w * 0.56f, ch * 0.56f)
            }
        }

        // numbered gold coin at the left end
        val cx = x
        val cy = bar.y + bar.height / 2f
        sr.color = GOLD_RIM
        sr.circle(cx, cy, badgeR + 3f, 24)
        sr.color = Color(top)
        sr.circle(cx, cy, badgeR, 24)
        sr.color = Color(side).lerp(Color.WHITE, 0.1f)
        sr.circle(cx, cy, badgeR * 0.80f, 24)
        sr.color = Color(top)
        sr.circle(cx, cy, badgeR * 0.70f, 24)
    }

    /** Gold number, "x2" tag and the double-gold banner. Call inside a SpriteBatch begin/end. */
    fun drawElixirText(batch: SpriteBatch, font: BitmapFont, elixir: Float, rate: Float) {
        val prevX = font.data.scaleX
        val prevY = font.data.scaleY
        val cy = bar.y + bar.height / 2f
        font.color = GOLD_TEXT
        font.setUiScale(badgeR / 9.5f)
        layout.setText(font, elixir.toInt().coerceIn(0, 10).toString())
        font.draw(batch, layout, bar.x - layout.width / 2f, cy + layout.height / 2f)
        if (rate > 1f) {
            font.setUiScale(badgeR / 12f)
            font.color = Color(1f, 0.88f, 0.4f, 1f)
            layout.setText(font, "x${rate.toInt()}")
            font.draw(batch, layout, bar.x + bar.width + 8f, cy + layout.height / 2f)
        }
        if (TimeUtils.millis() < bannerUntilMs) {
            val k = ((bannerUntilMs - TimeUtils.millis()) / 3200f).coerceIn(0f, 1f)
            font.setUiScale(badgeR / 6.5f)
            font.color = Color(1f, 0.85f, 0.3f, (k * 3f).coerceAtMost(1f))
            layout.setText(font, "DOUBLE GOLD!")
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
        private val GOLD_TOP = Color(1f, 0.80f, 0.15f, 1f)
        private val GOLD_SIDE = Color(0.74f, 0.50f, 0.06f, 1f)
        private val GOLD_RIM = Color(0.30f, 0.19f, 0.02f, 1f)
        private val GOLD_TEXT = Color(0.33f, 0.19f, 0.0f, 1f)
    }
}
