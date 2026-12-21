package com.yourgame.server

import com.yourgame.shared.CardType
import com.yourgame.shared.Decks
import com.yourgame.shared.RejectionReason
import kotlin.random.Random
import kotlin.test.*

/** Four cards in hand, four in the queue; a played card goes to the back of the queue and the first queued card takes its slot. */
class CardCycleTest {
    private val deck = Decks.DEFAULT

    @Test fun `the hand has four cards and the queue the other four of the deck`() {
        val c = CardCycle(deck, Random(1))
        assertEquals(4, c.hand.size); assertEquals(4, c.queue.size)
        assertEquals(deck.toSet(), (c.hand + c.queue).toSet())
        assertEquals(8, (c.hand + c.queue).toSet().size)
    }

    @Test fun `the order is shuffled`() {
        val orders = (0 until 20).map { CardCycle(deck, Random(it)).hand.toList() }.toSet()
        assertTrue(orders.size > 1)
    }

    @Test fun `a played card goes to the back of the queue and the first queued card takes its slot`() {
        val c = CardCycle(deck, Random(7))
        val hand = c.hand.toList(); val queue = c.queue.toList()
        assertEquals(queue.first(), c.next)
        assertTrue(c.play(hand[2]))
        assertEquals(listOf(hand[0], hand[1], queue[0], hand[3]), c.hand, "the slot of the played card is refilled in place")
        assertEquals(queue.drop(1) + hand[2], c.queue.toList())
        assertEquals(queue[1], c.next)
    }

    @Test fun `a card outside the hand cannot be played`() {
        val c = CardCycle(deck, Random(3))
        val waiting = c.queue.first(); val before = c.hand.toList() to c.queue.toList()
        assertFalse(c.play(waiting))
        assertEquals(before, c.hand.toList() to c.queue.toList())
    }

    @Test fun `after eight plays every card has been played once and the hand is the same set again`() {
        val c = CardCycle(deck, Random(5))
        val start = c.hand.toSet()
        repeat(8) { c.play(c.hand[0]) }
        assertEquals(8, deck.size)
        assertEquals(deck.toSet(), (c.hand + c.queue).toSet())
        assertEquals(4, c.hand.toSet().size)
        assertTrue(start.size == 4)
    }

    // ── on the server ─────────────────────────────────────────────────────────

    private fun state() = GameState().also { it.setDeck(0, deck, Random(11)); it.setDeck(1, deck, Random(12)); it.elixir[0] = 10f }

    @Test fun `only cards in the hand can be played, a queued card is rejected without costing elixir`() {
        val s = state()
        val queued = s.cycles[0]!!.next
        val r = GameLogic.tryPlay(s, 0, queued, 950f, 1000f)
        assertEquals(CardValidator.Result.Rejected(RejectionReason.INVALID_CARD), r)
        assertEquals(10f, s.elixir[0]); assertTrue(s.units.isEmpty())
    }

    @Test fun `playing a card cycles the hand`() {
        val s = state()
        val c = s.cycles[0]!!
        val card = c.hand.first { !CardDefs[it].isSpell }
        val next = c.next
        assertEquals(CardValidator.Result.Ok, GameLogic.tryPlay(s, 0, card, 950f, 1000f))
        assertFalse(card in c.hand); assertTrue(next in c.hand); assertEquals(card, c.queue.last())
        assertEquals(CardValidator.Result.Rejected(RejectionReason.INVALID_CARD), GameLogic.tryPlay(s, 0, card, 950f, 1000f), "now it waits in the queue")
    }

    @Test fun `a rejected play does not cycle`() {
        val s = state(); s.elixir[0] = 0f
        val c = s.cycles[0]!!; val hand = c.hand.toList()
        GameLogic.tryPlay(s, 0, hand[0], 950f, 1000f)         // not enough elixir
        assertEquals(hand, c.hand.toList())
    }

    @Test fun `the two players cycle independently`() {
        val s = state()
        val other = s.cycles[1]!!.hand.toList()
        val card = s.cycles[0]!!.hand.first { !CardDefs[it].isSpell }
        GameLogic.tryPlay(s, 0, card, 950f, 1000f)
        assertEquals(other, s.cycles[1]!!.hand.toList())
    }

    @Test fun `without a deck every card stays playable`() {
        val s = GameState().also { it.elixir[0] = 10f }
        assertNull(s.cycles[0])
        assertEquals(CardValidator.Result.Ok, GameLogic.tryPlay(s, 0, CardType.KNIGHT, 950f, 1000f))
    }
}
