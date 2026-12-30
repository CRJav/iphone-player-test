package com.nuvio.app.features.livetv.data

import com.nuvio.app.features.livetv.record.LiveTvRecording
import com.nuvio.app.features.livetv.record.RecordingStatus
import com.nuvio.app.features.livetv.sports.SCORES_AFTER_VIDEO_MS
import com.nuvio.app.features.livetv.sports.sportsScoresResumed
import com.nuvio.app.features.player.PlayerKind
import com.nuvio.app.features.player.delaysScores
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Score Delay and live video: scores that come back after a gap show at once only when none is open or was a moment ago. */
class LastClosedTest {
    private val minute = 60_000L
    private val hour = 60 * minute
    private val start = 1_798_308_000_000L

    /** As the repository asks, for scores that are hours old. */
    private fun LiveVideo.showsAtOnce(now: Long, inWindow: Boolean = false) =
        sportsScoresResumed(now - 9 * hour, now, playing = openOrClosedWithin(SCORES_AFTER_VIDEO_MS, now, inWindow))

    /** As [VideoPlaying] does with what the player says of itself. */
    private fun LiveVideo.open(kind: PlayerKind?, finished: Boolean = false) { if (delaysScores(kind, finished)) opened() }
    private fun LiveVideo.close(kind: PlayerKind?, now: Long, finished: Boolean = false) { if (delaysScores(kind, finished)) closed(now) }

    private fun closed(kind: PlayerKind?, finished: Boolean = false) = LiveVideo().apply {
        open(kind, finished)
        close(kind, start, finished)
    }

    @Test
    fun theDelayGoesOnForFiveMinutesAfterALiveChannel() {
        assertFalse(closed(PlayerKind.LIVE).showsAtOnce(start))
        assertFalse(closed(PlayerKind.LIVE).showsAtOnce(start + 4 * minute))
        assertFalse(closed(PlayerKind.LIVE).showsAtOnce(start + 5 * minute - 1))
        assertFalse(closed(PlayerKind.LIVE).showsAtOnce(start + 5 * minute))
        assertTrue(closed(PlayerKind.LIVE).showsAtOnce(start + 5 * minute + 1))
        assertTrue(closed(PlayerKind.LIVE).showsAtOnce(start + 6 * minute))
    }

    @Test
    fun aFilmNeverHoldsThemBack() {
        val video = LiveVideo()
        video.open(PlayerKind.FILM_OR_EPISODE)
        assertTrue(video.showsAtOnce(start))
        video.close(PlayerKind.FILM_OR_EPISODE, start)
        assertTrue(video.showsAtOnce(start))
        // Nor a clip or a finished recording.
        assertTrue(closed(PlayerKind.OTHER, finished = true).showsAtOnce(start))
    }

    @Test
    fun aFilmAfterALiveChannelDoesNotEndTheFiveMinutes() {
        val video = closed(PlayerKind.LIVE)
        video.open(PlayerKind.FILM_OR_EPISODE)
        assertFalse(video.showsAtOnce(start + minute))
        video.close(PlayerKind.FILM_OR_EPISODE, start + 2 * minute)
        assertFalse(video.showsAtOnce(start + 3 * minute))
        // They count from the channel, not from the film.
        assertTrue(video.showsAtOnce(start + 6 * minute))
    }

    @Test
    fun aFilmThatClosesLeavesAnOpenChannelOpen() {
        val video = LiveVideo()
        video.open(PlayerKind.LIVE)
        video.open(PlayerKind.FILM_OR_EPISODE)
        video.close(PlayerKind.FILM_OR_EPISODE, start)
        assertFalse(video.showsAtOnce(start + hour))
        video.close(PlayerKind.LIVE, start + hour)
        assertTrue(video.showsAtOnce(start + hour + 6 * minute))
    }

    @Test
    fun oneOfTwoLivePlayersIsStillOpen() {
        val video = LiveVideo()
        video.open(PlayerKind.LIVE)
        video.open(PlayerKind.LIVE)
        video.close(PlayerKind.LIVE, start)
        assertFalse(video.showsAtOnce(start + hour))
    }

    @Test
    fun whatIsNotKnownCountsAsLive() {
        assertFalse(closed(null).showsAtOnce(start + 4 * minute))
        // Catch-up, or a recording that still runs.
        assertFalse(closed(PlayerKind.OTHER).showsAtOnce(start + 4 * minute))
    }

    @Test
    fun onlyAFinishedRecordingFromTheNetworkFolderLeavesTheScoresAlone() {
        fun recording(id: String, status: RecordingStatus) = LiveTvRecording(
            id = id, channelKey = "c", channelName = "Channel", channelLogo = null, title = "Game",
            startedAtMs = start, stopAtMs = start + hour, status = status, dir = "net:$id",
        )
        val listed = listOf(
            recording("done", RecordingStatus.DONE), recording("running", RecordingStatus.RECORDING),
            recording("failed", RecordingStatus.FAILED),
        )
        // As the app opens a recording.
        fun holdsBack(videoId: String?) = delaysScores(
            providerAddonId = "livetv-recording", sourceUrl = "http://127.0.0.1/index.m3u8", contentType = "livetv",
            parentMetaType = "livetv", videoId = videoId, onNetwork = listed,
        )
        assertFalse(holdsBack("recording:done"))
        assertTrue(holdsBack("recording:running"))
        assertTrue(holdsBack("recording:failed"))
        assertTrue(holdsBack("recording:gone"))
        // Not a recording's id, whatever it is called.
        assertTrue(holdsBack("done"))
        assertTrue(holdsBack(null))
    }

    @Test
    fun aLiveChannelInTheSmallWindowHoldsThemBack() {
        // The full screen player closed long ago.
        val video = closed(PlayerKind.LIVE)
        assertFalse(video.showsAtOnce(start + hour, inWindow = true))
        video.windowClosed(start + hour)
        assertFalse(video.showsAtOnce(start + hour + 4 * minute))
        assertTrue(video.showsAtOnce(start + hour + 6 * minute))
    }

    @Test
    fun neverOpenedLeavesTheScoresAlone() {
        assertTrue(LiveVideo().showsAtOnce(start))
    }

    @Test
    fun aClockSetBackHoldsThemBackForFiveMinutesMore() {
        val video = closed(PlayerKind.LIVE)
        val back = start - 3 * hour
        assertFalse(video.showsAtOnce(back))
        assertFalse(video.showsAtOnce(back + 5 * minute))
        // Not for the three hours until the old time comes round again.
        assertTrue(video.showsAtOnce(back + 5 * minute + 1))
    }
}
