package com.yourgame.render

import com.yourgame.shared.CardType
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin

/** Inputs for one animation frame. */
class PoseInput {
    var walk = 0f          // 0..1 how much the unit is currently walking
    var phase = 0f         // walk cycle phase, radians
    var attack = -1f       // -1 = not attacking, otherwise 0..1 progress through the attack animation
    var time = 0f          // seconds, for idle motion / wing flaps
}

/**
 * Procedural poses. Everything is relative to the rest pose in the model file (see [Rig] for sign conventions).
 * Attack animations are keyed so that the "impact" lands at about 40% of [ATTACK_DURATION].
 */
object Poses {

    const val ATTACK_DURATION = 0.5f

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
    private fun smooth(t: Float) = t * t * (3 - 2 * t)
    private fun easeOut(t: Float) = 1 - (1 - t) * (1 - t)
    private fun easeIn(t: Float) = t * t

    /** Wind up (0..0.3), strike (0.3..0.48), recover (0.48..1): returns an angle between 0, [wind] and [strike]. */
    private fun swing(p: Float, wind: Float, strike: Float): Float = when {
        p < 0.30f -> lerp(0f, wind, easeOut(p / 0.30f))
        p < 0.48f -> lerp(wind, strike, easeIn((p - 0.30f) / 0.18f))
        else      -> lerp(strike, 0f, smooth((p - 0.48f) / 0.52f))
    }

    /** 0 → 1 → 0 bump around the moment of impact. */
    private fun hit(p: Float) = max(0f, 1f - abs(p - 0.42f) / 0.26f)

    private fun idle(rig: Rig, a: PoseInput) {
        rig.scale("body", 1f, 1f + 0.018f * sin(a.time * 3f), 1f)
    }

    private fun walkCycle(rig: Rig, a: PoseInput, legAmp: Float, armAmp: Float, bob: Float, lean: Float) {
        val s = sin(a.phase) * a.walk
        rig.pitch("leg_l", -s * legAmp)
        rig.pitch("leg_r", s * legAmp)
        rig.pitch("arm_l", s * armAmp)
        rig.pitch("arm_r", -s * armAmp * 0.5f)
        rig.move("body", 0f, abs(sin(a.phase)) * bob * a.walk, 0f)
        rig.roll("body", s * 0.05f)
        rig.pitch("body", lean * a.walk)
    }

    fun poseUnit(card: CardType, rig: Rig, a: PoseInput) {
        rig.reset()
        var flash = false
        val p = a.attack
        val attacking = p >= 0f
        idle(rig, a)

        when (card) {
            CardType.KNIGHT, CardType.RAIDERS, CardType.IRONCLAD, CardType.SCAMPS, CardType.SLINGERS, CardType.SKELETONS -> {
                val heavy = card == CardType.IRONCLAD
                walkCycle(rig, a, legAmp = 0.85f, armAmp = 0.55f, bob = 2.4f, lean = 0.06f)
                if (attacking) {
                    val h = hit(p)
                    rig.pitch("arm_r", swing(p, if (heavy) -2.2f else -1.9f, if (heavy) 1.05f else 0.95f))
                    rig.pitch("arm_l", 0.5f * h)
                    rig.pitch("body", (if (heavy) 0.34f else 0.26f) * h)
                    rig.move("body", 0f, 0f, 6f * h)
                    rig.pitch("head", -0.15f * h)
                }
            }

            CardType.GIANT -> {
                walkCycle(rig, a, legAmp = 0.6f, armAmp = 0.35f, bob = 3f, lean = 0.05f)
                if (attacking) {
                    val h = hit(p)
                    val s = swing(p, -2.5f, 0.5f)
                    rig.pitch("arm_l", s)
                    rig.pitch("arm_r", s)
                    rig.pitch("body", 0.32f * h)
                    rig.move("body", 0f, 0f, 9f * h)
                }
            }

            CardType.ARCHER, CardType.SHARPSHOOTER -> {
                walkCycle(rig, a, legAmp = 0.9f, armAmp = 0.5f, bob = 2f, lean = 0.06f)
                if (attacking) {
                    // reach to the string, draw back, release
                    val e = when {
                        p < 0.15f -> lerp(0f, -0.35f, p / 0.15f)
                        p < 0.40f -> lerp(-0.35f, 0.75f, smooth((p - 0.15f) / 0.25f))
                        p < 0.46f -> lerp(0.75f, -0.1f, (p - 0.40f) / 0.06f)
                        else      -> lerp(-0.1f, 0f, smooth((p - 0.46f) / 0.54f))
                    }
                    rig.pitch("arm_r", e)
                    rig.pitch("arm_l", -0.08f * sin(p * Math.PI.toFloat()))
                    rig.pitch("body", -0.12f * hit(p))
                    rig.pitch("head", 0.1f)
                }
            }

            CardType.RIFLEMAN -> {
                walkCycle(rig, a, legAmp = 0.8f, armAmp = 0.3f, bob = 2f, lean = 0.05f)
                if (attacking) {
                    val kick = if (p < 0.2f) 0f else max(0f, 1f - (p - 0.2f) / 0.3f)
                    val aim = if (p < 0.2f) smooth(p / 0.2f) else 1f - smooth((p - 0.5f) / 0.5f).coerceIn(0f, 1f)
                    rig.pitch("arm_r", -0.12f * aim - 0.3f * kick)
                    rig.pitch("arm_l", -0.12f * aim - 0.3f * kick)
                    rig.move("hand_r", 0f, 0f, -4.5f * kick)
                    rig.pitch("body", -0.14f * kick)
                    flash = p in 0.19f..0.33f
                }
            }

            CardType.BATS -> {
                val flap = sin(a.time * (18f + 6f * a.walk)) * 0.75f
                rig.roll("wing_l", flap)
                rig.roll("wing_r", -flap)
                rig.move("body", 0f, sin(a.time * 4f) * 2f, 0f)
                rig.pitch("body", 0.18f * a.walk)
                if (attacking) {
                    val h = hit(p)
                    val s = swing(p, -1.0f, 0.9f)
                    rig.pitch("arm_l", s)
                    rig.pitch("arm_r", s)
                    rig.pitch("body", 0.5f * h)
                    rig.move("body", 0f, -2f * h, 9f * h)
                }
            }

            CardType.FIREBALL, CardType.SHOCK -> Unit
        }

        if (rig.has("flash")) rig.scale("flash", if (flash) 1f else 0.0001f)
        rig.commit()
    }

    /**
     * Towers and the castle. [sinceAttack] is seconds since the last shot of each gun (large when idle); the castle has two cannons
     * (nodes `turret_<side>` / `cannon_<side>` / `flash_<side>`, [sides] names the side of gun 0 and gun 1) which are stowed
     * while it sleeps and rise as [awake] goes from 0 to 1.
     */
    fun poseTower(castle: Boolean, rig: Rig, turretYaw: FloatArray, sinceAttack: FloatArray, sides: Array<String>, awake: Float, time: Float) {
        rig.reset()
        if (castle) {
            for (g in 0..1) {
                val n = sides[g]
                val kick = max(0f, 1f - sinceAttack[g] / 0.35f)
                rig.yaw("turret_$n", turretYaw[g])
                rig.scale("turret_$n", 0.0001f + 0.9999f * awake)
                rig.move("cannon_$n", 0f, 0f, -9f * kick)
                rig.scale("flash_$n", if (sinceAttack[g] < 0.12f) 1f else 0.0001f)
            }
            rig.move("flag", 0f, 0.8f * sin(time * 2f), 0f)
            rig.yaw("flag", 0.12f * sin(time * 1.3f))
        } else {
            val kick = max(0f, 1f - sinceAttack[0] / 0.35f)
            rig.yaw("turret", turretYaw[0])
            rig.move("crossbow", 0f, 0f, -4f * kick)
            rig.move("turret", 0f, 0.5f * sin(time * 2.5f), 0f)
        }
        rig.commit()
    }
}
