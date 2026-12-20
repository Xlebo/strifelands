package com.yourgame.network

import java.net.URI

/** Whether the server answers yet. Free hosting (Render) sleeps when idle and needs about a minute to wake up. */
enum class ServerStatus { CHECKING, WAKING, READY }

/** `wss://host/ws` -> `https://host/health` (and `ws://localhost:8080/ws` -> `http://localhost:8080/health`). */
fun healthUrlFor(wsUrl: String): String {
    val uri = URI(wsUrl)
    val scheme = if (uri.scheme.equals("wss", ignoreCase = true)) "https" else "http"
    val port = if (uri.port >= 0) ":${uri.port}" else ""
    return "$scheme://${uri.host}$port/health"
}
