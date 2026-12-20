package com.yourgame.input

import com.yourgame.shared.CardType
import com.yourgame.shared.TowerState
import com.yourgame.shared.TowerType
import kotlin.test.*

class PlacementPreviewTest {
    private val towers = listOf(
        TowerState(TowerType.PRINCESS, 100f, 300f, 1400, 1400, 0, true),
        TowerState(TowerType.KING, 500f, 100f, 2400, 2400, 0, true),
    )

    @Test fun `a troop preview snaps to the tile centre`() {
        val p = assertNotNull(PlacementPreview.of(CardType.KNIGHT, 0, 531f, 317f, towers))
        assertEquals(550f to 350f, p.x to p.y); assertTrue(p.valid); assertFalse(p.spell)
    }

    @Test fun `the enemy bank and the river are invalid`() {
        assertFalse(assertNotNull(PlacementPreview.of(CardType.KNIGHT, 0, 550f, 1300f, towers)).valid)
        assertFalse(assertNotNull(PlacementPreview.of(CardType.KNIGHT, 0, 550f, 1000f, towers)).valid)
    }

    @Test fun `a tile under a tower is invalid`() {
        assertFalse(assertNotNull(PlacementPreview.of(CardType.KNIGHT, 0, 110f, 310f, towers)).valid)
        assertFalse(assertNotNull(PlacementPreview.of(CardType.KNIGHT, 0, 520f, 120f, towers)).valid)
    }

    @Test fun `behind the king tower is valid`() {
        val p = assertNotNull(PlacementPreview.of(CardType.KNIGHT, 0, 500f, -60f, towers))
        assertEquals(-50f, p.y); assertTrue(p.valid)
    }

    @Test fun `a spell follows the pointer anywhere on the field`() {
        val p = assertNotNull(PlacementPreview.of(CardType.FIREBALL, 0, 531f, 1317f, towers))
        assertEquals(531f to 1317f, p.x to p.y); assertTrue(p.valid); assertTrue(p.spell)
    }

    @Test fun `off the field there is no preview`() {
        assertNull(PlacementPreview.of(CardType.KNIGHT, 0, -500f, 300f, towers))
    }
}
