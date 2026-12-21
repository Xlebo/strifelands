package com.yourgame.shared

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

val GameJson = Json {
    classDiscriminator = "type"
    ignoreUnknownKeys = true
    encodeDefaults = false
}

// ── Enums ────────────────────────────────────────────────────────────────────

enum class CardType {
    KNIGHT, ARCHER, GIANT, FIREBALL, BATS, RAIDERS, RIFLEMAN, IRONCLAD,
    SHOCK, SCAMPS, SLINGERS, SHARPSHOOTER,   // added with deck building
    SKELETONS,                               // the pool is now 13 cards
}

/** How a match is made: against another player, or against a server-side bot. */
enum class GameMode { PVP, BOT }

/** Play style of the server-side bot opponent. */
enum class BotPersonality { RUSHER, DEFENDER, CHAOS, COACH, MASTER }

/** Deck rules, shared so the menu and the server agree. */
object Decks {
    const val SIZE = 8
    /** The deck every player had before deck building existed (the original 8 cards). */
    val DEFAULT: List<CardType> = listOf(
        CardType.KNIGHT, CardType.ARCHER, CardType.GIANT, CardType.FIREBALL,
        CardType.BATS, CardType.RAIDERS, CardType.RIFLEMAN, CardType.IRONCLAD,
    )
    fun isValid(deck: List<CardType>?): Boolean = deck != null && deck.size == SIZE && deck.toSet().size == SIZE
}
/** The castle (5 x 3 tiles, two cannons) and the small towers (3 x 3). The wire names are the old ones, so old clients still parse them. */
enum class TowerType { @SerialName("KING") CASTLE, @SerialName("PRINCESS") TOWER }
enum class RejectionReason { NOT_ENOUGH_ELIXIR, INVALID_PLACEMENT, INVALID_CARD }
enum class GameEndReason {
    @SerialName("KING_DESTROYED") CASTLE_DESTROYED, TIMER_EXPIRED,
    FORFEIT,     // a player left, or stayed disconnected past the grace period
    DRAW,        // nobody won (equal towers at the timer, or both castles fell together); winner = -1
    ABANDONED,   // the match no longer exists (e.g. server restarted); winner = -1
}

// ── Game state snapshots ──────────────────────────────────────────────────────

@Serializable
data class UnitState(
    val id: Int,
    val card: CardType,
    val x: Float,
    val y: Float,
    val hp: Int,
    val maxHp: Int,
    val owner: Int,
    val isFlying: Boolean = false,
)

@Serializable
data class TowerState(
    val type: TowerType,
    val x: Float,
    val y: Float,
    val hp: Int,
    val maxHp: Int,
    val owner: Int,
    val alive: Boolean,
    /** A castle sleeps (does not shoot) until one of its towers has fallen or it has taken damage; towers are always active. */
    val active: Boolean = true,
)

/** A single attack that landed this tick. Purely cosmetic for the client (damage is already applied). */
@Serializable
data class AttackEvent(
    val attackerId: Int = -1,       // unit id, or -1 when a tower attacked
    val towerIndex: Int = -1,       // index into GameStateUpdate.towers when a tower attacked
    val card: CardType? = null,     // attacker's card when it is a unit
    val owner: Int,
    val fromX: Float,
    val fromY: Float,
    val toX: Float,
    val toY: Float,
    val ranged: Boolean = false,    // true -> client launches a projectile
    val gun: Int = 0,               // which cannon of the castle fired (0 = left, 1 = right as seen from player 0's seat)
)

/** A spell that detonated this tick. */
@Serializable
data class SpellEvent(
    val card: CardType,
    val owner: Int,
    val x: Float,
    val y: Float,
    val radius: Float,
    val flightMs: Int = 0,     // time from cast to impact; damage lands then (0 = instant, old servers)
)

// ── Client → Server ───────────────────────────────────────────────────────────

@Serializable
sealed class ClientMessage

@Serializable
@SerialName("JOIN_QUEUE")
data class JoinQueue(
    val playerId: String,
    /** The 8 cards this player may play. Null (older clients) = [Decks.DEFAULT]; an invalid deck is replaced by it too. */
    val deck: List<CardType>? = null,
    val mode: GameMode = GameMode.PVP,
    /** Only for [GameMode.BOT]; null = the server picks one. */
    val bot: BotPersonality? = null,
    /** True when the client was mid-match and is reconnecting: never queue a new game, just resume or report the result. */
    val resume: Boolean = false,
) : ClientMessage()

@Serializable
@SerialName("PLAY_CARD")
data class PlayCard(val card: CardType, val x: Float, val y: Float) : ClientMessage()

@Serializable
@SerialName("LEAVE_MATCH")
data object LeaveMatch : ClientMessage()

// ── Server → Client ───────────────────────────────────────────────────────────

@Serializable
sealed class ServerMessage

@Serializable
@SerialName("MATCH_FOUND")
data class MatchFound(val roomId: String, val playerIndex: Int) : ServerMessage()

@Serializable
@SerialName("GAME_STATE_UPDATE")
data class GameStateUpdate(
    val tick: Int,
    val timeRemainingMs: Long,
    val myElixir: Float,
    val opponentElixir: Float,
    val elixirRate: Float = 1f,        // regen multiplier (0.25 for the first 2 minutes, 2 in the last minute and in overtime)
    val overtime: Boolean = false,     // sudden death: timeRemainingMs then counts down the overtime minute
    val units: List<UnitState>,
    val towers: List<TowerState>,
    val attacks: List<AttackEvent> = emptyList(),
    val spells: List<SpellEvent> = emptyList(),
    val opponentConnected: Boolean = true,
    val opponentGraceMs: Long = 0,     // time left before a disconnected opponent forfeits
    val hand: List<CardType> = emptyList(),   // the 4 cards this player can play now (slot order is stable); empty on old servers
    val nextCard: CardType? = null,           // the card that takes the slot of the next card played
) : ServerMessage()

@Serializable
@SerialName("GAME_ENDED")
data class GameEnded(val winner: Int, val reason: GameEndReason) : ServerMessage()

@Serializable
@SerialName("CARD_PLAY_REJECTED")
data class CardPlayRejected(val reason: RejectionReason) : ServerMessage()
