package com.yourgame.screen

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.ScreenAdapter
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.OrthographicCamera
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.PixmapIO
import com.badlogic.gdx.graphics.g3d.Environment
import com.badlogic.gdx.graphics.g3d.ModelBatch
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute
import com.badlogic.gdx.graphics.g3d.environment.DirectionalLight
import com.badlogic.gdx.graphics.glutils.FrameBuffer
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.BufferUtils
import com.badlogic.gdx.utils.ScreenUtils
import com.yourgame.StrifelandsGame
import com.yourgame.render.BattleScene
import com.yourgame.render.ModelLibrary
import com.yourgame.render.PoseInput
import com.yourgame.render.Poses
import com.yourgame.shared.CardType

/**
 * Dev tool: renders every card's model(s) to a transparent PNG for the card tray.
 *
 *   ./gradlew :game:desktop:run -Pcardart="C:/path/to/game/android/src/main/assets/cards"
 *
 * Re-run after changing tools/models/generate_models.py.
 */
class CardArtScreen(private val game: StrifelandsGame, private val outDir: String) : ScreenAdapter() {

    /** One model placed in the card scene. */
    private class Item(val dx: Float, val dy: Float, val dz: Float, val yaw: Float = 0.25f)

    /** Camera framing + attack progress (a readable "action" frame) per card. */
    private class Spec(val viewW: Float, val targetY: Float, val attack: Float, val items: List<Item>)

    private val specs = mapOf(
        CardType.KNIGHT     to Spec(92f, 32f, 0.24f, listOf(Item(0f, 0f, 0f))),
        CardType.ARCHER     to Spec(96f, 28f, 0.36f, listOf(Item(-20f, 0f, -8f), Item(20f, 0f, 8f))),
        CardType.GIANT      to Spec(128f, 48f, 0.26f, listOf(Item(0f, 0f, 0f))),
        CardType.BATS    to Spec(100f, 38f, -1f, listOf(Item(-24f, 14f, -6f), Item(0f, 30f, 10f), Item(26f, 12f, -4f))),
        CardType.RAIDERS to Spec(112f, 30f, 0.24f, listOf(Item(-28f, 0f, -10f), Item(0f, 0f, 8f), Item(28f, 0f, -8f))),
        CardType.RIFLEMAN  to Spec(100f, 34f, 0.14f, listOf(Item(0f, 0f, 0f))),
        CardType.IRONCLAD to Spec(104f, 36f, 0.26f, listOf(Item(0f, 0f, 0f))),
        CardType.FIREBALL   to Spec(96f, 0f, -1f, emptyList()),
        CardType.SHOCK           to Spec(96f, 0f, -1f, emptyList()),
        CardType.SCAMPS       to Spec(84f, 20f, 0.26f, listOf(Item(-20f, 0f, -8f), Item(2f, 0f, 10f), Item(22f, 0f, -6f))),
        CardType.SLINGERS to Spec(96f, 24f, 0.2f, listOf(Item(-20f, 0f, -8f), Item(2f, 0f, 10f), Item(22f, 0f, -6f))),
        CardType.SKELETONS to Spec(100f, 22f, 0.26f, listOf(Item(-26f, 0f, -10f), Item(0f, 0f, 8f), Item(26f, 0f, -8f), Item(-12f, 0f, 24f), Item(14f, 0f, 22f))),
        CardType.SHARPSHOOTER  to Spec(100f, 32f, 0.36f, listOf(Item(0f, 0f, 0f))),
    )

    private var done = false

    override fun render(delta: Float) {
        if (done) return
        done = true
        Gdx.files.absolute(outDir).mkdirs()
        val lib = ModelLibrary()
        val batch = ModelBatch()
        val env = Environment().apply {
            set(ColorAttribute(ColorAttribute.AmbientLight, 0.5f, 0.5f, 0.55f, 1f))
            add(DirectionalLight().set(0.85f, 0.82f, 0.74f, -0.5f, -0.8f, -0.7f))
        }
        val fb = FrameBuffer(Pixmap.Format.RGBA8888, SIZE, SIZE, true)

        for (card in CardType.entries) {
            val spec = specs.getValue(card)
            val cam = OrthographicCamera(spec.viewW, spec.viewW)
            val target = Vector3(0f, spec.targetY, 0f)
            cam.position.set(target).add(Vector3(0.45f, 0.5f, 0.74f).nor().scl(600f))
            cam.lookAt(target)
            cam.near = 1f; cam.far = 1500f
            cam.update()

            fb.begin()
            Gdx.gl.glClearColor(0f, 0f, 0f, 0f)
            Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT or GL20.GL_DEPTH_BUFFER_BIT)
            Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
            batch.begin(cam)
            if (card == CardType.FIREBALL) renderFireball(lib, batch, env) else if (card == CardType.SHOCK) renderBolt(lib, batch, env) else {
                for (item in spec.items) {
                    val rig = lib.rig(ModelLibrary.modelFor(card))
                    rig.setTeamColor(BattleScene.TEAM_BLUE)
                    val pose = PoseInput().apply { time = 0.35f + item.dx * 0.01f; attack = spec.attack }
                    Poses.poseUnit(card, rig, pose)
                    rig.instance.transform.idt().translate(item.dx, item.dy, item.dz).rotateRad(Vector3.Y, item.yaw).scale(1.1f, 1.1f, 1.1f)
                    batch.render(rig.instance, env)
                }
            }
            batch.end()
            save(card)
            fb.end()
        }
        fb.dispose(); batch.dispose(); lib.dispose()
        Gdx.app.exit()
    }

    private fun renderFireball(lib: ModelLibrary, batch: ModelBatch, env: Environment) {
        val ball = lib.rig("fireball")
        ball.instance.transform.idt().translate(0f, 0f, 0f).rotateRad(Vector3.Y, 2.6f).rotateRad(Vector3.X, 0.5f).scale(1.45f, 1.45f, 1.45f)
        val glow = lib.rig("blast")
        glow.setGlowColor(Color(1f, 0.5f, 0.1f, 1f)); glow.setOpacity(0.35f)
        glow.instance.transform.idt().translate(-4f, -4f, -2f).scale(24f, 24f, 24f)
        batch.render(ball.instance, env)
        batch.render(glow.instance, env)
    }

    private fun renderBolt(lib: ModelLibrary, batch: ModelBatch, env: Environment) {
        val bolt = lib.rig("bolt")
        bolt.instance.transform.idt().translate(0f, -34f, 0f).rotateRad(Vector3.Y, 0.6f).scale(1.05f, 1.05f, 1.05f)
        val glow = lib.rig("blast")
        glow.setGlowColor(Color(0.5f, 0.8f, 1f, 1f)); glow.setOpacity(0.3f)
        glow.instance.transform.idt().translate(0f, 0f, -2f).scale(26f, 26f, 26f)
        batch.render(bolt.instance, env)
        batch.render(glow.instance, env)
    }

    private fun save(card: CardType) {
        val pixels = ScreenUtils.getFrameBufferPixels(0, 0, SIZE, SIZE, true)
        val pm = Pixmap(SIZE, SIZE, Pixmap.Format.RGBA8888)
        BufferUtils.copy(pixels, 0, pm.pixels, pixels.size)
        val file = "$outDir/${card.name.lowercase()}.png"
        PixmapIO.writePNG(Gdx.files.absolute(file), pm)
        pm.dispose()
        println("[CardArt] saved $file")
    }

    companion object { private const val SIZE = 512 }
}
