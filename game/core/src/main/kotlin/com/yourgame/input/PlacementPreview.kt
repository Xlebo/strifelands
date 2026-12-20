package com.yourgame.input

import com.yourgame.shared.Arena
import com.yourgame.shared.CardType
import com.yourgame.shared.Footprints
import com.yourgame.shared.TowerState

/**
 * The "draft" shown while a card is being placed. Troops snap to the centre of a tile; if the aimed tile is not allowed
 * the draft moves to the nearest allowed tile within two tiles ([suggested]), and there is no draft (null) when there is
 * none. Spells follow the pointer exactly and show their blast circle.
 *
 * ([x], [y]) is where the card will be played. For a suggestion ([aimX], [aimY]) is the tile that was aimed at.
 */
class PlacementPreview(val card: CardType, val x: Float, val y: Float, val aimX: Float = x, val aimY: Float = y) {
    val spell: Boolean get() = Footprints.isSpell(card)
    /** The aimed tile is not allowed and the draft was moved to a nearby allowed one. */
    val suggested: Boolean get() = !spell && (aimX != x || aimY != y)

    companion object {
        /** Preview for a pointer at world ([wx], [wy]); null when the pointer is off the field or no allowed tile is near. */
        fun of(card: CardType, player: Int, wx: Float, wy: Float, towers: List<TowerState>): PlacementPreview? {
            if (!Arena.inBounds(wx, wy)) return null
            if (Footprints.isSpell(card)) return PlacementPreview(card, wx, wy)
            val (ax, ay) = Arena.tileCenter(wx, wy)
            val (cx, cy) = Arena.suggestTroopTile(player, wx, wy, towers) ?: return null
            return PlacementPreview(card, cx, cy, ax, ay)
        }
    }
}
