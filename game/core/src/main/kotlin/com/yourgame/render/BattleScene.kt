package com.yourgame.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.OrthographicCamera
import com.badlogic.gdx.graphics.VertexAttributes.Usage
import com.badlogic.gdx.graphics.g3d.Environment
import com.badlogic.gdx.graphics.g3d.Material
import com.badlogic.gdx.graphics.g3d.Model
import com.badlogic.gdx.graphics.g3d.ModelBatch
import com.badlogic.gdx.graphics.g3d.ModelInstance
import com.badlogic.gdx.graphics.g3d.attributes.BlendingAttribute
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute
import com.badlogic.gdx.graphics.g3d.attributes.IntAttribute
import com.badlogic.gdx.graphics.g3d.environment.DirectionalLight
import com.badlogic.gdx.graphics.g3d.utils.ModelBuilder
import com.badlogic.gdx.graphics.glutils.HdpiUtils
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Quaternion
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.math.Vector3
import com.yourgame.audio.SoundManager
import com.yourgame.shared.AttackEvent
import com.yourgame.shared.Arena
import com.yourgame.shared.Footprints
import com.yourgame.shared.CardType
import com.yourgame.shared.GameStateUpdate
import com.yourgame.shared.SpellEvent
import com.yourgame.shared.TowerType
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The 3D battlefield: tilted orthographic camera, arena, rigged units and towers, projectiles and effects.
 *
 * World (server) coordinates map to 3D as  (x, y) -> (x, height, -y),  so +Y on the server is "up the screen".
 * Feed it server snapshots with [update]; it interpolates, animates and draws them with [render].
 */
class BattleScene {

    // ── Resources ────────────────────────────────────────────────────────────
    private val lib = ModelLibrary()
    private val batch = ModelBatch()
    private val env = Environment().apply {
        set(ColorAttribute(ColorAttribute.AmbientLight, 0.46f, 0.47f, 0.52f, 1f))
        add(DirectionalLight().set(0.82f, 0.80f, 0.72f, -0.5f, -1f, -0.7f))
    }
    private val arenaModel: Model = buildArena()
    private val arena = ModelInstance(arenaModel)
    private val shadowModel: Model = ModelBuilder().createCylinder(
        2f, 0.4f, 2f, 14,
        Material(ColorAttribute.createDiffuse(Color.BLACK), BlendingAttribute(0.30f)),
        (Usage.Position or Usage.Normal).toLong(),
    )

    // ── Camera / viewport ────────────────────────────────────────────────────
    val cam = OrthographicCamera()
    private var vpX = 0
    private var vpY = 0
    private var vpW = 1
    private var vpH = 1
    private var screenW = 1
    private var screenH = 1
    /** Screen pixels per world unit on the ground plane (horizontal). */
    var pxPerUnit = 1f
        private set

    // ── Entities ─────────────────────────────────────────────────────────────
    private val units = HashMap<Int, UnitView>()
    private val dying = ArrayList<UnitView>()
    private val towers = ArrayList<TowerView>()
    private val projectiles = ArrayList<Projectile>()
    private val blasts = ArrayList<Blast>()
    private var lastTick = -1
    private var time = 0f

    private val v1 = Vector3()
    private val v2 = Vector3()
    private val q1 = Quaternion()
    private val q2 = Quaternion()
    private val sc = Vector3()

    init {
        BattleEvents.clear()
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Camera
    // ═════════════════════════════════════════════════════════════════════════

    fun resize(screenW: Int, screenH: Int, trayH: Float) {
        this.screenW = screenW
        this.screenH = screenH
        vpX = 0
        vpY = trayH.toInt()
        vpW = screenW
        vpH = max(1, screenH - trayH.toInt())
        fitCamera()
    }

    /**
     * The board is always shown from the local player's side: player 0 looks up the arena (+y is up the screen),
     * player 1 looks down it, so their own towers are at the bottom of the screen either way.
     */
    fun setViewer(playerIndex: Int) {
        val flip = playerIndex == 1
        if (flip != flipped) {
            flipped = flip
            fitCamera()
        }
    }

    private var flipped = false

    private fun fitCamera() {
        val pitch = Math.toRadians(PITCH_DEG.toDouble()).toFloat()
        val face = if (flipped) 1f else -1f   // which way along z the camera looks
        val dir = Vector3(0f, -sin(pitch), face * kotlin.math.cos(pitch)).nor()
        cam.direction.set(dir)
        cam.up.set(0f, kotlin.math.cos(pitch), face * sin(pitch))   // perpendicular to dir
        val right = Vector3(dir).crs(cam.up).nor()
        val up = Vector3(right).crs(dir).nor()
        cam.up.set(up)

        // Fit the arena's bounding box (with some height for towers) into the viewport.
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        for (x in floatArrayOf(Arena.MIN_X - 24f, Arena.MAX_X + 24f)) for (y in floatArrayOf(0f, 330f)) for (z in floatArrayOf(-Arena.MAX_Y - 24f, -Arena.MIN_Y + 24f)) {
            val rx = x * right.x + y * right.y + z * right.z
            val ry = x * up.x + y * up.y + z * up.z
            minX = min(minX, rx); maxX = max(maxX, rx)
            minY = min(minY, ry); maxY = max(maxY, ry)
        }
        val s = min(vpW / (maxX - minX), vpH / (maxY - minY))
        pxPerUnit = s
        val cx = (minX + maxX) / 2
        val cy = (minY + maxY) / 2
        cam.position.set(right).scl(cx).mulAdd(up, cy).mulAdd(dir, -1500f)
        cam.viewportWidth = vpW / s
        cam.viewportHeight = vpH / s
        cam.near = 1f
        cam.far = 4000f
        cam.update()
    }

    /** Dev/preview only: zoom the camera onto a ground point; [resetFocus] restores the full-arena view. */
    fun focus(x: Float, y: Float, halfWidth: Float) {
        fitCamera()
        val dir = cam.direction
        val hit = Vector3(x, 0f, -y)
        cam.position.set(hit).mulAdd(dir, -1500f)
        cam.viewportWidth = halfWidth * 2
        cam.viewportHeight = halfWidth * 2 * vpH / vpW
        cam.update()
    }

    fun resetFocus() = fitCamera()

    /** Screen tap -> server world coordinates on the ground plane. Returns false if the ray misses the ground. */
    fun pickWorld(screenX: Float, screenY: Float, out: Vector2): Boolean {
        val ray = cam.getPickRay(screenX, screenY, vpX.toFloat(), vpY.toFloat(), vpW.toFloat(), vpH.toFloat())
        if (ray.direction.y >= -1e-4f) return false
        val t = -ray.origin.y / ray.direction.y
        out.set(ray.origin.x + ray.direction.x * t, -(ray.origin.z + ray.direction.z * t))
        return true
    }

    /** Server world position (+ height above ground) -> screen pixels (origin bottom-left). */
    fun project(worldX: Float, worldY: Float, height: Float, out: Vector3): Vector3 {
        out.set(worldX, height, -worldY)
        return cam.project(out, vpX.toFloat(), vpY.toFloat(), vpW.toFloat(), vpH.toFloat())
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Update
    // ═════════════════════════════════════════════════════════════════════════

    fun update(dt: Float, u: GameStateUpdate?) {
        time += dt
        if (u != null && u.tick != lastTick) {
            lastTick = u.tick
            syncSnapshot(u)
        }
        while (true) onAttack(BattleEvents.attacks.poll() ?: break)
        while (true) onSpell(BattleEvents.spells.poll() ?: break)

        units.values.forEach { it.update(dt, time) }
        dying.forEach { it.update(dt, time) }
        dying.removeAll { it.deathT > DEATH_TIME }
        towers.forEach { it.update(dt, time) }
        projectiles.forEach { it.update(dt) }
        projectiles.removeAll { it.done }
        blasts.forEach { it.update(dt) }
        blasts.removeAll { it.done }
    }

    private fun syncSnapshot(u: GameStateUpdate) {
        val seen = HashSet<Int>()
        for (s in u.units) {
            seen += s.id
            val v = units.getOrPut(s.id) { UnitView(s.id, s.card, s.owner, s.isFlying, s.x, s.y) }
            v.tx = s.x; v.ty = s.y; v.hp = s.hp; v.maxHp = s.maxHp
        }
        val gone = units.keys.filter { it !in seen }
        for (id in gone) {
            val v = units.remove(id) ?: continue
            v.deathT = 0f
            dying += v
        }
        if (towers.isEmpty()) u.towers.forEachIndexed { i, t -> towers += TowerView(i, t.type, t.owner, t.x, t.y) }
        u.towers.forEachIndexed { i, t ->
            val tv = towers.getOrNull(i) ?: return@forEachIndexed
            if (tv.alive && !t.alive) blasts += Blast(lib.rig("blast"), t.x, t.y, 20f, if (t.type == TowerType.CASTLE) 330f else 230f, 0.7f, Color(0.9f, 0.75f, 0.5f, 1f), 70f)
            if (tv.alive && !t.alive) SoundManager.sfx("tower_destroyed")
            tv.alive = t.alive; tv.hp = t.hp; tv.maxHp = t.maxHp; tv.setActive(t.active)
        }
    }

    private fun onAttack(e: AttackEvent) {
        val tgtH = targetHeight(e.toX, e.toY)
        if (e.towerIndex >= 0) {
            val tv = towers.getOrNull(e.towerIndex) ?: return
            tv.shoot(e.gun, e.fromX, e.fromY, e.toX, e.toY)
            val castle = tv.type == TowerType.CASTLE
            projectiles += Projectile(
                rig = lib.rig(if (castle) "cannonball" else "arrow"), sourceRig = tv.rig, muzzle = tv.muzzle(e.gun), owner = e.owner,
                delay = 0.04f, speed = if (castle) 950f else 1400f, arc = if (castle) 0.16f else 0.07f,
                toX = e.toX, toY = e.toY, toH = tgtH, scale = if (castle) 1f else 1.5f,
                sfx = if (castle) "cannon" else "bow", sfxVolume = if (castle) 0.9f else 0.55f,
                onHit = { spark(e.toX, e.toY, tgtH, 16f, Color(1f, 0.9f, 0.6f, 1f)) },
            )
            return
        }
        val card = e.card ?: return
        val v = units[e.attackerId] ?: return
        v.startAttack(e.toX, e.toY)
        if (!e.ranged) {
            blasts += Blast(lib.rig("blast"), e.toX, e.toY, tgtH, 15f, 0.16f, Color(1f, 0.95f, 0.8f, 1f), delay = Poses.ATTACK_DURATION * 0.42f, sound = "hit")
            return
        }
        val (model, speed, delay) = when (card) {
            CardType.ARCHER    -> Triple("arrow", 1200f, Poses.ATTACK_DURATION * 0.44f)
            CardType.SLINGERS -> Triple("arrow", 1000f, Poses.ATTACK_DURATION * 0.42f)
            CardType.SHARPSHOOTER  -> Triple("arrow", 2200f, Poses.ATTACK_DURATION * 0.44f)
            CardType.RIFLEMAN -> Triple("bullet", 2400f, Poses.ATTACK_DURATION * 0.40f)
            else               -> Triple("orb", 850f, Poses.ATTACK_DURATION * 0.35f)
        }
        projectiles += Projectile(
            rig = lib.rig(model), sourceRig = v.rig, muzzle = "muzzle", owner = e.owner, delay = delay,
            speed = speed, arc = when (card) { CardType.ARCHER -> 0.08f; CardType.SLINGERS -> 0.12f; CardType.SHARPSHOOTER -> 0.03f; else -> 0f },
            toX = e.toX, toY = e.toY, toH = tgtH, scale = 1f,
            sfx = when (card) { CardType.ARCHER, CardType.SHARPSHOOTER -> "bow"; CardType.RIFLEMAN -> "gun"; else -> "spit" }, sfxVolume = 0.6f,
            onHit = { spark(e.toX, e.toY, tgtH, 13f, if (card == CardType.BATS) Color(0.8f, 0.5f, 1f, 1f) else Color(1f, 0.95f, 0.7f, 1f)) },
        )
    }

    private fun onSpell(e: SpellEvent) {
        val r = e.radius
        if (e.card == CardType.SHOCK) { onShock(e); return }
        SoundManager.sfx("fireball", 0.9f)
        // A server that delays the damage tells us how long the flight is: lob it from the caster's castle
        // tower in a high arc that lands exactly when the damage does. (flightMs == 0: old instant dash.)
        val lobbed = e.flightMs > 0
        val castleY = Arena.castleY(e.owner)
        projectiles += Projectile(
            rig = lib.rig("fireball"), sourceRig = null, muzzle = "", owner = e.owner, delay = 0f,
            speed = 2300f, arc = if (lobbed) 0.3f else 0f, toX = e.x, toY = e.y, toH = 8f, scale = 1.4f,
            fromOverride = if (lobbed) Vector3(Arena.CASTLE_X, 110f * CASTLE_SCALE, -castleY) else Vector3(e.x - 260f, 620f, -(e.y - 260f)),
            duration = e.flightMs / 1000f,
            onHit = {
                SoundManager.sfx("explosion")
                blasts += Blast(lib.rig("blast"), e.x, e.y, 6f, r, 0.55f, Color(1f, 0.55f, 0.15f, 1f), squash = 0.55f)
                blasts += Blast(lib.rig("blast"), e.x, e.y, 6f, r * 0.6f, 0.35f, Color(1f, 0.9f, 0.4f, 1f), squash = 0.8f)
            },
        )
    }

    /** Shock strikes (almost) at once: a pale ring on the ground plus a tall flash where the bolt hits. */
    private fun onShock(e: SpellEvent) {
        val d = e.flightMs / 1000f
        SoundManager.sfx("shock", 0.9f)
        blasts += Blast(lib.rig("blast"), e.x, e.y, 4f, e.radius, 0.35f, Color(0.55f, 0.85f, 1f, 1f), squash = 0.25f, delay = d)
        blasts += Blast(lib.rig("blast"), e.x, e.y, 4f, e.radius * 0.35f, 0.25f, Color(1f, 1f, 1f, 1f), rise = 120f, squash = 2.4f, delay = d)
    }

    private fun spark(x: Float, y: Float, h: Float, r: Float, c: Color) {
        blasts += Blast(lib.rig("blast"), x, y, h, r, 0.16f, c)
    }

    /** Best-guess height of whatever is at (x, y), so projectiles aim at chests / wings rather than the floor. */
    private fun targetHeight(x: Float, y: Float): Float {
        for (u in units.values) if (hypot(u.x - x, u.y - y) < 40f) return u.centerHeight()
        for (t in towers) if (Arena.distToTower(t.type, t.x, t.y, x, y) < 20f) return 48f * (if (t.castle) CASTLE_SCALE else TOWER_SCALE)
        return 24f
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Render
    // ═════════════════════════════════════════════════════════════════════════

    fun render() {
        HdpiUtils.glViewport(vpX, vpY, vpW, vpH)
        Gdx.gl.glClear(GL20.GL_DEPTH_BUFFER_BIT)
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthFunc(GL20.GL_LEQUAL)

        batch.begin(cam)
        batch.render(arena, env)
        towers.forEach { it.render(batch, env) }
        for (u in units.values) u.render(batch, env)
        for (u in dying) u.render(batch, env)
        projectiles.forEach { it.render(batch, env) }
        blasts.forEach { it.render(batch, env) }
        batch.end()

        Gdx.gl.glDisable(GL20.GL_DEPTH_TEST)
        HdpiUtils.glViewport(0, 0, screenW, screenH)
    }

    /** Health bars for the 2D overlay: (centre x px, y px, width px, height px, hp, maxHp). */
    fun forEachHealthBar(cb: (Float, Float, Float, Float, Int, Int) -> Unit) {
        val s = pxPerUnit
        for (t in towers) {
            if (!t.alive) continue
            val castle = t.type == TowerType.CASTLE
            val p = project(t.x, t.y, if (castle) 150f * CASTLE_SCALE else 132f * TOWER_SCALE, v1)
            cb(p.x, p.y + 4f, (if (castle) 110f * CASTLE_SCALE else 84f * TOWER_SCALE) * s, max(4f, 11f * 2f * s), t.hp, t.maxHp)
        }
        for (u in units.values) {
            val p = project(u.x, u.y, u.topHeight(), v1)
            cb(p.x, p.y + 3f, 48f * s, max(3.5f, 8f * s), u.hp, u.maxHp)
        }
    }

    fun dispose() {
        batch.dispose()
        lib.dispose()
        arenaModel.dispose()
        shadowModel.dispose()
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Entities
    // ═════════════════════════════════════════════════════════════════════════

    private inner class UnitView(
        val id: Int, val card: CardType, val owner: Int, val flying: Boolean, startX: Float, startY: Float,
    ) {
        val rig = lib.rig(ModelLibrary.modelFor(card)).also { it.setTeamColor(teamColor(owner)); it.setGlowColor(glowFor(card)) }
        private val shadow = ModelInstance(shadowModel)
        private val pose = PoseInput()
        var x = startX; var y = startY
        var tx = startX; var ty = startY
        var hp = 1; var maxHp = 1
        var deathT = -1f
        private var yaw = if (owner == 0) PI.toFloat() else 0f
        private var attackYaw = yaw
        private var attackT = -1f
        private var spawnT = 0f
        private var walk = 0f
        private var phase = 0f
        private val stride = when (card) { CardType.GIANT -> 0.11f; CardType.BATS -> 0.08f; CardType.SCAMPS, CardType.SLINGERS, CardType.SKELETONS -> 0.24f; else -> 0.17f }
        private val modelScale = UNIT_SCALE * when (card) { CardType.GIANT -> 1.5f; CardType.IRONCLAD -> 1.25f; CardType.KNIGHT, CardType.RAIDERS -> 1.1f; else -> if (Footprints.weightClass(card).let { it == Footprints.WeightClass.TINY || it == Footprints.WeightClass.LIGHT }) 0.88f else 1f }
        private val hover = if (flying) 44f * UNIT_SCALE else 0f

        fun topHeight() = (when (card) {
            CardType.GIANT -> 80f; CardType.IRONCLAD -> 62f; CardType.KNIGHT -> 56f; CardType.RIFLEMAN -> 62f
            CardType.BATS -> 32f; CardType.SCAMPS, CardType.SLINGERS, CardType.SKELETONS -> 38f; CardType.SHARPSHOOTER -> 60f; else -> 52f
        }) * modelScale + hover

        fun centerHeight() = topHeight() * 0.55f

        fun startAttack(toX: Float, toY: Float) {
            attackT = 0f
            attackYaw = atan2(toX - x, -(toY - y))
        }

        fun update(dt: Float, time: Float) {
            if (deathT >= 0f) { deathT += dt; pose.attack = -1f; Poses.poseUnit(card, rig, pose); return }
            val ox = x; val oy = y
            if (hypot(tx - x, ty - y) > 250f) { x = tx; y = ty }
            else { val k = 1f - exp(-dt * 18f); x += (tx - x) * k; y += (ty - y) * k }
            val moved = hypot(x - ox, y - oy)
            val speed = if (dt > 0f) moved / dt else 0f
            walk += ((speed / 18f).coerceIn(0f, 1f) - walk) * min(1f, dt * 10f)
            phase += moved * stride
            spawnT = min(1f, spawnT + dt / 0.3f)
            if (attackT >= 0f) { attackT += dt; if (attackT > Poses.ATTACK_DURATION) attackT = -1f }

            val dx = tx - x; val dy = ty - y
            val desired = when {
                attackT >= 0f -> attackYaw
                hypot(dx, dy) > 2f && walk > 0.15f -> atan2(dx, -dy)
                else -> yaw
            }
            yaw = approachAngle(yaw, desired, dt * 14f)

            pose.walk = walk; pose.phase = phase; pose.time = time + id * 0.37f
            pose.attack = if (attackT >= 0f) attackT / Poses.ATTACK_DURATION else -1f
            Poses.poseUnit(card, rig, pose)
        }

        fun render(b: ModelBatch, env: Environment) {
            var s = modelScale
            var lift = hover
            var roll = 0f
            if (deathT >= 0f) {
                val t = (deathT / DEATH_TIME).coerceIn(0f, 1f)
                s *= 1f - t * t
                roll = t * 1.2f
                lift += t * 6f
            } else if (spawnT < 1f) {
                s *= spawnT * spawnT * (3 - 2 * spawnT) * (1f + 0.18f * sin(spawnT * PI.toFloat()))
                lift += (1f - spawnT) * 40f
            }
            rig.instance.transform.idt().translate(x, lift, -y).rotateRad(Vector3.Y, yaw).rotateRad(Vector3.Z, roll).scale(s, s, s)
            b.render(rig.instance, env)
            val ss = (if (flying) 8f else 13f) * s
            shadow.transform.idt().translate(x, 0.6f, -y).scale(ss, 1f, ss)
            b.render(shadow, env)
        }
    }

    private inner class TowerView(val index: Int, val type: TowerType, val owner: Int, val x: Float, val y: Float) {
        val castle = type == TowerType.CASTLE
        val rig = lib.rig(if (castle) "tower_castle" else "tower_small").also { it.setTeamColor(teamColor(owner)); it.setGlowColor(Color(1f, 0.8f, 0.3f, 1f)) }
        private val ruins = lib.rig("ruins").also { it.setTeamColor(teamColor(owner)) }
        var alive = true
        var hp = 1; var maxHp = 1
        private val rootYaw = if (owner == 0) PI.toFloat() else 0f
        private val turretYaw = FloatArray(2)
        private val aimYaw = FloatArray(2)
        private val since = floatArrayOf(99f, 99f)
        /** Model side of cannon 0 / 1: the model of player 0 is turned round, so its left cannon (gun 0) is the model's right one. */
        private val sides = if (owner == 0) arrayOf("r", "l") else arrayOf("l", "r")
        private var active = !castle
        private var awake = if (castle) 0f else 1f

        fun setActive(a: Boolean) {
            if (a && !active && castle && alive) SoundManager.sfx("cannon")     // the castle wakes up
            active = a
        }

        fun muzzle(gun: Int) = if (castle) "muzzle_${sides[gun.coerceIn(0, 1)]}" else "muzzle"

        fun shoot(gun: Int, fromX: Float, fromY: Float, toX: Float, toY: Float) {
            val g = gun.coerceIn(0, 1)
            since[g] = 0f
            aimYaw[g] = wrap(atan2(toX - fromX, -(toY - fromY)) - rootYaw)
        }

        fun update(dt: Float, time: Float) {
            for (g in 0..1) { since[g] += dt; turretYaw[g] = approachAngle(turretYaw[g], aimYaw[g], dt * 10f) }
            awake = if (active) minOf(1f, awake + dt * 1.6f) else maxOf(0f, awake - dt * 3f)
            if (alive) Poses.poseTower(castle, rig, turretYaw, since, sides, awake, time + index)
        }

        fun render(b: ModelBatch, env: Environment) {
            if (alive) {
                val sc = if (castle) CASTLE_SCALE else TOWER_SCALE
                rig.instance.transform.idt().translate(x, 0f, -y).rotateRad(Vector3.Y, rootYaw).scale(sc, sc, sc)
                b.render(rig.instance, env)
            } else {
                val s = if (castle) 1.35f * CASTLE_SCALE else TOWER_SCALE
                ruins.instance.transform.idt().translate(x, 0f, -y).rotateRad(Vector3.Y, rootYaw).scale(s, s, s)
                b.render(ruins.instance, env)
            }
        }
    }

    private inner class Projectile(
        val rig: Rig, val sourceRig: Rig?, val muzzle: String, val owner: Int, var delay: Float,
        val speed: Float, val arc: Float, val toX: Float, val toY: Float, val toH: Float, val scale: Float,
        val fromOverride: Vector3? = null, val sfx: String? = null, val sfxVolume: Float = 1f,
        /** When > 0 the flight takes exactly this many seconds, whatever the distance (overrides [speed]). */
        val duration: Float = 0f,
        val onHit: () -> Unit,
    ) {
        var done = false
        private var launched = false
        private val from = Vector3()
        private val to = Vector3(toX, toH, -toY)
        private val pos = Vector3()
        private var travelled = 0f
        private var total = 1f

        fun update(dt: Float) {
            if (!launched) {
                delay -= dt
                if (delay > 0f) return
                from.set(fromOverride ?: muzzlePos())
                total = max(1f, from.dst(to))
                launched = true
                sfx?.let { SoundManager.sfx(it, sfxVolume) }
            }
            travelled += (if (duration > 0f) total / duration else speed) * dt
            if (travelled >= total) { done = true; onHit(); return }
            val t = travelled / total
            pos.set(from).lerp(to, t)
            pos.y += arc * total * 4f * t * (1f - t)
        }

        private fun muzzlePos(): Vector3 {
            val out = Vector3()
            val src = sourceRig
            if (src != null && src.worldPos(muzzle, out) != null) return out
            return out.set(to.x, 30f, to.z)
        }

        fun render(b: ModelBatch, env: Environment) {
            if (!launched || done) return
            // Orient +Z along the velocity (ground-plane lerp plus the arc's slope).
            val t = travelled / total
            v2.set(to).sub(from)
            v2.y += arc * total * 4f * (1f - 2f * t)
            v2.nor()
            val yaw = atan2(v2.x, v2.z)
            val pitch = -kotlin.math.asin(v2.y.coerceIn(-1f, 1f))
            q1.setFromAxisRad(0f, 1f, 0f, yaw)
            q2.setFromAxisRad(1f, 0f, 0f, pitch)
            q1.mul(q2)
            sc.set(scale, scale, scale)
            rig.instance.transform.set(pos, q1, sc)
            b.render(rig.instance, env)
        }
    }

    /** A growing, fading glow sphere: explosions, hit sparks, tower collapse puffs. */
    private inner class Blast(
        val rig: Rig, val x: Float, val y: Float, val h: Float, val radius: Float, val duration: Float, color: Color,
        val rise: Float = 0f, val squash: Float = 1f, var delay: Float = 0f, val sound: String? = null,
    ) {
        var done = false
        private var t = 0f
        private var soundPlayed = false

        init { rig.setGlowColor(color) }

        fun update(dt: Float) {
            if (delay > 0f) { delay -= dt; return }
            if (!soundPlayed) { soundPlayed = true; sound?.let { SoundManager.sfx(it, 0.55f) } }
            t += dt
            if (t >= duration) done = true
        }

        fun render(b: ModelBatch, env: Environment) {
            if (delay > 0f || done) return
            val k = (t / duration).coerceIn(0f, 1f)
            val r = radius * (1f - (1f - k) * (1f - k))
            rig.setOpacity(1f - k * k)
            rig.instance.transform.idt().translate(x, h + rise * k, -y).scale(r, r * squash, r)
            b.render(rig.instance, env)
        }
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Helpers
    // ═════════════════════════════════════════════════════════════════════════

    private fun wrap(a: Float): Float {
        var r = a
        while (r > PI) r -= (2 * PI).toFloat()
        while (r < -PI) r += (2 * PI).toFloat()
        return r
    }

    private fun approachAngle(cur: Float, target: Float, rate: Float): Float = cur + wrap(target - cur) * min(1f, rate)

    private fun teamColor(owner: Int) = if (owner == 0) TEAM_BLUE else TEAM_RED

    private fun glowFor(card: CardType) = when (card) {
        CardType.IRONCLAD -> Color(0.3f, 0.9f, 1f, 1f)
        CardType.RIFLEMAN  -> Color(1f, 0.8f, 0.3f, 1f)
        else                -> Color(1f, 0.6f, 0.2f, 1f)
    }

    // ── Static arena geometry ─────────────────────────────────────────────────

    private fun buildArena(): Model {
        val mb = ModelBuilder()
        mb.begin()
        val mat = Material(ColorAttribute.createDiffuse(Color.WHITE), IntAttribute.createCullFace(GL20.GL_NONE))
        val part = mb.part("arena", GL20.GL_TRIANGLES, (Usage.Position or Usage.Normal or Usage.ColorUnpacked).toLong(), mat)
        val m = Matrix4()

        // x0..x1 / y0..y1 are server coordinates; y is the height above the ground.
        fun quad(x0: Float, y0: Float, x1: Float, y1: Float, h: Float, c: Color) {
            part.setColor(c)
            part.rect(x0, h, -y0, x1, h, -y0, x1, h, -y1, x0, h, -y1, 0f, 1f, 0f)
        }
        fun box(cx: Float, cy: Float, h0: Float, w: Float, d: Float, h: Float, c: Color) {
            part.setColor(c)
            part.setVertexTransform(m.setToTranslation(cx, h0 + h / 2, -cy))
            part.box(w, h, d)
            part.setVertexTransform(null)
        }

        val grassA = Color(0.34f, 0.66f, 0.28f, 1f)
        val grassB = Color(0.30f, 0.61f, 0.25f, 1f)
        val cols = ((Arena.MAX_X - Arena.MIN_X) / Arena.TILE).toInt()
        val rows = ((Arena.MAX_Y - Arena.MIN_Y) / Arena.TILE).toInt()
        for (i in 0 until cols) for (j in 0 until rows) {
            val x0 = Arena.MIN_X + i * Arena.TILE; val y0 = Arena.MIN_Y + j * Arena.TILE
            quad(x0, y0, x0 + Arena.TILE, y0 + Arena.TILE, 0f, if ((i + j) % 2 == 0) grassA else grassB)
        }
        // River + sand banks (impassable for ground troops except on the bridges)
        val rx0 = Arena.MIN_X; val rx1 = Arena.MAX_X
        quad(rx0, Arena.RIVER_Y0 + 2f, rx1, Arena.RIVER_Y1 - 2f, 0.5f, Color(0.86f, 0.78f, 0.56f, 1f))
        quad(rx0, Arena.RIVER_Y0 + 16f, rx1, Arena.RIVER_Y1 - 16f, 1.0f, Color(0.24f, 0.50f, 0.86f, 1f))
        quad(rx0, Arena.RIVER_MID - 4f, rx1, Arena.RIVER_MID + 4f, 1.4f, Color(0.45f, 0.70f, 0.95f, 1f))
        // Dirt roads from each bridge to the tower its lane leads to (middle: the castle, sides: the tower),
        // one tile wide like the bridges, and a stone platform under every tower.
        val road = Color(0.74f, 0.63f, 0.42f, 1f); val roadEdge = Color(0.62f, 0.52f, 0.34f, 1f)
        val stone = Color(0.62f, 0.62f, 0.66f, 1f); val stoneDark = Color(0.46f, 0.47f, 0.52f, 1f)
        for (p in 0..1) {
            val bankY = if (p == 0) Arena.RIVER_Y0 + 2f else Arena.RIVER_Y1 - 2f
            for (bx in Arena.BRIDGES) {
                val castle = bx == Arena.CENTER_BRIDGE_X
                val towerY = if (castle) Arena.castleY(p) else Arena.towerY(p)
                val ya = minOf(bankY, towerY); val yb = maxOf(bankY, towerY)
                val half = Arena.BRIDGE_HALF
                quad(bx - half - 6f, ya, bx + half + 6f, yb, 0.3f, roadEdge)
                quad(bx - half, ya, bx + half, yb, 0.4f, road)
            }
            for (type in listOf(TowerType.TOWER, TowerType.CASTLE)) for (tx in if (type == TowerType.CASTLE) floatArrayOf(Arena.CASTLE_X) else floatArrayOf(Arena.TOWER_LEFT_X, Arena.TOWER_RIGHT_X)) {
                val ty = if (type == TowerType.CASTLE) Arena.castleY(p) else Arena.towerY(p)
                val hw = Arena.towerHalfW(type); val hh = Arena.towerHalfH(type)
                box(tx, ty, 0f, hw * 2 + 12f, hh * 2 + 12f, 10f, stoneDark)
                box(tx, ty, 10f, hw * 2 - 8f, hh * 2 - 8f, 4f, stone)
            }
        }
        // Bridges: three lanes, the middle one runs straight at the castles
        for (bx in Arena.BRIDGES) {
            box(bx, Arena.RIVER_MID, 0f, Arena.BRIDGE_HALF * 2 - 4f, 210f, 7f, Color(0.60f, 0.42f, 0.26f, 1f))
            for (k in -4..4) box(bx, Arena.RIVER_MID + k * 22f, 7f, Arena.BRIDGE_HALF * 2 - 8f, 2f, 1f, Color(0.45f, 0.31f, 0.19f, 1f))
            for (sx in intArrayOf(-1, 1)) box(bx + sx * (Arena.BRIDGE_HALF - 5f), Arena.RIVER_MID, 7f, 7f, 212f, 12f, Color(0.5f, 0.5f, 0.55f, 1f))
        }
        // Arena rim
        val rim = Color(0.46f, 0.47f, 0.52f, 1f)
        val cx = (Arena.MIN_X + Arena.MAX_X) / 2; val cy = (Arena.MIN_Y + Arena.MAX_Y) / 2
        val w = Arena.MAX_X - Arena.MIN_X; val h = Arena.MAX_Y - Arena.MIN_Y
        box(Arena.MIN_X - 10f, cy, 0f, 20f, h + 40f, 12f, rim)
        box(Arena.MAX_X + 10f, cy, 0f, 20f, h + 40f, 12f, rim)
        box(cx, Arena.MIN_Y - 10f, 0f, w + 40f, 20f, 12f, rim)
        box(cx, Arena.MAX_Y + 10f, 0f, w + 40f, 20f, 12f, rim)
        return mb.end()
    }

    companion object {
        const val PITCH_DEG = 62f
        const val DEATH_TIME = 0.5f
        /** Units are modelled at roughly collision size; this enlarges them so they read well on a phone screen. */
        const val UNIT_SCALE = 2.25f
        /** Tower models are scaled up to fill their footprint (3 x 3 tiles; the castle 5 x 3 on a platform). */
        const val TOWER_SCALE = 2.3f
        const val CASTLE_SCALE = 2.5f
        val TEAM_BLUE = Color(0.22f, 0.45f, 0.98f, 1f)
        val TEAM_RED = Color(0.94f, 0.24f, 0.24f, 1f)
    }
}
