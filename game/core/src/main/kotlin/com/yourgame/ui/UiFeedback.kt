package com.yourgame.ui

import com.badlogic.gdx.utils.TimeUtils
import com.yourgame.audio.SoundManager

/**
 * Short-lived UI reactions. [elixirDenied] may be called from any thread (the network thread reports server
 * rejections); the effect starts on the next [poll] on the render thread.
 */
object UiFeedback {

    private const val DENIED_MS = 450L

    @Volatile private var deniedPending = false
    private var deniedAtMs = -10_000L

    fun elixirDenied() { deniedPending = true }

    /** Call once per frame on the render thread. */
    fun poll() {
        if (deniedPending) {
            deniedPending = false
            deniedAtMs = TimeUtils.millis()
            SoundManager.sfx("denied", 0.8f, 0.02f)
        }
    }

    /** 1 right after a denied play, fading to 0. */
    fun deniedAmount(): Float {
        val t = (TimeUtils.millis() - deniedAtMs).toFloat() / DENIED_MS
        return (1f - t).coerceIn(0f, 1f)
    }
}
