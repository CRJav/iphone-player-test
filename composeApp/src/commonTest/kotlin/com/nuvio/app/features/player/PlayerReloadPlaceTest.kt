package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlayerReloadPlaceTest {
    private val length = 7_200_000L

    /** An engine as the class sees it: one answer at a time, and a new number for every file. */
    private inner class Film(keeps: Boolean = true) {
        val place = PlayerReloadPlace()
        var file = 1

        init {
            assertTrue(load())
            if (keeps) place.keep(true)
        }

        fun load() = place.loads("film", file.toString())

        fun says(engine: PlayerPlaybackSnapshot) = place.answer(engine) { file.toString() }

        fun plays(positionMs: Long, playing: Boolean = true, duration: Long = length) = says(
            PlayerPlaybackSnapshot(
                isLoading = false, isOpening = false, isPlaying = playing, positionMs = positionMs, durationMs = duration,
            ),
        )

        fun ends(positionMs: Long = length) = says(
            PlayerPlaybackSnapshot(
                isLoading = false, isOpening = false, isEnded = true, positionMs = positionMs, durationMs = length,
            ),
        )

        fun buffers(positionMs: Long = 0L) =
            says(PlayerPlaybackSnapshot(isLoading = true, isOpening = false, positionMs = positionMs, durationMs = length))

        fun opens() = says(PlayerPlaybackSnapshot())

        /** The route is back: the app loads, and mpv has begun a new file. */
        fun loadsNew() {
            assertTrue(load())
            file += 1
            assertHeld(opens())
        }

        fun assertHeld(answer: PlayerReloadAnswer, positionMs: Long = 2_400_000L) {
            assertEquals(positionMs, answer.snapshot.positionMs)
            assertEquals(length, answer.snapshot.durationMs)
            assertTrue(answer.snapshot.isLoading)
            assertFalse(answer.snapshot.isEnded)
        }
    }

    private fun playedTo(positionMs: Long = 2_400_000L) = Film().also { it.plays(positionMs) }

    @Test
    fun aDropAFailedLoadAndANewLoadEndAtThePlace() {
        val film = playedTo()
        // Without the route nothing is loaded: the old file still plays what it has, and is then lost.
        assertTrue(film.load())
        assertEquals(2_401_000L, film.plays(2_401_000L).snapshot.positionMs)
        film.assertHeld(film.buffers(), 2_401_000L)
        film.assertHeld(film.ends(2_401_000L), 2_401_000L)

        assertTrue(film.load())
        film.file += 1
        film.assertHeld(film.opens(), 2_401_000L)
        val open = film.plays(250L)
        assertEquals(2_401_000L, open.seekToMs)
        film.assertHeld(open, 2_401_000L)
        film.assertHeld(film.plays(500L), 2_401_000L)
        film.assertHeld(film.buffers(2_401_000L), 2_401_000L)
        val there = film.plays(2_401_100L)
        assertEquals(2_401_100L, there.snapshot.positionMs)
        assertFalse(there.snapshot.isLoading)
        assertNull(there.seekToMs)
        assertEquals(2_401_350L, film.plays(2_401_350L).snapshot.positionMs)
    }

    @Test
    fun aFileThatOpensBetweenTwoAnswersCountsAsNew() {
        val film = playedTo()
        assertTrue(film.load())
        film.file += 1
        assertEquals(2_400_000L, film.plays(100L).seekToMs)
    }

    @Test
    fun theOldFileStaysTheTruthUntilTheViewIsReadyForTheNewOne() {
        val film = playedTo()
        assertTrue(film.load())
        assertEquals(2_400_500L, film.plays(2_400_500L).snapshot.positionMs)
        film.file += 1
        assertEquals(2_400_500L, film.plays(100L).seekToMs)
    }

    @Test
    fun aSecondDropBeforeThePlaceIsReachedKeepsIt() {
        val film = playedTo()
        film.loadsNew()
        film.plays(100L)
        assertTrue(film.load())
        film.assertHeld(film.plays(3_000L))
        film.loadsNew()
        assertEquals(2_400_000L, film.plays(100L).seekToMs)
    }

    @Test
    fun aPausedFilmIsHeldAndStaysPaused() {
        val film = Film()
        film.plays(2_400_000L, playing = false)
        film.loadsNew()
        assertFalse(film.plays(0L, playing = false).snapshot.isPlaying)
        film.plays(0L, playing = false)
        val there = film.plays(2_400_000L, playing = false).snapshot
        assertFalse(there.isPlaying)
        assertFalse(there.isLoading)
        assertEquals(2_400_000L, there.positionMs)
    }

    @Test
    fun aSeekBeforeBetweenOrDuringTheLoadsReplacesThePlace() {
        val before = playedTo()
        before.place.seeksTo(600_000L)
        // Still the old place, before the engine has begun to seek.
        before.plays(2_400_000L)
        before.loadsNew(600_000L)

        val between = playedTo()
        assertTrue(between.load())
        between.buffers()
        between.place.seeksTo(600_000L)
        between.plays(2_400_000L)
        between.assertHeld(between.plays(2_400_250L), 600_000L)
        between.loadsNew(600_000L)

        val opening = playedTo()
        opening.loadsNew()
        opening.place.seeksBy(-10_000L)
        opening.place.seeksBy(-10_000L)
        assertEquals(2_380_000L, opening.plays(100L).seekToMs)

        val afterTheSeek = playedTo()
        afterTheSeek.loadsNew()
        afterTheSeek.plays(100L)
        afterTheSeek.place.seeksTo(600_000L)
        assertEquals(600_000L, afterTheSeek.plays(2_400_000L).seekToMs)
    }

    private fun Film.loadsNew(positionMs: Long) {
        assertTrue(load())
        file += 1
        assertHeld(opens(), positionMs)
        assertEquals(positionMs, plays(100L).seekToMs)
    }

    @Test
    fun aFilmAtItsEndIsNotLoadedAndEndsOnce() {
        val film = playedTo()
        assertTrue(film.ends().snapshot.isEnded)
        // The route goes and comes back.
        repeat(2) {
            assertFalse(film.load())
            val answer = film.buffers().snapshot
            assertTrue(answer.isEnded)
            assertFalse(answer.isLoading)
            assertEquals(length, answer.positionMs)
        }
        // Play at the end begins again, and needs the load.
        assertTrue(film.place.seeksTo(0L))
        film.assertHeld(film.ends(), 0L)
        assertTrue(film.load())
        film.file += 1
        film.assertHeld(film.opens(), 0L)
        assertEquals(0L, film.plays(100L).seekToMs)
        film.plays(100L)
        assertEquals(400L, film.plays(400L).snapshot.positionMs)
    }

    @Test
    fun aFilmThatPlaysToItsEndFromWhatWasLoadedHasEnded() {
        val film = playedTo(length - 20_000L)
        assertTrue(film.load())
        assertTrue(film.ends().snapshot.isEnded)
        assertFalse(film.load())
    }

    @Test
    fun anErrorDuringTheLastMinutesDoesNotKeepTheFilmFromEnding() {
        val film = playedTo(length - 20_000L)
        // The VPN drops: the load fails, and the old file plays on to its end from what it has.
        assertTrue(film.load())
        assertNull(film.place.error("VPN"))
        film.plays(length - 10_000L)
        assertNull(film.place.error("VPN"))
        repeat(20) {
            assertTrue(film.ends().snapshot.isEnded)
            assertNull(film.place.error("VPN"))
        }
        // The route is back: nothing is loaded, so the engine still has the error.
        assertFalse(film.load())
        assertTrue(film.ends().snapshot.isEnded)
        assertNull(film.place.error("VPN"))
        // Play from the start, and that load fails too.
        assertTrue(film.place.seeksTo(0L))
        assertTrue(film.load())
        repeat(8) { film.buffers() }
        assertEquals("VPN", film.place.error("VPN"))
    }

    @Test
    fun anErrorIsToldOnceTheOldFileCannotGoOn() {
        val film = playedTo()
        assertTrue(film.load())
        film.plays(2_401_000L)
        // A short seek inside what it has.
        film.buffers(2_401_000L)
        assertNull(film.place.error("VPN"))
        film.plays(2_401_250L)
        repeat(7) { film.buffers(2_401_250L) }
        assertNull(film.place.error("VPN"))
        film.buffers(2_401_250L)
        assertEquals("VPN", film.place.error("VPN"))
        // The route is back and the new file fails: at once.
        film.loadsNew(2_401_250L)
        assertEquals("404", film.place.error("404"))
    }

    @Test
    fun aSkipWithoutTheRouteThatLandsFurtherOffIsBelievedAfterASecond() {
        val film = playedTo()
        assertTrue(film.load())
        film.place.seeksBy(10_000L)
        film.plays(2_400_000L)
        repeat(3) { film.assertHeld(film.plays(2_417_000L), 2_410_000L) }
        assertNull(film.place.error("VPN"))
        val there = film.plays(2_417_250L).snapshot
        assertEquals(2_417_250L, there.positionMs)
        assertFalse(there.isLoading)
        film.loadsNew(2_417_250L)
        // The new file is lost at its beginning: that is no place a seek went to.
        assertTrue(film.load())
        film.place.seeksTo(600_000L)
        repeat(10) { film.assertHeld(film.plays(3_000L), 600_000L) }
    }

    @Test
    fun skippingForwardsAndBackWithoutTheRouteEndsWhereTheEngineIs() {
        for (playing in listOf(true, false)) {
            val film = playedTo()
            assertTrue(film.load())
            film.place.seeksBy(10_000L)
            film.assertHeld(film.plays(2_417_000L, playing), 2_410_000L)
            // The target is the start again, and the key frame lies seven seconds off.
            film.place.seeksBy(-10_000L)
            film.plays(2_417_000L, playing)
            repeat(3) { film.assertHeld(film.plays(2_407_000L, playing)) }
            val there = film.plays(2_407_000L, playing).snapshot
            assertEquals(2_407_000L, there.positionMs)
            assertFalse(there.isLoading)
            film.loadsNew(2_407_000L)
        }
    }

    @Test
    fun theOldPlaceIsNotTakenForTheSeeksEnd() {
        val film = playedTo()
        assertTrue(film.load())
        film.place.seeksTo(2_460_000L)
        // Not begun yet, or a file that can't seek: it plays on from where it was.
        repeat(40) { film.assertHeld(film.plays(2_400_000L + it * 250L), 2_460_000L) }
        film.loadsNew(2_460_000L)

        // The first of two seeks went well, the second can't.
        val twice = playedTo()
        assertTrue(twice.load())
        twice.place.seeksBy(10_000L)
        twice.plays(2_417_000L)
        twice.place.seeksBy(600_000L)
        repeat(20) { twice.assertHeld(twice.plays(2_417_000L + it * 250L), 3_010_000L) }
    }

    @Test
    fun outsideAReloadEveryErrorIsTold() {
        assertEquals("404", playedTo().place.error("404"))
        val synced = Film(keeps = false)
        synced.plays(2_400_000L)
        assertTrue(synced.load())
        assertEquals("VPN", synced.place.error("VPN"))
    }

    @Test
    fun aPartyDecidesByItself() {
        val synced = Film(keeps = false)
        synced.plays(2_400_000L)
        assertTrue(synced.load())
        synced.file += 1
        val answer = synced.plays(100L)
        assertEquals(100L, answer.snapshot.positionMs)
        assertNull(answer.seekToMs)

        // It begins outside a reload: from then on no load is held.
        val film = playedTo()
        film.place.keep(false)
        assertTrue(film.load())
        film.file += 1
        assertEquals(100L, film.plays(100L).snapshot.positionMs)
    }

    @Test
    fun aPartyThatBeginsDuringTheReloadGetsThePlaceAndNotZero() {
        val host = playedTo()
        assertTrue(host.load())
        host.place.keep(false)
        // Still without the VPN's route, and then with it.
        host.assertHeld(host.buffers())
        host.loadsNew()
        assertEquals(2_400_000L, host.plays(100L).seekToMs)
        host.assertHeld(host.plays(250L))
        assertEquals(2_400_100L, host.plays(2_400_100L).snapshot.positionMs)
        // Done: the next reload is the party's.
        assertTrue(host.load())
        host.file += 1
        assertEquals(100L, host.plays(100L).snapshot.positionMs)
        assertNull(host.plays(350L).seekToMs)

        // A guest goes where the party is.
        val guest = playedTo()
        guest.loadsNew()
        guest.place.keep(false)
        guest.place.seeksTo(600_000L)
        assertEquals(600_000L, guest.plays(100L).seekToMs)
        guest.plays(100L)
        assertEquals(600_200L, guest.plays(600_200L).snapshot.positionMs)

        // Left again before the reload is done: as if it had never been.
        val left = playedTo()
        left.loadsNew()
        left.place.keep(false)
        left.place.keep(true)
        assertEquals(2_400_000L, left.plays(100L).seekToMs)
        left.plays(100L)
        left.plays(2_400_100L)
        left.loadsNew(2_400_100L)
    }

    @Test
    fun aPartyThatBeginsAtTheEndOfAFilmGetsTheEnd() {
        val ended = playedTo()
        ended.ends()
        assertFalse(ended.load())
        ended.place.keep(false)
        assertEquals(length, ended.buffers().snapshot.positionMs)
        // Where the party goes, the film is loaded.
        assertTrue(ended.place.seeksTo(600_000L))
        assertTrue(ended.load())
        ended.file += 1
        assertEquals(600_000L, ended.plays(100L).seekToMs)
        ended.plays(100L)
        ended.plays(600_000L)
        assertTrue(ended.load())
        ended.file += 1
        assertEquals(100L, ended.plays(100L).snapshot.positionMs)
    }

    @Test
    fun aSourceThatCannotSeekGoesOnFromWhereItIs() {
        val film = playedTo()
        film.loadsNew()
        var positionMs = 0L
        var seeks = 0
        var answers = 0
        do {
            positionMs += 250L
            answers += 1
            val answer = film.plays(positionMs)
            if (answer.seekToMs != null) seeks += 1
        } while (answer.snapshot.isLoading && answers < 100)
        assertEquals(3, seeks)
        assertTrue(answers < 24)
        assertEquals(positionMs + 250L, film.plays(positionMs + 250L).snapshot.positionMs)
    }

    @Test
    fun aShorterFileIsNotSoughtPastItsEnd() {
        val film = playedTo()
        film.loadsNew()
        val answer = film.plays(100L, duration = 600_000L)
        assertNull(answer.seekToMs)
        assertEquals(100L, answer.snapshot.positionMs)
        assertFalse(answer.snapshot.isLoading)
    }

    @Test
    fun aSeekThatNeverEndsIsLetGoAfterAMinute() {
        val film = playedTo()
        film.loadsNew()
        film.plays(100L)
        repeat(300) { film.buffers(1_000L) }
        // The engine's own answers again.
        assertEquals(1_000L, film.buffers(1_000L).snapshot.positionMs)
    }

    @Test
    fun anErrorAfterTheOpeningNeverShowsZero() {
        val film = playedTo()
        film.loadsNew()
        film.plays(100L)
        repeat(300) { assertEquals(2_400_000L, film.buffers().snapshot.positionMs) }
    }

    @Test
    fun anotherSourceStartsAfresh() {
        val film = playedTo()
        assertTrue(film.place.loads("another", "1"))
        assertEquals(100L, film.plays(100L).snapshot.positionMs)
    }

    @Test
    fun aSeekThatEndsElsewhereIsBelievedAfterASecond() {
        val film = playedTo()
        film.place.seeksTo(600_000L)
        repeat(6) { film.plays(590_000L + it * 250L) }
        film.loadsNew(591_250L)
    }
}
