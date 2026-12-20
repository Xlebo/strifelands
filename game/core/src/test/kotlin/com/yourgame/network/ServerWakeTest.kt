package com.yourgame.network

import kotlin.test.Test
import kotlin.test.assertEquals

class ServerWakeTest {
    @Test fun `health url from websocket urls`() {
        assertEquals("https://cr-spinoff.onrender.com/health", healthUrlFor("wss://cr-spinoff.onrender.com/ws"))
        assertEquals("http://localhost:8080/health", healthUrlFor("ws://localhost:8080/ws"))
        assertEquals("http://10.0.2.2:8080/health", healthUrlFor("ws://10.0.2.2:8080/ws?x=1"))
    }
}
