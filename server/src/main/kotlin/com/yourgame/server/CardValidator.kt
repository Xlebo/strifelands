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
        if (state.elixir[playerIndex] < def.elixirCost) return Result.Rejected(RejectionReason.NOT_ENOUGH_ELIXIR)
        val placementOk = if (def.isSpell) validSpellTarget(x, y) else validPlacement(playerIndex, x, y)
        if (!placementOk)                                return Result.Rejected(RejectionReason.INVALID_PLACEMENT)
        return Result.Ok
    }

    // Spells may be cast anywhere in the arena, including the opponent's half.
    fun validSpellTarget(x: Float, y: Float): Boolean = Arena.isSpellTarget(x, y)

    // Troop cards go on the player's own bank, anywhere between the river and the back edge (also behind the king tower).
    fun validPlacement(playerIndex: Int, x: Float, y: Float): Boolean = Arena.isTroopPlacement(playerIndex, x, y)
}
