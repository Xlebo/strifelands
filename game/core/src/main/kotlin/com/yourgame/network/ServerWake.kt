package com.yourgame.network

import java.net.URI

/** Whether the server answers yet. Free hosting (Render) sleeps when idle and needs about a minute to wake up. */
enum class ServerStatus { CHECKING, WAKING, UNAVAILABLE, READY;
    /** PLAY is only offered while the server answers. */
    val canPlay: Boolean get() = this == READY
}

/**
 * The status after one health check. [downForMs] is how long the server has been failing to answer (0 when [ok]).
 * A server that was up is trusted for a few seconds so a single lost ping does not flicker the PLAY button.
 */
fun nextServerStatus(prev: ServerStatus, ok: Boolean, downForMs: Long): ServerStatus = when {
    ok -> ServerStatus.READY
    prev == ServerStatus.READY && downForMs < 6_000L -> ServerStatus.READY
    downForMs >= 180_000L -> ServerStatus.UNAVAILABLE
    downForMs >= 2_000L || prev == ServerStatus.READY -> ServerStatus.WAKING
    else -> ServerStatus.CHECKING
}

/** `wss://host/ws` -> `https://host/health` (and `ws://localhost:8080/ws` -> `http://localhost:8080/health`). */
fun healthUrlFor(wsUrl: String): String {
    val uri = URI(wsUrl)
    val scheme = if (uri.scheme.equals("wss", ignoreCase = true)) "https" else "http"
    val port = if (uri.port >= 0) ":${uri.port}" else ""
    return "$scheme://${uri.host}$port/health"
}
