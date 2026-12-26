package com.nuvio.app.features.livetv.sports.cards

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BaseballPlaysTest {

    /**
     * Trimmed from ESPN's core play list of MLB event 401908046 (`plays?limit=25&page=N`): the plays of five
     * at-bats, pitches that did not put the ball in play left out. `REF` stands for the `$ref` key. Team 8 bats in the top half, 30 in the bottom.
     */
    private val raw = listOf(
        """{"id":"4019080460100000059","sequenceNumber":"1","type":{"text":"Start Inning"},"text":"Bottom of the 1st inning","scoringPlay":false,"team":{"REF":"http://espn/teams/30"},"atBatId":"4019080460101","hitCoordinate":null,"trajectory":null}""",
        """{"id":"4019080460101040022","sequenceNumber":"4","type":{"text":"Fly Out"},"text":"Pitch 3 : Ball In Play","scoringPlay":false,"team":{"REF":"http://espn/teams/8"},"atBatId":"4019080460101","hitCoordinate":{"x":174,"y":73},"trajectory":"F"}""",
        """{"id":"4019080460101990057","sequenceNumber":"5","type":{"text":"Play Result"},"text":"Díaz flied out to center.","scoringPlay":false,"team":{"REF":"http://espn/teams/30"},"atBatId":"4019080460101","hitCoordinate":null,"trajectory":"F"}""",
        """{"id":"4019080460103060002","sequenceNumber":"6","type":{"text":"Single"},"text":"Pitch 5 : Ball In Play","scoringPlay":false,"team":{"REF":"http://espn/teams/8"},"atBatId":"4019080460103","hitCoordinate":{"x":139,"y":75},"trajectory":"L"}""",
        """{"id":"4019080460103990057","sequenceNumber":"7","type":{"text":"Play Result"},"text":"Caminero singled to center.","scoringPlay":false,"team":{"REF":"http://espn/teams/30"},"atBatId":"4019080460103","hitCoordinate":{"x":139,"y":75},"trajectory":"L"}""",
        """{"id":"4019080460202040003","sequenceNumber":"4","type":{"text":"Double"},"text":"Pitch 3 : Ball In Play","scoringPlay":false,"team":{"REF":"http://espn/teams/30"},"atBatId":"4019080460202","hitCoordinate":{"x":82,"y":73},"trajectory":"L"}""",
        """{"id":"4019080460202990057","sequenceNumber":"5","type":{"text":"Play Result"},"text":"Turang doubled to center.","scoringPlay":false,"team":{"REF":"http://espn/teams/8"},"atBatId":"4019080460202","hitCoordinate":{"x":82,"y":73},"trajectory":"L"}""",
        """{"id":"4019080460203030026","sequenceNumber":"3","type":{"text":"Hit By Pitch"},"text":"Pitch 2 : Ball In Play","scoringPlay":false,"team":{"REF":"http://espn/teams/30"},"atBatId":"4019080460203","hitCoordinate":null,"trajectory":null}""",
        """{"id":"4019080460203990057","sequenceNumber":"4","type":{"text":"Play Result"},"text":"Frelick hit by pitch.","scoringPlay":false,"team":{"REF":"http://espn/teams/8"},"atBatId":"4019080460203","hitCoordinate":null,"trajectory":null}""",
        """{"id":"4019080461002030003","sequenceNumber":"3","type":{"text":"Double"},"text":"Pitch 2 : Ball In Play","scoringPlay":false,"team":{"REF":"http://espn/teams/30"},"atBatId":"4019080461002","hitCoordinate":{"x":32,"y":100},"trajectory":"F"}""",
        """{"id":"4019080461002990057","sequenceNumber":"4","type":{"text":"Play Result"},"text":"Contreras doubled to left, Yelich scored.","scoringPlay":true,"scoreValue":1,"team":{"REF":"http://espn/teams/8"},"atBatId":"4019080461002","hitCoordinate":{"x":32,"y":100},"trajectory":"F"}"""
    ).map { it.replace("REF", "\$ref") }

    private fun page(items: List<String>, pageCount: Int = 1) =
        """{"count":${items.size},"pageIndex":$pageCount,"pageSize":25,"pageCount":$pageCount,"items":[${items.joinToString(",")}]}"""

    private val plays = parseCorePlaysPage(page(raw))!!.plays

    private fun result(text: String) = plays.first { it.text.startsWith(text) }

    @Test
    fun baseballPlaysAreOrderedByPlayIdBecauseSequenceNumbersRestartInEveryAtBat() {
        assertEquals(11, plays.size)
        assertEquals(plays.map { it.id.toLong() }, plays.map { it.sequence })
        assertEquals(plays.map { it.id }, raw.map { Regex("\"id\":\"(\\d+)\"").find(it)!!.groupValues[1] })
        // the raw sequence numbers go 1,4,5,6,7,4,5,3,4,3,4: sorting by them would put the 2nd at-bat's result before the 1st's
        assertTrue(plays.zipWithNext().all { (a, b) -> a.sequence < b.sequence })
    }

    @Test
    fun aFootballPlayWithNoAtBatIdStillOrdersByItsSequenceNumber() {
        val body = """{"count":1,"pageIndex":1,"pageSize":25,"pageCount":1,"items":[{"id":"4018730290000123","sequenceNumber":"123","type":{"text":"Rush"},"text":"r","scoringPlay":false}]}"""
        assertEquals(123L, parseCorePlaysPage(body)!!.plays.single().sequence)
    }

    @Test
    fun aPlayThatScoresARunIsTheScoreCardsNeverABigPlay() {
        assertNull(classifyBaseballPlay(result("Contreras"), plays, everyPlay = false))
        assertNull(classifyBaseballPlay(result("Contreras"), plays, everyPlay = true))
    }

    @Test
    fun aSingleAndAnOutMakeNoCardBelowEveryBallInPlay() {
        assertNull(classifyBaseballPlay(result("Caminero"), plays, everyPlay = false))
        assertNull(classifyBaseballPlay(result("Díaz"), plays, everyPlay = false))
    }

    private fun item(id: String, seq: Int, type: String, text: String, atBat: String, coord: String = "null", scoring: Boolean = false) =
        """{"id":"$id","sequenceNumber":"$seq","type":{"text":"$type"},"text":"$text","scoringPlay":$scoring,"team":{"${'$'}ref":"http://espn/teams/21"},"atBatId":"$atBat","hitCoordinate":$coord,"trajectory":"L"}"""

    private fun parsed(vararg items: String) = parseCorePlaysPage(page(items.toList()))!!.plays

    @Test
    fun aReachedOnInfieldSingleAndAReachedOnBuntSingleAreSingles() {
        val infield = parsed(
            item("4018169440601050002", 5, "Single", "Pitch 4 : Ball In Play", "4018169440601", """{"x":128,"y":146}"""),
            item("4018169440601990057", 6, "Play Result", "Mayo reached on infield single to second.", "4018169440601", """{"x":128,"y":146}""")
        )
        assertEquals(CardWord.SINGLE, classifyBaseballPlay(infield.last(), infield, everyPlay = true)!!.word)
        val bunt = parsed(
            item("4018169440301030006", 3, "Bunt Single", "Pitch 2 : Ball In Play", "4018169440301", """{"x":123,"y":198}"""),
            item("4018169440301990057", 4, "Play Result", "Ewing reached on bunt single to third.", "4018169440301", """{"x":123,"y":198}""")
        )
        assertEquals(CardWord.SINGLE, classifyBaseballPlay(bunt.last(), bunt, everyPlay = true)!!.word)
        // by the sentence alone, with no pitch on the page
        assertEquals(CardWord.SINGLE, classifyBaseballPlay(infield.last(), listOf(infield.last()), everyPlay = true)!!.word)
        assertEquals(CardWord.SINGLE, classifyBaseballPlay(bunt.last(), listOf(bunt.last()), everyPlay = true)!!.word)
        // a single is no card below every ball in play
        assertNull(classifyBaseballPlay(infield.last(), infield, everyPlay = false))
    }

    @Test
    fun aHitByPitchAPitchAndAnInningStartMakeNoCard() {
        assertNull(classifyBaseballPlay(result("Frelick"), plays, everyPlay = true))
        assertNull(classifyBaseballPlay(plays.first { it.typeText == "Double" }, plays, everyPlay = true))
        assertNull(classifyBaseballPlay(plays.first { it.typeText == "Start Inning" }, plays, everyPlay = true))
    }

    private fun made(text: String, scoring: Boolean = false) = parseCorePlaysPage(
        page(listOf("""{"id":"4019080469999990057","sequenceNumber":"9","type":{"text":"Play Result"},"text":"$text","scoringPlay":$scoring,"atBatId":"4019080469999","hitCoordinate":{"x":120,"y":40},"trajectory":"F"}"""))
    )!!.plays.single()

    @Test
    fun aTripleAndAGroundRuleDoubleAreBigPlaysAHomeRunIsTheScoreCards() {
        assertEquals(CardWord.TRIPLE, classifyBaseballPlay(made("Smith tripled to right."), emptyList(), false)!!.word)
        assertEquals(CardWord.DOUBLE, classifyBaseballPlay(made("Smith ground rule double to left."), emptyList(), false)!!.word)
        assertNull(classifyBaseballPlay(made("Smith homered to left, Jones scored.", scoring = true), emptyList(), true))
        // a double play is not a double
        assertEquals(CardWord.BALL_IN_PLAY, classifyBaseballPlay(made("Smith grounded into a double play."), emptyList(), true)!!.word)
        assertNull(classifyBaseballPlay(made("Smith grounded into a double play."), emptyList(), false))
    }

    @Test
    fun everyBallInPlayAddsTheSingle() {
        val t = PlayTracker()
        val g = mlb()
        t.accept(g, 1, parseCorePlaysPage(page(raw.take(3)))!!, 0L, everyPlay = true)
        val step = t.accept(g, 1, parseCorePlaysPage(page(raw))!!, 30_000L, everyPlay = true)
        assertEquals(listOf(CardWord.SINGLE, CardWord.DOUBLE), step.events.map { it.word })
        assertTrue(step.events.all { cardModeAllows(CardMode.EVERY_PLAY, it) })
        assertFalse(cardModeAllows(CardMode.BIG_PLAYS, step.events[0]))
        assertTrue(cardModeAllows(CardMode.BIG_PLAYS, step.events[1]))
        assertFalse(cardModeAllows(CardMode.SCORES_ONLY, step.events[1]))
    }

    private fun mlb() = CardGame(
        id = "g1", leagueId = "baseball/mlb", state = CardGameState.LIVE, startMs = 0L,
        away = CardTeam("8", "Brewers", "MIL", 1), home = CardTeam("30", "Rays", "TB", 2), period = 1
    )

    @Test
    fun aDoubleThatScoredNobodyIsABigPlay() {
        val big = classifyBaseballPlay(result("Turang"), plays, everyPlay = false)!!
        assertEquals(CardWord.DOUBLE, big.word)
        assertEquals("8", big.play.teamId)
        assertTrue(result("Turang").hitSpot)
        assertFalse(result("Frelick").hitSpot)
        assertEquals("4019080460202", result("Turang").atBatId)
    }

    @Test
    fun everyPlayWordsASingleAndAnOut() {
        assertEquals(CardWord.SINGLE, classifyBaseballPlay(result("Caminero"), plays, everyPlay = true)?.word)
        assertEquals(CardWord.DOUBLE, classifyBaseballPlay(result("Turang"), plays, everyPlay = true)?.word)
        assertEquals(CardWord.BALL_IN_PLAY, classifyBaseballPlay(result("Díaz"), plays, everyPlay = true)?.word)
        // Without its own pitch on the page the sentence alone says it.
        assertEquals(CardWord.BALL_IN_PLAY, classifyBaseballPlay(result("Díaz"), emptyList(), everyPlay = true)?.word)
    }

    @Test
    fun aRunnerDoubledOffIsNoDouble() {
        val sentence = "Cowser lined into double play, to first, Pozo doubled off first."
        val ps = parsed(
            item("4018169440803030032", 3, "Line Out", "Pitch 2 : Ball In Play", "4018169440803", """{"x":154,"y":166}"""),
            item("4018169440803990057", 4, "Play Result", sentence, "4018169440803")
        )
        assertNull(classifyBaseballPlay(ps.last(), ps, everyPlay = false))
        assertEquals(CardWord.BALL_IN_PLAY, classifyBaseballPlay(ps.last(), ps, everyPlay = true)?.word)
        // By the sentence alone, with no pitch to read, and with no comma before the runner.
        assertNull(classifyBaseballPlay(ps.last(), emptyList(), everyPlay = false))
        val noComma = parsed(item("4018169440804990057", 4, "Play Result", "Cowser lined out doubled off first.", "4018169440804")).single()
        assertNull(classifyBaseballPlay(noComma, emptyList(), everyPlay = false))
        val real = parsed(item("4018169440805990057", 4, "Play Result", "Young doubled to left, Soto to third.", "4018169440805")).single()
        assertEquals(CardWord.DOUBLE, classifyBaseballPlay(real, emptyList(), everyPlay = false)?.word)
    }

    @Test
    fun theSentenceAloneTellsABallInPlayFromAWalkOrStrikeout() {
        fun word(text: String) = classifyBaseballPlay(
            parsed(item("4018169441502990057", 9, "Play Result", text, "4018169441502")).single(), emptyList(), everyPlay = true
        )?.word
        assertEquals(CardWord.BALL_IN_PLAY, word("Semien safe at first on throwing error by second baseman Jackson."))
        assertEquals(CardWord.SINGLE, word("Soto singled to right."))
        assertEquals(CardWord.BALL_IN_PLAY, word("Young hit sacrifice fly to center, Soto scored, Bichette to third."))
        assertEquals(CardWord.BALL_IN_PLAY, word("Morel grounded into fielder's choice to shortstop, Ewing out at second."))
        for (text in listOf("Henderson struck out swinging.", "Semien walked.", "Soto intentionally walked.", "Frelick hit by pitch.")) {
            assertNull(word(text), text)
        }
    }

    @Test
    fun aPitchOnAnEarlierPageIsRemembered() {
        // The sentence names no hit, so only the remembered pitch can say it was a double.
        val pitch = item("4018080460202040003", 4, "Double", "Pitch 3 : Ball In Play", "4018080460202", """{"x":82,"y":73}""")
        val result = item("4018080460202990057", 5, "Play Result", "Turang to second.", "4018080460202")
        val t = PlayTracker()
        assertTrue(t.accept(mlb(), 1, parseCorePlaysPage(page(listOf(pitch), pageCount = 1))!!, 0L).events.isEmpty())
        val step = t.accept(mlb(), 2, parseCorePlaysPage(page(listOf(result), pageCount = 2))!!, 30_000L)
        assertEquals(listOf(CardWord.DOUBLE), step.events.map { it.word })
        assertNull(classifyBaseballPlay(parsed(result).single(), emptyList(), everyPlay = false))
    }

    @Test
    fun theTrackerRecordsTheFirstPageThenMakesCards() {
        val t = PlayTracker()
        assertTrue(t.accept(mlb(), 1, parseCorePlaysPage(page(raw.take(3)))!!, 0L).events.isEmpty())
        val e = t.accept(mlb(), 1, parseCorePlaysPage(page(raw))!!, 30_000L).events.single()
        assertEquals(CardWord.DOUBLE, e.word)
        assertEquals("Brewers", cardPlayTeam(e)?.name)
        assertEquals(2, cardRank(e))
    }
}
