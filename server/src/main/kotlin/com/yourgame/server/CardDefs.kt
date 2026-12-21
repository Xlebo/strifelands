package com.yourgame.server

import com.yourgame.shared.Arena
import com.yourgame.shared.CardType
import com.yourgame.shared.Footprints

enum class TargetType { GROUND, ALL, BUILDINGS }

data class CardDef(
    val elixirCost: Int = 0,
    val hp: Int = 0,
    val damage: Int,
    val speed: Float = 0f,          // world units per second
    val range: Float,               // world units from the edge of the attacker's hitbox to the edge of the target's (melee 40, ranged 200-650)
    val targets: TargetType = TargetType.ALL,
    val attackSpeedTicks: Int = 20, // ticks between attacks (20 = 1/sec)
    val spawnCount: Int = 1,
    val isFlying: Boolean = false,
    val isSpell: Boolean = false,
    val aoeRadius: Float = 0f,      // for spells
    val flightTicks: Int = 0,       // spells: ticks between the cast and the impact (damage lands then)
    val stunTicks: Int = 0,         // spells: enemies hit cannot attack for this many ticks
    val radius: Float = 0f,         // troops: hitbox radius (ground troops block each other and the towers, flyers only other flyers)
)

// All distances in world units (1 tile = 100). Ranged troops are tuned against the tower's reach (Sharpshooter +1 tile, Archer -1, Rifleman -1.5, Slingers -2). Spell radii live in Footprints (shared with the client's preview).
object CardDefs {
    private val defs = mapOf(
        CardType.KNIGHT     to CardDef(elixirCost=3, hp=1200, damage=120, speed=60f,  range=40f, targets=TargetType.GROUND,    attackSpeedTicks=22),
        CardType.ARCHER     to CardDef(elixirCost=3, hp=340,  damage=60,  speed=60f,  range=RIFLEMAN_RANGE - Arena.TILE / 2, targets=TargetType.ALL,       attackSpeedTicks=24, spawnCount=2),
        CardType.GIANT      to CardDef(elixirCost=5, hp=3000, damage=140, speed=40f,  range=40f, targets=TargetType.BUILDINGS, attackSpeedTicks=30),
        CardType.FIREBALL   to CardDef(elixirCost=4, damage=600, range=0f, isSpell=true, aoeRadius=350f, flightTicks=24),   // flies 1.2 s from cast to impact,
        CardType.BATS    to CardDef(elixirCost=3, hp=240,  damage=55,  speed=80f,  range=200f, targets=TargetType.ALL,       attackSpeedTicks=20, spawnCount=3, isFlying=true),
        CardType.RAIDERS to CardDef(elixirCost=5, hp=900,  damage=100, speed=60f,  range=40f, targets=TargetType.GROUND,    attackSpeedTicks=20, spawnCount=4),
        CardType.RIFLEMAN  to CardDef(elixirCost=4, hp=580,  damage=180, speed=60f,  range=RIFLEMAN_RANGE, targets=TargetType.ALL,       attackSpeedTicks=22),
        CardType.SHOCK          to CardDef(elixirCost=2, damage=160, range=0f, isSpell=true, aoeRadius=250f, flightTicks=2, stunTicks=10),
        CardType.SCAMPS      to CardDef(elixirCost=2, hp=200, damage=80,  speed=110f, range=40f, targets=TargetType.GROUND, attackSpeedTicks=14, spawnCount=3),
        CardType.SLINGERS to CardDef(elixirCost=2, hp=110, damage=50, speed=100f, range=RIFLEMAN_RANGE - 1.5f * Arena.TILE, targets=TargetType.ALL,    attackSpeedTicks=20, spawnCount=3),
        CardType.SKELETONS to CardDef(elixirCost=3, hp=80, damage=40, speed=80f, range=40f, targets=TargetType.GROUND, attackSpeedTicks=16, spawnCount=8),
        CardType.SHARPSHOOTER to CardDef(elixirCost=5, hp=320, damage=260, speed=45f,  range=TOWER_RANGE + Arena.TILE, targets=TargetType.ALL,    attackSpeedTicks=40),
        CardType.IRONCLAD to CardDef(elixirCost=4, hp=1200, damage=380, speed=60f,  range=40f, targets=TargetType.GROUND,    attackSpeedTicks=36),
    )

    private val map = defs.mapValues { (card, d) -> d.copy(radius = Footprints.unitRadius(card)) }

    operator fun get(card: CardType): CardDef = map.getValue(card)
}

// Spawn position offsets per count, so multi-troop cards don't stack on a single point.
fun spawnOffsets(count: Int): List<Pair<Float, Float>> = Footprints.spawnOffsets(count)
