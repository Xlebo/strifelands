package com.yourgame.network

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ServerWakeTest {
    @Test fun `health url from websocket urls`() {
        assertEquals("https://strifelands-dev.onrender.com/health", healthUrlFor("wss://strifelands-dev.onrender.com/ws"))
        assertEquals("http://localhost:8080/health", healthUrlFor("ws://localhost:8080/ws"))
        assertEquals("http://10.0.2.2:8080/health", healthUrlFor("ws://10.0.2.2:8080/ws?x=1"))
    }

    @Test fun `play is only possible while the server answers`() {
        assertTrue(ServerStatus.READY.canPlay)
        assertFalse(ServerStatus.CHECKING.canPlay); assertFalse(ServerStatus.WAKING.canPlay); assertFalse(ServerStatus.UNAVAILABLE.canPlay)
    }

    @Test fun `status follows the health checks`() {
        val c = ServerStatus.CHECKING
        assertEquals(ServerStatus.READY, nextServerStatus(c, true, 0))
        assertEquals(ServerStatus.CHECKING, nextServerStatus(c, false, 500))
        assertEquals(ServerStatus.WAKING, nextServerStatus(c, false, 5_000))
        assertEquals(ServerStatus.UNAVAILABLE, nextServerStatus(ServerStatus.WAKING, false, 200_000))
        assertEquals(ServerStatus.READY, nextServerStatus(ServerStatus.UNAVAILABLE, true, 0))
    }

    @Test fun `one lost ping does not lock a server that was up`() {
        assertEquals(ServerStatus.READY, nextServerStatus(ServerStatus.READY, false, 2_000))
        assertEquals(ServerStatus.WAKING, nextServerStatus(ServerStatus.READY, false, 8_000))
    }
}
