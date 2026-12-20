package com.yourgame.server

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DisconnectTrackerTest {
    private val t = DisconnectTracker(graceMs = 30_000)

    @Test fun `nobody expires while connected`() {
        assertTrue(t.isConnected(0))
        assertEquals(-1, t.expired(now = 1_000_000))
        assertEquals(0, t.graceLeftMs(0, 1_000_000))
    }

    @Test fun `player expires only after the grace period`() {
        t.markDisconnected(1, now = 1_000)
        assertFalse(t.isConnected(1))
        assertEquals(-1, t.expired(30_999))
        assertEquals(1, t.expired(31_000))
    }

    @Test fun `grace left counts down and stops at zero`() {
        t.markDisconnected(0, now = 1_000)
        assertEquals(30_000, t.graceLeftMs(0, 1_000))
        assertEquals(10_000, t.graceLeftMs(0, 21_000))
        assertEquals(0, t.graceLeftMs(0, 99_000))
    }

    @Test fun `reconnecting cancels the countdown`() {
        t.markDisconnected(0, now = 1_000)
        t.markConnected(0)
        assertTrue(t.isConnected(0))
        assertEquals(-1, t.expired(500_000))
    }

    @Test fun `repeated disconnect keeps the first timestamp`() {
        t.markDisconnected(0, now = 1_000)
        t.markDisconnected(0, now = 20_000)
        assertEquals(0, t.expired(31_000))
    }

    @Test fun `when both are gone the one who left first loses`() {
        t.markDisconnected(1, now = 5_000)
        t.markDisconnected(0, now = 1_000)
        assertEquals(0, t.expired(40_000))
    }
}
