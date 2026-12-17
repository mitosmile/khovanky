package app.khovanky.game

import app.khovanky.data.GameSettings
import app.khovanky.data.Player
import app.khovanky.data.Role
import app.khovanky.data.Winner
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Pure game rules: no Android, no network, so they are covered by unit tests.
 *
 * Timeline: the game lasts [GameSettings.durationMin] from the start, head start included.
 * Ping k (1-based) happens at huntStart + (k - 1) * pingEvery, only while the game is on,
 * so the first ping lands the moment the head start ends.
 */
object GameRules {
    const val MINUTE = 60_000L
    private const val CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

    enum class Phase { HEAD_START, HUNT, OVER }

    fun endsAt(start: Long, s: GameSettings): Long = start + s.durationMin * MINUTE

    fun huntStartsAt(start: Long, s: GameSettings): Long = start + s.headStartMin * MINUTE

    fun phase(now: Long, start: Long, s: GameSettings): Phase = when {
        now >= endsAt(start, s) -> Phase.OVER
        now < huntStartsAt(start, s) -> Phase.HEAD_START
        else -> Phase.HUNT
    }

    /** How many pings should have happened by [now]; 0 means none yet. */
    fun pingsDue(now: Long, start: Long, s: GameSettings): Int {
        val hunt = huntStartsAt(start, s)
        val end = endsAt(start, s)
        if (now < hunt || hunt >= end) return 0
        val t = minOf(now, end - 1)
        return ((t - hunt) / (s.pingEveryMin * MINUTE)).toInt() + 1
    }

    /** Moment of the next ping after [now], or null if no more pings before the end. */
    fun nextPingAt(now: Long, start: Long, s: GameSettings): Long? {
        val k = pingsDue(now, start, s)
        val at = huntStartsAt(start, s) + k * s.pingEveryMin * MINUTE
        return if (at < endsAt(start, s)) at else null
    }

    /** Random roles: [hiders] hiders (at least one seeker remains when possible), the rest seekers. */
    fun assignRoles(uids: List<String>, hiders: Int, random: Random): Map<String, Role> {
        val n = hiders.coerceIn(1, maxOf(1, uids.size - 1))
        return uids.shuffled(random)
            .mapIndexed { i, uid -> uid to if (i < n) Role.HIDER else Role.SEEKER }
            .toMap()
    }

    /** Seekers win once every hider is caught; hiders win if anyone is free when time runs out. */
    fun winner(now: Long, start: Long, s: GameSettings, players: List<Player>): Winner {
        val hiders = players.filter { it.role == Role.HIDER }
        if (hiders.isNotEmpty() && hiders.all { it.caught }) return Winner.SEEKERS
        if (now >= endsAt(start, s)) return Winner.HIDERS
        return Winner.NONE
    }

    /** Ukrainian error text, or null when the settings are playable. */
    fun validate(s: GameSettings): String? = when {
        s.durationMin < 5 -> "Гра має тривати щонайменше 5 хвилин"
        s.headStartMin < 0 -> "Фора не може бути від'ємною"
        s.headStartMin >= s.durationMin -> "Фора має бути коротшою за гру"
        s.pingEveryMin < 1 -> "Пінги — не частіше ніж раз на хвилину"
        s.hiders < 1 -> "Потрібна хоча б одна людина, що ховається"
        s.zoneRadiusM < 50 -> "Зона — щонайменше 50 м"
        else -> null
    }

    fun newCode(random: Random): String =
        (1..5).map { CODE_ALPHABET[random.nextInt(CODE_ALPHABET.length)] }.joinToString("")

    fun normalizeCode(input: String): String = input.trim().uppercase().filter { it in CODE_ALPHABET }

    /** Great-circle distance in metres. */
    fun distanceM(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLng / 2) * sin(dLng / 2)
        return 2 * r * asin(sqrt(a))
    }

    fun formatMmSs(ms: Long): String {
        val total = (maxOf(0L, ms) + 999) / 1000
        return "%02d:%02d".format(total / 60, total % 60)
    }
}
