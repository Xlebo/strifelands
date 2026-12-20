package com.yourgame.input

import com.yourgame.shared.Arena
import com.yourgame.shared.CardType
import com.yourgame.shared.Footprints
import com.yourgame.shared.TowerState

/**
 * The "draft" shown while a card is being placed. Troops snap to the centre of a tile (red when that tile is not allowed),
 * spells follow the pointer exactly and show their blast circle.
 */
class PlacementPreview(val card: CardType, val x: Float, val y: Float, val valid: Boolean) {
    val spell: Boolean get() = Footprints.isSpell(card)

    companion object {
        /** Preview for a pointer at world ([wx], [wy]); null when the pointer is off the field. */
        fun of(card: CardType, player: Int, wx: Float, wy: Float, towers: List<TowerState>): PlacementPreview? {
            if (!Arena.inBounds(wx, wy)) return null
            if (Footprints.isSpell(card)) return PlacementPreview(card, wx, wy, true)
            if (!Arena.isTroopPlacement(player, wx, wy)) {
                val (cx, cy) = Arena.tileCenter(wx, wy)
                return PlacementPreview(card, cx, cy, false)
            }
            val (cx, cy) = Arena.snapTroop(player, wx, wy)
            return PlacementPreview(card, cx, cy, !Arena.underTower(cx, cy, towers))
        }
    }
}
