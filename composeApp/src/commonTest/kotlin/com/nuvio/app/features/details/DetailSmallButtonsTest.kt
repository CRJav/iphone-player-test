package com.nuvio.app.features.details

import com.nuvio.app.features.details.components.DetailSmallButton
import com.nuvio.app.features.details.components.detailSmallButtons
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DetailSmallButtonsTest {

    @Test
    fun `all buttons come in their fixed order`() {
        assertEquals(
            listOf(
                DetailSmallButton.START_OVER,
                DetailSmallButton.WATCHED,
                DetailSmallButton.SAVE,
                DetailSmallButton.DOWNLOAD,
                DetailSmallButton.SHUFFLE,
                DetailSmallButton.CALENDAR_BELL,
            ),
            detailSmallButtons(canStartOver = true, canDownload = true, canShuffle = true, hasCalendarBell = true),
        )
    }

    @Test
    fun `watched and save are always there`() {
        assertEquals(
            listOf(DetailSmallButton.WATCHED, DetailSmallButton.SAVE),
            detailSmallButtons(canStartOver = false, canDownload = false, canShuffle = false, hasCalendarBell = false),
        )
    }

    @Test
    fun `a film can start over only with unfinished progress`() {
        assertTrue(resumes(isSeriesLike = false, hasUnfinishedMovieProgress = true))
        assertFalse(resumes(isSeriesLike = false, hasUnfinishedMovieProgress = false))
    }

    @Test
    fun `a series can start over only when its episode is resumed`() {
        assertTrue(resumes(isSeriesLike = true, seriesAction = episode(resumePositionMs = 60_000L)))
        assertFalse(resumes(isSeriesLike = true, seriesAction = episode(resumePositionMs = null)))
        assertFalse(resumes(isSeriesLike = true, seriesAction = null, hasUnfinishedMovieProgress = true))
    }

    @Test
    fun `an empty shuffle selection has nothing to start over`() {
        assertFalse(resumes(shufflePoolEmpty = true, isSeriesLike = false, hasUnfinishedMovieProgress = true))
    }

    private fun resumes(
        shufflePoolEmpty: Boolean = false,
        isSeriesLike: Boolean,
        seriesAction: SeriesPrimaryAction? = null,
        hasUnfinishedMovieProgress: Boolean = false,
    ): Boolean = primaryActionResumes(shufflePoolEmpty, isSeriesLike, seriesAction, hasUnfinishedMovieProgress)

    private fun episode(resumePositionMs: Long?) = SeriesPrimaryAction(
        label = "",
        videoId = "show:1:2",
        seasonNumber = 1,
        episodeNumber = 2,
        episodeTitle = null,
        episodeThumbnail = null,
        resumePositionMs = resumePositionMs,
    )
}
