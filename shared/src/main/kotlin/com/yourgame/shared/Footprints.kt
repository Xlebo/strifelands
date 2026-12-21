package com.yourgame.shared

/**
 * Sizes shared by the server (collisions, spell hits) and the client (placement preview):
 * the hitbox radius of each troop, the blast radius of each spell and how a card's troops are spread around the tile.
 */
object Footprints {
    private val unitRadius = mapOf(
        CardType.KNIGHT to 40f, CardType.ARCHER to 28f, CardType.GIANT to 65f, CardType.BATS to 24f,
        CardType.RAIDERS to 32f, CardType.RIFLEMAN to 30f, CardType.IRONCLAD to 42f, CardType.SCAMPS to 24f,
        CardType.SLINGERS to 22f, CardType.SHARPSHOOTER to 32f,
    )
    private val spellRadius = mapOf(CardType.FIREBALL to 350f, CardType.SHOCK to 250f)
    private val spawnCount = mapOf(
        CardType.ARCHER to 2, CardType.BATS to 3, CardType.RAIDERS to 4, CardType.SCAMPS to 3, CardType.SLINGERS to 3,
    )

    /** Hitbox radius of one troop of [card] (0 for spells). */
    fun unitRadius(card: CardType): Float = unitRadius[card] ?: 0f
    /** Blast radius of a spell, 0 for troop cards. */
    fun spellRadius(card: CardType): Float = spellRadius[card] ?: 0f
    fun isSpell(card: CardType) = card in spellRadius
    fun spawnCount(card: CardType): Int = spawnCount[card] ?: 1

    /** Where the troops of a card stand relative to the tile centre, so a group does not start on a single point. */
    fun spawnOffsets(count: Int): List<Pair<Float, Float>> = when (count) {
        1 -> listOf(0f to 0f)
        2 -> listOf(-35f to 0f, 35f to 0f)
        3 -> listOf(-35f to -25f, 35f to -25f, 0f to 25f)
        4 -> listOf(-45f to -20f, 45f to -20f, -20f to 20f, 20f to 20f)
        else -> listOf(0f to 0f)
    }
}
