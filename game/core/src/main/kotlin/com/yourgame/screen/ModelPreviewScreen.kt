package com.yourgame.screen

import com.yourgame.input.PlacementPreview
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.ScreenAdapter
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.PixmapIO
import com.badlogic.gdx.utils.BufferUtils
import com.badlogic.gdx.utils.ScreenUtils
import com.yourgame.StrifelandsGame
import com.yourgame.network.ClientGameState
import com.yourgame.network.Phase
import com.yourgame.render.ArenaRenderer
import com.yourgame.render.BattleEvents
import com.yourgame.shared.Arena
import com.yourgame.shared.AttackEvent
import com.yourgame.shared.CardType
import com.yourgame.shared.GameStateUpdate
import com.yourgame.shared.SpellEvent
import com.yourgame.shared.TowerState
import com.yourgame.shared.TowerType
import com.yourgame.shared.UnitState
import com.yourgame.ui.CardHandUI
import kotlin.math.hypot

/**
 * Dev tool: a scripted fake battle rendered with the real [ArenaRenderer] — no server needed.
 *
 *   ./gradlew :game:desktop:run -Ppreview
 *
 * Optional screenshots (for checking art / animation without playing):
 *   -Ppreview.script="2.5@500,880,230=C:/tmp/a.png;6@300,700,120=C:/tmp/b.png"
 * Each entry is `seconds@focusX,focusY,halfWidthInWorldUnits=file.png`; the process exits after the last one.
 */
class ModelPreviewScreen(private val game: StrifelandsGame) : ScreenAdapter() {

    private class Shot(val at: Float, val fx: Float, val fy: Float, val hw: Float, val path: String)

    private val arena = ArenaRenderer()
    private val cardUI = CardHandUI(game.font)
    private val sim = Sim()
    private val timer = com.yourgame.ui.MatchTimerUI(game.font)
    private val timerSr = com.badlogic.gdx.graphics.glutils.ShapeRenderer()
    private var elapsed = 0f
    private var acc = 0f
    private var state = ClientGameState(phase = Phase.IN_GAME, playerIndex = System.getProperty("preview.viewer")?.toIntOrNull() ?: 0)
    private val shots: List<Shot> = (System.getProperty("preview.script") ?: "").split(';').filter { it.isNotBlank() }.map {
        val (head, path) = it.split('=', limit = 2)
        val (at, rest) = head.split('@')
        val (fx, fy, hw) = rest.split(',').map(String::toFloat)
        Shot(at.toFloat(), fx, fy, hw, path)
    }
    private var shotIdx = 0

    override fun show() {
        if (System.getProperty("preview.mute") == null) com.yourgame.audio.SoundManager.playMusic("battle")
        doResize(Gdx.graphics.width, Gdx.graphics.height)
    }
    override fun resize(width: Int, height: Int) = doResize(width, height)

    private fun doResize(w: Int, h: Int) {
        cardUI.resize(w.toFloat())
        timer.resize(w.toFloat(), h.toFloat())
        arena.resize(w, h, cardUI.trayH)
    }

    override fun render(delta: Float) {
        val dt = delta.coerceAtMost(0.05f)
        elapsed += dt
        acc += dt
        while (acc >= 0.05f) { acc -= 0.05f; state = state.copy(lastUpdate = sim.step()) }

        Gdx.gl.glClearColor(0.05f, 0.05f, 0.05f, 1f)
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT)
        val shot = shots.getOrNull(shotIdx)
        if (shot != null && elapsed >= shot.at - 0.05f) arena.scene.focus(shot.fx, shot.fy, shot.hw)
        arena.render(state, game.camera.combined, dt)
        if (System.getProperty("preview.overlay") != null) {
            // -Ppreview.overlay=<CARD>@<x>,<y> shows the selection overlay and the draft of that card at that world point
            val spec = System.getProperty("preview.overlay")
            val parts = spec.split("@")
            val card = runCatching { com.yourgame.shared.CardType.valueOf(parts[0]) }.getOrNull() ?: com.yourgame.shared.CardType.KNIGHT
            val spell = com.yourgame.shared.Footprints.isSpell(card)
            arena.renderSelectionOverlay(state.playerIndex, game.camera.combined, spell, state.lastUpdate?.towers ?: emptyList())
            val xy = parts.getOrNull(1)?.split(",")?.map { it.toFloat() }
            if (xy != null) PlacementPreview.of(card, state.playerIndex, xy[0], xy[1], state.lastUpdate?.towers ?: emptyList())
                ?.let { arena.renderPlacementPreview(it, game.camera.combined, state.playerIndex) }
        }
        cardUI.renderShapes(game.camera.combined, Gdx.graphics.width.toFloat(), state.lastUpdate?.myElixir ?: 0f, 2)
        state.lastUpdate?.let { timer.drawShapes(game.camera.combined, timerSr, it) }
        game.batch.projectionMatrix = game.camera.combined
        game.batch.begin()
        state.lastUpdate?.let { timer.drawText(game.batch, it) }
        cardUI.drawGlyphs(game.batch, Gdx.graphics.width.toFloat(), state.lastUpdate?.myElixir ?: 0f, 2)
        state.lastUpdate?.let { arena.drawElixirText(game.batch, game.font, it.myElixir, it.elixirRate) }
        game.batch.end()

        if (shot != null && elapsed >= shot.at) {
            save(shot.path)
            shotIdx++
            arena.scene.resetFocus()
            if (shotIdx >= shots.size) Gdx.app.exit()
        }
    }

    private fun save(path: String) {
        val w = Gdx.graphics.backBufferWidth
        val h = Gdx.graphics.backBufferHeight
        val pixels = ScreenUtils.getFrameBufferPixels(0, 0, w, h, true)
        val pm = Pixmap(w, h, Pixmap.Format.RGBA8888)
        BufferUtils.copy(pixels, 0, pm.pixels, pixels.size)
        PixmapIO.writePNG(Gdx.files.absolute(path), pm)
        pm.dispose()
        println("[Preview] saved $path")
    }

    override fun dispose() {
        arena.dispose()
        cardUI.dispose()
    }

    // ── Scripted battle ──────────────────────────────────────────────────────

    private class PU(
        val id: Int, val card: CardType, val owner: Int, var x: Float, var y: Float,
        val aimX: Float, val aimY: Float, val period: Int, val ranged: Boolean,
        val vx: Float = 0f, val vy: Float = 0f, val range: Float = 0f,
    ) {
        val flying get() = card == CardType.MINIONS
        val maxHp = 1000
        var hp = 1000
        var alive = true
        var homeX = x; var homeY = y
    }

    private inner class Sim {
        var tick = 0
        val units = ArrayList<PU>()
        // The scripted scene was written for a smaller field; everything is moved by (OX, OY) onto the current one.
        private val OX = 450f; private val OY = 500f
        val towers = listOf(
            TowerState(TowerType.PRINCESS, Arena.PRINCESS_LEFT_X, Arena.princessY(0), 1400, 1400, 0, true),
            TowerState(TowerType.KING, Arena.KING_X, Arena.kingY(0), 2400, 1900, 0, true),
            TowerState(TowerType.PRINCESS, Arena.PRINCESS_RIGHT_X, Arena.princessY(0), 1400, 900, 0, true),
            TowerState(TowerType.PRINCESS, Arena.PRINCESS_LEFT_X, Arena.princessY(1), 1400, 1400, 1, true),
            TowerState(TowerType.KING, Arena.KING_X, Arena.kingY(1), 2400, 2400, 1, true),
            TowerState(TowerType.PRINCESS, Arena.PRINCESS_RIGHT_X, Arena.princessY(1), 1400, 0, 1, false),
        )
        var nextId = 1

        init {
            // Melee duels
            add(CardType.KNIGHT, 0, 160f, 820f, 160f, 900f, 22, false)
            add(CardType.KNIGHT, 1, 160f, 900f, 160f, 820f, 22, false)
            add(CardType.BARBARIANS, 0, 330f, 780f, 360f, 860f, 20, false)
            add(CardType.BARBARIANS, 0, 400f, 780f, 360f, 860f, 20, false)
            add(CardType.MINI_PEKKA, 1, 360f, 860f, 360f, 780f, 36, false)
            // Ranged
            add(CardType.ARCHER, 0, 560f, 640f, 600f, 1000f, 24, true)
            add(CardType.ARCHER, 0, 630f, 640f, 600f, 1000f, 24, true)
            add(CardType.MUSKETEER, 1, 600f, 1000f, 560f, 640f, 22, true)
            // Giant + minions
            add(CardType.GIANT, 0, 820f, 820f, 820f, 900f, 30, false)
            for (dx in floatArrayOf(-40f, 0f, 40f)) add(CardType.MINIONS, 1, 820f + dx, 960f + abs(dx) * 0.4f, 820f, 820f, 20, true)
            // Walkers
            add(CardType.KNIGHT, 0, 100f, 400f, 0f, 0f, 0, false, vx = 60f)
            add(CardType.GIANT, 1, 500f, 1250f, 0f, 0f, 0, false, vy = -40f)
            add(CardType.MINIONS, 0, 300f, 450f, 0f, 0f, 0, true, vx = 80f, vy = 40f)
            add(CardType.ARCHER, 1, 700f, 1300f, 0f, 0f, 0, true, vx = -60f)
        }

        private fun abs(f: Float) = kotlin.math.abs(f)

        private fun add(card: CardType, owner: Int, x: Float, y: Float, ax: Float, ay: Float, period: Int, ranged: Boolean, vx: Float = 0f, vy: Float = 0f) {
            units += PU(nextId++, card, owner, x + OX, y + OY, ax + OX, ay + OY, period, ranged, vx, vy)
        }

        fun step(): GameStateUpdate {
            tick++
            val attacks = ArrayList<AttackEvent>()
            val spells = ArrayList<SpellEvent>()
            for (u in units) {
                if (!u.alive) continue
                if (u.vx != 0f || u.vy != 0f) {
                    u.x += u.vx / 20f; u.y += u.vy / 20f
                    if (hypot(u.x - u.homeX, u.y - u.homeY) > 220f) { u.homeX = u.x; u.homeY = u.y; reverse(u) }
                } else if (u.period > 0 && tick % u.period == 0) {
                    attacks += AttackEvent(u.id, -1, u.card, u.owner, u.x, u.y, u.aimX, u.aimY, u.ranged)
                }
            }
            // Towers shoot at fixed spots
            fun shoot(i: Int, tx: Float, ty: Float) { val t = towers[i]; attacks += AttackEvent(towerIndex = i, owner = t.owner, fromX = t.x, fromY = t.y, toX = tx + OX, toY = ty + OY, ranged = true) }
            if (tick % 20 == 0) shoot(3, 160f, 820f)
            if (tick % 24 == 0) shoot(4, 600f, 800f)
            if (tick % 20 == 10) shoot(0, 160f, 900f)
            if (tick % 24 == 12) shoot(1, 360f, 860f)

            // A death and a respawn, then a fireball
            val victim = units[1]
            if (tick == 100) victim.alive = false
            if (tick == 160) { victim.alive = true; victim.hp = victim.maxHp }
            if (tick == 200) spells += SpellEvent(CardType.FIREBALL, 0, 560f + OX, 880f + OY, 350f, flightMs = 1200)

            val remaining = (66_000L - tick * 50L).coerceAtLeast(0L)   // double elixir starts after 6s
            BattleEvents.attacks.addAll(attacks)
            BattleEvents.spells.addAll(spells)
            return GameStateUpdate(
                tick = tick, timeRemainingMs = if (OVERTIME) 41_000L else if (remaining > 60_000L) 150_000L else remaining, overtime = OVERTIME, myElixir = (tick / 20f * 1.4f) % 10.4f, opponentElixir = 5f,
                elixirRate = if (OVERTIME || remaining <= 60_000L) 2f else 1f,
                units = units.filter { it.alive }.map {
                    val hp = (it.maxHp * (0.35f + 0.65f * (0.5f + 0.5f * kotlin.math.sin(tick / 30f + it.id)))).toInt()
                    UnitState(it.id, it.card, it.x, it.y, hp, it.maxHp, it.owner, it.flying)
                },
                towers = towers, attacks = attacks, spells = spells,
            )
        }

        private fun reverse(u: PU) {
            val i = units.indexOf(u)
            units[i] = PU(u.id, u.card, u.owner, u.x, u.y, u.aimX, u.aimY, u.period, u.ranged, -u.vx, -u.vy)
        }
    }
}

private val OVERTIME = System.getProperty("preview.overtime") != null
