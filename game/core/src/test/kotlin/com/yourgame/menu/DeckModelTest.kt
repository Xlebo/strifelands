package com.yourgame.menu

import com.yourgame.shared.CardType
import com.yourgame.shared.Decks
import kotlin.test.*

class DeckModelTest {
    @Test fun `starts with the default deck`() = assertEquals(Decks.DEFAULT, DeckModel().deck)

    @Test fun `placing a new card replaces the slot`() {
        val m = DeckModel()
        assertTrue(m.place(0, CardType.ZAP))
        assertEquals(CardType.ZAP, m.deck[0])
        assertFalse(CardType.KNIGHT in m)
        assertTrue(Decks.isValid(m.deck))
    }

    @Test fun `placing a card already in the deck swaps the two slots`() {
        val m = DeckModel()
        assertTrue(m.place(0, CardType.GIANT))            // GIANT was in slot 2
        assertEquals(CardType.GIANT, m.deck[0])
        assertEquals(CardType.KNIGHT, m.deck[2])
        assertTrue(Decks.isValid(m.deck))
    }

    @Test fun `placing a card into its own slot, or into a bad slot, changes nothing`() {
        val m = DeckModel()
        assertFalse(m.place(0, CardType.KNIGHT))
        assertFalse(m.place(8, CardType.ZAP))
        assertFalse(m.place(-1, CardType.ZAP))
        assertEquals(Decks.DEFAULT, m.deck)
    }

    @Test fun `encode and decode round trip`() {
        val m = DeckModel().apply { place(3, CardType.SHARPSHOOTER); place(5, CardType.GOBLINS) }
        assertEquals(m.deck, DeckModel.decode(m.encode()).deck)
    }

    @Test fun `unreadable or invalid stored decks fall back to the default`() {
        for (bad in listOf(null, "", "KNIGHT", "KNIGHT,NOPE,GIANT,ARCHER,ZAP,GOBLINS,MINIONS,FIREBALL",
            "KNIGHT,KNIGHT,GIANT,ARCHER,ZAP,GOBLINS,MINIONS,FIREBALL")) {
            assertEquals(Decks.DEFAULT, DeckModel.decode(bad).deck, "input: $bad")
        }
    }

    @Test fun `average elixir`() {
        val costs = mapOf(CardType.KNIGHT to 3, CardType.ARCHER to 3, CardType.GIANT to 5, CardType.FIREBALL to 4,
            CardType.MINIONS to 3, CardType.BARBARIANS to 5, CardType.MUSKETEER to 4, CardType.MINI_PEKKA to 4)
        assertEquals(3.875f, DeckModel().averageElixir(costs::getValue), 0.0001f)
    }

    @Test fun `unknown mode and bot names use the defaults`() {
        assertEquals(com.yourgame.shared.GameMode.PVP, MenuChoices.parseMode("???"))
        assertEquals(com.yourgame.shared.BotPersonality.RUSHER, MenuChoices.parseBot(null))
    }
}
