package com.yourgame.server

import com.yourgame.shared.CardType
import kotlin.test.Ignore
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Behaviour that is clearly wrong today, found by the bot tournaments. Each test describes the
 * intended behaviour and is @Ignore'd until the bug is fixed — remove the annotation when fixing.
 */
class KnownIssuesTest {

    @Ignore("Fireball (applyAoe) damages the caster's own units and towers; spells should only hit the enemy")
    @Test fun `fireball does not hurt the casters own units`() {
        val state = GameState().also { it.towers.forEach { t -> t.hp = 0 } }
        GameLogic.applyCardPlay(state, 0, CardType.KNIGHT, 500f, 500f)
        val knightHp = state.units.single().hp
        state.elixir[0] = 10f
        GameLogic.tryPlay(state, 0, CardType.FIREBALL, 500f, 500f)
        assertEquals(knightHp, state.units.single().hp)
    }
}
