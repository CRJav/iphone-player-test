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

    @Test
    fun theViewersSeekReleasesAtOnceAndOnlyForItsOwnJump() {
        val release = PlayerPlaceRelease()
        release.plays(3_600_000L, 1_000L)
        release.viewerSeeks()
        assertTrue(release.mayLower)
        release.plays(60_000L, 1_000L)
        assertTrue(release.mayLower)
        release.plays(0L, 1_000L)
        assertFalse(release.mayLower)

        // A seek too short to be a jump doesn't excuse one that comes later.
        release.viewerSeeks()
        release.plays(3_000L, 20_000L)
        assertTrue(release.mayLower)
        release.plays(0L, 1_000L)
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
        assertEquals(listOf(false, false), listOf(3, 2).map { PlayerStartOver.isFor("tt1", 1, it, startsAtZero = true) })
    }
}
