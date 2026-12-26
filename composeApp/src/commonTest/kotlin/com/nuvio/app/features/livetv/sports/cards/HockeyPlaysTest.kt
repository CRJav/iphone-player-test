package com.nuvio.app.features.livetv.sports.cards

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HockeyPlaysTest {

    private val nhl = "hockey/nhl"

    private fun ref(team: String) = """{"${'$'}ref":"http://sports.core.api.espn.com/v2/sports/hockey/leagues/nhl/seasons/2027/teams/$team?lang=en&region=us"}"""

    /** One core play: [elapsed] seconds into [period] ([clock] is ESPN's `clock.value`). */
    private fun play(
        seq: Long, type: String, period: Int = 3, elapsed: Int = 1_100, away: Int = 2, home: Int = 2, team: String = "21",
        text: String = "Auston Matthews Wrist Shot saved by Darcy Kuemper", scoring: Boolean = false,
        x: Int? = 83, y: Int? = -3, strength: String? = "even-strength", shotInfo: String? = null
    ): String = buildString {
        append("""{"id":"${seq}9","sequenceNumber":"$seq","type":{"id":"506","text":"$type"},"text":"$text","shortText":"$text",""")
        append(""""awayScore":$away,"homeScore":$home,"period":{"number":$period},"clock":{"value":$elapsed,"displayValue":"x"},""")
        append(""""scoringPlay":$scoring,"team":${ref(team)}""")
        if (x != null && y != null) append(""","coordinate":{"x":$x,"y":$y}""")
        if (strength != null) append(""","strength":{"id":"701","abbreviation":"$strength"}""")
        if (shotInfo != null) append(""","shotInfo":{"id":"902","abbreviation":"$shotInfo"}""")
        append("}")
    }

    private fun page(count: Int, index: Int, pageCount: Int, vararg plays: String) =
        """{"count":$count,"pageIndex":$index,"pageSize":25,"pageCount":$pageCount,"items":[${plays.joinToString(",")}]}"""

    private fun parseOne(json: String): CorePlay = parseCorePlaysPage(page(1, 1, 1, json))!!.plays.single()

    private fun classify(json: String, every: Boolean = false) = classifyHockeyPlay(parseOne(json), every)

    @Test
    fun aShotOnGoalInTheLastTwoMinutesOfThe3rdOfATiedGameIsALateShot() {
        val big = classify(play(1, "Shot", period = 3, elapsed = 1_080))!! // exactly 2:00 left
        assertEquals(CardWord.HOCKEY_LATE_SHOT, big.word)
        assertEquals(CardWord.HOCKEY_LATE_SHOT, classify(play(2, "Shot", elapsed = 1_199))!!.word)
    }

    @Test
    fun earlierThan2MinutesLeftMakesNothingForBigPlaysAndAPlainShotForEveryShot() {
        assertNull(classify(play(1, "Shot", elapsed = 1_079)))
        assertEquals(CardWord.HOCKEY_SHOT, classify(play(1, "Shot", elapsed = 1_079), every = true)!!.word)
        assertNull(classify(play(2, "Shot", period = 2, elapsed = 1_199)))
    }

    @Test
    fun aOneGoalGameCountsATwoGoalGameDoesNot() {
        assertEquals(CardWord.HOCKEY_LATE_SHOT, classify(play(1, "Shot", away = 3, home = 2))!!.word)
        assertEquals(CardWord.HOCKEY_LATE_SHOT, classify(play(1, "Shot", away = 2, home = 3))!!.word)
        assertNull(classify(play(1, "Shot", away = 4, home = 2)))
        assertEquals(CardWord.HOCKEY_SHOT, classify(play(1, "Shot", away = 4, home = 2), every = true)!!.word)
    }

    @Test
    fun overtimeIs5MinutesSoItsLastTwoMinutesStartAt3Minutes() {
        assertEquals(CardWord.HOCKEY_LATE_SHOT, classify(play(1, "Shot", period = 4, elapsed = 180))!!.word) // 2:00 left of 5:00
        assertEquals(CardWord.HOCKEY_LATE_SHOT, classify(play(1, "Shot", period = 4, elapsed = 259))!!.word)
        assertNull(classify(play(1, "Shot", period = 4, elapsed = 179)))
        assertNull(classify(play(1, "Shot", period = 4, elapsed = 12)))
    }

    @Test
    fun aPlayoffOvertimeIs20MinutesSoOnlyItsLastTwoMinutesAreLate() {
        fun late(elapsed: Int, period: Int = 4, postseason: Boolean = true) =
            classifyHockeyPlay(parseOne(play(1, "Shot", period = period, elapsed = elapsed)), false, postseason)?.word
        assertNull(late(180)) // 3:00 in: not late in a 20:00 overtime
        assertNull(late(1_079))
        assertEquals(CardWord.HOCKEY_LATE_SHOT, late(1_080))
        assertEquals(CardWord.HOCKEY_LATE_SHOT, late(1_199))
        assertEquals(CardWord.HOCKEY_LATE_SHOT, late(1_080, period = 5)) // a second overtime is another 20:00
        assertNull(late(300, period = 5))
        assertEquals(1_200, hockeyPeriodSeconds(4, true))
        assertEquals(300, hockeyPeriodSeconds(4, false))
        assertEquals(1_200, hockeyPeriodSeconds(3, false))
        // a playoff game has no shootout: a shot at clock 0 of period 5 is a shot of play, in a regular-season game it is a shootout attempt
        assertNull(late(0, period = 5))
        assertEquals(CardWord.HOCKEY_SHOT, classifyHockeyPlay(parseOne(play(1, "Shot", period = 5, elapsed = 0)), true, true)?.word)
        assertNull(classifyHockeyPlay(parseOne(play(1, "Shot", period = 5, elapsed = 0)), true, false))
    }

    @Test
    fun withTheGameTypeUnknownATimeLeftBelowZeroIsNeverLate() {
        // a playoff overtime read as the regular-season 5:00: after 5:00 elapsed the time left is negative, which used to pass as late for every shot
        assertFalse(isLateHockeyPlay(parseOne(play(1, "Shot", period = 4, elapsed = 600)), postseason = false))
        assertNull(classify(play(1, "Shot", period = 4, elapsed = 600)))
        assertNull(classify(play(2, "Shot", period = 4, elapsed = 1_190)))
        // the 5:00 boundary itself (0 left) is still late and 2:00 left too
        assertEquals(CardWord.HOCKEY_LATE_SHOT, classify(play(3, "Shot", period = 4, elapsed = 300))!!.word)
        assertEquals(CardWord.HOCKEY_LATE_SHOT, classify(play(4, "Shot", period = 4, elapsed = 180))!!.word)
    }

    @Test
    fun onlyShotsOnGoalCountNotMissesBlocksOrOtherPlays() {
        for (type in listOf("Missed", "Blocked", "Hit", "Face Off", "Giveaway", "Takeaway", "Stoppage", "Hooking", "Period End")) {
            assertNull(classify(play(1, type, elapsed = 1_150), every = true), type)
        }
    }

    @Test
    fun aGoalIsNeverABigPlayAPenaltyShotGoalIncluded() {
        assertNull(classify(play(1, "Goal", elapsed = 1_150, scoring = true, shotInfo = "regular"), every = true))
        assertNull(classify(play(2, "Goal", elapsed = 300, scoring = true, strength = "penalty-shot", shotInfo = "penalty-shot"), every = true))
    }

    @Test
    fun theShootoutMakesNoCard() {
        assertNull(classify(play(1, "Shot", period = 5, elapsed = 0), every = true))
        assertNull(classify(play(2, "Shot", period = 5, elapsed = 0, strength = "penalty-shot"), every = true))
        assertNull(classify(play(3, "Goal", period = 5, elapsed = 0, scoring = true, shotInfo = "Shootout"), every = true))
    }

    @Test
    fun aGameWithNoScoreOnThePlayIsNotLate() {
        val p = parseOne(play(1, "Shot")).copy(awayScore = null, homeScore = null)
        assertNull(classifyHockeyPlay(p, false))
    }

    @Test
    fun aSavedPenaltyShotIsABigPlayAnyTimeEvenInTheFirstPeriod() {
        val saved = classify(play(1, "Shot", period = 1, elapsed = 300, away = 0, home = 3, strength = "penalty-shot", text = "Kyle Connor Backhand saved by X"))!!
        assertEquals(CardWord.HOCKEY_PENALTY_SHOT, saved.word)
        assertEquals(CardWord.HOCKEY_PENALTY_SHOT, classify(play(2, "Missed", period = 2, elapsed = 600, strength = "penalty-shot"))!!.word)
        assertEquals(CardWord.HOCKEY_PENALTY_SHOT, classify(play(3, "Shot", period = 1, elapsed = 10, shotInfo = "penalty-shot"))!!.word)
    }

    @Test
    fun aPenaltyShotIsAlsoReadFromTheText() {
        assertEquals(
            CardWord.HOCKEY_PENALTY_SHOT,
            classify(play(1, "Missed", period = 1, elapsed = 10, text = "Jack Hughes Penalty Shot Wide Left"))!!.word
        )
    }

    @Test
    fun aPenaltyShotBeatsALateShotAndIsNotAnEveryShotCard() {
        assertEquals(CardWord.HOCKEY_PENALTY_SHOT, classify(play(1, "Shot", elapsed = 1_150, strength = "penalty-shot"), every = true)!!.word)
        assertFalse(isEveryPlayWord(CardWord.HOCKEY_PENALTY_SHOT))
        assertFalse(isEveryPlayWord(CardWord.HOCKEY_LATE_SHOT))
        assertTrue(isEveryPlayWord(CardWord.HOCKEY_SHOT))
    }

    @Test
    fun withEveryShotTheTrackerAlsoMakesPlainShotCards() {
        val tracker = PlayTracker()
        val g = game()
        tracker.accept(g, 2, parseCorePlaysPage(page(40, 2, 2, play(10, "Shot", elapsed = 100)))!!, 1L, everyPlay = true)
        val next = parseCorePlaysPage(page(42, 2, 2, play(10, "Shot", elapsed = 100), play(11, "Shot", elapsed = 200), play(12, "Missed", elapsed = 210)))!!
        val events = tracker.accept(g, 2, next, 2L, everyPlay = true).events
        assertEquals(listOf(CardWord.HOCKEY_SHOT), events.map { it.word })
    }

    private fun game(postseason: Boolean = false) = CardGame(
        id = "g1", leagueId = "hockey/nhl", state = CardGameState.LIVE, startMs = 0L,
        away = CardTeam("8", "T8", "LA", 2), home = CardTeam("21", "T21", "TOR", 2), period = 3, clockSeconds = 90, postseason = postseason
    )

    @Test
    fun theTrackerMakesCardsForPlaysAfterTheFirstRead() {
        val t = PlayTracker()
        t.accept(game(), 2, parseCorePlaysPage(page(40, 2, 2, play(10, "Shot", elapsed = 100)))!!, 2L)
        val next = page(
            43, 2, 2, play(10, "Shot", elapsed = 100), play(11, "Shot", elapsed = 1_150), play(12, "Face Off", elapsed = 1_151),
            play(13, "Shot", elapsed = 1_160, team = "8"), play(14, "Goal", elapsed = 1_170, scoring = true, home = 3)
        )
        val events = t.accept(game(), 2, parseCorePlaysPage(next)!!, 3L).events
        assertEquals(listOf(CardWord.HOCKEY_LATE_SHOT, CardWord.HOCKEY_LATE_SHOT), events.map { it.word })
        assertEquals("T8", cardPlayTeam(events[1])?.name)
    }

    @Test
    fun theTrackerKnowsAPlayoffOvertimeFromTheGame() {
        // 3:20 into an overtime: late in the 5:00 of the regular season, early in the 20:00 of the playoffs.
        fun cards(postseason: Boolean): Int {
            val t = PlayTracker()
            val g = game(postseason)
            val old = play(1, "Shot", period = 4, elapsed = 10)
            t.accept(g, 1, parseCorePlaysPage(page(1, 1, 1, old))!!, 0L)
            return t.accept(g, 1, parseCorePlaysPage(page(2, 1, 1, old, play(2, "Shot", period = 4, elapsed = 200)))!!, 30_000L).events.size
        }
        assertEquals(0, cards(postseason = true))
        assertEquals(1, cards(postseason = false))
    }
}
