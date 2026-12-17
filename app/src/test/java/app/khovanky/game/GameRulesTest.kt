package app.khovanky.game

import app.khovanky.data.GameSettings
import app.khovanky.data.Player
import app.khovanky.data.Role
import app.khovanky.data.Winner
import app.khovanky.game.GameRules.MINUTE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

class GameRulesTest {
    private val s = GameSettings(durationMin = 45, headStartMin = 5, pingEveryMin = 5)
    private val start = 1_000_000L

    @Test fun phases() {
        assertEquals(GameRules.Phase.HEAD_START, GameRules.phase(start, start, s))
        assertEquals(GameRules.Phase.HEAD_START, GameRules.phase(start + 5 * MINUTE - 1, start, s))
        assertEquals(GameRules.Phase.HUNT, GameRules.phase(start + 5 * MINUTE, start, s))
        assertEquals(GameRules.Phase.OVER, GameRules.phase(start + 45 * MINUTE, start, s))
    }

    @Test fun firstPingAtEndOfHeadStart() {
        assertEquals(0, GameRules.pingsDue(start + 5 * MINUTE - 1, start, s))
        assertEquals(1, GameRules.pingsDue(start + 5 * MINUTE, start, s))
        assertEquals(1, GameRules.pingsDue(start + 10 * MINUTE - 1, start, s))
        assertEquals(2, GameRules.pingsDue(start + 10 * MINUTE, start, s))
    }

    @Test fun noPingAtOrAfterTheEnd() {
        // pings at 5,10,...,40 min -> 8 pings; 45 is the end, not a ping
        assertEquals(8, GameRules.pingsDue(start + 45 * MINUTE, start, s))
        assertEquals(8, GameRules.pingsDue(start + 90 * MINUTE, start, s))
        assertNull(GameRules.nextPingAt(start + 41 * MINUTE, start, s))
    }

    @Test fun nextPing() {
        assertEquals(start + 5 * MINUTE, GameRules.nextPingAt(start, start, s))
        assertEquals(start + 15 * MINUTE, GameRules.nextPingAt(start + 11 * MINUTE, start, s))
    }

    @Test fun rolesKeepAtLeastOneSeeker() {
        val uids = listOf("a", "b", "c")
        val roles = GameRules.assignRoles(uids, hiders = 5, random = Random(1))
        assertEquals(2, roles.values.count { it == Role.HIDER })
        assertEquals(1, roles.values.count { it == Role.SEEKER })
        val two = GameRules.assignRoles(listOf("a", "b"), 1, Random(2))
        assertEquals(setOf(Role.HIDER, Role.SEEKER), two.values.toSet())
    }

    @Test fun winner() {
        val free = listOf(Player("a", "A", Role.HIDER, false), Player("b", "B", Role.SEEKER, false))
        val caught = listOf(Player("a", "A", Role.HIDER, true), Player("b", "B", Role.SEEKER, false))
        assertEquals(Winner.NONE, GameRules.winner(start + MINUTE, start, s, free))
        assertEquals(Winner.SEEKERS, GameRules.winner(start + MINUTE, start, s, caught))
        assertEquals(Winner.HIDERS, GameRules.winner(start + 45 * MINUTE, start, s, free))
        // catching everyone at the last second still counts for seekers
        assertEquals(Winner.SEEKERS, GameRules.winner(start + 45 * MINUTE, start, s, caught))
    }

    @Test fun validation() {
        assertNull(GameRules.validate(s))
        assertNotNull(GameRules.validate(s.copy(headStartMin = 45)))
        assertNotNull(GameRules.validate(s.copy(pingEveryMin = 0)))
    }

    @Test fun codes() {
        val code = GameRules.newCode(Random(3))
        assertEquals(5, code.length)
        assertEquals(code, GameRules.normalizeCode(" ${code.lowercase()} "))
    }

    @Test fun distance() {
        // one thousandth of a degree of latitude is about 111 m
        val d = GameRules.distanceM(41.0, 2.0, 41.001, 2.0)
        assertEquals(111.2, d, 0.5)
    }

    @Test fun mmss() {
        assertEquals("05:00", GameRules.formatMmSs(5 * MINUTE))
        assertEquals("00:01", GameRules.formatMmSs(1))
        assertEquals("00:00", GameRules.formatMmSs(-5))
    }
}
