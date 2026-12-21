package com.yourgame.server

import com.yourgame.shared.Arena
import com.yourgame.shared.CardType
import com.yourgame.shared.RejectionReason

object CardValidator {

    sealed class Result {
        data object Ok : Result()
        data class Rejected(val reason: RejectionReason) : Result()
    }

    fun validate(state: GameState, playerIndex: Int, card: CardType, x: Float, y: Float): Result {
        val def = CardDefs[card]
        if (card !in state.decks[playerIndex])           return Result.Rejected(RejectionReason.INVALID_CARD)
        state.cycles[playerIndex]?.let { if (!it.canPlay(card)) return Result.Rejected(RejectionReason.INVALID_CARD) }   // only the four cards in the hand
        if (state.elixir[playerIndex] < def.elixirCost) return Result.Rejected(RejectionReason.NOT_ENOUGH_ELIXIR)
        val placementOk = if (def.isSpell) validSpellTarget(x, y) else validPlacement(state, playerIndex, x, y)
        if (!placementOk)                                return Result.Rejected(RejectionReason.INVALID_PLACEMENT)
        return Result.Ok
    }

    // Spells may be cast anywhere in the arena, including the opponent's half.
    fun validSpellTarget(x: Float, y: Float): Boolean = Arena.isSpellTarget(x, y)

    // Troop cards go on the player's own bank, anywhere between the river and the back edge (also behind the castle), or in a pocket
    // of the enemy bank that a destroyed enemy tower has unlocked; always on the centre of a tile, and not on a tile that a standing tower occupies.
    fun validPlacement(state: GameState, playerIndex: Int, x: Float, y: Float): Boolean {
        val towers = state.towerStates()
        val (cx, cy) = Arena.troopTile(playerIndex, x, y, towers) ?: return false     // own bank, or a pocket unlocked by a fallen enemy tower
        return !Arena.underTower(cx, cy, towers)
    }

    /** Where a card actually lands: troops on the centre of the tile that was aimed at, spells exactly where aimed. */
    fun landingPoint(card: CardType, playerIndex: Int, x: Float, y: Float, towers: List<com.yourgame.shared.TowerState>): Pair<Float, Float> =
        if (CardDefs[card].isSpell) x to y else Arena.troopTile(playerIndex, x, y, towers) ?: Arena.snapTroop(playerIndex, x, y)
}
