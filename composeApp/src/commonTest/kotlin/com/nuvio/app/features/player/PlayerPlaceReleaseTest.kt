package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlayerPlaceReleaseTest {
    private fun PlayerPlaceRelease.plays(fromMs: Long, forMs: Long) {
        for (position in fromMs..fromMs + forMs step 250L) answer(position, isPlaying = true)
    }

    @Test
    fun aFilmFromTheStartIsReleasedAfterTwoMinutes() {
        val release = PlayerPlaceRelease()
        release.plays(0L, 119_750L)
        assertFalse(release.mayLower)
        repeat(1_000) { release.answer(119_750L, isPlaying = false) }
        assertFalse(release.mayLower)
        release.plays(119_750L, 250L)
        assertTrue(release.mayLower)
    }

    @Test
    fun theAppsOwnResumeDoesNotReleaseAndALostPlaceStartsAgain() {
        val release = PlayerPlaceRelease()
        release.answer(0L, isPlaying = true)
        release.answer(3_600_000L, isPlaying = true)
        assertFalse(release.mayLower)
        release.plays(3_600_000L, 1_200_000L)
        assertTrue(release.mayLower)
        // The source was loaded again and the resume failed.
        release.plays(0L, 60_000L)
        assertFalse(release.mayLower)
        release.plays(60_000L, 60_000L)
        assertTrue(release.mayLower)
    }

    /** Resumed at an hour, and nothing else happened yet. */
    private fun resumed() = PlayerPlaceRelease().apply {
        answer(0L, isPlaying = false)
        plays(HOUR, 1_000L)
    }

    /** The resume failed, so the film plays from 0:00. */
    private fun notResumed() = PlayerPlaceRelease().apply { plays(0L, 5_000L) }

    private fun PlayerPlaceRelease.stays(atMs: Long) = repeat(4) { answer(atMs, isPlaying = false) }

    @Test
    fun theViewersSeekReleasesOnlyOnceTheFilmIsThere() {
        val release = resumed()
        release.viewerSeeks(1_200_000L)
        // The answer right after a seek can still be the old place.
        release.answer(HOUR + 1_250L, isPlaying = true)
        assertFalse(release.mayLower)
        release.plays(1_201_000L, 1_000L)
        assertTrue(release.mayLower)
        // Loaded again later, and its place was lost.
        release.plays(0L, 1_000L)
        assertFalse(release.mayLower)
    }

    @Test
    fun aPlaceThatWasNotJudgedIsNotReleased() {
        val played = resumed().apply { plays(HOUR, 120_000L) }
        val sought = resumed().apply {
            viewerSeeks(1_200_000L)
            plays(1_200_000L, 1_000L)
        }
        listOf(played to HOUR + 120_000L, sought to 1_201_000L).forEach { (release, lastMs) ->
            assertTrue(release.mayLowerTo(lastMs))
            assertTrue(release.mayLowerTo(lastMs - 5_000L))
            // Loaded again, and not judged yet.
            assertFalse(release.mayLowerTo(lastMs - 5_001L))
            assertFalse(release.mayLowerTo(2_000L))
        }
        // Another source, before its first answer: only "Start over" counts.
        assertFalse(PlayerPlaceRelease().mayLowerTo(0L))
        assertTrue(PlayerPlaceRelease(isStartOver = true).mayLowerTo(0L))
    }

    @Test
    fun aSeekThatFailsReleasesNothing() {
        listOf(1_200_000L, HOUR + 11_000L, 7_000_000L).forEach { targetMs ->
            val release = resumed()
            release.viewerSeeks(targetMs)
            release.plays(0L, 60_000L)
            assertFalse(release.mayLower, "$targetMs")
        }
        // It was there already when the film fell back.
        val release = resumed()
        release.viewerSeeks(1_200_000L)
        release.plays(1_200_000L, 1_000L)
        release.answer(0L, isPlaying = false)
        assertFalse(release.mayLower)
        // The app brings it back to the target.
        release.answer(1_201_000L, isPlaying = false)
        assertTrue(release.mayLower)
    }

    @Test
    fun aSeekInASourceThatCannotSeekIsForgotten() {
        val release = resumed()
        release.viewerSeeks(0L)
        release.plays(HOUR + 1_000L, 20_000L)
        release.plays(0L, 1_000L)
        assertFalse(release.mayLower)
    }

    @Test
    fun aShortSkipAfterAFailedResumeReleasesNothing() {
        listOf(10_000L, -10_000L).forEach { offsetMs ->
            val release = notResumed()
            release.plays(5_000L, 15_000L)
            release.viewerSeeksBy(offsetMs)
            release.plays(20_000L + offsetMs, 9_000L)
            assertFalse(release.mayLower, "$offsetMs")
        }
        // A place far from there is a choice.
        val release = notResumed()
        release.viewerSeeks(1_200_000L)
        release.plays(5_000L, 1_000L)
        assertFalse(release.mayLower)
        release.answer(1_200_000L, isPlaying = true)
        assertTrue(release.mayLower)
    }

    @Test
    fun severalSkipsInARowAreOne() {
        val release = resumed()
        repeat(4) { release.viewerSeeksBy(-10_000L) }
        val targetMs = HOUR + 1_000L - 40_000L
        // It passes the place of the second one first.
        release.answer(targetMs + 20_000L, isPlaying = true)
        release.answer(targetMs, isPlaying = true)
        assertTrue(release.mayLower)
        // Forwards and back again, both faster than the film.
        release.viewerSeeksBy(10_000L)
        release.viewerSeeksBy(-10_000L)
        listOf(targetMs, targetMs + 10_000L, targetMs).forEach { release.answer(it, isPlaying = true) }
        assertTrue(release.mayLower)
    }

    @Test
    fun skipsForwardsAndBackPassPlacesFarFromTheLastTarget() {
        val release = resumed()
        val startMs = HOUR + 1_000L
        repeat(3) { release.viewerSeeksBy(30_000L) }
        repeat(3) { release.viewerSeeksBy(-30_000L) }
        // The last target is where the film still is, so it has landed before it moves.
        listOf(0L, 90_000L, 60_000L, 30_000L, 0L).forEach { offsetMs ->
            release.answer(startMs + offsetMs, isPlaying = true)
            assertTrue(release.mayLower, "$offsetMs")
        }
    }

    @Test
    fun afterTheLandingAJumpBackElsewhereIsNotTheViewers() {
        listOf(1_165_000L, 1_235_000L, 2_400_000L).forEach { placeMs ->
            val release = resumed()
            release.viewerSeeks(1_200_000L)
            release.plays(1_200_000L, 1_000L)
            assertTrue(release.mayLower)
            // The app goes on to a later place, and the film falls back from there.
            release.answer(HOUR, isPlaying = true)
            assertTrue(release.mayLower)
            release.answer(placeMs, isPlaying = true)
            assertFalse(release.mayLower, "$placeMs")
        }
        // Beside the target it is still the viewer's.
        val release = resumed()
        release.viewerSeeks(1_200_000L)
        release.plays(1_200_000L, 1_000L)
        release.answer(1_240_000L, isPlaying = true)
        release.answer(1_225_000L, isPlaying = true)
        assertTrue(release.mayLower)
    }

    @Test
    fun aKeyFrameFurtherOffCountsOnceTheFilmStaysThere() {
        val release = resumed()
        release.viewerSeeks(1_200_000L)
        release.answer(1_180_000L, isPlaying = false)
        assertFalse(release.mayLower)
        release.stays(1_180_000L)
        assertTrue(release.mayLower)
        val tooFar = resumed()
        tooFar.viewerSeeks(1_200_000L)
        tooFar.stays(1_100_000L)
        assertFalse(tooFar.mayLower)
    }

    @Test
    fun theStartCanBeWhereTheViewerWantsToBe() {
        val release = resumed()
        release.viewerSeeks(0L)
        release.answer(0L, isPlaying = false)
        assertTrue(release.mayLower)
    }

    @Test
    fun aShortSeekWhilePausedExcusesNothingLater() {
        val release = resumed()
        release.viewerSeeks(HOUR - 2_000L)
        repeat(200) { release.answer(HOUR - 2_000L, isPlaying = false) }
        assertTrue(release.mayLower)
        release.answer(0L, isPlaying = false)
        assertFalse(release.mayLower)
        release.plays(0L, 60_000L)
        assertFalse(release.mayLower)
    }

    @Test
    fun startOverCountsForItsTitleFromTheStart() {
        assertTrue(PlayerPlaceRelease(isStartOver = true).mayLower)
        PlayerStartOver.choose("tt1", 1, 2)
        // The first source failed, so the next one starts at zero too.
        repeat(2) { assertTrue(PlayerStartOver.isFor("tt1", 1, 2, startsAtZero = true)) }
        assertFalse(PlayerStartOver.isFor("tt1", 1, 2, startsAtZero = false))
        assertFalse(PlayerStartOver.isFor("tt1", 1, 2, startsAtZero = true))
        PlayerStartOver.choose("tt1", 1, 2)
        // It has played, and a later playback begins at zero by itself.
        val release = PlayerPlaceRelease(PlayerStartOver.isFor("tt1", 1, 2, startsAtZero = true))
        release.answer(0L, isPlaying = true)
        assertFalse(release.hasJustStartedOver())
        release.answer(250L, isPlaying = true)
        assertEquals(listOf(true, false), List(2) { release.hasJustStartedOver() })
        assertTrue(release.mayLower)
        PlayerStartOver.used()
        assertFalse(PlayerStartOver.isFor("tt1", 1, 2, startsAtZero = true))
        assertFalse(PlayerPlaceRelease().apply { plays(0L, 1_000L) }.hasJustStartedOver())
        PlayerStartOver.choose("tt1", 1, 2)
        assertEquals(listOf(false, false), listOf(3, 2).map { PlayerStartOver.isFor("tt1", 1, it, startsAtZero = true) })
    }

    private companion object {
        const val HOUR = 3_600_000L
    }
}
