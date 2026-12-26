package com.nuvio.app.features.player

import com.nuvio.app.features.livetv.player.LiveTvPlayback
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlayerSeamTest {

    @Test
    fun onlyAContinuousChannelIsLive() {
        assertEquals(PlayerKind.LIVE, playerKindOf(true, true, "livetv", "livetv"))
        // Catch-up and sports clips, then a recording (its provider id is not Live TV's).
        assertEquals(PlayerKind.OTHER, playerKindOf(false, true, "livetv", "livetv"))
        assertEquals(PlayerKind.OTHER, playerKindOf(false, false, "livetv", "livetv"))
        assertEquals(PlayerKind.OTHER, playerKindOf(false, false, null, "tv"))
        assertEquals(PlayerKind.FILM_OR_EPISODE, playerKindOf(false, false, "movie", "movie"))
        assertEquals(PlayerKind.FILM_OR_EPISODE, playerKindOf(false, false, null, "series"))
    }

    @Test
    fun firstTrueReasonWins() {
        assertNull(firstBusy(PlayerBusy.entries.associateWith { false }))
        assertEquals(PlayerBusy.PAUSED, firstBusy(mapOf(PlayerBusy.CONTROLS_VISIBLE to true, PlayerBusy.PAUSED to true)))
        assertEquals(PlayerBusy.APP_IN_BACKGROUND, firstBusy(PlayerBusy.entries.associateWith { true }))
    }

    @Test
    fun aFilmIsKeptThroughSeveralCards() {
        val film = PlayingBefore.Film(launch(), paused = true)
        assertEquals(film, beforeAfterCard(film, null))
        assertNull(beforeAfterCard(null, null))
    }

    @Test
    fun connectionLimitOnlyWhenTheCodeSaysSo() {
        assertEquals(true, LiveTvPlayback.connectionLimit("[ffmpeg] http: HTTP error 458 "))
        assertEquals(true, LiveTvPlayback.connectionLimit("HTTP error 429 Too Many Requests"))
        assertEquals(false, LiveTvPlayback.connectionLimit("HTTP error 404 Not Found"))
        assertNull(LiveTvPlayback.connectionLimit("HTTP error 403 Forbidden"))
        assertNull(LiveTvPlayback.connectionLimit("[mpv] loading failed"))
        assertNull(LiveTvPlayback.connectionLimit(null))
    }

    private fun launch() = PlayerLaunch(
        profileId = 1,
        title = "Title",
        sourceUrl = "https://example.com/video.mp4",
        streamTitle = "Source",
        providerName = "Provider",
        parentMetaId = "tt1234567",
        parentMetaType = "movie",
        initialPositionMs = 90_000L,
    )
}
