package com.nuvio.app.features.servicepages

import androidx.compose.runtime.mutableStateOf
import com.nuvio.app.features.servicepages.TrailerStep.COMING
import com.nuvio.app.features.servicepages.TrailerStep.FINISHED
import com.nuvio.app.features.servicepages.TrailerStep.IDLE
import com.nuvio.app.features.servicepages.TrailerStep.MISSED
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

    private fun page(vararg tops: Pair<String, Int>, titles: Map<String, String> = emptyMap()) = PicturePage(
        pictures = tops.map { (item, top) -> PagePicture(PictureKey(item, titles[item] ?: "t"), PicturePlace(top, top + 190)) },
        space = FreeSpace(0, 900),
    )

    private val item: String? get() = turn.choice?.key?.item

    private fun rests(page: PicturePage, step: TrailerStep = COMING) = turn.rests(page, TrailerProgress(turn.choice, step))

    private fun passOn(page: PicturePage, step: TrailerStep = COMING, isKnown: (PictureKey) -> Boolean = { true }): Boolean {
        val slow = assertNotNull(turn.choice)
        return turn.passOn(slow, page, TrailerProgress(slow, step), isKnown)
    }

    private fun goesOn(showing: Boolean = true, ownRow: Boolean = false, list: Boolean = true, whole: Boolean = true) =
        goesOnWhileMoving(showing, { ownRow }, { list }, { whole })

    @Test
    fun onlyAShowingTrailerWithAWholePictureGoesOnInAScroll() {
        assertTrue(goesOn())
        assertFalse(goesOn(whole = false))
        assertFalse(goesOn(ownRow = true))
        assertFalse(goesOn(ownRow = true, list = false))
        assertFalse(goesOn(showing = false))
        // Another row is swiped: the picture may be a cut one.
        assertTrue(goesOn(list = false, whole = false))
    }

    @Test
    fun withoutAShowingTrailerNobodyAsksForTheLayout() {
        assertFalse(goesOnWhileMoving(false, { error("row") }, { error("list") }, { error("layout") }))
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
        listOf(IDLE, SHOWING, FINISHED, MISSED).forEach { assertFalse(passOn(still, it), "$it") }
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
        fun trailer() = AutoTrailer(mutableStateOf(false), "x", dropAddress = {})
        val source = TrailerPlaybackSource("https://example.com/a")
        val trailer = trailer()
        assertEquals(COMING, trailerStep(trailer, isOnPage = true, hasRequest = false))
        assertEquals(IDLE, trailerStep(trailer, isOnPage = true, hasRequest = true))
        trailer.searching = true
        assertEquals(COMING, trailerStep(trailer, isOnPage = true, hasRequest = true))
        trailer.searching = false
        trailer.start(source)
        assertEquals(COMING, trailerStep(trailer, isOnPage = true, hasRequest = true))
        trailer.stop()
        assertEquals(IDLE, trailerStep(trailer, isOnPage = true, hasRequest = true))
        trailer.start(source)
        trailer.ready()
        assertEquals(SHOWING, trailerStep(trailer, isOnPage = true, hasRequest = true))
        assertEquals(FINISHED, trailerStep(trailer, isOnPage = false, hasRequest = true), "no longer allowed")
        trailer.stop()
        assertEquals(FINISHED, trailerStep(trailer, isOnPage = true, hasRequest = true))
        assertEquals(MISSED, trailerStep(trailer().also { it.giveUp() }, isOnPage = true, hasRequest = true))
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
}
