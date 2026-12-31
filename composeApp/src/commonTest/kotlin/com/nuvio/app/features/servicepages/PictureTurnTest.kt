package com.nuvio.app.features.servicepages

import androidx.compose.runtime.mutableStateOf
import com.nuvio.app.features.collection.TmdbCollectionMediaType
import com.nuvio.app.features.servicepages.TrailerStep.COMING
import com.nuvio.app.features.servicepages.TrailerStep.FINISHED
import com.nuvio.app.features.servicepages.TrailerStep.IDLE
import com.nuvio.app.features.servicepages.TrailerStep.MISSED
import com.nuvio.app.features.servicepages.TrailerStep.NO_ANSWER
import com.nuvio.app.features.servicepages.TrailerStep.SHOWING
import com.nuvio.app.features.trailer.AutoTrailer
import com.nuvio.app.features.trailer.TrailerPlaybackSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class PictureTurnTest {
    private val turn = PictureTurn()

    /** Three whole pictures in a space of 900, the middle one ("b") the best, then "a", then "c". */
    private val still = page("a" to 100, "b" to 350, "c" to 640)

    /** The same after a small scroll: now "c" is the best, then "b". */
    private val scrolled = page("a" to -150, "b" to 100, "c" to 390)

    private fun page(
        vararg tops: Pair<String, Int>,
        titles: Map<String, String> = emptyMap(),
        withoutTrailer: Set<String> = emptySet(),
    ) = PicturePage(
        pictures = tops.map { (item, top) ->
            PagePicture(PictureKey(item, titles[item] ?: "t"), PicturePlace(top, top + 190), hasTrailer = item !in withoutTrailer)
        },
        space = FreeSpace(0, 900),
    )

    private val item: String? get() = turn.choice?.key?.item

    private fun rests(page: PicturePage, step: TrailerStep = COMING) = turn.rests(page, TrailerProgress(turn.choice, step))

    private fun passOn(page: PicturePage, step: TrailerStep = COMING, isKnown: (PictureKey) -> Boolean = { true }): Boolean {
        val slow = assertNotNull(turn.choice)
        return turn.passOn(slow, page, TrailerProgress(slow, step), isKnown)
    }

    private fun isOnPage(
        showing: Boolean = true,
        moving: Boolean = true,
        ownRow: Boolean = false,
        visible: Boolean = true,
        enough: Boolean = true,
    ) = mayBeOnPage(showing, { moving }, { ownRow }, { visible }, { enough })

    @Test
    fun aShowingTrailerGoesOnWhileEnoughOfItIsVisible() {
        for (moving in listOf(true, false)) {
            assertTrue(isOnPage(moving = moving))
            assertFalse(isOnPage(moving = moving, enough = false))
        }
        assertFalse(isOnPage(ownRow = true))
    }

    @Test
    fun oneThatIsStillToComeOnlyHasToBeVisibleAtRest() {
        assertTrue(isOnPage(showing = false, moving = false, enough = false))
        assertFalse(isOnPage(showing = false, moving = false, visible = false))
        assertFalse(isOnPage(showing = false))
    }

    @Test
    fun whileSomethingMovesOnlyAShowingTrailerAsksForTheLayout() {
        assertFalse(mayBeOnPage(false, { true }, { error("row") }, { error("layout") }, { error("layout") }))
    }

    @Test
    fun aSmallScrollKeepsTheOneThatPlays() {
        rests(still)
        val playing = turn.choice
        rests(still, SHOWING)
        turn.moved()
        rests(scrolled, SHOWING)
        assertSame(playing, turn.choice)
        // It ends later: still nobody else's turn.
        rests(scrolled, FINISHED)
        assertSame(playing, turn.choice)
    }

    @Test
    fun oneThatIsStillComingIsChosenAnewAfterAScroll() {
        rests(still)
        assertEquals("b", item)
        turn.moved()
        rests(scrolled)
        assertEquals("c", item)
        assertFalse(turn.choice!!.isNext)
    }

    @Test
    fun whileItComesABetterOneThatIsLoadedLaterTakesItsPlace() {
        rests(page("c" to 640))
        assertEquals("c", item)
        val first = turn.choice
        rests(page("c" to 640), IDLE)
        assertSame(first, turn.choice)
        rests(still)
        assertEquals("b", item)
    }

    @Test
    fun aMissPassesTheTurnOnOnce() {
        rests(still)
        rests(still, MISSED)
        assertEquals("a", item)
        val next = assertNotNull(turn.choice)
        assertTrue(next.isNext)
        rests(still, MISSED)
        assertSame(next, turn.choice)
        assertFalse(passOn(still))
    }

    @Test
    fun aSlowOnePassesTheTurnOnOnlyToAKnownAddress() {
        rests(still)
        assertFalse(passOn(still) { false })
        assertEquals("b", item)
        assertFalse(passOn(still) { it.item == "c" }, "only the next one counts")
        assertTrue(passOn(still) { it.item == "a" })
        assertEquals("a", item)
        assertFalse(passOn(still), "once")
    }

    @Test
    fun whatIsNotComingIsNotSlow() {
        rests(still)
        listOf(IDLE, SHOWING, FINISHED, MISSED, NO_ANSWER).forEach { assertFalse(passOn(still, it), "$it") }
        turn.moved()
        assertFalse(passOn(still), "something moves")
        assertEquals("b", item)
    }

    @Test
    fun aSlowOneGetsItsTurnAgainAfterAMovementAMissedOneDoesNot() {
        rests(still)
        assertTrue(passOn(still))
        rests(still)
        assertEquals("a", item, "not back to the slow one")
        rests(still, MISSED)
        assertEquals("a", item, "nor when the next one has nothing")
        turn.moved()
        rests(still)
        assertEquals("b", item)
        // Now it misses.
        rests(still, MISSED)
        assertEquals("a", item)
        turn.moved()
        rests(still)
        assertEquals("a", item, "b has missed")
        assertFalse(turn.choice!!.isNext)
    }

    @Test
    fun oneThatMissedInPlaceOfAnotherGetsAWholeTurnAfterAMovement() {
        rests(still)
        rests(still, MISSED)
        rests(still, MISSED)
        assertEquals("a", item)
        turn.moved()
        rests(still, MISSED)
        assertEquals("a", item)
        assertFalse(turn.choice!!.isNext)
        // Now all of it was tried.
        rests(still, MISSED)
        assertEquals("c", item)
        turn.moved()
        rests(still)
        assertEquals("c", item)
        assertFalse(turn.choice!!.isNext)
    }

    @Test
    fun aMissedOneIsForgottenWhenItIsGone() {
        rests(still)
        rests(still, MISSED)
        turn.moved()
        rests(page("c" to 100))
        turn.moved()
        rests(still)
        assertEquals("b", item)
    }

    @Test
    fun anotherTitleInTheRowOfAMissedOneMayPlay() {
        rests(still)
        rests(still, MISSED)
        turn.moved()
        rests(page("a" to 100, "b" to 350, "c" to 640, titles = mapOf("b" to "other")))
        assertEquals(PictureKey("b", "other"), turn.choice?.key)
    }

    @Test
    fun aFinishedOneKeepsTheOthersStillUntilAMovement() {
        rests(still)
        val first = turn.choice
        rests(still, SHOWING)
        rests(still, FINISHED)
        rests(scrolled, FINISHED)
        assertSame(first, turn.choice)
        assertFalse(passOn(scrolled, FINISHED))

        // The best is the same title: it keeps still.
        turn.moved()
        rests(still, FINISHED)
        val again = assertNotNull(turn.choice)
        assertNotSame(first, again)
        assertEquals("b", item)
        assertTrue(again.isOver)
        rests(scrolled)
        assertSame(again, turn.choice)

        turn.moved()
        rests(scrolled, FINISHED)
        assertEquals("c", item)
        assertFalse(turn.choice!!.isOver)
        // It has nothing: the turn passes on, but not back to the one that has just had its trailer.
        rests(scrolled, MISSED)
        assertEquals("c", item)
    }

    @Test
    fun whatAnEarlierTrailerStillTellsIsIgnored() {
        rests(still)
        val first = assertNotNull(turn.choice)
        assertTrue(passOn(still))
        val next = turn.choice
        listOf(MISSED, FINISHED, SHOWING, COMING).forEach { turn.rests(still, TrailerProgress(first, it)) }
        assertSame(next, turn.choice)
        assertFalse(turn.passOn(first, still, TrailerProgress(first, COMING)) { true })
        turn.moved()
        turn.rests(still, TrailerProgress(first, MISSED))
        assertEquals("b", item, "the late miss of the slow one isn't remembered")
    }

    @Test
    fun aTrailerTellsHowFarItIs() {
        fun trailer() = AutoTrailer(mutableStateOf(false), "x", dropAddress = { _, _ -> })
        val source = TrailerPlaybackSource("https://example.com/a")
        val trailer = trailer()
        assertEquals(COMING, trailerStep(trailer, isOnPage = true, details = CardDetailsStep.COMING))
        assertEquals(IDLE, trailerStep(trailer, isOnPage = true, details = CardDetailsStep.THERE))
        trailer.searching = true
        assertEquals(COMING, trailerStep(trailer, isOnPage = true, details = CardDetailsStep.THERE))
        trailer.searching = false
        trailer.start(source)
        assertEquals(COMING, trailerStep(trailer, isOnPage = true, details = CardDetailsStep.THERE))
        trailer.stop()
        assertEquals(IDLE, trailerStep(trailer, isOnPage = true, details = CardDetailsStep.THERE))
        trailer.start(source)
        trailer.ready()
        assertEquals(SHOWING, trailerStep(trailer, isOnPage = true, details = CardDetailsStep.THERE))
        assertEquals(FINISHED, trailerStep(trailer, isOnPage = false, details = CardDetailsStep.THERE), "no longer allowed")
        trailer.stop()
        assertEquals(FINISHED, trailerStep(trailer, isOnPage = true, details = CardDetailsStep.THERE))
        assertEquals(NO_ANSWER, trailerStep(trailer().also { it.giveUp() }, isOnPage = true, details = CardDetailsStep.THERE))
        val nothing = trailer().also { it.foundNothing(isCertain = true) }
        assertEquals(MISSED, trailerStep(nothing, isOnPage = true, details = CardDetailsStep.THERE))
        assertEquals(NO_ANSWER, trailerStep(trailer(), isOnPage = true, details = CardDetailsStep.FAILED))
        assertEquals(MISSED, trailerStep(trailer(), isOnPage = true, details = CardDetailsStep.NEVER))
    }

    /** When a trailer whose address comes after [addressAt] ms passes its turn on, the next one's being known from [knownAt]. */
    private fun TestScope.passesOnAt(addressAt: Long?, knownAt: Long = 0): Long? {
        val address = CompletableDeferred<Unit>()
        var passedAt: Long? = null
        backgroundScope.launch {
            passOnWhenSlow(awaitAddress = { address.await() }) {
                (currentTime >= knownAt).also { if (it) passedAt = currentTime }
            }
        }
        runCurrent()
        if (addressAt != null) {
            advanceTimeBy(addressAt)
            address.complete(Unit)
        }
        advanceTimeBy(20_000)
        return passedAt
    }

    @Test
    fun withoutAnAddressItIsSlowAfterFourSeconds() = runTest {
        assertEquals(4_000L, passesOnAt(addressAt = null))
    }

    @Test
    fun anAddressGivesItFourSecondsMoreOnce() = runTest {
        assertEquals(7_900L, passesOnAt(addressAt = 3_900))
    }

    @Test
    fun anAddressAfterTheFirstFourSecondsAlsoGivesItFourMore() = runTest {
        assertEquals(9_000L, passesOnAt(addressAt = 5_000, knownAt = 6_000))
    }

    @Test
    fun whenTheNextAddressIsKnownLaterItPassesOnThen() = runTest {
        assertEquals(6_000L, passesOnAt(addressAt = null, knownAt = 5_900))
    }

    @Test
    fun afterBothItOnlyWaitsForTheNextAddress() = runTest {
        assertEquals(12_000L, passesOnAt(addressAt = 1_000, knownAt = 12_000))
    }

    @Test
    fun afterASmallScrollTheOneThatPlaysStaysAlthoughAnotherPictureIsWhole() {
        rests(still)
        val playing = turn.choice
        turn.moved()
        val cut = page("a" to -290, "b" to -40, "c" to 250)
        assertEquals("c", cut.best()?.item)
        rests(cut, SHOWING)
        assertSame(playing, turn.choice)
    }

    @Test
    fun aScrollWhoseLastStepEndsTheTrailerStillCountsAsAMovement() {
        rests(still)
        val playing = turn.choice
        turn.moved()
        val cut = page("a" to -350, "b" to -100, "c" to 190)
        rests(cut, SHOWING)
        assertSame(playing, turn.choice)
        rests(cut, FINISHED)
        assertEquals("c", item)
        assertFalse(turn.choice!!.isOver)
    }

    @Test
    fun aTrailerThatEndsWithoutAMovementKeepsTheOthersStill() {
        rests(still)
        val playing = turn.choice
        rests(still, SHOWING)
        val shifted = page("a" to -350, "b" to -100, "c" to 190)
        rests(shifted, SHOWING)
        rests(shifted, FINISHED)
        assertSame(playing, turn.choice)
    }

    @Test
    fun aChoiceKnowsHowMuchOfItWasVisibleBeforeItShowed() {
        rests(page("a" to -95))
        val choice = assertNotNull(turn.choice)
        assertEquals(0.5f, choice.startShare)
        // The page shifts before the trailer is there, and again after that.
        rests(page("a" to -114))
        assertEquals(0.4f, choice.startShare)
        rests(page("a" to 0), SHOWING)
        assertEquals(0.4f, choice.startShare)
        assertSame(choice, turn.choice)
    }

    @Test
    fun withoutAnAnswerTheTurnPassesOnButTheTitleIsNotRemembered() {
        rests(still)
        rests(still, NO_ANSWER)
        assertEquals("a", item)
        rests(still, NO_ANSWER)
        assertEquals("a", item, "once")
        turn.moved()
        rests(still)
        assertEquals("b", item)
    }

    @Test
    fun itPlaysWhenItsDetailsComeAfterAllInItsTurn() {
        val alone = page("b" to 350)
        rests(alone)
        val choice = turn.choice
        rests(alone, NO_ANSWER)
        rests(alone, COMING)
        rests(alone, SHOWING)
        assertSame(choice, turn.choice)
        assertFalse(choice!!.isOver)
    }

    @Test
    fun theTurnPassesOnlyToATitleWithATrailer() {
        rests(page("a" to 100, "b" to 350, "c" to 640, withoutTrailer = setOf("b")))
        assertEquals("b", item, "a search may find one")
        rests(page("a" to 100, "b" to 350, "c" to 640, withoutTrailer = setOf("a")), MISSED)
        assertEquals("c", item)
    }

    @Test
    fun aMissPassesTheTurnOnWhenTheOthersDetailsCome() {
        val early = page("a" to 100, "b" to 350, "c" to 640, withoutTrailer = setOf("a", "b", "c"))
        rests(early)
        rests(early, MISSED)
        assertEquals("b", item)
        rests(still, MISSED)
        assertEquals("a", item)
    }

    @Test
    fun aSlowOneAsksForTheAddressOfTheBestWithATrailer() {
        rests(still)
        val asked = mutableListOf<String>()
        val page = page("a" to 100, "b" to 350, "c" to 640, withoutTrailer = setOf("a"))
        assertTrue(passOn(page) { asked.add(it.item) })
        assertEquals(listOf("c"), asked)
        assertEquals("c", item)
    }

    @Test
    fun detailsThatCannotComeAreKnownAsSuch() {
        val film = ServiceTitleKey(TmdbCollectionMediaType.MOVIE, TitleId.Tmdb(1))
        val imdb = ServiceTitleKey(TmdbCollectionMediaType.MOVIE, TitleId.Imdb("tt1"))
        assertEquals(CardDetailsStep.COMING, cardDetailsStep(film, hasDetails = false, failed = emptySet()))
        assertEquals(CardDetailsStep.FAILED, cardDetailsStep(film, hasDetails = false, failed = setOf(film)))
        assertEquals(CardDetailsStep.THERE, cardDetailsStep(film, hasDetails = true, failed = setOf(film)))
        assertEquals(CardDetailsStep.NEVER, cardDetailsStep(imdb, hasDetails = false, failed = emptySet()))
        assertEquals(CardDetailsStep.NEVER, cardDetailsStep(null, hasDetails = false, failed = emptySet()))
    }
}
