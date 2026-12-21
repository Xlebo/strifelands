package com.yourgame.shared

/**
 * Sizes shared by the server (collisions, spell hits) and the client (placement preview):
 * the hitbox radius of each troop, the blast radius of each spell and how a card's troops are spread around the tile.
 */
object Footprints {
    /**
     * The five weight classes: every troop is in exactly one and gets its hitbox radius and its default weight from it.
     * A troop's own weight is the class weight times a random factor chosen when it spawns ([MASS_SPREAD]), which never
     * changes the hitbox and never lets one class overlap the next, but makes two troops of one class differ, so in a
     * collision one of them clearly wins. The heavier shoves the lighter one back and aside.
     */
    enum class WeightClass(val radius: Float, val mass: Float) {
        TINY(20f, 1f), LIGHT(25f, 2f), MEDIUM(38f, 4f), HEAVY(48f, 8f), HUGE(65f, 16f)
    }
    /** The weight of a single troop deviates from its class by up to this fraction either way (classes are a factor 2 apart). */
    const val MASS_SPREAD = 0.2f

    private val weightClass = mapOf(
        CardType.BATS to WeightClass.TINY, CardType.SCAMPS to WeightClass.TINY, CardType.SLINGERS to WeightClass.TINY,
        CardType.SKELETONS to WeightClass.TINY,
        CardType.ARCHER to WeightClass.LIGHT, CardType.RIFLEMAN to WeightClass.LIGHT, CardType.SHARPSHOOTER to WeightClass.LIGHT,
        CardType.RAIDERS to WeightClass.MEDIUM, CardType.KNIGHT to WeightClass.MEDIUM,
        CardType.IRONCLAD to WeightClass.HEAVY,
        CardType.GIANT to WeightClass.HUGE,
    )
    fun weightClass(card: CardType): WeightClass? = weightClass[card]
    private val unitRadius = weightClass.mapValues { it.value.radius }
    private val spellRadius = mapOf(CardType.FIREBALL to 350f, CardType.SHOCK to 250f)
    private val spawnCount = mapOf(
        CardType.ARCHER to 2, CardType.BATS to 3, CardType.RAIDERS to 4, CardType.SCAMPS to 3, CardType.SLINGERS to 3,
        CardType.SKELETONS to 8,
    )

    /** Hitbox radius of one troop of [card] (0 for spells). */
    fun unitRadius(card: CardType): Float = unitRadius[card] ?: 0f
    /** The default weight of a troop of [card] (its class weight; 0 for spells). */
    fun unitMass(card: CardType): Float = weightClass[card]?.mass ?: 0f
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
        8 -> listOf(-63f to -22f, -21f to -22f, 21f to -22f, 63f to -22f, -63f to 22f, -21f to 22f, 21f to 22f, 63f to 22f)   // two rows of four, 42 apart (a tiny troop is 40 wide)
        else -> listOf(0f to 0f)
    }
}
