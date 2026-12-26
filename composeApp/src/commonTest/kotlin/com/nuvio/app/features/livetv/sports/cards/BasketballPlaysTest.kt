package com.nuvio.app.features.livetv.sports.cards

import com.nuvio.app.features.livetv.sports.SportsDates
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BasketballPlaysTest {

    private val realDunk = """{"id":"401910019580","sequenceNumber":"580","type":{"id":"118","text":"Alley Oop Dunk Shot"},"text":"Charles Bassey makes 1-foot alley oop dunk (Yaxel Lendeborg assists)","shortText":"C. Bassey makes alley oop dunk (Y. Lendeborg assists)","awayScore":75,"homeScore":92,"period":{"number":4,"displayValue":"4th Quarter"},"clock":{"value":703,"displayValue":"11:43"},"scoringPlay":true,"scoreValue":2,"team":{"${'$'}ref":"http://sports.core.api.espn.com/v2/sports/basketball/leagues/nba/seasons/2027/teams/9"},"shootingPlay":true,"pointsAttempted":2,"coordinate":{"x":24,"y":1}}"""

    private val realLayup = """{"id":"401910019582","sequenceNumber":"582","type":{"id":"126","text":"Layup Driving Reverse"},"text":"Taylor Hendricks makes two point shot (Jahmai Mashack assists)","shortText":"T. Hendricks makes two point shot (J. Mashack assists)","awayScore":75,"homeScore":94,"period":{"number":4,"displayValue":"4th Quarter"},"clock":{"value":686,"displayValue":"11:26"},"scoringPlay":true,"scoreValue":2,"team":{"${'$'}ref":"http://sports.core.api.espn.com/v2/sports/basketball/leagues/nba/seasons/2027/teams/29"},"shootingPlay":true,"pointsAttempted":2,"coordinate":{"x":24,"y":1}}"""

    private val realFreeThrow = """{"id":"401910019585","sequenceNumber":"585","type":{"id":"97","text":"Free Throw - 1 of 1"},"text":"Taylor Hendricks makes free throw 1 of 1","shortText":"T. Hendricks makes free throw 1 of 1","awayScore":75,"homeScore":95,"period":{"number":4,"displayValue":"4th Quarter"},"clock":{"value":686,"displayValue":"11:26"},"scoringPlay":true,"scoreValue":1,"team":{"${'$'}ref":"http://sports.core.api.espn.com/v2/sports/basketball/leagues/nba/seasons/2027/teams/29"},"shootingPlay":true,"pointsAttempted":1,"coordinate":{"x":-214748340,"y":-214748365}}"""

    private val realThree = """{"id":"401910019615","sequenceNumber":"615","type":{"id":"92","text":"Jump Shot"},"text":"Javon Small makes 26-foot three point jumper","shortText":"J. Small makes three point jumper","awayScore":79,"homeScore":102,"period":{"number":4,"displayValue":"4th Quarter"},"clock":{"value":531,"displayValue":"8:51"},"scoringPlay":true,"scoreValue":3,"team":{"${'$'}ref":"http://sports.core.api.espn.com/v2/sports/basketball/leagues/nba/seasons/2027/teams/29"},"shootingPlay":true,"pointsAttempted":3,"coordinate":{"x":38,"y":23}}"""

    private val realTipDunk = """{"id":"401910019767","sequenceNumber":"767","type":{"id":"150","text":"Tip Dunk Shot"},"text":"Quinten Post makes tip in dunk","shortText":"Q. Post makes tip in dunk","awayScore":92,"homeScore":123,"period":{"number":4,"displayValue":"4th Quarter"},"clock":{"value":105,"displayValue":"1:45"},"scoringPlay":true,"scoreValue":2,"team":{"${'$'}ref":"http://sports.core.api.espn.com/v2/sports/basketball/leagues/nba/seasons/2027/teams/29"},"shootingPlay":true,"pointsAttempted":2,"coordinate":{"x":25,"y":0}}"""

    private val realWing = """{"id":"401910019769","sequenceNumber":"769","type":{"id":"92","text":"Jump Shot"},"text":"Karim Lopez makes 24-foot three point jumper (Jahmai Mashack assists)","shortText":"K. Lopez makes three point jumper (J. Mashack assists)","awayScore":94,"homeScore":126,"period":{"number":4,"displayValue":"4th Quarter"},"clock":{"value":81,"displayValue":"1:21"},"scoringPlay":true,"scoreValue":3,"team":{"${'$'}ref":"http://sports.core.api.espn.com/v2/sports/basketball/leagues/nba/seasons/2027/teams/29"},"shootingPlay":true,"pointsAttempted":3,"coordinate":{"x":8,"y":18}}"""

    private val realMiss = """{"id":"401910019601","sequenceNumber":"601","type":{"id":"92","text":"Jump Shot"},"text":"Gui Santos misses 25-foot three point jumper","shortText":"G. Santos misses three point jumper","awayScore":77,"homeScore":97,"period":{"number":4,"displayValue":"4th Quarter"},"clock":{"value":600,"displayValue":"10:00"},"scoringPlay":false,"scoreValue":0,"team":{"${'$'}ref":"http://sports.core.api.espn.com/v2/sports/basketball/leagues/nba/seasons/2027/teams/9"},"shootingPlay":true,"pointsAttempted":3,"coordinate":{"x":40,"y":21}}"""

    /** A made or missed play in ESPN's shape for the cases the real game did not have (a lead change, a buzzer shot, an overtime). */
    private fun item(
        seq: Long, type: String = "Jump Shot", period: Int = 4, clock: Double = 600.0, away: Int, home: Int, value: Int = 2,
        scoring: Boolean = true, shooting: Boolean = true, attempted: Int = value, x: Int = 25, y: Int = 0, team: String = "9"
    ): String =
        """{"id":"401910019$seq","sequenceNumber":"$seq","type":{"id":"92","text":"$type"},"text":"play $seq","awayScore":$away,"homeScore":$home,"period":{"number":$period},"clock":{"value":$clock},"scoringPlay":$scoring,"scoreValue":${if (scoring) value else 0},"team":{"${'$'}ref":"http://sports.core.api.espn.com/v2/sports/basketball/leagues/nba/seasons/2027/teams/$team"},"shootingPlay":$shooting,"pointsAttempted":$attempted,"coordinate":{"x":$x,"y":$y}}"""

    private fun plays(vararg items: String): List<CorePlay> =
        parseCorePlaysPage("""{"count":${items.size},"pageIndex":1,"pageSize":25,"pageCount":1,"items":[${items.joinToString(",")}]}""")!!.plays

    private fun words(plays: List<CorePlay>, prior: Pair<Int, Int>?, every: Boolean = false) =
        basketballBigPlays(plays, prior, every).map { it.play.sequence to it.word }

    @Test
    fun aRealMadeDunkIsReadWithPeriodClockPointsAndTeam() {
        val p = plays(realDunk).single()
        val bb = p.basketball!!
        assertEquals(4, bb.period)
        assertEquals(703.0, bb.clockSeconds!!, 0.0)
        assertEquals(2, p.scoreValue)
        assertEquals(2, bb.pointsAttempted)
        assertTrue(bb.shootingPlay)
        assertEquals("9", p.teamId)
        assertEquals("Alley Oop Dunk Shot", p.typeText)
        assertEquals(75, p.awayScore)
        assertEquals(92, p.homeScore)
        assertTrue(p.scoringPlay)
    }

    @Test
    fun aFractionalClockAndAnOvertimePeriodAreRead() {
        val bb = plays(item(9, period = 5, clock = 3.9, away = 1, home = 2)).single().basketball!!
        assertEquals(5, bb.period)
        assertEquals(3.9, bb.clockSeconds!!, 0.0)
    }

    @Test
    fun aFootballPlayHasNoBasketballFields() {
        val football = """{"id":"1","sequenceNumber":"1","type":{"id":"1","text":"Rush"},"text":"run","scoringPlay":false,"statYardage":3}"""
        assertNull(plays(football).single().basketball)
    }

    @Test
    fun real4thQuarterDunksAndThreesAreBigLayupsFreeThrowsAndMissesAreNot() {
        val ps = plays(realDunk, realLayup, realFreeThrow, realMiss, realThree, realTipDunk, realWing)
        assertEquals(
            listOf(
                580L to CardWord.NBA_DUNK, 615L to CardWord.NBA_THREE,
                767L to CardWord.NBA_DUNK, 769L to CardWord.NBA_THREE
            ),
            words(ps, 73 to 92)
        )
    }

    @Test
    fun everyPlayAddsEveryOtherMadeFieldGoalButNeverAFreeThrowOrAMiss() {
        val ps = plays(realDunk, realLayup, realFreeThrow, realMiss, realThree)
        assertEquals(
            listOf(580L to CardWord.NBA_DUNK, 582L to CardWord.NBA_BASKET, 615L to CardWord.NBA_THREE),
            words(ps, 73 to 92, every = true)
        )
    }

    @Test
    fun aThreeOrDunkBeforeThe4thQuarterIsNotBigByItself() {
        assertTrue(words(plays(item(1, period = 3, away = 50, home = 70, value = 3), item(2, "Driving Dunk Shot", period = 3, away = 50, home = 72)), 50 to 67).isEmpty())
        assertTrue(words(plays(item(1, period = 1, away = 5, home = 3, value = 3)), 2 to 3).isEmpty())
    }

    @Test
    fun aBasketInTheLastFiveMinutesOfThe4thWithinFivePointsIsAClutchCardAThreeThereIsStillAThree() {
        // 2:30 left, a layup makes it 96 to 100: a clutch basket (the home side was already ahead, so no lead change)
        assertEquals(listOf(1L to CardWord.NBA_CLUTCH), words(plays(item(1, clock = 150.0, away = 96, home = 100, value = 2)), 96 to 98))
        // exactly 5:00 and margin 5: clutch (a layup extending the lead to 5)
        assertEquals(listOf(1L to CardWord.NBA_CLUTCH), words(plays(item(1, clock = 300.0, away = 95, home = 100, value = 2)), 95 to 98))
        // a made three in the window is a three
        assertEquals(listOf(1L to CardWord.NBA_THREE), words(plays(item(1, clock = 150.0, away = 96, home = 101, value = 3)), 96 to 98))
        // margin 6: a layup makes no card
        assertTrue(words(plays(item(1, clock = 150.0, away = 94, home = 100, value = 2)), 94 to 98).isEmpty())
        // 5:01 left: outside the window
        assertTrue(words(plays(item(1, clock = 301.0, away = 95, home = 100, value = 2)), 95 to 98).isEmpty())
        assertEquals(listOf(1L to CardWord.NBA_THREE), words(plays(item(1, clock = 301.0, away = 97, home = 101, value = 3)), 97 to 98))
    }

    @Test
    fun aFreeThrowInTheClutchWindowWithinFivePointsIsAClutchCardOutsideTheWindowItIsNothing() {
        val ft = item(1, "Free Throw - 1 of 2", clock = 100.0, away = 97, home = 99, value = 1, attempted = 1, x = -214748340, y = -214748365)
        assertEquals(listOf(1L to CardWord.NBA_CLUTCH), words(plays(ft), 97 to 98))
        val early = item(1, "Free Throw - 1 of 2", clock = 400.0, away = 97, home = 99, value = 1, attempted = 1, x = -214748340, y = -214748365)
        assertTrue(words(plays(early), 97 to 98).isEmpty())
    }

    @Test
    fun overtimeIsInsideTheClutchWindow() {
        assertEquals(listOf(1L to CardWord.NBA_THREE), words(plays(item(1, period = 5, clock = 200.0, away = 108, home = 112, value = 3)), 108 to 109))
        assertEquals(listOf(1L to CardWord.NBA_CLUTCH), words(plays(item(1, period = 5, clock = 200.0, away = 108, home = 111, value = 2)), 108 to 109))
        assertEquals(listOf(1L to CardWord.NBA_THREE), words(plays(item(1, period = 5, clock = 200.0, away = 100, home = 109, value = 3)), 100 to 106))
    }

    @Test
    fun theClutchCardIsABigPlayWordAndEveryBasketDoesNotTurnItIntoAPlainBasket() {
        val p = plays(item(1, clock = 150.0, away = 96, home = 100, value = 2))
        val big = basketballBigPlays(p, 96 to 98, true).single()
        assertEquals(CardWord.NBA_CLUTCH, big.word)
        assertFalse(isEveryPlayWord(CardWord.NBA_CLUTCH))
        assertTrue(cardModeAllows(CardMode.BIG_PLAYS, bigPlayEvent(game(), big, 0L)))
    }

    @Test
    fun theClutchWindowHelper() {
        assertTrue(basketballClutchWindow("basketball/nba", 4, 300.0))
        assertFalse(basketballClutchWindow("basketball/nba", 4, 300.1))
        assertTrue(basketballClutchWindow("basketball/nba", 6, null))
        assertFalse(basketballClutchWindow("basketball/nba", 3, 10.0))
        assertFalse(basketballClutchWindow("basketball/nba", 4, null))
        assertFalse(basketballClutchWindow("basketball/nba", null, 10.0))
    }

    @Test
    fun aMadeFieldGoalWith001OrLessOnThePeriodClockIsABuzzerShotInAnyQuarter() {
        assertEquals(listOf(1L to CardWord.NBA_BUZZER_BEATER), words(plays(item(1, period = 1, clock = 0.0, away = 20, home = 25)), 20 to 23))
        assertEquals(listOf(1L to CardWord.NBA_BUZZER_BEATER), words(plays(item(1, period = 2, clock = 1.0, away = 50, home = 53, value = 3)), 50 to 50))
        assertTrue(words(plays(item(1, period = 2, clock = 1.5, away = 50, home = 52)), 50 to 50).isEmpty())
        // a free throw at the horn is not a buzzer shot, a miss is not a made basket
        assertTrue(words(plays(item(1, period = 1, clock = 0.0, away = 20, home = 24, value = 1, attempted = 1)), 20 to 23).isEmpty())
        assertTrue(words(plays(item(1, period = 1, clock = 0.0, away = 20, home = 23, value = 0, scoring = false)), 20 to 23).isEmpty())
    }

    @Test
    fun aBuzzerShotInThe4thIsABuzzerShotBeyondFivePointsAndWithinFive() {
        assertEquals(listOf(1L to CardWord.NBA_BUZZER_BEATER), words(plays(item(1, clock = 0.4, away = 90, home = 100, value = 3)), 90 to 97))
        assertEquals(listOf(1L to CardWord.NBA_BUZZER_BEATER), words(plays(item(1, clock = 0.4, away = 98, home = 100, value = 3)), 98 to 97))
        assertEquals(listOf(1L to CardWord.NBA_BUZZER_BEATER), words(plays(item(1, clock = 0.0, away = 98, home = 100, value = 2)), 98 to 98))
        // a free throw at the horn within five points is a clutch card, not a buzzer shot
        assertEquals(listOf(1L to CardWord.NBA_CLUTCH), words(plays(item(1, "Free Throw - 2 of 2", clock = 0.0, away = 97, home = 99, value = 1, attempted = 1)), 97 to 98))
    }

    @Test
    fun aLeadChangeInThe2ndHalfIsBigInThe1stHalfItIsNot() {
        assertEquals(listOf(1L to CardWord.NBA_LEAD_CHANGE), words(plays(item(1, period = 3, clock = 700.0, away = 63, home = 62, team = "9")), 60 to 62))
        assertTrue(words(plays(item(1, period = 2, clock = 700.0, away = 63, home = 62)), 60 to 62).isEmpty())
    }

    @Test
    fun aTieInThe2ndHalfIsBigAndSoIsGoingAheadFromATie() {
        assertEquals(listOf(1L to CardWord.NBA_TIE), words(plays(item(1, period = 3, clock = 700.0, away = 62, home = 62)), 60 to 62))
        assertEquals(listOf(1L to CardWord.NBA_LEAD_CHANGE), words(plays(item(1, period = 3, clock = 700.0, away = 62, home = 60)), 60 to 60))
        assertEquals(listOf(1L to CardWord.NBA_LEAD_CHANGE), words(plays(item(1, period = 5, clock = 250.0, away = 100, home = 103, value = 3)), 100 to 100))
        assertTrue(words(plays(item(1, period = 3, clock = 700.0, away = 62, home = 70)), 60 to 70).isEmpty()) // extends nothing relevant: still behind
        // in the 1st half going ahead from a tie is nothing
        assertTrue(words(plays(item(1, period = 2, clock = 700.0, away = 62, home = 60)), 60 to 60).isEmpty())
    }

    @Test
    fun extendingALeadIsNotALeadChange() {
        assertTrue(words(plays(item(1, period = 3, clock = 700.0, away = 62, home = 70)), 60 to 70).isEmpty())
        assertTrue(words(plays(item(1, period = 3, clock = 700.0, away = 70, home = 62)), 68 to 62).isEmpty())
    }

    @Test
    fun event401909977AStale6466OnANonScoringPlayBeforeThe6564FreeThrowIsNoTieAndNoLeadChange() {
        // seq 352 is a non-scoring play carrying 64-66; seq 354 the free throw that makes it 65-64 (home 64, away 65): the score before it is 64-64 from the scoring plays
        val stale = item(352, "Defensive Rebound", period = 3, clock = 400.0, away = 64, home = 66, scoring = false, shooting = false, attempted = 0)
        val ft = item(354, "Free Throw - 1 of 2", period = 3, clock = 395.0, away = 65, home = 64, value = 1, attempted = 1)
        // before: away 64 home 63. The stale 64-66 must not become the score before the free throw (it would read a lead change from home to away).
        assertEquals(emptyList<Pair<Long, CardWord>>(), words(plays(stale, ft), 64 to 63))
        // the same list with the stale row scoring-flagged but lower than the running score on one side is ignored too
        val staleScoring = item(352, period = 3, clock = 400.0, away = 62, home = 66, value = 2)
        assertEquals(emptyList<Pair<Long, CardWord>>(), words(plays(staleScoring, ft), 64 to 63))
    }

    @Test
    fun event401910005A110106AfterThe111111TieIsACorrectionAndMakesNoLeadChange() {
        val tie = item(703, period = 4, clock = 1000.0, away = 111, home = 111, value = 2)
        val corrected = item(704, period = 4, clock = 990.0, away = 110, home = 106, value = 2)
        // the tie (a tie word) then the old score is ignored; the next real basket compares with 111-111
        val next = item(705, period = 4, clock = 980.0, away = 111, home = 113, value = 2)
        val result = words(plays(tie, corrected, next), 109 to 111)
        assertEquals(listOf(703L to CardWord.NBA_TIE, 705L to CardWord.NBA_LEAD_CHANGE), result)
    }

    @Test
    fun aReIssuedScoringPlayWithAnEqualScoreMakesNoSecondCardAndDoesNotMoveTheScore() {
        val tie = item(1, period = 3, clock = 700.0, away = 62, home = 62)
        val again = item(2, period = 3, clock = 699.0, away = 62, home = 62) // the same score issued again with a higher sequence number
        assertEquals(listOf(1L to CardWord.NBA_TIE), words(plays(tie, again), 60 to 62))
        assertEquals(62 to 62, basketballRunningScore(plays(tie, again), 60 to 62))
        // one clutch basket re-issued is one clutch card
        val clutch = item(3, clock = 150.0, away = 96, home = 100)
        val clutchAgain = item(4, clock = 149.0, away = 96, home = 100)
        assertEquals(listOf(3L to CardWord.NBA_CLUTCH), words(plays(clutch, clutchAgain), 96 to 98))
    }

    @Test
    fun theRunningScoreOnlyFollowsScoringPlaysAndNeverGoesDownOnEitherSide() {
        val a = item(1, period = 3, away = 50, home = 48)
        val miss = item(2, period = 3, away = 40, home = 60, scoring = false)
        val lower = item(3, period = 3, away = 49, home = 50) // away lower than the running 50: a correction, ignored
        val b = item(4, period = 3, away = 52, home = 48)
        assertEquals(50 to 48, basketballRunningScore(plays(a, miss), null))
        assertEquals(50 to 48, basketballRunningScore(plays(a, miss, lower), null))
        assertEquals(52 to 48, basketballRunningScore(plays(a, miss, lower, b), null))
        assertEquals(60 to 60, basketballRunningScore(plays(miss), 60 to 60))
        assertNull(basketballRunningScore(plays(miss), null))
    }

    @Test
    fun aPlayThatIsNotAScoreMakesNothingAndDoesNotMoveTheRunningScore() {
        val ps = plays(
            item(1, period = 3, clock = 700.0, away = 61, home = 62, scoring = false, shooting = true, attempted = 3),
            item(2, "Defensive Rebound", period = 3, clock = 698.0, away = 61, home = 62, scoring = false, shooting = false, attempted = 0),
            item(3, period = 3, clock = 690.0, away = 63, home = 62)
        )
        assertEquals(listOf(3L to CardWord.NBA_LEAD_CHANGE), words(ps, 61 to 62))
    }

    private fun page(pageCount: Int, vararg items: String) =
        parseCorePlaysPage("""{"count":${items.size},"pageIndex":$pageCount,"pageSize":25,"pageCount":$pageCount,"items":[${items.joinToString(",")}]}""")!!

    @Test
    fun theTrackerRecordsTheFirstPageThenMakesCardsForNewerPlaysOnlyWithTheScoreCarriedOver() {
        val t = PlayTracker()
        val g = game()
        // First read: only records (the dunk and the three here are old plays).
        val first = t.accept(g, PLAYS_PROBE_PAGE, page(2), 1_000L)
        assertTrue(first.events.isEmpty())
        assertEquals(2, first.nextPage)
        val recorded = t.accept(g, 2, page(2, realDunk, realLayup), 2_000L)
        assertTrue(recorded.events.isEmpty())
        assertTrue(t.knows(g.id))
        // Next poll: the newest page holds the old two and new plays.
        val next = t.accept(g, 2, page(2, realDunk, realLayup, realThree, realWing), 3_000L)
        assertEquals(listOf(CardWord.NBA_THREE, CardWord.NBA_THREE), next.events.map { it.word })
        assertTrue(next.events.all { it.kind == CardKind.BIG_PLAY && it.leagueId == "basketball/nba" })
        // The same page again: nothing new.
        assertTrue(t.accept(g, 2, page(2, realDunk, realLayup, realThree, realWing), 4_000L).events.isEmpty())
    }

    @Test
    fun aBasketballCardCountsItsCardDelayFromESPNsWallclockNeverFromTheFuture() {
        val wall = SportsDates.parseIso("2027-02-01T03:00:00Z")!!
        val withWall = realWing.replace("\"scoringPlay\":true", "\"wallclock\":\"2027-02-01T03:00:00Z\",\"scoringPlay\":true")
        val big = basketballBigPlays(plays(withWall), 94 to 123, false).single()
        assertEquals(wall, bigPlayEvent(game(), big, wall + 10_000L).atMs)
        assertEquals(wall - 5_000L, bigPlayEvent(game(), big, wall - 5_000L).atMs)
        val noWall = basketballBigPlays(plays(realWing), 94 to 123, false).single()
        assertEquals(7_000L, bigPlayEvent(game(), noWall, 7_000L).atMs)
    }

    @Test
    fun aLeadChangeOnALaterPageIsFoundAgainstTheScoreTheTrackerLastSaw() {
        val t = PlayTracker()
        val g = game()
        t.accept(g, 1, page(1, item(1, period = 3, clock = 700.0, away = 60, home = 62)), 1_000L)
        val step = t.accept(g, 1, page(1, item(1, period = 3, clock = 700.0, away = 60, home = 62), item(2, period = 3, clock = 690.0, away = 63, home = 62, value = 3)), 2_000L)
        assertEquals(listOf(CardWord.NBA_LEAD_CHANGE), step.events.map { it.word })
    }

    @Test
    fun theEveryPlayFlagReachesTheTrackersBasketballPath() {
        val t = PlayTracker()
        val g = game()
        t.accept(g, 1, page(1, realDunk), 1_000L)
        val step = t.accept(g, 1, page(1, realDunk, realLayup), 2_000L, everyPlay = true)
        assertEquals(listOf(CardWord.NBA_BASKET), step.events.map { it.word })
        assertTrue(isEveryPlayWord(CardWord.NBA_BASKET))
        assertFalse(isEveryPlayWord(CardWord.NBA_THREE))
        // a big-plays game never shows the plain basket
        assertFalse(cardModeAllows(CardMode.BIG_PLAYS, step.events.single()))
        assertTrue(cardModeAllows(CardMode.EVERY_PLAY, step.events.single()))
        assertTrue(cardModeAllows(CardMode.BIG_PLAYS, bigPlayEvent(game(), BigPlay(CardWord.NBA_THREE, 3, plays(realWing).single()), 0L)))
    }

    private fun game(leagueId: String = "basketball/nba") = CardGame(
        id = "g1", leagueId = leagueId, state = CardGameState.LIVE, startMs = 0L,
        away = CardTeam("9", "Warriors", "GS", 92), home = CardTeam("29", "Grizzlies", "MEM", 123),
        period = 4, clockSeconds = 105, clock = "1:45"
    )

    @Test
    fun theRunningScoreCarriesAcrossOnePageAndAnUnknownPriorSkipsOnlyTheFirst() {
        val ps = plays(
            item(1, period = 3, clock = 700.0, away = 61, home = 62, value = 2),
            item(2, period = 3, clock = 690.0, away = 64, home = 62, value = 3),
            item(3, period = 3, clock = 680.0, away = 64, home = 64, value = 2)
        )
        assertEquals(listOf(2L to CardWord.NBA_LEAD_CHANGE, 3L to CardWord.NBA_TIE), words(ps, 59 to 62))
        assertEquals(listOf(2L to CardWord.NBA_LEAD_CHANGE, 3L to CardWord.NBA_TIE), words(ps, null))
    }

    @Test
    fun aFreeThrowCanTieTheGame() {
        val ft = item(1, "Free Throw - 2 of 2", period = 3, clock = 700.0, away = 62, home = 62, value = 1, attempted = 1)
        assertEquals(listOf(1L to CardWord.NBA_TIE), words(plays(ft), 61 to 62))
    }

    @Test
    fun aBigPlayCardCarriesTheScorersTeamAndTheText() {
        val e = bigPlayEvent(game(), basketballBigPlays(plays(realWing), 94 to 123, false).single(), 5_000L)
        assertEquals(CardKind.BIG_PLAY, e.kind)
        assertEquals(CardWord.NBA_THREE, e.word)
        assertEquals(3, e.play?.points)
        assertEquals("K. Lopez makes three point jumper (J. Mashack assists)", e.play?.text)
        assertEquals("Grizzlies", cardPlayTeam(e)?.name)
    }

    @Test
    fun whileThePlayListIsReadTheScoreCardIsLeftOut() {
        val score = CardEvent(CardKind.SCORE, CardWord.SCORE, game(), 0L)
        for (mode in listOf(CardMode.BIG_PLAYS, CardMode.EVERY_PLAY)) {
            assertTrue(scoreCardCoveredByPlays(mode, score, true))
            assertFalse(scoreCardCoveredByPlays(mode, score, false))
            assertFalse(scoreCardCoveredByPlays(mode, CardEvent(CardKind.START, CardWord.START, game(), 0L), true))
            assertFalse(scoreCardCoveredByPlays(mode, CardEvent(CardKind.FINAL, CardWord.FINAL, game(), 0L), true))
        }
        // Scores only reads no play list: its score cards stay. So do those of every other sport.
        assertFalse(scoreCardCoveredByPlays(CardMode.SCORES_ONLY, score, true))
        assertFalse(scoreCardCoveredByPlays(CardMode.BIG_PLAYS, CardEvent(CardKind.SCORE, CardWord.TOUCHDOWN, game("football/nfl"), 0L), true))
    }
}
