package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlayerLoadingProgressTest {
    private val opening = PlayerPlaybackSnapshot(isLoading = true, isOpening = true)
    private val buffering = PlayerPlaybackSnapshot(isLoading = true, isOpening = false)
    private val playing = PlayerPlaybackSnapshot(isLoading = false, isOpening = false)

    private fun walk(vararg steps: PlayerLoadingStep): Float =
        steps.fold(0f) { reached, step -> nextLoadingProgress(reached, step) }

    @Test
    fun theStepsGoUpInTheirOrder() {
        val values = PlayerLoadingStep.entries.map { it.progress }
        assertEquals(values.sorted().distinct(), values)
        assertEquals(1f, values.last())
    }

    @Test
    fun thePlayerFollowsItsStartUp() {
        assertEquals(PlayerLoadingStep.SourceFound, playerLoadingStep(false, false, opening))
        assertEquals(PlayerLoadingStep.PlayerCreated, playerLoadingStep(true, false, opening))
        assertEquals(PlayerLoadingStep.SourceOpened, playerLoadingStep(true, false, buffering))
        assertEquals(PlayerLoadingStep.Picture, playerLoadingStep(true, true, playing))
    }

    @Test
    fun aFailedStartIsNoPicture() {
        assertNull(playerLoadingStep(false, true, PlayerPlaybackSnapshot()))
        assertNull(playerLoadingStep(true, true, buffering))
    }

    @Test
    fun thePlayerNeverStartsBelowTheScreenBeforeIt() {
        val before = walk(PlayerLoadingStep.Searching, PlayerLoadingStep.SourceFound)
        val lowest = listOf(false, true).flatMap { ready ->
            listOf(opening, buffering).map { nextLoadingProgress(0f, playerLoadingStep(ready, false, it)!!) }
        }.min()
        assertTrue(lowest >= before)
    }

    @Test
    fun anotherSourceKeepsTheBarWhereItWas() {
        val reached = walk(PlayerLoadingStep.SourceFound, PlayerLoadingStep.PlayerCreated, PlayerLoadingStep.SourceOpened)
        assertEquals(reached, nextLoadingProgress(reached, PlayerLoadingStep.SourceFound))
        assertEquals(reached, nextLoadingProgress(reached, PlayerLoadingStep.PlayerCreated))
    }

    @Test
    fun onlyThePictureFillsTheBar() {
        for (step in PlayerLoadingStep.entries.filter { it != PlayerLoadingStep.Picture }) {
            assertTrue(nextLoadingProgress(0.99f, step, torrent = 5f) < 1f, "$step")
        }
        assertEquals(1f, nextLoadingProgress(0.25f, PlayerLoadingStep.Picture))
    }

    @Test
    fun theLoadAfterThePictureStartsOver() {
        assertEquals(PlayerLoadingStep.SourceFound.progress, nextLoadingProgress(1f, PlayerLoadingStep.SourceFound))
    }

    @Test
    fun aTorrentMovesTheBarBetweenTheSteps() {
        val half = nextLoadingProgress(0.25f, PlayerLoadingStep.SourceFound, torrent = 0.5f)
        assertEquals(0.625f, half, 0.001f)
        assertEquals(half, nextLoadingProgress(half, PlayerLoadingStep.PlayerCreated, torrent = 0.1f))
        assertEquals(0.25f, nextLoadingProgress(0f, PlayerLoadingStep.SourceFound, torrent = 0f))
    }
}
