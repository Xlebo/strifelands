package com.yourgame.ui

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.TextureRegion

/**
 * The UI font is rendered at 64 px (tools/fonts/generate_font.py) and mip-mapped, so it stays sharp when
 * scaled down. [setUiScale] keeps the old scale numbers meaningful: 1f is about a 15 px font.
 */
object UiFont {
    const val UNIT = 15f / 64f

    fun load(): BitmapFont {
        val tex = Texture(Gdx.files.internal("fonts/ui.png"), true).apply {
            setFilter(Texture.TextureFilter.MipMapLinearLinear, Texture.TextureFilter.Linear)
        }
        return BitmapFont(BitmapFont.BitmapFontData(Gdx.files.internal("fonts/ui.fnt"), false), TextureRegion(tex), true)
            .apply {
                data.setScale(UNIT)
                setUseIntegerPositions(false)   // rounding each scaled glyph to whole pixels made letters jump up and down
            }
    }
}

fun BitmapFont.setUiScale(scale: Float) = data.setScale(scale * UiFont.UNIT)
