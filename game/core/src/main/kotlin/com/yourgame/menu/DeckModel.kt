package com.yourgame.menu

import com.yourgame.shared.BotPersonality
import com.yourgame.shared.CardType
import com.yourgame.shared.Decks
import com.yourgame.shared.GameMode

/** The player's 8-card deck, edited by swapping cards in from the collection. Pure logic, no LibGDX. */
class DeckModel(initial: List<CardType> = Decks.DEFAULT) {
    private val slots: MutableList<CardType> =
        (if (Decks.isValid(initial)) initial else Decks.DEFAULT).toMutableList()

    val deck: List<CardType> get() = slots.toList()
    operator fun contains(card: CardType) = card in slots

    /**
     * Puts [card] into [slot]. A card that is already in the deck swaps places with the one in [slot], so the
     * deck always stays 8 distinct cards. Returns false when nothing changed.
     */
    fun place(slot: Int, card: CardType): Boolean {
        if (slot !in slots.indices) return false
        val existing = slots.indexOf(card)
        if (existing == slot) return false
        if (existing >= 0) slots[existing] = slots[slot]
        slots[slot] = card
        return true
    }

    fun averageElixir(cost: (CardType) -> Int): Float = slots.sumOf(cost) / slots.size.toFloat()

    fun encode(): String = slots.joinToString(",") { it.name }

    companion object {
        /** Parses a stored deck; anything unreadable or invalid (e.g. a card removed in an update) gives the default. */
        fun decode(text: String?): DeckModel {
            val cards = text?.split(',')?.map { name -> CardType.entries.firstOrNull { it.name == name.trim() } }
            if (cards == null || cards.any { it == null }) return DeckModel()
            return DeckModel(cards.filterNotNull())
        }
    }
}

/** Everything the menu remembers between launches. */
data class MenuChoices(
    val deck: DeckModel = DeckModel(),
    val mode: GameMode = GameMode.PVP,
    val bot: BotPersonality = BotPersonality.RUSHER,
) {
    companion object {
        fun parseMode(s: String?) = GameMode.entries.firstOrNull { it.name == s } ?: GameMode.PVP
        fun parseBot(s: String?) = BotPersonality.entries.firstOrNull { it.name == s } ?: BotPersonality.RUSHER
    }
}
