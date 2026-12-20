package com.yourgame.server

/**
 * Tracks which players of a match are disconnected and for how long.
 * A disconnected player has [graceMs] to come back before they forfeit.
 * Pure logic (time is passed in) so it can be unit tested.
 */
class DisconnectTracker(private val graceMs: Long) {
    private val since = LongArray(2) { CONNECTED }

    @Synchronized fun markDisconnected(player: Int, now: Long) {
        if (since[player] == CONNECTED) since[player] = now   // keep the first disconnect time
    }

    @Synchronized fun markConnected(player: Int) { since[player] = CONNECTED }

    @Synchronized fun isConnected(player: Int) = since[player] == CONNECTED

    /** Milliseconds before [player] forfeits; 0 while connected. */
    @Synchronized fun graceLeftMs(player: Int, now: Long): Long =
        if (since[player] == CONNECTED) 0 else (since[player] + graceMs - now).coerceAtLeast(0)

    /** The player who has been gone longest past the grace period, or -1 if nobody has expired. */
    @Synchronized fun expired(now: Long): Int {
        var loser = -1
        for (p in 0..1) {
            if (since[p] != CONNECTED && now - since[p] >= graceMs &&
                (loser == -1 || since[p] < since[loser])) loser = p
        }
        return loser
    }

    private companion object { const val CONNECTED = -1L }
}
