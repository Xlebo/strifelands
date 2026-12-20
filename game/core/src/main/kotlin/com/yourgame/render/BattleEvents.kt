package com.yourgame.render

import com.yourgame.shared.AttackEvent
import com.yourgame.shared.SpellEvent
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Hand-off between the network thread and the render thread for one-shot events (attacks, spells).
 * Unlike the unit/tower snapshot, these must not be dropped when two server ticks arrive between frames.
 */
object BattleEvents {
    val attacks = ConcurrentLinkedQueue<AttackEvent>()
    val spells = ConcurrentLinkedQueue<SpellEvent>()

    fun clear() {
        attacks.clear()
        spells.clear()
    }
}
