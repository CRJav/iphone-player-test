package com.nuvio.app.features.livetv.sports.fantasy

import kotlin.test.Test
import kotlin.test.assertEquals

class FantasyScoringTest {

    private val scoring = mapOf(
        "pass_yd" to 400L, "pass_td" to 40_000L, "pass_int" to -20_000L, "rec" to 5_000L, "rec_yd" to 1_000L, "rec_td" to 60_000L,
        "rush_yd" to 1_000L, "rush_td" to 60_000L, "fum_lost" to -20_000L, "fgm_40_49" to 40_000L, "xpm" to 10_000L,
        "def_td" to 60_000L, "st_td" to 50_000L
    )

    private fun play(kind: FantasyPlayKind, yards: Int, vararg roles: Pair<String, FantasyRole>, typeText: String = "", teamId: String? = null, startTeamId: String? = null, scoreValue: Int = 0) =
        FantasyPlay("p", 1L, kind, yards, 0, 0, scoreValue > 0, null, roles.map { FantasyParticipant(it.first, it.second) }, teamId, startTeamId, scoreValue, typeText)

    @Test
    fun aCatchCountsForBothEnds() {
        val p = play(FantasyPlayKind.PASS_COMPLETE, 13, "1" to FantasyRole.PASSER, "2" to FantasyRole.RECEIVER)
        assertEquals(52, fantasyPlayPoints(p, "1", scoring))
        assertEquals(180, fantasyPlayPoints(p, "2", scoring))
        assertEquals(0, fantasyPlayPoints(p, "3", scoring))
    }

    @Test
    fun touchdownsAddTheirOwnPoints() {
        val pass = play(FantasyPlayKind.PASS_TOUCHDOWN, 20, "1" to FantasyRole.PASSER, "2" to FantasyRole.RECEIVER, "3" to FantasyRole.PAT_SCORER)
        assertEquals(480, fantasyPlayPoints(pass, "1", scoring))
        assertEquals(850, fantasyPlayPoints(pass, "2", scoring))
        assertEquals(100, fantasyPlayPoints(pass, "3", scoring))
        assertEquals(610, fantasyPlayPoints(play(FantasyPlayKind.RUSH_TOUCHDOWN, 1, "1" to FantasyRole.RUSHER), "1", scoring))
    }

    @Test
    fun lossesAreNegative() {
        assertEquals(-40, fantasyPlayPoints(play(FantasyPlayKind.RUSH, -4, "1" to FantasyRole.RUSHER), "1", scoring))
        assertEquals(-200, fantasyPlayPoints(play(FantasyPlayKind.INTERCEPTION, 0, "1" to FantasyRole.PASSER), "1", scoring))
        val fumble = play(FantasyPlayKind.FUMBLE_LOST, 5, "1" to FantasyRole.RUSHER, "1" to FantasyRole.FUMBLER)
        assertEquals(-150, fantasyPlayPoints(fumble, "1", scoring))
    }

    @Test
    fun aFieldGoalGoesByItsLength() {
        assertEquals(400, fantasyPlayPoints(play(FantasyPlayKind.FIELD_GOAL_GOOD, 45, "1" to FantasyRole.KICKER), "1", scoring))
        assertEquals(listOf("fgm_0_19", "fgm_20_29", "fgm_30_39", "fgm_40_49", "fgm_50p"), listOf(19, 20, 39, 40, 50).map(::fantasyFieldGoalKey))
    }

    @Test
    fun theLeaguesBonusesOnAPlayCount() {
        val pass = play(FantasyPlayKind.PASS_TOUCHDOWN, 52, "1" to FantasyRole.PASSER, "2" to FantasyRole.RECEIVER)
        val more = scoring + mapOf("pass_td_40p" to 10_000L, "pass_td_50p" to 10_000L, "rec_40p" to 5_000L, "bonus_rec_te" to 5_000L)
        assertEquals(808, fantasyPlayPoints(pass, "1", more))
        assertEquals(1_220, fantasyPlayPoints(pass, "2", more, "WR"))
        assertEquals(1_270, fantasyPlayPoints(pass, "2", more, "TE"))
        val far = play(FantasyPlayKind.FIELD_GOAL_GOOD, 55, "1" to FantasyRole.KICKER)
        assertEquals(500, fantasyPlayPoints(far, "1", mapOf("fgm_50_59" to 50_000L, "fgm_60p" to 60_000L)))
        assertEquals(550, fantasyPlayPoints(far, "1", mapOf("fgm_yds" to 1_000L)))
    }

    @Test
    fun aReturnTouchdownIsTheOtherTeams() {
        val kick = play(FantasyPlayKind.OTHER, 99, "1" to FantasyRole.SCORER, typeText = "Kickoff Return Touchdown", teamId = "7", startTeamId = "8", scoreValue = 6)
        assertEquals(500, fantasyPlayPoints(kick, "1", scoring))
        // No def_st_td in this league: the plain defense touchdown.
        assertEquals(600, fantasyDefenseTdPoints(kick, scoring))
        assertEquals(700, fantasyDefenseTdPoints(kick, scoring + ("def_st_td" to 70_000L)))
    }

    @Test
    fun pointsReadWithoutNeedlessZeros() {
        assertEquals(listOf("+4.4", "+4.48", "+6", "-2", "0", "-0.4", "+0.05"), listOf(440, 448, 600, -200, 0, -40, 5).map(::fantasyPointsText))
        assertEquals(listOf("148", "126.36", "9.5"), listOf(14_800, 12_636, 950).map(::fantasyTotalText))
    }

    @Test
    fun theStatLineGoesByPosition() {
        assertEquals(
            listOf(FantasyStat(FantasyStatKind.RECEPTIONS, 6), FantasyStat(FantasyStatKind.RECEIVING_YARDS, 84), FantasyStat(FantasyStatKind.TOUCHDOWNS, 1)),
            fantasyStatLine("WR", mapOf("rec" to 6.0, "rec_yd" to 84.0, "rec_td" to 1.0))
        )
        assertEquals(
            listOf(FantasyStat(FantasyStatKind.FIELD_GOALS, 0), FantasyStat(FantasyStatKind.EXTRA_POINTS, 2)),
            fantasyStatLine("K", mapOf("xpm" to 2.0))
        )
        assertEquals(emptyList(), fantasyStatLine("DEF", emptyMap()))
    }
}
