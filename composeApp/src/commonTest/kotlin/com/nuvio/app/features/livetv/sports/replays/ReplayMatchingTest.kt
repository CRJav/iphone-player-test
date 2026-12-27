package com.nuvio.app.features.livetv.sports.replays

import com.nuvio.app.features.livetv.data.CivilTime
import com.nuvio.app.features.livetv.sports.EventSource
import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.livetv.sports.Side
import com.nuvio.app.features.livetv.sports.SportsCatalog
import com.nuvio.app.features.livetv.sports.SportsDates
import com.nuvio.app.features.livetv.sports.SportsEvent
import com.nuvio.app.features.livetv.sports.TeamInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReplayMatchingTest {
    private fun utc(y: Int, m: Int, d: Int, h: Int = 18) = CivilTime.daysFromCivil(y, m, d) * 86_400_000L + h * 3_600_000L

    private fun team(league: String, location: String, name: String, full: String = "$location $name") =
        TeamInfo(leagueId = league, id = full, name = name, fullName = full, abbr = name.take(3), location = location, color = null, altColor = null, logo = null)

    private fun event(league: String, away: TeamInfo, home: TeamInfo, startMs: Long, week: Int? = null, state: GameState = GameState.POST) = SportsEvent(
        id = "e", leagueId = league, startMs = startMs, hasTime = true, state = state, title = "x", subtitle = null, status = null,
        away = Side(away, "1", null, false, false), home = Side(home, "2", null, true, true), source = EventSource.ESPN, week = week,
    )

    private fun game(league: String, away: TeamInfo, home: TeamInfo, startMs: Long, week: Int? = null) =
        assertNotNull(GameReplayQuery.of(event(league, away, home, startMs, week)))

    private val nfl = "football/nfl"
    private val bears = team(nfl, "Chicago", "Bears")
    private val lions = team(nfl, "Detroit", "Lions")
    private val nflGame = game(nfl, bears, lions, utc(2026, 11, 29), week = 12)

    private val college = "football/college-football"
    private val michigan = team(college, "Michigan", "Wolverines")
    private val michiganState = team(college, "Michigan State", "Spartans")
    private val ohioState = team(college, "Ohio State", "Buckeyes")
    private val collegeGame = game(college, michigan, ohioState, utc(2026, 11, 28))

    private val epl = "soccer/eng.1"
    private val arsenal = team(epl, "Arsenal", "Arsenal", "Arsenal")
    private val chelsea = team(epl, "Chelsea", "Chelsea", "Chelsea")
    private val eplGame = game(epl, chelsea, arsenal, utc(2026, 11, 29, 16))

    private fun grade(q: GameReplayQuery, name: String, folder: String = "", addedMs: Long? = null) =
        ReplayMatching.grade(q, ReplayTitle(name, folder, addedMs))

    // ---- games

    @Test
    fun teamsLeagueAndDayAreSure() {
        listOf(
            "NFL 2026-11-29 Chicago Bears vs Detroit Lions", "NFL.2026.11.29.Bears.vs.Lions.1080p", "NFL W12 Bears @ Lions 29 11 1080p HDTV - 2026",
            "Lions v Bears NFL 11/29/2026", "NFL Week 12 Detroit Lions - Chicago Bears Nov 29 2026 Full Game",
        ).forEach { assertEquals(ReplayGrade.EXACT, grade(nflGame, it), it) }
    }

    @Test
    fun theFolderCanNameTheLeague() {
        assertEquals(ReplayGrade.EXACT, grade(nflGame, "2026-11-29 Bears vs Lions", folder = "NFL Replays"))
        assertEquals(ReplayGrade.UNSURE, grade(nflGame, "2026-11-29 Bears vs Lions", folder = "Sports"))
        assertNull(grade(nflGame, "Bears vs Lions", folder = "Documentaries"))
    }

    @Test
    fun withoutADayItIsMaybe() {
        assertEquals(ReplayGrade.UNSURE, grade(nflGame, "NFL W12 Bears vs Lions"))
        assertEquals(ReplayGrade.UNSURE, grade(nflGame, "NFL Bears vs Lions 3-1 2026"))
        assertEquals(ReplayGrade.UNSURE, grade(nflGame, "NFL Bears vs Lions", addedMs = utc(2026, 11, 30)))
    }

    @Test
    fun addedBeforeTheGameIsAnotherGame() {
        assertNull(grade(nflGame, "NFL Bears vs Lions", addedMs = utc(2026, 9, 30)))
        // The written day says more than the provider's clock.
        assertEquals(ReplayGrade.EXACT, grade(nflGame, "NFL 2026-11-29 Bears vs Lions", addedMs = utc(2026, 9, 30)))
    }

    @Test
    fun cityNamesAloneAreMaybe() {
        assertEquals(ReplayGrade.UNSURE, grade(nflGame, "NFL 2026-11-29 Chicago vs Detroit"))
        assertNull(grade(nflGame, "2026-11-29 Chicago vs Detroit"))
        assertNull(grade(nflGame, "NFL Chicago vs Detroit"))
    }

    @Test
    fun anotherDayWeekYearOrLeagueIsRejected() {
        listOf(
            "NFL 2026-11-22 Bears vs Lions", "NFL W3 Bears vs Lions", "NFL Bears vs Lions 2024", "NFL W12 Bears vs Lions - 2025",
            "NBA 2026-11-29 Bears vs Lions", "NCAAF 2026-11-29 Bears vs Lions", "NFL 2026-11-29 Bears vs Packers",
        ).forEach { assertNull(grade(nflGame, it), it) }
    }

    @Test
    fun theDayCountsMoreThanTheWeek() {
        // The scoreboard's week 1 of the play-offs is the uploaders' week 19.
        val playoff = game(nfl, bears, lions, utc(2027, 1, 10), week = 1)
        assertEquals(ReplayGrade.EXACT, grade(playoff, "NFL W19 2027-01-10 Bears vs Lions"))
        assertNull(grade(playoff, "NFL W19 Bears vs Lions"))
    }

    @Test
    fun aSeasonsYearHoldsForJanuary() {
        val january = game(nfl, bears, lions, utc(2027, 1, 3), week = 17)
        assertEquals(ReplayGrade.UNSURE, grade(january, "NFL W17 Bears vs Lions 03 01 1080p - 2026"))
        assertEquals(ReplayGrade.UNSURE, grade(january, "NFL W17 Bears vs Lions 2026"))
    }

    @Test
    fun highlightsAndTalkAreRejected() {
        listOf("Highlights", "Condensed Game", "Recap", "Preview", "Postgame Show", "Mini Match", "In 40").forEach {
            assertNull(grade(nflGame, "NFL 2026-11-29 Bears vs Lions $it"), it)
        }
        assertNull(grade(nflGame, "NFL 2026-11-29 Bears vs Lions", folder = "NFL Highlights"))
        assertEquals(ReplayGrade.EXACT, grade(nflGame, "NFL 2026-11-29 Bears vs Lions", folder = "NFL Replays & Highlights"))
    }

    @Test
    fun theDayIsTheEasternOne() {
        // 01:15 UTC on the 30th is the evening of the 29th in New York.
        val night = game(nfl, bears, lions, utc(2026, 11, 30, 1))
        assertEquals(ReplayGrade.EXACT, grade(night, "NFL 2026-11-29 Bears vs Lions"))
        assertEquals(ReplayGrade.NEAR, grade(night, "NFL 2026-11-30 Bears vs Lions"))
        assertNull(grade(night, "NFL 2026-12-01 Bears vs Lions"))
    }

    @Test
    fun aDayOffIsSureOnlyWithoutAnExactOne() {
        val near = ReplayGrade.NEAR
        assertEquals(listOf<Boolean?>(true, null), ReplayMatching.decide(listOf(near, null), nearCanBeSure = true))
        assertEquals(listOf<Boolean?>(false, true), ReplayMatching.decide(listOf(near, ReplayGrade.EXACT), nearCanBeSure = true))
        assertEquals(listOf<Boolean?>(false, false), ReplayMatching.decide(listOf(near, ReplayGrade.UNSURE), nearCanBeSure = false))
    }

    @Test
    fun baseballTeamsPlayDaysInARow() {
        val mlb = "baseball/mlb"
        val q = game(mlb, team(mlb, "Chicago", "Cubs"), team(mlb, "Milwaukee", "Brewers"), utc(2026, 7, 18))
        assertEquals(false, ReplayMatching.nearCanBeSure(q))
        assertEquals(true, ReplayMatching.nearCanBeSure(nflGame))
        assertEquals(ReplayGrade.NEAR, grade(q, "MLB 2026-07-19 Cubs vs Brewers"))
    }

    @Test
    fun aDayReadTwoWaysIsNeverADayOff() {
        val q = game(epl, chelsea, arsenal, utc(2026, 5, 7, 16))
        assertEquals(ReplayGrade.UNSURE, grade(q, "EPL 06/05/2026 Arsenal vs Chelsea"))
        assertEquals(ReplayGrade.UNSURE, grade(q, "EPL 07/05/2026 Arsenal vs Chelsea"))
        assertEquals(ReplayGrade.EXACT, grade(q, "EPL 07/05/2026 Arsenal vs Chelsea", addedMs = utc(2026, 5, 8)))
        assertEquals(ReplayGrade.UNSURE, grade(q, "EPL 07/05/2026 Arsenal vs Chelsea", addedMs = utc(2026, 7, 6)))
    }

    @Test
    fun hockeyTeamsPlayDaysInARowToo() {
        val ahl = "hockeytech/ahl"
        val q = game(ahl, team(ahl, "Springfield", "Foxes"), team(ahl, "Hartford", "Owls"), utc(2026, 11, 28))
        assertEquals(false, ReplayMatching.nearCanBeSure(q))
    }

    @Test
    fun aPieceOfAGameIsMaybe() {
        assertEquals(ReplayGrade.UNSURE, grade(eplGame, "EPL 2026-11-29 Arsenal vs Chelsea 2nd Half"))
        assertEquals(ReplayGrade.UNSURE, grade(eplGame, "EPL 2026-11-29 Arsenal vs Chelsea Part 1"))
    }

    @Test
    fun oneOfTwoGamesOnADayIsMaybe() {
        val mlb = "baseball/mlb"
        val q = game(mlb, team(mlb, "Chicago", "Cubs"), team(mlb, "Milwaukee", "Brewers"), utc(2026, 7, 18))
        assertEquals(ReplayGrade.UNSURE, grade(q, "MLB 2026-07-18 Cubs vs Brewers Game 2"))
        assertEquals(ReplayGrade.EXACT, grade(q, "MLB 2026-07-18 Cubs vs Brewers"))
        assertEquals(ReplayGrade.EXACT, grade(q, "MLB 2026-07-18 NLDS Game 2 Cubs vs Brewers"))
    }

    @Test
    fun michiganIsNotMichiganState() {
        assertEquals(ReplayGrade.EXACT, grade(collegeGame, "NCAAF 2026-11-28 Michigan vs Ohio State"))
        assertEquals(ReplayGrade.EXACT, grade(collegeGame, "NCAAF 2026-11-28 Michigan @ Ohio State"))
        assertEquals(ReplayGrade.EXACT, grade(collegeGame, "College Football Ohio State - Michigan 28.11.2026"))
        listOf(
            "NCAAF 2026-11-28 Michigan State vs Ohio State", "NCAAF 2026-11-28 Michigan St vs Ohio State", "NCAAF 2026-11-28 Ohio State vs Central Michigan",
            "NCAAF 2026-11-28 Western Michigan vs Ohio State", "NCAAF 2026-11-28 Michigan Tech @ Ohio State",
        ).forEach { assertNull(grade(collegeGame, it), it) }
    }

    @Test
    fun michiganAgainstMichiganStateNeedsBoth() {
        val q = game(college, michigan, michiganState, utc(2026, 11, 28))
        assertEquals(ReplayGrade.EXACT, grade(q, "NCAAF 2026-11-28 Michigan State vs Michigan"))
        assertNull(grade(q, "NCAAF 2026-11-28 Michigan State vs Purdue"))
        assertNull(grade(q, "NCAAF 2026-11-28 Michigan vs Purdue"))
    }

    @Test
    fun aSchoolsOtherSportsAreOtherGames() {
        assertNull(grade(collegeGame, "NCAA Basketball 2026-11-28 Michigan vs Ohio State"))
        assertNull(grade(collegeGame, "NCAAB 2026-11-28 Michigan vs Ohio State"))
        assertEquals(ReplayGrade.EXACT, grade(collegeGame, "NCAA 2026-11-28 Michigan vs Ohio State"))
    }

    @Test
    fun aWomensGameHasToSaySo() {
        assertNull(grade(eplGame, "Premier League Women 2026-11-29 Arsenal vs Chelsea"))
        assertNull(grade(eplGame, "EPL U21 2026-11-29 Arsenal vs Chelsea"))
        assertNull(grade(eplGame, "EPL U-21 2026-11-29 Arsenal vs Chelsea"))
        assertNull(grade(eplGame, "EPL 2026-11-29 Arsenal W vs Chelsea W"))
        val w = "basketball/womens-college-basketball"
        val q = game(w, team(w, "Iowa", "Hawkeyes"), team(w, "Purdue", "Boilermakers"), utc(2026, 12, 5))
        assertEquals(ReplayGrade.EXACT, grade(q, "NCAAW 2026-12-05 Iowa vs Purdue"))
        assertEquals(ReplayGrade.UNSURE, grade(q, "NCAA Basketball 2026-12-05 Iowa vs Purdue"))
    }

    @Test
    fun aCupTieIsNotTheLeagueGame() {
        assertEquals(ReplayGrade.EXACT, grade(eplGame, "EPL 29/11/2026 Arsenal vs Chelsea"))
        assertEquals(ReplayGrade.EXACT, grade(eplGame, "Soccer 2026-11-29 Arsenal v Chelsea"))
        assertNull(grade(eplGame, "FA Cup 2026-11-29 Arsenal vs Chelsea"))
    }

    @Test
    fun onlyFinishedGamesAreLookedFor() {
        assertNull(GameReplayQuery.of(event(nfl, bears, lions, utc(2026, 11, 29), state = GameState.LIVE)))
        assertNull(GameReplayQuery.of(event(nfl, bears, lions, utc(2026, 11, 29)).copy(home = null)))
    }

    @Test
    fun searchesUseTheShortestNames() {
        assertEquals("bears lions", ReplayMatching.searches(nflGame).first().split(' ').sorted().joinToString(" "))
        assertTrue(ReplayMatching.searches(nflGame).none { "chicago bears" in it })
        assertTrue(ReplayMatching.searches(collegeGame).any { "michigan" in it && "ohio state" in it })
        assertTrue(ReplayMatching.searches(nflGame).size <= 9)
        assertNotNull(SportsCatalog.league(nfl))
    }

    // ---- fights

    private val numbered = FightReplayQuery("ufc", "UFC 335: Silva vs. Jones", 335, "Silva" to "Jones", utc(2026, 12, 13, 3))
    private val fightNight = FightReplayQuery("ufc", "UFC Fight Night: Moreau vs. Tanaka", null, "Moreau" to "Tanaka", utc(2026, 12, 6, 0))
    private val raw = FightReplayQuery("wwe", "WWE RAW #1753", 1753, null, utc(2026, 12, 22, 1))
    private val boxing = FightReplayQuery("boxing", "Ortega vs Novak", null, "Ortega" to "Novak", utc(2026, 12, 20, 3))

    private fun fight(q: FightReplayQuery, name: String, folder: String = "", addedMs: Long? = null) =
        ReplayMatching.grade(q, ReplayTitle(name, folder, addedMs))

    @Test
    fun theNumberIsSure() {
        assertEquals(ReplayGrade.EXACT, fight(numbered, "UFC 335 Main Card 1080p"))
        assertEquals(ReplayGrade.UNSURE, fight(numbered, "UFC 335 Early Prelims 1080p"))
        assertEquals(ReplayGrade.EXACT, fight(numbered, "UFC 335 Prelims + Main Card"))
        assertEquals(ReplayGrade.EXACT, fight(numbered, "UFC PPV 335: Silva vs Jones"))
        assertEquals(ReplayGrade.EXACT, fight(raw, "WWE Raw #1753"))
        assertEquals(ReplayGrade.EXACT, fight(raw, "Monday Night RAW 1753 720p"))
    }

    @Test
    fun anotherNumberOrPromotionIsRejected() {
        assertNull(fight(numbered, "UFC 334: Silva vs Jones"))
        assertNull(fight(numbered, "PFL 335 Silva vs Jones"))
        assertNull(fight(raw, "WWE RAW #1752"))
        assertNull(fight(raw, "WWE SmackDown 1753"))
        assertNull(fight(fightNight, "UFC 334: Lee vs Kim", addedMs = utc(2026, 12, 7)))
    }

    @Test
    fun aDayAfterThePromotionIsNotANumber() {
        assertEquals(ReplayGrade.EXACT, fight(numbered, "UFC 12 12 2026 Silva vs Jones"))
        assertEquals(ReplayGrade.EXACT, fight(raw, "WWE RAW 21 12 2026"))
    }

    @Test
    fun countdownsAndWeighInsAreRejected() {
        listOf("UFC 335 Countdown", "UFC 335 Embedded", "UFC 335 Weigh-In", "UFC 335 Silva vs Jones Highlights").forEach { assertNull(fight(numbered, it), it) }
    }

    @Test
    fun bothFightersNeedAWhen() {
        assertEquals(ReplayGrade.EXACT, fight(boxing, "Boxing Ortega vs Novak 2026-12-19"))
        assertEquals(ReplayGrade.EXACT, fight(boxing, "Ortega vs Novak", addedMs = utc(2026, 12, 21)))
        assertEquals(ReplayGrade.UNSURE, fight(boxing, "Ortega vs Novak"))
        assertEquals(ReplayGrade.UNSURE, fight(boxing, "Ortega vs Novak", addedMs = utc(2027, 2, 21)))
        // Their first fight.
        assertNull(fight(boxing, "Ortega vs Novak 2025-03-01"))
        assertNull(fight(boxing, "Ortega vs Novak", addedMs = utc(2025, 3, 2)))
        assertNull(fight(boxing, "Ortega vs Meyer 2026-12-19"))
    }

    @Test
    fun aWeeklyShowNeedsItsDay() {
        assertEquals(ReplayGrade.EXACT, fight(raw, "WWE Monday Night Raw 2026-12-21"))
        assertEquals(ReplayGrade.NEAR, fight(raw, "WWE Raw 2026-12-22"))
        assertEquals(ReplayGrade.UNSURE, fight(raw, "WWE Raw", addedMs = utc(2026, 12, 23)))
        assertNull(fight(raw, "WWE Raw 2026-12-14"))
        assertNull(fight(raw, "WWE Raw"))
    }

    @Test
    fun withoutATimeTheDayItselfCounts() {
        // Midnight on the phone, wherever the phone is.
        val show = raw.copy(number = null, startMs = SportsDates.localDate(2026, 12, 21), hasTime = false)
        assertEquals(ReplayGrade.EXACT, fight(show, "WWE Raw 2026-12-21"))
        assertEquals(ReplayGrade.NEAR, fight(show, "WWE Raw 2026-12-20"))
        val newYear = boxing.copy(startMs = SportsDates.localDate(2027, 1, 1), hasTime = false)
        assertEquals(ReplayGrade.EXACT, fight(newYear, "Boxing Ortega vs Novak 2027-01-01"))
    }

    @Test
    fun aBigEventIsKnownByItsName() {
        val series = FightReplayQuery("wwe", "WWE Survivor Series: WarGames", null, null, utc(2026, 11, 29, 0))
        assertEquals(ReplayGrade.EXACT, fight(series, "WWE Survivor Series 28 Nov 2026"))
        assertEquals(ReplayGrade.EXACT, fight(series, "WWE Survivor Series 2026", addedMs = utc(2026, 11, 30)))
        assertEquals(ReplayGrade.UNSURE, fight(series, "WWE Survivor Series 2026"))
        assertNull(fight(series, "WWE Survivor Series 2024"))
        assertNull(fight(series, "WWE Royal Rumble 2026"))
    }

    @Test
    fun pflNumbersComeBackEverySeason() {
        val pfl = FightReplayQuery("pfl", "PFL 5", 5, null, utc(2026, 6, 20, 0))
        assertEquals(ReplayGrade.EXACT, fight(pfl, "PFL 5 2026-06-19"))
        assertEquals(ReplayGrade.EXACT, fight(pfl, "PFL 5", addedMs = utc(2026, 6, 21)))
        assertEquals(ReplayGrade.UNSURE, fight(pfl, "PFL 5"))
        assertNull(fight(pfl, "PFL 5 2024"))
        assertNull(fight(pfl, "PFL 4 2026-06-19"))
    }

    @Test
    fun anotherEditionOrNightIsRejected() {
        val mania = FightReplayQuery("wwe", "WWE WrestleMania 42 Night 1", null, null, utc(2026, 4, 18, 23))
        assertEquals(ReplayGrade.EXACT, fight(mania, "WWE WrestleMania 42 Night 1", addedMs = utc(2026, 4, 20)))
        assertEquals(ReplayGrade.UNSURE, fight(mania, "WWE WrestleMania 42", addedMs = utc(2026, 4, 20)))
        assertNull(fight(mania, "WWE WrestleMania 42 Night 2", addedMs = utc(2026, 4, 20)))
        assertNull(fight(mania, "WWE WrestleMania 41 Night 1", addedMs = utc(2026, 4, 20)))
    }

    @Test
    fun onlyThePromotionAndTheDayIsMaybe() {
        assertEquals(ReplayGrade.UNSURE, fight(fightNight, "UFC Fight Night 2026-12-05"))
        assertNull(fight(fightNight, "UFC Fight Night"))
    }

    @Test
    fun fightSearches() {
        val s = ReplayMatching.searches(numbered)
        assertEquals("ufc 335", s.first())
        assertTrue("silva jones" in s)
        assertTrue("335 silva" in s)
        assertTrue(listOf("ufc 20261212", "ufc 12122026", "ufc").all { it in s })
        assertTrue("raw 1753" in ReplayMatching.searches(raw))
        assertTrue("boxing" !in ReplayMatching.searches(boxing))
        assertEquals("fight night 250", ReplayMatching.searches(countedNight).first())
    }

    private val countedNight = fightNight.copy(eventName = "UFC Fight Night 250: Moreau vs. Tanaka")

    @Test
    fun aNumberWrittenTogetherAndEitherOrderOfTheNames() {
        assertEquals(ReplayGrade.EXACT, fight(numbered, "UFC335 Main Card"))
        listOf("UFC.335.Jones.v.Silva.1080p", "UFC 335 Jones - Silva", "UFC 335 Silva versus Jones").forEach { assertEquals(ReplayGrade.EXACT, fight(numbered, it), it) }
        assertEquals(ReplayGrade.EXACT, fight(raw, "RAW1753"))
    }

    @Test
    fun fightNightsCountForThemselves() {
        assertEquals(ReplayGrade.EXACT, fight(countedNight, "UFC Fight Night 250 1080p"))
        assertNull(fight(countedNight, "UFC Fight Night 249 Moreau vs Tanaka"))
        assertNull(fight(numbered, "UFC Fight Night 335 2026-12-12"))
        assertEquals(ReplayGrade.EXACT, fight(fightNight, "UFC Fight Night 250 Moreau vs Tanaka 2026-12-05"))
        assertEquals(ReplayGrade.UNSURE, fight(fightNight, "UFC Fight Night", addedMs = utc(2026, 12, 7)))
        assertNull(fight(fightNight, "UFC Fight Night", addedMs = utc(2026, 12, 20)))
    }

    @Test
    fun oneBoutIsNotTheEvening() {
        listOf(
            "UFC 335 Meyer vs Kim", "UFC 335 Prelims Meyer vs Kim", "UFC 335 Silva vs Jones Full Fight", "UFC 335 Co-Main Event", "UFC 335 Silva vs Costa",
        ).forEach { assertEquals(ReplayGrade.UNSURE, fight(numbered, it), it) }
        listOf("UFC 335 Weighins", "UFC 335 Media Day", "UFC 335 Free Fight Silva vs Jones", "UFC 335 Post-Fight Show").forEach { assertNull(fight(numbered, it), it) }
        val special = FightReplayQuery("wwe", "WWE Saturday Night's Main Event", null, null, utc(2026, 12, 13, 1))
        assertEquals(ReplayGrade.EXACT, fight(special, "WWE Saturday Night's Main Event 2026-12-12"))
    }

    @Test
    fun whatSpeaksAgainstItMakesItMaybe() {
        assertEquals(ReplayGrade.UNSURE, fight(numbered, "UFC 335 2019"))
        assertEquals(ReplayGrade.UNSURE, fight(numbered, "UFC 335 Main Card", addedMs = utc(2026, 12, 1)))
        // The day it was uploaded on.
        assertEquals(ReplayGrade.EXACT, fight(numbered, "UFC 335 2026-12-15"))
        assertEquals(ReplayGrade.UNSURE, fight(boxing, "Ortega vs Novak 2026-12-23"))
        assertEquals(ReplayGrade.UNSURE, fight(fightNight, "UFC 334 Moreau vs Tanaka 2026-12-05"))
    }

    @Test
    fun partsAndTwoNumbersAreNeverSure() {
        listOf("UFC 335 Prelims Full HD", "UFC 335 Full Prelims", "UFC 334 UFC 335").forEach { assertEquals(ReplayGrade.UNSURE, fight(numbered, it), it) }
        assertEquals(ReplayGrade.UNSURE, fight(raw, "WWE RAW 1753 Example vs Sample"))
    }

    @Test
    fun anotherMeetingOfTheSameTwo() {
        val second = boxing.copy(eventName = "Ortega vs Novak 2")
        assertEquals(ReplayGrade.EXACT, fight(second, "Ortega vs Novak II", addedMs = utc(2026, 12, 21)))
        assertEquals(ReplayGrade.UNSURE, fight(second, "Ortega vs Novak 1", addedMs = utc(2026, 12, 21)))
        assertEquals(ReplayGrade.UNSURE, fight(boxing, "Ortega vs Novak 2", addedMs = utc(2026, 12, 21)))
    }

    @Test
    fun lookedForAgainEveryQuarterOfAnHourForTwoDays() {
        val minute = 60_000L
        val until = 48 * 60 * minute
        assertEquals(10 * minute, nextReplayLook(searchedAt = 0L, untilMs = until, now = 5 * minute, sure = false))
        assertEquals(0L, nextReplayLook(searchedAt = 0L, untilMs = until, now = 20 * minute, sure = false))
        assertEquals(0L, nextReplayLook(searchedAt = 9 * minute, untilMs = until, now = 5 * minute, sure = false))
        assertNull(nextReplayLook(searchedAt = 0L, untilMs = until, now = 20 * minute, sure = true))
        assertNull(nextReplayLook(searchedAt = 0L, untilMs = until, now = until, sure = false))
    }
}
