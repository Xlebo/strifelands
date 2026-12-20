package com.yourgame.ui

import com.yourgame.shared.GameStateUpdate
import kotlin.test.Test
import kotlin.test.assertEquals

class MatchTimerTest {
    private fun update(rate: Float, overtime: Boolean = false) =
        GameStateUpdate(1, 1000, 5f, 5f, rate, emptyList(), emptyList(), overtime = overtime)

    @Test fun `clock text rounds up so it never shows 0-00 with time left`() {
        assertEquals("3:00", clockText(180_000))
        assertEquals("2:59", clockText(179_001))
        assertEquals("0:01", clockText(1))
        assertEquals("0:00", clockText(0))
        assertEquals("0:00", clockText(-50))
        assertEquals("1:00", clockText(60_000))
    }

    @Test fun `phase follows the elixir rate and overtime`() {
        assertEquals(ClockPhase.SLOW, clockPhase(update(0.25f)))
        assertEquals(ClockPhase.DOUBLE, clockPhase(update(2f)))
        assertEquals(ClockPhase.OVERTIME, clockPhase(update(2f, overtime = true)))
    }
}
