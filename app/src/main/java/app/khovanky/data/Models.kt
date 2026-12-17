package app.khovanky.data

data class GameSettings(
    val durationMin: Int = 45,
    val headStartMin: Int = 5,
    val pingEveryMin: Int = 5,
    val hiders: Int = 1,
    val zoneRadiusM: Int = 300,
)

data class Zone(val lat: Double, val lng: Double, val radiusM: Int)

enum class GameState { LOBBY, RUNNING, OVER }

enum class Role { NONE, HIDER, SEEKER }

enum class Winner { NONE, HIDERS, SEEKERS }

data class Game(
    val code: String,
    val hostUid: String,
    val state: GameState,
    val settings: GameSettings,
    val zone: Zone?,
    val startedAtMs: Long?,
    val winner: Winner,
)

data class Player(
    val uid: String,
    val nick: String,
    val role: Role,
    val caught: Boolean,
)

/** A player's position, sent once at each ping moment. */
data class Ping(
    val uid: String,
    val nick: String,
    val role: Role,
    val k: Int,
    val lat: Double,
    val lng: Double,
    val atMs: Long,
)
