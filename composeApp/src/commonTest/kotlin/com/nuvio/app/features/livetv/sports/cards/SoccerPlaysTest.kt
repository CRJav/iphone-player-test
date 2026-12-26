package com.nuvio.app.features.livetv.sports.cards

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SoccerPlaysTest {

    private fun ref(team: String?) = team?.let { """{"${'$'}ref":"http://sports.core.api.espn.com/v2/sports/soccer/leagues/eng.1/seasons/2026/teams/$it?lang=en&region=us"}""" }

    /** One soccer play as ESPN sends it: no sequenceNumber, flags on every play, the shot fields only when given. */
    private fun play(
        id: String, type: String, team: String? = "331", x: Double? = null, y: Double? = null, x2: Double? = null, y2: Double? = null,
        scoring: Boolean = false, pk: Boolean = false, og: Boolean = false, shootout: Boolean = false, text: String = "play",
        away: Int = 0, home: Int = 0, short: String? = null
    ): String = buildString {
        append("""{"id":"$id","type":{"id":"1","text":"$type"},"awayScore":$away,"homeScore":$home,"scoringPlay":$scoring,"text":"$text",""")
        if (short != null) append(""""shortText":"$short",""")
        ref(team)?.let { append(""""team":$it,""") }
        if (x != null) append(""""fieldPositionX":$x,""")
        if (y != null) append(""""fieldPositionY":$y,""")
        if (x2 != null) append(""""fieldPosition2X":$x2,""")
        if (y2 != null) append(""""fieldPosition2Y":$y2,""")
        append(""""penaltyKick":$pk,"ownGoal":$og,"shootout":$shootout}""")
    }

    private fun page(index: Int, pageCount: Int, vararg plays: String) =
        """{"count":${pageCount * 25},"pageIndex":$index,"pageSize":25,"pageCount":$pageCount,"items":[${plays.joinToString(",")}]}"""

    private fun parse(vararg plays: String) = parseCorePlaysPage(page(1, 1, *plays))!!

    private fun classify(json: String, every: Boolean = false): BigPlay? =
        classifySoccerPlay(parse(json).plays.single(), every)

    // Real plays (trimmed): the 15' goal, a shot saved from outside and inside the box, a blocked shot, an off-target shot.
    private val goal = play("55067400", "Goal", x = 74.7, y = 45.3, x2 = 100.0, y2 = 54.2, scoring = true, home = 1)

    private val savedOutside = play("55066000", "Shot On Target", x = 80.7, y = 50.1, x2 = 93.0, y2 = 49.8)

    private val savedInside = play("55076136", "Shot On Target", x = 87.9, y = 50.8, x2 = 98.6, y2 = 50.0)

    private val blocked = play("55071399", "Shot Blocked", x = 87.9, y = 55.5, x2 = 89.8, y2 = 54.7)

    private val offTarget = play("55070050", "Shot Off Target", x = 95.4, y = 38.7, x2 = 100.0, y2 = 39.2)

    @Test
    fun playsWithNoSequenceNumberTakeTheirPlaceInTheListAsTheSequence() {
        val p = parseCorePlaysPage(page(2, 3, goal, savedInside))!!
        assertEquals(listOf(26L, 27L), p.plays.map { it.sequence })
        assertEquals(listOf("55067400", "55076136"), p.plays.map { it.id })
        val g = p.plays[0].soccer!!
        assertEquals(74.7, g.x)
        assertEquals(45.3, g.y)
        assertFalse(g.penaltyKick)
    }

    @Test
    fun aFootballPlayWithNoSequenceNumberIsStillSkipped() {
        val noSeq = """{"id":"1","type":{"text":"Rush"},"scoringPlay":false}"""
        assertTrue(parseCorePlaysPage("""{"count":1,"pageIndex":1,"pageSize":25,"pageCount":1,"items":[$noSeq]}""")!!.plays.isEmpty())
    }

    @Test
    fun thePageUrlOfASoccerLeagueUsesItsOwnLeagueSlot() {
        assertEquals(
            "https://sports.core.api.espn.com/v2/sports/soccer/leagues/eng.1/events/401879244/competitions/401879244/plays?limit=25&page=1000",
            corePlaysUrl("soccer/eng.1", "401879244", PLAYS_PROBE_PAGE)
        )
        assertTrue(hasPlayList("soccer/eng.1") && hasPlayList("soccer/uefa.champions"))
        assertFalse(isFootballPlayLeague("soccer/eng.1")) // football's path and spot reads stay football's
        assertFalse(hasPlayList("racing/f1"))
    }

    @Test
    fun theBoxIsMeasuredFromWhereESPNsTextSaysInsideOrOutside() {
        assertFalse(inSoccerBox(81.2, 59.7)) // "from outside the box" at the largest X
        assertFalse(inSoccerBox(80.7, 50.1))
        assertTrue(inSoccerBox(84.4, 46.0)) // "from the centre of the box" at the smallest X
        assertTrue(inSoccerBox(88.5, 50.0)) // the penalty spot
        assertFalse(inSoccerBox(95.0, 10.0)) // by the byline, wide of the box
        assertFalse(inSoccerBox(95.0, 90.0))
    }

    @Test
    fun aGoalIsNeverABigPlayNorAreTheOtherRows() {
        assertNull(classify(goal))
        assertNull(classify(goal, every = true))
        assertNull(classify(play("1", "Pass", x = 60.0, y = 50.0), every = true))
        assertNull(classify(play("2", "Save", team = "337", x = 8.6, y = 49.3), every = true))
        assertNull(classify(play("3", "Corner Awarded"), every = true))
    }

    @Test
    fun aShotSavedInsideTheBoxIsABigPlayAndOneOutsideIsNot() {
        val inside = classify(savedInside)!!
        assertEquals(CardWord.SHOT_SAVED_IN_BOX, inside.word)
        assertEquals("331", inside.play.teamId)
        assertNull(classify(savedOutside))
    }

    @Test
    fun aBlockedOrMissedShotIsNotABigPlay() {
        assertNull(classify(blocked))
        assertNull(classify(offTarget))
    }

    @Test
    fun everyShotAddsThePlainShotsAndKeepsTheBigOnes() {
        assertEquals(CardWord.SHOT_ON_TARGET, classify(savedOutside, every = true)!!.word)
        assertEquals(CardWord.SHOT_BLOCKED, classify(blocked, every = true)!!.word)
        assertEquals(CardWord.SHOT_OFF_TARGET, classify(offTarget, every = true)!!.word)
        assertEquals(CardWord.SHOT_SAVED_IN_BOX, classify(savedInside, every = true)!!.word)
        assertTrue(isEveryPlayWord(CardWord.SHOT_ON_TARGET) && isEveryPlayWord(CardWord.SHOT_OFF_TARGET) && isEveryPlayWord(CardWord.SHOT_BLOCKED))
        assertFalse(isEveryPlayWord(CardWord.SHOT_SAVED_IN_BOX))
    }

    @Test
    fun aPenaltyAwardedMakesNoCardWhateverRowESPNWritesItAs() {
        // The Foul row with the late commentary, a "Ball touch" row, and the VAR decision row: none is a card, in either mode.
        val foul = play("54551000", "Foul", team = "107", x = 14.2, y = 57.2, text = "Penalty conceded by Arthur Theate (Bologna) after a foul in the penalty area.")
        val touch = play("54551002", "Ball touch", team = "4007", x = 90.0, y = 50.0, text = "Ball touch by X (Monza) in the penalty area.")
        val var1 = play("54551003", "VAR - Referee decision cancelled", team = "107", text = "VAR Decision: Penalty Bologna.")
        for (row in listOf(foul, touch, var1)) {
            assertNull(classify(row))
            assertNull(classify(row, every = true))
        }
        assertNull(classify(play("54551001", "Foul", team = "107", text = "Foul by Arthur Theate (Bologna)."), every = true))
    }

    @Test
    fun theCardsTextIsESPNsLongTextNeverTheShortLabelCutAt32Characters() {
        val long = "Attempt missed. Maxim De Cuyper (Brighton and Hove Albion) header from the left side of the six yard box is too high. Assisted by Pascal Groß."
        val row = play("55065293", "Shot Off Target", x = 95.6, y = 58.8, x2 = 100.0, y2 = 60.0, text = long, short = "Maxim De Cuyper Shot Off Target")
        val p = parse(row).plays.single()
        assertEquals("Maxim De Cuyper Shot Off Target", p.text) // the short label stays the play's own text
        assertEquals(long, p.longText)
        val tracker = PlayTracker()
        val g = game()
        tracker.accept(g, 1, parseCorePlaysPage(page(1, 1, play("a", "Pass")))!!, 1L, everyPlay = true)
        val e = tracker.accept(g, 1, parseCorePlaysPage(page(1, 1, play("a", "Pass"), row))!!, 2L, everyPlay = true).events.single()
        assertEquals(CardWord.SHOT_OFF_TARGET, e.word)
        assertEquals(long, e.play!!.text)
        // a row whose long text is the bare form is shown as that
        val bare = play("55065294", "Shot On Target", x = 87.9, y = 50.8, text = "Yasin Ayari (Brighton & Hove Albion) Shot On Target at 83'", short = "Yasin Ayari Shot On Target")
        val e2 = tracker.accept(g, 1, parseCorePlaysPage(page(1, 1, play("a", "Pass"), row, bare))!!, 3L, everyPlay = true).events.single()
        assertEquals("Yasin Ayari (Brighton & Hove Albion) Shot On Target at 83'", e2.play!!.text)
        // a row with only the long text (no shortText) shows it too
        val only = play("55065295", "Shot On Target", x = 87.9, y = 50.8, text = "Only long form text")
        val e3 = tracker.accept(g, 1, parseCorePlaysPage(page(1, 1, play("a", "Pass"), row, bare, only))!!, 4L, everyPlay = true).events.single()
        assertEquals("Only long form text", e3.play!!.text)
    }

    @Test
    fun aRowWithNoTeamCreditsNoTeamNotTheAwayTeam() {
        val tracker = PlayTracker()
        val g = game()
        tracker.accept(g, 1, parseCorePlaysPage(page(1, 1, play("a", "Pass")))!!, 1L, everyPlay = true)
        val noTeam = play("55065296", "Shot Off Target", team = null, x = 90.0, y = 40.0, text = "Someone shoots wide")
        val e = tracker.accept(g, 1, parseCorePlaysPage(page(1, 1, play("a", "Pass"), noTeam))!!, 2L, everyPlay = true).events.single()
        assertNull(e.play!!.teamId)
        assertNull(cardPlayTeam(e))
    }

    @Test
    fun aPenaltySavedOrMissedIsABigPlayAPenaltyScoredIsTheGoalCards() {
        val saved = play("54551603", "Penalty - Saved", team = "4007", x = 88.5, y = 50.0, x2 = 99.8, y2 = 49.6, pk = true)
        assertEquals(CardWord.PENALTY_SAVED, classify(saved)!!.word)
        val missed = play("9", "Penalty - Missed", x = 88.5, y = 50.0, x2 = 100.0, y2 = 60.0, pk = true)
        assertEquals(CardWord.PENALTY_MISSED, classify(missed)!!.word)
        val scored = play("55072652", "Penalty - Scored", x = 88.5, y = 50.0, x2 = 100.0, y2 = 45.7, scoring = true, pk = true, home = 2)
        assertNull(classify(scored))
    }

    @Test
    fun aScoredPenaltyNeverBecomesAMissedOneEvenWhenItsScoringFlagIsMissing() {
        val scoredNoFlag = play("55072653", "Penalty - Scored", x = 88.5, y = 50.0, x2 = 100.0, y2 = 45.7, scoring = false, pk = true)
        assertNull(classify(scoredNoFlag))
        assertNull(classify(scoredNoFlag, every = true))
        assertEquals(CardWord.PENALTY_MISSED, classify(play("9", "Penalty - Missed", x = 88.5, y = 50.0, pk = true))!!.word)
        assertEquals(CardWord.PENALTY_MISSED, classify(play("10", "Penalty - Hit the post", x = 88.5, y = 50.0, pk = true))!!.word)
    }

    @Test
    fun aShotOnTargetThatIsAPenaltyIsNotAShotSavedInTheBox() {
        assertNull(classify(play("7", "Shot On Target", x = 88.5, y = 50.0, x2 = 99.0, y2 = 50.0, pk = true)))
    }

    @Test
    fun aShootOutKickAndAnOwnGoalMakeNoCard() {
        assertNull(classify(play("1", "Penalty - Saved", x = 88.5, y = 50.0, pk = true, shootout = true), every = true))
        assertNull(classify(play("2", "Shot On Target", x = 90.0, y = 50.0, shootout = true), every = true))
        assertNull(classify(play("3", "Goal", scoring = true, og = true)))
    }

    @Test
    fun everyShotCardsComeOnlyInEveryShotMode() {
        for (every in listOf(false, true)) {
            val tracker = PlayTracker()
            val g = game()
            tracker.accept(g, 1, parseCorePlaysPage(page(1, 1, play("a", "Pass")))!!, 1L, everyPlay = every)
            val step = tracker.accept(g, 1, parseCorePlaysPage(page(1, 1, play("a", "Pass"), offTarget, blocked))!!, 2L, everyPlay = every)
            assertEquals(if (every) 2 else 0, step.events.size)
        }
    }

    @Test
    fun aRowInsertedBehindTheEndOfTheListStillMakesItsCardOnceAndNoOlderRowEverDoes() {
        val tracker = PlayTracker()
        val g = game()
        // first read: the whole read set is the baseline, an older shot saved in the box on it makes nothing
        val old = play("old", "Shot On Target", x = 88.0, y = 50.0)
        assertTrue(tracker.accept(g, 1, parseCorePlaysPage(page(1, 1, play("a", "Pass"), old, play("b", "Pass")))!!, 1L).events.isEmpty())
        // ESPN inserts a new row BEFORE the previous end of the list (position 2 of 4: at or before the last position recorded)
        val inserted = play("ins", "Shot On Target", x = 87.9, y = 50.8)
        val step = tracker.accept(g, 1, parseCorePlaysPage(page(1, 1, play("a", "Pass"), inserted, old, play("b", "Pass")))!!, 2L)
        assertEquals(listOf(CardWord.SHOT_SAVED_IN_BOX), step.events.map { it.word })
        // the same list again: nothing; the old row was never a card
        assertTrue(tracker.accept(g, 1, parseCorePlaysPage(page(1, 1, play("a", "Pass"), inserted, old, play("b", "Pass")))!!, 3L).events.isEmpty())
        // a row removed, then a new one reusing the old last position: the new row makes its card (position says nothing)
        val fresh = play("fresh", "Shot On Target", x = 86.0, y = 45.0)
        val afterRemoval = tracker.accept(g, 1, parseCorePlaysPage(page(1, 1, play("a", "Pass"), inserted, fresh))!!, 4L)
        assertEquals(listOf(CardWord.SHOT_SAVED_IN_BOX), afterRemoval.events.map { it.word })
        // a row that was seen once and shows up again at another place makes no second card
        assertTrue(tracker.accept(g, 1, parseCorePlaysPage(page(1, 1, fresh, play("a", "Pass"), inserted))!!, 5L).events.isEmpty())
    }

    @Test
    fun footballStillTakesAPlayAsNewByItsSequenceNumberAndTheSeenIdsKeepItFromASecondCard() {
        val t = PlayTracker()
        val g = game().copy(id = "nfl1", leagueId = "football/nfl")
        fun rush(seq: Int, yards: Int) = """{"id":"$seq","sequenceNumber":"$seq","type":{"text":"Rush"},"text":"rush","statYardage":$yards,"scoringPlay":false}"""
        t.accept(g, 1, parseCorePlaysPage(page(1, 1, rush(1, 3), rush(2, 3)))!!, 1L)
        // a play with a lower sequence number than the last one seen is not new in football
        assertTrue(t.accept(g, 1, parseCorePlaysPage(page(1, 1, rush(0, 40), rush(1, 3), rush(2, 3)))!!, 2L).events.isEmpty())
        assertEquals(1, t.accept(g, 1, parseCorePlaysPage(page(1, 1, rush(1, 3), rush(2, 3), rush(3, 40)))!!, 3L).events.size)
        assertTrue(t.accept(g, 1, parseCorePlaysPage(page(1, 1, rush(1, 3), rush(2, 3), rush(3, 40)))!!, 4L).events.isEmpty())
    }

    private fun game(away: Int = 0, home: Int = 1) = CardGame(
        id = "g1", leagueId = "soccer/eng.1", state = CardGameState.LIVE, startMs = 0L,
        away = CardTeam("337", "T337", "BRE", away), home = CardTeam("331", "T331", "BHA", home)
    )

    @Test
    fun aShotSavedInTheBoxMakesOneCardAfterTheFirstPage() {
        val tracker = PlayTracker()
        val first = page(3, 3, play("a", "Pass"), play("b", "Pass"))
        assertTrue(tracker.accept(game(), 3, parseCorePlaysPage(first)!!, 1L).events.isEmpty())
        val later = page(3, 3, play("a", "Pass"), play("b", "Pass"), savedInside, savedOutside)
        val e = tracker.accept(game(), 3, parseCorePlaysPage(later)!!, 2L).events.single()
        assertEquals(CardWord.SHOT_SAVED_IN_BOX, e.word)
        assertEquals(2, cardRank(e))
        // The same page again, or the list moved by one play put in, makes no second card.
        assertTrue(tracker.accept(game(), 3, parseCorePlaysPage(later)!!, 3L).events.isEmpty())
        val moved = page(3, 3, play("late", "Pass"), play("a", "Pass"), play("b", "Pass"), savedInside, savedOutside)
        assertTrue(tracker.accept(game(), 3, parseCorePlaysPage(moved)!!, 4L).events.isEmpty())
    }

    @Test
    fun theGoalOnTheCardIsTheNewestThatMatchesTheScore() {
        val plays = parse(
            play("1", "Goal", scoring = true, home = 1, text = "first"),
            play("2", "Penalty - Scored", scoring = true, pk = true, home = 2, text = "second"),
            play("3", "Penalty - Scored", scoring = true, pk = true, shootout = true, home = 2, text = "shootout")
        ).plays
        assertEquals("second", scoringCardPlay(plays, game(home = 2))?.text)
        assertEquals("first", scoringCardPlay(plays, game(home = 1))?.text)
        assertNull(scoringCardPlay(emptyList(), game()))
    }
}
