package com.nuvio.app.features.livetv.sports.cards

import com.nuvio.app.features.livetv.sports.SportsDates
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FootballPlaysTest {

    private fun ref(team: String?) = team?.let { """{"${'$'}ref":"http://sports.core.api.espn.com/v2/sports/football/leagues/nfl/seasons/2026/teams/$it?lang=en&region=us"}""" }

    /** One play as ESPN's core list sends it, trimmed to the fields read. */
    private fun play(
        seq: Long, type: String, yards: Int = 0, scoring: Boolean = false, turnover: Boolean = false,
        team: String? = "20", startTeam: String? = "20", endTeam: String? = "20",
        startY: Int? = 35, endY: Int? = 50, text: String = "play", away: Int? = null, home: Int? = null, down: Int? = null,
        distance: Int? = null, endDown: Int? = null, wall: String? = null, short: String? = null
    ): String = buildString {
        append("""{"id":"${seq}9","sequenceNumber":"$seq","type":{"id":"1","text":"$type"},"text":"$text","scoringPlay":$scoring,"isTurnover":$turnover,"statYardage":$yards""")
        if (away != null) append(""","awayScore":$away""")
        if (home != null) append(""","homeScore":$home""")
        if (short != null) append(""","shortText":"$short"""")
        if (wall != null) append(""","wallclock":"$wall"""")
        ref(team)?.let { append(""","team":$it""") }
        append(""","start":{"yardLine":${startY ?: 0}""")
        if (down != null) append(""","down":$down""")
        if (distance != null) append(""","distance":$distance""")
        ref(startTeam)?.let { append(""","team":$it""") }
        append("""},"end":{"yardLine":${endY ?: 0}""")
        if (endDown != null) append(""","down":$endDown""")
        ref(endTeam)?.let { append(""","team":$it""") }
        append("}}")
    }

    private fun page(count: Int, index: Int, pageCount: Int, vararg plays: String) =
        """{"count":$count,"pageIndex":$index,"pageSize":25,"pageCount":$pageCount,"items":[${plays.joinToString(",")}]}"""

    private fun parse(vararg plays: String) = parseCorePlaysPage(page(plays.size, 1, 1, *plays))!!

    private fun classify(json: String): BigPlay? = classifyFootballPlay(parse(json).plays.single())

    @Test
    fun pageUrlUsesTheSportLeaguePathAndBothIdSlots() {
        assertEquals(
            "https://sports.core.api.espn.com/v2/sports/football/leagues/nfl/events/401873029/competitions/401873029/plays?limit=25&page=8",
            corePlaysUrl("football/nfl", "401873029", 8)
        )
        assertEquals(
            "https://sports.core.api.espn.com/v2/sports/football/leagues/college-football/events/9/competitions/9/plays?limit=25&page=1000",
            corePlaysUrl("football/college-football", "9", PLAYS_PROBE_PAGE)
        )
        assertTrue(isFootballPlayLeague("football/nfl") && isFootballPlayLeague("football/college-football"))
        assertTrue(!isFootballPlayLeague("basketball/nba") && hasPlayList("basketball/nba"))
    }

    @Test
    fun aPageIsParsedWithItsPagingFieldsTeamIdsAndYardLines() {
        val p = parseCorePlaysPage(page(183, 8, 8, play(427700, "Pass Reception", 15, team = "20", startTeam = "20", endTeam = "20", startY = 35, endY = 65)))!!
        assertEquals(183, p.count)
        assertEquals(8, p.pageIndex)
        assertEquals(8, p.pageCount)
        val pl = p.plays.single()
        assertEquals(427700L, pl.sequence)
        assertEquals("20", pl.teamId)
        assertEquals("20", pl.startTeamId)
        assertEquals(15, pl.yards)
    }

    @Test
    fun anEmptyPagePastTheEndStillGivesThePageCountAndABadBodyIsNull() {
        val p = parseCorePlaysPage("""{"count":183,"pageIndex":1000,"pageSize":25,"pageCount":8,"items":[]}""")!!
        assertEquals(8, p.pageCount)
        assertTrue(p.plays.isEmpty())
        assertNull(parseCorePlaysPage("not json"))
        assertNull(parseCorePlaysPage("""{"count":1}"""))
    }

    @Test
    fun eachKindIsRecognised() {
        assertEquals(CardWord.INTERCEPTION, classify(play(1, "Pass Interception Return", turnover = true, team = "13", startTeam = "20", endTeam = "13"))?.word)
        assertEquals(CardWord.FUMBLE, classify(play(1, "Fumble Recovery (Opponent)", turnover = true, team = "13", startTeam = "20", endTeam = "13"))?.word)
        assertEquals(CardWord.FUMBLE, classify(play(1, "Sack Opp Fumble Recovery", yards = -8, turnover = true, down = 1))?.word)
        assertEquals(CardWord.SACK, classify(play(1, "Sack", yards = -10, down = 3))?.word)
        assertEquals(CardWord.LONG_CATCH, classify(play(1, "Pass Reception", yards = 52))?.word)
        assertEquals(CardWord.LONG_RUN, classify(play(1, "Rush", yards = 61))?.word)
        assertEquals(52, classify(play(1, "Pass Reception", yards = 52))?.yards)
    }

    @Test
    fun of25YardsCountsAnd24DoesNot() {
        assertEquals(CardWord.LONG_CATCH, classify(play(1, "Pass Reception", yards = 25))?.word)
        assertNull(classify(play(1, "Pass Reception", yards = 24)))
        assertEquals(CardWord.LONG_RUN, classify(play(1, "Rush", yards = 25))?.word)
        assertNull(classify(play(1, "Rush", yards = 24)))
    }

    @Test
    fun aPlayThatScoresIsNeverABigPlay() {
        assertNull(classify(play(1, "Pass Interception Return", turnover = true, scoring = true)))
        assertNull(classify(play(1, "Interception Return Touchdown", turnover = true, scoring = true)))
        assertNull(classify(play(1, "Fumble Return Touchdown", scoring = true)))
        assertNull(classify(play(1, "Kickoff Return Touchdown", scoring = true)))
        assertNull(classify(play(1, "Pass Reception", yards = 60, scoring = true)))
        assertNull(classify(play(1, "Rush", yards = 60, scoring = true)))
        // the interception-return touchdown ESPN labelled "Fumble Recovery (Own)"
        assertNull(classify(play(1, "Fumble Recovery (Own)", turnover = true, scoring = true, text = "INTERCEPTED by X")))
    }

    @Test
    fun timeoutsAndEverythingElseAreIgnored() {
        assertNull(classify(play(1, "Timeout")))
        assertNull(classify(play(1, "Official Timeout")))
        assertNull(classify(play(1, "Pass Incompletion")))
        assertNull(classify(play(1, "Kickoff")))
        assertNull(classify(play(1, "Pass Reception", yards = 12)))
    }

    @Test
    fun puntsAndATurnoverOnDownsAreNotBigPlaysEvenWhenTheBallChangesTeams() {
        assertNull(classify(play(1, "Punt", yards = 45, team = "20", startTeam = "20", endTeam = "13")))
        assertNull(classify(play(1, "Rush", yards = 2, turnover = true, startTeam = "20", endTeam = "13")))
        assertNull(classify(play(1, "Pass Incompletion", turnover = true, startTeam = "20", endTeam = "13")))
    }

    @Test
    fun anOwnFumbleRecoveryIsNotALostFumble() {
        assertNull(classify(play(1, "Fumble Recovery (Own)", yards = 6)))
    }

    @Test
    fun anInterceptionLabelledAsAnOwnRecoveryIsReadFromTheTextWhenTheBallChangedTeams() {
        val p = play(1, "Fumble Recovery (Own)", turnover = true, startTeam = "20", endTeam = "13", text = "pass INTERCEPTED by J.Chinn")
        assertEquals(CardWord.INTERCEPTION, classify(p)?.word)
    }

    @Test
    fun whichPageToAskNext() {
        assertEquals(8, nextPlaysPage(PLAYS_PROBE_PAGE, 8)) // the probe learns the newest page
        assertEquals(9, nextPlaysPage(8, 9)) // page 8 filled, 9 exists
        assertEquals(10, nextPlaysPage(9, 10))
        assertNull(nextPlaysPage(8, 8)) // newest page, done
        assertNull(nextPlaysPage(PLAYS_PROBE_PAGE, 0)) // a game with no plays yet
        assertEquals(5, nextPlaysPage(8, 5)) // pages shrank: back to the newest
    }

    private fun pageOf(askedIndex: Int, pageCount: Int, vararg plays: String) = parseCorePlaysPage(page(100, askedIndex, pageCount, *plays))!!

    @Test
    fun theFirstFetchForAGameOnlyRecordsTheLastSequence() {
        val t = PlayTracker()
        assertEquals(PLAYS_PROBE_PAGE, t.firstPage("g1"))
        val probe = t.accept(game(), PLAYS_PROBE_PAGE, pageOf(PLAYS_PROBE_PAGE, 8), 1_000L)
        assertEquals(8, probe.nextPage)
        assertTrue(probe.events.isEmpty())
        assertTrue(!t.knows("g1"))
        val first = t.accept(game(), 8, pageOf(8, 8, play(100, "Sack", down = 3), play(101, "Pass Reception", yards = 70)), 1_000L)
        assertTrue(first.events.isEmpty()) // old plays make no cards
        assertNull(first.nextPage)
        assertTrue(t.knows("g1"))
        assertEquals(8, t.firstPage("g1"))
    }

    @Test
    fun laterFetchesClassifyOnlyPlaysNewerThanTheLastSeen() {
        val t = PlayTracker()
        t.accept(game(), 8, pageOf(8, 8, play(100, "Sack", down = 3), play(101, "Rush", yards = 5)), 0L)
        val step = t.accept(game(), 8, pageOf(8, 8, play(100, "Sack", down = 3), play(101, "Rush", yards = 5), play(102, "Pass Reception", yards = 44, team = "13", startTeam = "13", endTeam = "13", startY = 60, endY = 16), play(103, "Timeout")), 31_000L)
        assertEquals(1, step.events.size)
        val e = step.events.single()
        assertEquals(CardKind.BIG_PLAY, e.kind)
        assertEquals(CardWord.LONG_CATCH, e.word)
        assertEquals(44, e.yards)
        assertEquals("g1", e.gameId)
        assertEquals(31_000L, e.atMs)
        assertEquals("13", e.play?.teamId)
        assertEquals("13", e.play?.ballTeamId)
        // nothing new now: no repeat
        assertTrue(t.accept(game(), 8, pageOf(8, 8, play(103, "Timeout")), 61_000L).events.isEmpty())
    }

    @Test
    fun aPageThatFilledMovesOnToTheNextPageAndItsPlaysAreReadToo() {
        val t = PlayTracker()
        t.accept(game(), 8, pageOf(8, 8, play(100, "Rush", yards = 3)), 0L)
        val a = t.accept(game(), 8, pageOf(8, 9, play(100, "Rush", yards = 3), play(101, "Sack", down = 4)), 30_000L)
        assertEquals(9, a.nextPage)
        assertEquals(listOf(CardWord.SACK), a.events.map { it.word })
        val b = t.accept(game(), 9, pageOf(9, 9, play(102, "Rush", yards = 55)), 30_000L)
        assertNull(b.nextPage)
        assertEquals(listOf(CardWord.LONG_RUN), b.events.map { it.word })
        assertEquals(9, t.firstPage("g1"))
    }

    @Test
    fun aGameForgottenRecordsAgainBeforeItMakesACard() {
        val t = PlayTracker()
        t.accept(game(), 8, pageOf(8, 8, play(100, "Rush", yards = 3)), 0L)
        t.forgetExcept(emptySet())
        assertEquals(PLAYS_PROBE_PAGE, t.firstPage("g1"))
        assertTrue(t.accept(game(), 8, pageOf(8, 8, play(100, "Rush", yards = 3), play(101, "Sack", down = 4)), 1L).events.isEmpty())
    }

    @Test
    fun aGameWithNoPlaysYetRecordsNothingAndKeepsProbing() {
        val t = PlayTracker()
        val s = t.accept(game(), PLAYS_PROBE_PAGE, parseCorePlaysPage("""{"count":0,"pageIndex":1000,"pageCount":0,"items":[]}""")!!, 0L)
        assertNull(s.nextPage)
        assertTrue(!t.knows("g1"))
    }

    @Test
    fun aSackMakesACardOn3rdOr4thDownOnly() {
        assertNull(classify(play(1, "Sack", yards = -7, down = 1)))
        assertNull(classify(play(1, "Sack", yards = -7, down = 2)))
        assertEquals(CardWord.SACK, classify(play(1, "Sack", yards = -7, down = 3))?.word)
        assertEquals(CardWord.SACK, classify(play(1, "Sack", yards = -7, down = 4))?.word)
        assertNull(classify(play(1, "Sack", yards = -7))) // no down on the play: no card
    }

    @Test
    fun startDownIsReadFromThePlay() {
        assertEquals(3, parse(play(1, "Sack", down = 3)).plays.single().startDown)
        assertNull(parse(play(1, "Sack")).plays.single().startDown)
    }

    private fun fourth(type: String, yards: Int, distance: Int, endDown: Int, endTeam: String, text: String = "play", scoring: Boolean = false) =
        play(1, type, yards = yards, down = 4, distance = distance, endDown = endDown, startTeam = "20", endTeam = endTeam, text = text, scoring = scoring)

    @Test
    fun aConverted4thDownTryIsReadFromTheEndState() {
        // 4th and 2, catch for 17, ended 1st and 10 for the same team.
        val big = classify(fourth("Pass Reception", 17, 2, endDown = 1, endTeam = "20"))!!
        assertEquals(CardWord.FOURTH_CONVERTED, big.word)
        assertEquals(CardWord.FOURTH_CONVERTED, classify(fourth("Rush", 1, 1, endDown = 1, endTeam = "20"))?.word)
    }

    @Test
    fun aStopped4thDownTryGaveTheBallToTheOtherTeam() {
        // 4th and 1, rush for -4, ended 1st and 10 for the other team; an incompletion likewise.
        assertEquals(CardWord.FOURTH_STOPPED, classify(fourth("Rush", -4, 1, endDown = 1, endTeam = "13"))?.word)
        assertEquals(CardWord.FOURTH_STOPPED, classify(fourth("Pass Incompletion", 0, 7, endDown = 1, endTeam = "13"))?.word)
    }

    @Test
    fun withNoEndStateTheYardsAgainstTheDistanceDecide() {
        val converted = parse(play(1, "Rush", yards = 3, down = 4, distance = 3)).plays.single()
        val stopped = parse(play(1, "Rush", yards = 2, down = 4, distance = 3)).plays.single()
        assertTrue(fourthDownMade(converted))
        assertTrue(!fourthDownMade(stopped))
    }

    @Test
    fun puntsFieldGoalTriesKneelsPenaltiesAndTouchdownsAreNot4thDownTries() {
        assertNull(classify(fourth("Punt", 0, 7, endDown = 1, endTeam = "13")))
        assertNull(classify(fourth("Field Goal Missed", 0, 7, endDown = 1, endTeam = "13")))
        assertNull(classify(fourth("Blocked Field Goal", 0, 7, endDown = 1, endTeam = "13")))
        assertNull(classify(fourth("Penalty", -5, 7, endDown = 4, endTeam = "20")))
        assertNull(classify(fourth("Rush", -1, 1, endDown = 1, endTeam = "13", text = "T.Brady kneels to NE 20 for -1 yards")))
        assertNull(classify(fourth("Rush", 1, 1, endDown = -1, endTeam = "20", scoring = true))) // a 4th-down touchdown stays a score card
        assertNull(classify(fourth("Pass Reception", 9, 2, endDown = -1, endTeam = "20", scoring = true)))
    }

    @Test
    fun a4thDownSackStaysASackAndAnInterceptionStaysAnInterception() {
        assertEquals(CardWord.SACK, classify(fourth("Sack", -8, 7, endDown = 1, endTeam = "13"))?.word)
        assertEquals(CardWord.INTERCEPTION, classify(fourth("Pass Interception Return", 0, 7, endDown = 1, endTeam = "13"))?.word)
    }

    @Test
    fun aFirstDownOr3rdDownRushIsNo4thDownTry() {
        assertNull(classify(play(1, "Rush", yards = 5, down = 3, distance = 3, endDown = 1)))
    }

    private fun every(json: String): CardWord? = footballEveryPlayWord(parse(json).plays.single())

    @Test
    fun everyPlayWordsFollowThePlayType() {
        assertEquals(CardWord.PASS_COMPLETE, every(play(1, "Pass Reception", yards = 8)))
        assertEquals(CardWord.PASS_INCOMPLETE, every(play(1, "Pass Incompletion")))
        assertEquals(CardWord.RUN, every(play(1, "Rush", yards = 3)))
        assertEquals(CardWord.PUNT, every(play(1, "Punt")))
        assertEquals(CardWord.KICKOFF, every(play(1, "Kickoff")))
        assertEquals(CardWord.PENALTY, every(play(1, "Penalty")))
        assertEquals(CardWord.FIELD_GOAL_MISSED, every(play(1, "Field Goal Missed")))
        assertEquals(CardWord.FIELD_GOAL_MISSED, every(play(1, "Blocked Field Goal")))
        assertEquals(CardWord.OTHER_PLAY, every(play(1, "Something New")))
    }

    @Test
    fun everyPlaySkipsTimeoutsPeriodEndsTheTwoMinuteWarningKneelsSpikesAndScores() {
        for (type in listOf("Timeout", "Official Timeout", "End Period", "End of Half", "End of Game", "Two-minute warning", "Coin Toss")) {
            assertNull(every(play(1, type)), type)
        }
        assertNull(every(play(1, "Rush", text = "T.Brady kneels to NE 20 for -1 yards")))
        assertNull(every(play(1, "Pass Incompletion", text = "T.Brady spiked the ball to stop the clock")))
        assertNull(every(play(1, "Rush", scoring = true, yards = 4)))
        assertNull(every(play(1, "Field Goal Good", scoring = true)))
    }

    @Test
    fun everyPlayWordsAreOnlyMadeWhenAskedForAndABigPlayKeepsItsOwnWord() {
        val t = PlayTracker()
        t.accept(game(), 8, pageOf(8, 8, play(100, "Rush", yards = 3)), 0L)
        val plays = arrayOf(play(101, "Rush", yards = 3), play(102, "Pass Reception", yards = 31), play(103, "Pass Incompletion"), play(104, "Timeout"))
        val big = PlayTracker().also { it.accept(game(), 8, pageOf(8, 8, play(100, "Rush", yards = 3)), 0L) }
        assertEquals(listOf(CardWord.LONG_CATCH), big.accept(game(), 8, pageOf(8, 8, *plays), 1L).events.map { it.word })
        val every = t.accept(game(), 8, pageOf(8, 8, *plays), 1L, everyPlay = true).events
        assertEquals(listOf(CardWord.RUN, CardWord.LONG_CATCH, CardWord.PASS_INCOMPLETE), every.map { it.word })
        assertTrue(every.all { it.kind == CardKind.BIG_PLAY })
    }

    @Test
    fun aPlayOlderThanThreeMinutesMakesNoCardOneWithoutWallclockDoes() {
        val t = PlayTracker()
        t.accept(game(), 8, pageOf(8, 8, play(100, "Rush", yards = 3)), 0L)
        val now = SportsDates.parseIso("2026-11-01T18:10:00Z")!!
        val plays = arrayOf(
            play(101, "Pass Reception", yards = 31, wall = "2026-11-01T18:02:52Z"),
            play(102, "Pass Reception", yards = 32, wall = "2026-11-01T18:08:00Z"),
            play(103, "Pass Reception", yards = 33)
        )
        assertEquals(listOf(32, 33), t.accept(game(), 8, pageOf(8, 8, *plays), now).events.map { it.yards })
    }

    @Test
    fun aBigPlayEventIsStampedWithESPNsWallclockWhenThePlayHasOneElseWithTheTimeTheAppSawIt() {
        val t = PlayTracker()
        t.accept(game(), 8, pageOf(8, 8, play(100, "Rush", yards = 3)), 0L)
        val now = SportsDates.parseIso("2026-11-01T18:10:00Z")!!
        val wall = SportsDates.parseIso("2026-11-01T18:09:55Z")!!
        val events = t.accept(
            game(), 8,
            pageOf(8, 8, play(101, "Pass Reception", yards = 31, wall = "2026-11-01T18:09:55Z"), play(102, "Pass Reception", yards = 32)),
            now
        ).events
        assertEquals(listOf(wall, now), events.map { it.atMs })
        // With a 30 s Card delay the first card is due 25 s after the app saw it (30 s after the play), the second 30 s after it was seen.
        val q = CardQueue()
        events.forEach { q.offer(it, now, null, delayMs = 30_000L) }
        assertNull(q.current)
        assertTrue(q.tick(wall + 30_000L, null))
        assertEquals(31, q.current?.yards)
    }

    @Test
    fun aWallclockAheadOfTheDeviceClockNeverPutsTheEventInTheFuture() {
        val t = PlayTracker()
        t.accept(game(), 8, pageOf(8, 8, play(100, "Rush", yards = 3)), 0L)
        val now = SportsDates.parseIso("2026-11-01T18:10:00Z")!!
        val events = t.accept(game(), 8, pageOf(8, 8, play(101, "Pass Reception", yards = 31, wall = "2026-11-01T18:10:05Z")), now).events
        assertEquals(listOf(now), events.map { it.atMs })
    }

    @Test
    fun aPuntAKickoffAndAMissedFieldGoalNameTheKickingTeam() {
        val t = PlayTracker()
        t.accept(game(), 8, pageOf(8, 8, play(100, "Rush", yards = 3)), 0L)
        val plays = arrayOf(
            play(101, "Punt", team = "20", startTeam = "13", endTeam = "20"),
            play(102, "Kickoff", team = "20", startTeam = "13", endTeam = "20"),
            play(103, "Field Goal Missed", team = "20", startTeam = "13", endTeam = "20")
        )
        val events = t.accept(game(), 8, pageOf(8, 8, *plays), 1L, everyPlay = true).events
        assertEquals(3, events.size)
        assertTrue(events.all { cardPlayTeam(it)?.id == "13" })
        assertEquals("T13", cardPlayTeam(events[0])?.name)
        // a return keeps ESPN team
        assertEquals("20", footballCreditedTeamId(parse(play(104, "Punt Return Touchdown", team = "20", startTeam = "13")).plays.single()))
    }

    @Test
    fun aScoringSpecialTeamsPlayKeepsESPNTeamAPlainKickUsesTheKickingTeam() {
        val blocked = parse(play(1, "Blocked Field Goal Touchdown", scoring = true, team = "20", startTeam = "13")).plays.single()
        assertEquals("20", footballCreditedTeamId(blocked))
        val punt = parse(play(2, "Punt", team = "20", startTeam = "13")).plays.single()
        assertEquals("13", footballCreditedTeamId(punt))
    }

    @Test
    fun aKneelKnownOnlyFromTheLongTextMakesNoEveryPlayAndNo4thDownCard() {
        val t = PlayTracker()
        t.accept(game(), 8, pageOf(8, 8, play(100, "Rush", yards = 3)), 0L)
        val kneel = play(101, "Rush", yards = -1, down = 4, distance = 1, short = "Aaron Rodgers Rush, Loss of 1 Yd", text = "A.Rodgers kneels to PIT 21 for -1 yards.")
        assertTrue(t.accept(game(), 8, pageOf(8, 8, kneel), 1L, everyPlay = true).events.isEmpty())
        assertNull(classifyFootballPlay(parse(kneel).plays.single()))
        assertNull(footballEveryPlayWord(parse(kneel).plays.single()))
    }

    @Test
    fun eachPlayDroppedAsTooOldIsReportedWithItsAge() {
        val t = PlayTracker()
        t.accept(game(), 8, pageOf(8, 8, play(100, "Rush", yards = 3)), 0L)
        val now = SportsDates.parseIso("2026-11-01T18:10:00Z")!!
        val step = t.accept(game(), 8, pageOf(8, 8, play(101, "Pass Reception", yards = 31, wall = "2026-11-01T18:02:52Z")), now)
        assertTrue(step.events.isEmpty())
        assertEquals(listOf(428_000L), step.staleAgesMs)
    }

    private fun game(away: Int = 7, home: Int = 3) = CardGame(
        id = "g1", leagueId = "football/nfl", state = CardGameState.LIVE, startMs = 0L,
        away = CardTeam("13", "T13", "13", away), home = CardTeam("20", "T20", "20", home), period = 2, clockSeconds = 300
    )

    @Test
    fun aPenaltyNamesThePenalizedTeamFromTheLongText() {
        fun penalized(text: String, short: String? = null, away: String = "LV", home: String = "NYJ"): String? {
            val g = game().copy(away = CardTeam("13", "Away", away, 0), home = CardTeam("20", "Home", home, 0))
            val t = PlayTracker()
            t.accept(g, 8, pageOf(8, 8, play(100, "Rush", yards = 3)), 0L)
            val events = t.accept(g, 8, pageOf(8, 8, play(101, "Penalty", team = "20", text = text, short = short)), 1L, everyPlay = true).events
            return cardPlayTeam(events.single())?.abbr
        }
        assertEquals("LV", penalized("(Shotgun) pass.PENALTY on LV-D.Player, Offensive Holding, 10 yards - No Play."))
        assertNull(penalized("no team named"))
        // The short text names the team that gains; the long one is read. Some teams are written differently from the scoreboard.
        assertEquals("WSH", penalized("PENALTY on WAS-B.Player, Illegal Use of Hands, 5 yards", short = "NYJ 5 Yd Pnlty", away = "WSH"))
        for ((text, board) in listOf("LA" to "LAR", "ARZ" to "ARI", "BLT" to "BAL", "CLV" to "CLE", "HST" to "HOU")) {
            assertEquals(board, penalized("PENALTY on $text-X.Y, Holding", home = board))
        }
    }

    @Test
    fun theScoringPlayIsTheNewestThatMatchesTheScoreOnTheCard() {
        val plays = parse(
            play(100, "Passing Touchdown", scoring = true, away = 7, home = 0, team = "13", startTeam = "13", text = "touchdown"),
            play(110, "Field Goal Good", scoring = true, away = 7, home = 3, team = "20", startTeam = "20", text = "field goal"),
            play(120, "Kickoff")
        ).plays
        assertEquals("field goal", scoringCardPlay(plays, game(away = 7, home = 3))?.text)
        assertEquals("20", scoringCardPlay(plays, game(away = 7, home = 3))?.teamId)
        assertEquals("touchdown", scoringCardPlay(plays, game(away = 7, home = 0))?.text)
        assertNull(scoringCardPlay(plays, game(away = 14, home = 3))) // that score's play is not on the page
    }

    @Test
    fun onlyFinishedGamesAreEvictedOldestFirst() {
        val t = PlayTracker()
        for (id in listOf("a", "b", "c", "d")) t.accept(game().copy(id = id), 1, pageOf(1, 1, play(100, "Rush")), 0L)
        assertEquals(emptyList(), t.evictFinishedOver(4) { true })
        assertEquals(listOf("b"), t.evictFinishedOver(2) { it == "b" })
        assertEquals(listOf("a"), t.evictFinishedOver(2) { true })
        assertTrue(t.knows("c") && t.knows("d"))
    }
}
