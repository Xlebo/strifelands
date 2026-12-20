package com.yourgame.input

import com.yourgame.shared.Arena
import com.yourgame.shared.CardType
import com.yourgame.shared.TowerState
import com.yourgame.shared.TowerType
import kotlin.math.hypot
import kotlin.test.*

class PlacementPreviewTest {
    private val towers = listOf(
        TowerState(TowerType.PRINCESS, 100f, 300f, 1400, 1400, 0, true),
        TowerState(TowerType.KING, 500f, 100f, 2400, 2400, 0, true),
    )

    private fun troop(x: Float, y: Float) = PlacementPreview.of(CardType.KNIGHT, 0, x, y, towers)

    @Test fun `a troop preview snaps to the tile centre`() {
        val p = assertNotNull(troop(531f, 317f))
        assertEquals(550f to 350f, p.x to p.y); assertFalse(p.suggested); assertFalse(p.spell)
    }

    @Test fun `an allowed tile is not moved`() {
        val p = assertNotNull(troop(550f, 750f))
        assertFalse(p.suggested); assertEquals(550f to 750f, p.x to p.y)
    }

    @Test fun `a tile under a tower suggests the nearest allowed tile`() {
        val p = assertNotNull(troop(110f, 310f))            // tile (150, 350) is part of the own princess tower
        assertTrue(p.suggested)
        assertEquals(150f to 350f, p.aimX to p.aimY)
        assertTrue(Arena.isFreeTroopTile(0, p.x, p.y, towers))
        assertTrue(hypot(p.x - p.aimX, p.y - p.aimY) <= 2 * Arena.TILE + 0.01f)
        assertEquals(Arena.TILE, hypot(p.x - p.aimX, p.y - p.aimY), 0.01f, "the closest free tile is one tile away")
    }

    @Test fun `the enemy bank near the river suggests the own bank when it is within two tiles`() {
        // y=1000 is mid river: the aimed tile is 1000-1100 (centre 1050); the own bank's last row has its centre at 850: 200 away
        val p = assertNotNull(troop(550f, 1000f))
        assertTrue(p.suggested); assertEquals(550f to 850f, p.x to p.y)
    }

    @Test fun `no allowed tile within two tiles means no preview`() {
        assertNull(troop(550f, 1300f))      // deep in the enemy half
        assertNull(troop(550f, 1100f))      // first enemy row: the nearest own row is 3 tiles away
    }

    @Test fun `behind the king tower is allowed`() {
        val p = assertNotNull(troop(500f, -60f))
        assertEquals(-50f, p.y); assertFalse(p.suggested)
    }

    @Test fun `a spell follows the pointer anywhere on the field`() {
        val p = assertNotNull(PlacementPreview.of(CardType.FIREBALL, 0, 531f, 1317f, towers))
        assertEquals(531f to 1317f, p.x to p.y); assertTrue(p.spell); assertFalse(p.suggested)
    }

    @Test fun `off the field there is no preview`() {
        assertNull(troop(-500f, 300f))
    }

    @Test fun `a destroyed tower no longer blocks`() {
        val rubble = towers.map { if (it.type == TowerType.PRINCESS) it.copy(alive = false) else it }
        val p = assertNotNull(PlacementPreview.of(CardType.KNIGHT, 0, 110f, 310f, rubble))
        assertFalse(p.suggested)
    }
}
