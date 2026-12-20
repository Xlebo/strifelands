package com.yourgame.audio

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.audio.Music
import com.badlogic.gdx.audio.Sound
import com.badlogic.gdx.utils.TimeUtils
import kotlin.random.Random

/**
 * Music + sound effects. Files live in game/android/src/main/assets/audio and are produced by
 * tools/audio/generate_audio.py (music_*.wav, stinger_*.wav, sfx_*.wav).
 *
 * Audio problems (no device, missing file) are logged once and never crash the game.
 */
object SoundManager {

    const val MUSIC_VOLUME = 0.45f
    const val SFX_VOLUME = 0.8f

    /** Minimum gap between two plays of the same effect, so a big brawl doesn't turn into noise. */
    private const val MIN_GAP_MS = 90L

    var muted = false
        set(value) {
            field = value
            music?.volume = if (value) 0f else MUSIC_VOLUME
        }

    private val sounds = HashMap<String, Sound?>()
    private val lastPlayed = HashMap<String, Long>()
    private var music: Music? = null
    private var musicName: String? = null
    private var broken = false

    fun sfx(name: String, volume: Float = 1f, pitchVariance: Float = 0.06f) {
        if (muted || broken) return
        val now = TimeUtils.millis()
        if (now - (lastPlayed[name] ?: 0L) < MIN_GAP_MS) return
        lastPlayed[name] = now
        val sound = sounds.getOrPut(name) { load { Gdx.audio.newSound(Gdx.files.internal("audio/sfx_$name.wav")) } } ?: return
        sound.play(SFX_VOLUME * volume, 1f + Random.nextFloat() * 2f * pitchVariance - pitchVariance, 0f)
    }

    /** Starts a looping track; does nothing if that track is already playing. */
    fun playMusic(name: String) {
        if (broken || musicName == name && music?.isPlaying == true) return
        stopMusic()
        music = load { Gdx.audio.newMusic(Gdx.files.internal("audio/music_$name.wav")) }?.apply {
            isLooping = true
            volume = if (muted) 0f else MUSIC_VOLUME
            play()
        }
        musicName = name
    }

    /** Plays a one-shot jingle (e.g. "win"), then returns to [thenMusic]. */
    fun stinger(name: String, thenMusic: String) {
        if (broken) return
        stopMusic()
        val m = load { Gdx.audio.newMusic(Gdx.files.internal("audio/stinger_$name.wav")) } ?: return
        m.isLooping = false
        m.volume = if (muted) 0f else MUSIC_VOLUME + 0.15f
        m.setOnCompletionListener { Gdx.app.postRunnable { playMusic(thenMusic) } }
        music = m
        musicName = "stinger_$name"
        m.play()
    }

    fun stopMusic() {
        music?.run { stop(); dispose() }
        music = null
        musicName = null
    }

    fun dispose() {
        stopMusic()
        sounds.values.forEach { it?.dispose() }
        sounds.clear()
    }

    private fun <T> load(block: () -> T): T? = try {
        block()
    } catch (t: Throwable) {
        println("[Audio] disabled: ${t.message}")
        broken = true
        null
    }
}
