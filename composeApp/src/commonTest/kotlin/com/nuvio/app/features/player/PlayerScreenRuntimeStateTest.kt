package com.nuvio.app.features.player

import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.Modifier
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.player.skip.NextEpisodeInfo
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.StreamsUiState
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PlayerScreenRuntimeStateTest {

    @AfterTest
    fun tearDown() {
        WatchProgressRepository.clearLocalState()
    }

    @Test
    fun controlsStartHidden() {
        assertFalse(PlayerScreenRuntime(testPlayerScreenArgs()).controlsVisible)
    }

    @Test
    fun subtitleAppearanceUpdatesWithoutAPlaybackSnapshot() {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs())
        val visibleStyle = derivedStateOf { runtime.subtitleStyle }
        assertEquals(SubtitleAppearance(), visibleStyle.value.appearance)
        val style = runtime.subtitleStyle.copy(appearance = SubtitleAppearance(fontId = "serif", shadowEnabled = true))
        runtime.playerSettingsUiState = runtime.playerSettingsUiState.copy(subtitleStyle = style)
        assertEquals(style, visibleStyle.value)
    }

    @Test
    fun endedSnapshotRetainsDurationOnlyForTheSamePlayback() {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs())
        runtime.updatePlaybackSnapshot(PlayerPlaybackSnapshot(durationMs = 30_000L))
        runtime.updatePlaybackSnapshot(PlayerPlaybackSnapshot(isLoading = false, isEnded = true))
        assertEquals(30_000L, runtime.playbackSnapshot.durationMs)
        assertFalse(runtime.isAtNextEpisodeThreshold())

        runtime.activeSourceUrl = "https://example.com/another.mp4"
        runtime.updatePlaybackSnapshot(PlayerPlaybackSnapshot())
        assertEquals(0L, runtime.playbackSnapshot.durationMs)

        runtime.updatePlaybackSnapshot(PlayerPlaybackSnapshot(durationMs = 121_000L))
        runtime.updatePlaybackSnapshot(PlayerPlaybackSnapshot(isLoading = false, isEnded = true))
        assertTrue(runtime.isAtNextEpisodeThreshold())
    }

    @Test
    fun shortErrorClipsDoNotStartOrCompleteScrobbling() = runTest {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs()).apply { scope = backgroundScope }
        runtime.updatePlaybackSnapshot(PlayerPlaybackSnapshot(
            isLoading = false, isPlaying = true, positionMs = 29_000L, durationMs = 30_000L,
        ))
        runtime.emitTrackingScrobbleStart()
        assertFalse(runtime.hasRequestedScrobbleStartForCurrentItem)
        runtime.emitStopScrobbleForCurrentProgress()
        assertFalse(runtime.hasSentCompletionScrobbleForCurrentItem)

        runtime.hasRequestedScrobbleStartForCurrentItem = true
        runtime.scrobbleStartRequestGeneration = 1L
        runtime.emitTrackingScrobblePause()
        runtime.emitTrackingScrobbleStop()
        assertEquals(1L, runtime.scrobbleStartRequestGeneration)
    }

    @Test
    fun bufferedScrubKeepsReleasedPositionUntilThePlayerAcknowledgesIt() {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs())
        val buffering = PlayerPlaybackSnapshot(isLoading = true, positionMs = 30_000L, durationMs = 120_000L)
        runtime.playbackSnapshot = buffering
        runtime.isScrubbingTimeline = true
        runtime.scrubbingPositionMs = 80_000L

        runtime.finishTimelineScrub(80_000L)
        assertFalse(runtime.isScrubbingTimeline)
        assertEquals(80_000L, runtime.scrubbingPositionMs)
        runtime.updatePlaybackSnapshot(buffering)
        assertEquals(80_000L, runtime.scrubbingPositionMs)
        runtime.updatePlaybackSnapshot(buffering.copy(positionMs = 30_250L))
        assertEquals(80_000L, runtime.scrubbingPositionMs)

        runtime.updatePlaybackSnapshot(buffering.copy(positionMs = 80_000L))
        assertNull(runtime.scrubbingPositionMs)
        assertEquals(80_000L, runtime.playbackSnapshot.positionMs)
    }

    @Test
    fun backwardScrubAlsoKeepsTheTargetDuringBuffering() {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs())
        val buffering = PlayerPlaybackSnapshot(isLoading = true, positionMs = 90_000L, durationMs = 120_000L)
        runtime.playbackSnapshot = buffering

        runtime.finishTimelineScrub(20_000L)
        runtime.updatePlaybackSnapshot(buffering)
        assertEquals(20_000L, runtime.scrubbingPositionMs)

        runtime.updatePlaybackSnapshot(buffering.copy(positionMs = 20_100L))
        assertNull(runtime.scrubbingPositionMs)
    }

    @Test
    fun bufferingEndReleasesThePreviewEvenWhenThePlayerLandsOnAnotherKeyframe() {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs())
        runtime.playbackSnapshot = PlayerPlaybackSnapshot(isLoading = true, positionMs = 30_000L)
        runtime.finishTimelineScrub(80_000L)

        runtime.updatePlaybackSnapshot(PlayerPlaybackSnapshot(isLoading = false, positionMs = 78_000L))

        assertNull(runtime.scrubbingPositionMs)
        assertEquals(78_000L, runtime.playbackSnapshot.positionMs)
    }

    @Test
    fun activePlaybackKeepsItsExistingScrubReleaseBehavior() {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs())
        runtime.playbackSnapshot = PlayerPlaybackSnapshot(isLoading = false, isPlaying = true, positionMs = 30_000L)
        runtime.isScrubbingTimeline = true
        runtime.scrubbingPositionMs = 80_000L

        runtime.finishTimelineScrub(80_000L)

        assertFalse(runtime.isScrubbingTimeline)
        assertNull(runtime.scrubbingPositionMs)
        assertEquals(30_000L to 80_000L, runtime.lastManualSkipSeekPositions)
    }

    @Test
    fun oldSeekUpdatesDoNotOverrideANewerScrub() {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs())
        runtime.playbackSnapshot = PlayerPlaybackSnapshot(isLoading = true, positionMs = 30_000L)
        runtime.finishTimelineScrub(80_000L)
        runtime.isScrubbingTimeline = true
        runtime.scrubbingPositionMs = 100_000L

        runtime.updatePlaybackSnapshot(PlayerPlaybackSnapshot(isLoading = false, positionMs = 80_000L))

        assertTrue(runtime.isScrubbingTimeline)
        assertEquals(100_000L, runtime.scrubbingPositionMs)
    }

    @Test
    fun tappingNextEpisodeDuringSearchKeepsTheCurrentJob() {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs())
        val job = Job()
        runtime.nextEpisodeAutoPlayJob = job
        runtime.nextEpisodeAutoPlaySearching = true

        runtime.playNextEpisode()

        assertSame(job, runtime.nextEpisodeAutoPlayJob)
        assertTrue(job.isActive)
        job.cancel()
    }

    @Test
    fun tappingNextEpisodeDuringCountdownKeepsTheCurrentJob() {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs())
        val job = Job()
        runtime.nextEpisodeAutoPlayJob = job
        runtime.nextEpisodeAutoPlayCountdown = 2

        runtime.playNextEpisode()

        assertSame(job, runtime.nextEpisodeAutoPlayJob)
        assertTrue(job.isActive)
        job.cancel()
    }

    /** The card is up and the app opens the next episode by itself; then the viewer pauses. */
    private fun runtimeWithNextEpisodeOnItsWay(job: Job, hasAired: Boolean = true) =
        PlayerScreenRuntime(testPlayerScreenArgs()).apply {
            nextEpisodeInfo = NextEpisodeInfo(
                videoId = "next",
                season = 1,
                episode = 2,
                title = "Next",
                thumbnail = null,
                overview = null,
                released = null,
                hasAired = hasAired,
                isWatched = false,
                unairedMessage = null,
            )
            showNextEpisodeCard = true
            nextEpisodeAutoPlayJob = job
            nextEpisodeAutoPlayAutomatic = true
            viewerPaused = true
        }

    private fun assertTapOpensTheEpisode(runtime: PlayerScreenRuntime, job: Job) {
        val key = runtime.activePlaybackKey
        // Not at the end of the episode (any more): by itself the next one would not open.
        assertFalse(runtime.stillWantsNextEpisode(key, "next", automatic = true))

        runtime.playNextEpisode()

        // No second search: the job that ran goes on.
        assertSame(job, runtime.nextEpisodeAutoPlayJob)
        assertTrue(job.isActive)
        runtime.nextEpisodeCardDismissed = true
        assertTrue(runtime.stillWantsNextEpisode(key, "next", automatic = true))
        assertFalse(runtime.stillWantsNextEpisode(key, "another", automatic = true))
        runtime.sleepAtItemEnd()
        assertSame(job, runtime.nextEpisodeAutoPlayJob)
        assertTrue(job.isActive)

        // What the job does when it opens the episode.
        runtime.opensAnother(automatic = runtime.opensNextByItself(automatic = true))
        assertFalse(runtime.viewerPaused)
    }

    @Test
    fun aTapDuringTheSearchAfterAPauseOpensTheEpisode() {
        val job = Job()
        val runtime = runtimeWithNextEpisodeOnItsWay(job)
        runtime.nextEpisodeAutoPlaySearching = true
        assertTapOpensTheEpisode(runtime, job)
        job.cancel()
    }

    @Test
    fun aTapDuringTheCountdownAfterAPauseOpensTheEpisode() {
        val job = Job()
        val runtime = runtimeWithNextEpisodeOnItsWay(job)
        runtime.nextEpisodeAutoPlayCountdown = 2
        assertTapOpensTheEpisode(runtime, job)
        job.cancel()
    }

    @Test
    fun withoutATapOrWithAnEpisodeNotOutYetThePauseStays() {
        val job = Job()
        val untouched = runtimeWithNextEpisodeOnItsWay(job)
        untouched.nextEpisodeAutoPlaySearching = true
        untouched.playNextEpisode(automatic = true)
        assertTrue(untouched.nextEpisodeAutoPlayAutomatic)
        untouched.opensAnother(automatic = untouched.opensNextByItself(automatic = true))
        assertTrue(untouched.viewerPaused)

        val notOut = runtimeWithNextEpisodeOnItsWay(job, hasAired = false)
        notOut.nextEpisodeAutoPlaySearching = true
        notOut.playNextEpisode()
        assertTrue(notOut.nextEpisodeAutoPlayAutomatic)
        assertTrue(notOut.opensNextByItself(automatic = true))
        job.cancel()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun theNextEpisodeStaysOnItsWayWhileItsSourceIsPrepared() = runTest {
        val search = Job()
        val runtime = runtimeWithNextEpisodeOnItsWay(search).apply { scope = backgroundScope }
        val episode = MetaVideo(id = "next", title = "Next", season = 1, episode = 2)
        val stream = StreamItem(url = "https://example.com/next.mp4", addonName = "Addon", addonId = "addon")
        val ready = CompletableDeferred<Unit>()
        runtime.launchPreparation(nextEpisode = true) {
            ready.await()
            runtime.switchToEpisodeStream(stream, episode, isAutoPlay = true, autoSelection = PlayerSourceFallbackTried.None)
        }
        runCurrent()
        assertTrue(runtime.isNextEpisodeOnItsWay)
        // The old episode ends: no second search. A tap makes it the viewer's choice.
        runtime.playNextEpisode(automatic = true)
        assertSame(search, runtime.nextEpisodeAutoPlayJob)
        runtime.playNextEpisode()
        assertSame(search, runtime.nextEpisodeAutoPlayJob)
        assertFalse(runtime.nextEpisodeAutoPlayAutomatic)

        ready.complete(Unit)
        runCurrent()
        assertEquals("https://example.com/next.mp4", runtime.activeSourceUrl)
        assertFalse(runtime.isNextEpisodeOnItsWay)
        assertFalse(runtime.viewerPaused)
        search.cancel()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aPreparationThatFailsIsCancelledOrNeverEndsIsNotOnItsWayForGood() = runTest {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs()).apply { scope = backgroundScope }
        // Failed: the message has been shown.
        runtime.launchPreparation(nextEpisode = true) {}
        runCurrent()
        assertFalse(runtime.isNextEpisodeOnItsWay)

        val dismissed = runtime.launchPreparation(nextEpisode = true) { awaitCancellation() }
        runtime.cancelNextEpisodeAutoPlay()
        assertTrue(dismissed.isCancelled)
        assertFalse(runtime.isNextEpisodeOnItsWay)

        // The viewer picks another one in the list. The end of the first doesn't end what came after it.
        val replaced = runtime.launchPreparation(nextEpisode = true) { awaitCancellation() }
        val episode = MetaVideo(id = "tt1234567:1:3", title = "Episode 3", season = 1, episode = 3)
        runtime.switchToEpisodeStream(StreamItem(url = "https://example.com/3.mp4", addonName = "Addon", addonId = "addon"), episode)
        assertTrue(replaced.isCancelled)
        val never = runtime.launchPreparation(nextEpisode = true) { awaitCancellation() }
        runCurrent()
        assertSame(never, runtime.nextEpisodePreparation)

        advanceTimeBy(NEXT_EPISODE_PREPARATION_LIMIT_MS + 1L)
        assertTrue(never.isCancelled)
        assertFalse(runtime.isNextEpisodeOnItsWay)

        // Another source for the film on screen is none.
        val other = runtime.launchPreparation(nextEpisode = false) { awaitCancellation() }
        assertFalse(runtime.isNextEpisodeOnItsWay)
        other.cancel()
    }

    @Test
    fun parentalGuideDoesNotRevealPlaybackControls() {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs())
        runtime.parentalWarnings = listOf(ParentalWarning(label = "Violence", severity = "Mild"))

        runtime.tryShowParentalGuide()

        assertTrue(runtime.showParentalGuide)
        assertFalse(runtime.controlsVisible)
    }

    @Test
    fun sourceFilterUpdatesInvalidateUiWithoutPlaybackUpdates() {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs())
        val selectedFilter = derivedStateOf { runtime.sourceStreamsState.selectedFilter }

        assertNull(selectedFilter.value)

        runtime.sourceStreamsState = StreamsUiState(selectedFilter = "addon-id")

        assertEquals("addon-id", selectedFilter.value)
    }

    @Test
    fun addonSubtitleUpdatesInvalidateUiWithoutPlaybackUpdates() {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs())
        val visible = derivedStateOf { runtime.addonSubtitles.map { it.id } to runtime.isLoadingAddonSubtitles }

        assertEquals(emptyList<String>() to false, visible.value)

        runtime.isLoadingAddonSubtitles = true
        runtime.addonSubtitles = listOf(AddonSubtitle(id = "ro", url = "https://example.com/ro.srt", language = "ro", display = "Romanian"))

        assertEquals(listOf("ro") to true, visible.value)
    }

    @Test
    fun episodeFilterUpdatesInvalidateUiWithoutPlaybackUpdates() {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs())
        val selectedFilter = derivedStateOf { runtime.episodeStreamsRepoState.selectedFilter }

        assertNull(selectedFilter.value)

        runtime.episodeStreamsRepoState = StreamsUiState(selectedFilter = "addon-id")

        assertEquals("addon-id", selectedFilter.value)
    }

    @Test
    fun restoredLaunchResumesFromTheCurrentPosition() {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs().copy(initialPositionMs = 351_000L))

        assertEquals(351_000L, runtime.currentLaunch(testPlayerLaunch()).initialPositionMs)

        runtime.initialSeekApplied = true
        runtime.updatePlaybackSnapshot(
            PlayerPlaybackSnapshot(isPlaying = true, positionMs = 442_000L, durationMs = 1_200_000L),
        )

        assertEquals(442_000L, runtime.currentLaunch(testPlayerLaunch()).initialPositionMs)
    }

    @Test
    fun restoredLaunchFollowsTheActiveEpisode() {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs())
        runtime.updatePlaybackSnapshot(
            PlayerPlaybackSnapshot(isPlaying = true, positionMs = 442_000L, durationMs = 1_200_000L),
        )
        runtime.activeSourceUrl = "https://example.com/episode-2.mp4"
        runtime.activeVideoId = "tt1234567:1:2"
        runtime.activeSeasonNumber = 1
        runtime.activeEpisodeNumber = 2
        runtime.activeInitialPositionMs = 60_000L

        val launch = runtime.currentLaunch(testPlayerLaunch())

        assertEquals("https://example.com/episode-2.mp4", launch.sourceUrl)
        assertEquals("tt1234567:1:2", launch.videoId)
        assertEquals(1, launch.seasonNumber)
        assertEquals(2, launch.episodeNumber)
        assertEquals(60_000L, launch.initialPositionMs)
    }

    @Test
    fun seekScrobbleUpdate_requiresActiveIncompletePlayback() {
        assertTrue(
            shouldUpdateTrackingScrobbleAfterSeek(
                hasActiveScrobble = true,
                progressPercent = 50f,
            ),
        )
        assertFalse(
            shouldUpdateTrackingScrobbleAfterSeek(
                hasActiveScrobble = false,
                progressPercent = 50f,
            ),
        )
        assertFalse(
            shouldUpdateTrackingScrobbleAfterSeek(
                hasActiveScrobble = true,
                progressPercent = 80f,
            ),
        )
    }

    @Test
    fun stopScrobble_closesActiveSessionBelowOnePercent() {
        assertTrue(
            shouldSendStopScrobble(
                hasActiveScrobble = true,
                progressPercent = 0f,
            ),
        )
        assertTrue(
            shouldSendStopScrobble(
                hasActiveScrobble = true,
                progressPercent = 0.5f,
            ),
        )
    }

    @Test
    fun stopScrobble_skipsEarlyProgressWithoutActiveSession() {
        assertFalse(
            shouldSendStopScrobble(
                hasActiveScrobble = false,
                progressPercent = 0.5f,
            ),
        )
        assertFalse(
            shouldSendStopScrobble(
                hasActiveScrobble = false,
                progressPercent = 79.99f,
            ),
        )
    }

    @Test
    fun stopScrobble_allowsCompletionWithoutActiveSession() {
        assertTrue(
            shouldSendStopScrobble(
                hasActiveScrobble = false,
                progressPercent = 80f,
            ),
        )
        assertTrue(
            shouldSendStopScrobble(
                hasActiveScrobble = false,
                progressPercent = 100f,
            ),
        )
    }

    @Test
    fun stillWatchingPromptPausesLikeAManualPause() = runTest {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs()).apply { scope = backgroundScope }
        runtime.enterStillWatchingPrompt()
        assertFalse(runtime.shouldPlay)
        assertEquals(STILL_WATCHING_COUNTDOWN_SECONDS, runtime.stillWatchingCountdown)
    }

    @Test
    fun stillWatchingPromptIgnoresThePlayingSnapshotFromBeforeItsPause() = runTest {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs()).apply { scope = backgroundScope }
        runtime.enterStillWatchingPrompt()
        runtime.onStillWatchingPlaybackChanged(isPlaying = true)
        assertEquals(STILL_WATCHING_COUNTDOWN_SECONDS, runtime.stillWatchingCountdown)
    }

    @Test
    fun resumingPlaybackAnswersTheStillWatchingPrompt() = runTest {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs()).apply {
            scope = backgroundScope
            consecutiveAutoPlayCount = 3
            showNextEpisodeCard = true
        }
        runtime.enterStillWatchingPrompt()
        runtime.onStillWatchingPlaybackChanged(isPlaying = false)
        runtime.onStillWatchingPlaybackChanged(isPlaying = true)

        assertNull(runtime.stillWatchingCountdown)
        assertEquals(0, runtime.consecutiveAutoPlayCount)
        assertTrue(runtime.shouldPlay)
        assertTrue(runtime.nextEpisodeCardDismissed)
        assertFalse(runtime.showNextEpisodeCard)
    }

    @Test
    fun stillWatchingCountdownClosesThePlayer() = runTest {
        var closed = false
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs().copy(onBack = { closed = true })).apply {
            scope = backgroundScope
            consecutiveAutoPlayCount = 3
        }
        runtime.enterStillWatchingPrompt()
        advanceTimeBy(STILL_WATCHING_COUNTDOWN_SECONDS * 1_000L - 1L)
        assertFalse(closed)
        assertEquals(1, runtime.stillWatchingCountdown)

        advanceTimeBy(2L)
        assertTrue(closed)
        assertNull(runtime.stillWatchingCountdown)
        assertEquals(0, runtime.consecutiveAutoPlayCount)
    }

    @Test
    fun onlyAutoPlayedEpisodeSwitchesCountTowardsStillWatching() {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs())
        val episode = MetaVideo(id = "tt1234567:1:2", title = "Episode 2", season = 1, episode = 2)
        val stream = StreamItem(url = "https://example.com/episode.mp4", addonName = "Addon", addonId = "addon")

        runtime.switchToEpisodeStream(stream, episode, isAutoPlay = true)
        runtime.switchToEpisodeStream(stream, episode, isAutoPlay = true)
        assertEquals(2, runtime.consecutiveAutoPlayCount)

        runtime.switchToEpisodeStream(stream, episode)
        assertEquals(0, runtime.consecutiveAutoPlayCount)
    }

    @Test
    fun runtimeCarriesSubtitleRequestExtrasFromItsLaunch() {
        val extras = SubtitleRequestExtras(filename = "Movie.2024.mkv", videoSize = 42L)
        assertEquals(extras, PlayerScreenRuntime(testPlayerScreenArgs(subtitleExtras = extras)).activeSubtitleExtras)
        assertNull(PlayerScreenRuntime(testPlayerScreenArgs()).activeSubtitleExtras)
    }

    @Test
    fun activeSubtitleExtrasIsMutableForHashEnrichment() {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs(
            subtitleExtras = SubtitleRequestExtras(filename = "Movie.mkv", videoSize = 500L),
        ))
        assertEquals("Movie.mkv", runtime.activeSubtitleExtras?.filename)
        assertNull(runtime.activeSubtitleExtras?.videoHash)

        // Simulate hash computation enrichment (as done by onExtrasUpdated callback).
        val enriched = runtime.activeSubtitleExtras!!.copy(videoHash = "0011223344556677")
        runtime.activeSubtitleExtras = enriched

        assertEquals("0011223344556677", runtime.activeSubtitleExtras?.videoHash)
        assertEquals("Movie.mkv", runtime.activeSubtitleExtras?.filename)
        assertEquals(500L, runtime.activeSubtitleExtras?.videoSize)
    }

    @Test
    fun activeSubtitleExtrasCanBeResetToNull() {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs(
            subtitleExtras = SubtitleRequestExtras(filename = "Movie.mkv", videoHash = "abc"),
        ))
        assertEquals("abc", runtime.activeSubtitleExtras?.videoHash)

        // Simulate switching to a downloaded episode (no stream extras).
        runtime.activeSubtitleExtras = null
        assertNull(runtime.activeSubtitleExtras)
    }

    @Test
    fun activeSubtitleExtrasCanBeReplacedWithNewStreamExtras() {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs(
            subtitleExtras = SubtitleRequestExtras(filename = "OldFile.mkv", videoHash = "oldhash", videoSize = 100L),
        ))

        // Simulate switching to a new source with different behavior hints.
        val newExtras = SubtitleRequestExtras(filename = "NewFile.mkv", videoSize = 999L)
        runtime.activeSubtitleExtras = newExtras

        assertEquals("NewFile.mkv", runtime.activeSubtitleExtras?.filename)
        assertEquals(999L, runtime.activeSubtitleExtras?.videoSize)
        assertNull(runtime.activeSubtitleExtras?.videoHash, "Old hash must not carry over")
    }

    @Test
    fun aStreamStoppedForASwitchThatFailedComesBackWhereItWas() {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs())
        runtime.updatePlaybackSnapshot(PlayerPlaybackSnapshot(isLoading = false, isPlaying = true, positionMs = 90_000L, durationMs = 600_000L))
        runtime.shouldPlay = false
        val hold = runtime.newSurfaceHold().also { runtime.surfaceHold = it }
        val generation = runtime.livePlaybackGeneration

        runtime.releaseSurface(hold)

        assertNull(runtime.surfaceHold)
        assertEquals(generation + 1, runtime.livePlaybackGeneration)
        assertEquals(90_000L, runtime.activeInitialPositionMs)
        assertFalse(runtime.initialSeekApplied)
        assertTrue(runtime.pauseWhenStarted)
    }

    @Test
    fun aStreamThatWasReplacedOrNeverClosedIsNotOpenedAgain() {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs())
        val generation = runtime.livePlaybackGeneration
        val replaced = runtime.newSurfaceHold().also { runtime.surfaceHold = it }
        runtime.activeSourceUrl = "https://example.com/another.mp4"
        runtime.releaseSurface(replaced)
        assertNull(runtime.surfaceHold)

        runtime.openSurfaces.value = 1
        val stillOpen = runtime.newSurfaceHold().also { runtime.surfaceHold = it }
        runtime.releaseSurface(stillOpen)
        assertNull(runtime.surfaceHold)

        val leaving = runtime.newSurfaceHold().also { it.leaving = true; runtime.surfaceHold = it }
        runtime.releaseSurface(leaving)
        assertSame(leaving, runtime.surfaceHold)
        assertEquals(generation, runtime.livePlaybackGeneration)
    }

    private fun testPlayerScreenArgs(subtitleExtras: SubtitleRequestExtras? = null) = PlayerScreenArgs(
        profileId = 1,
        title = "Title",
        sourceUrl = "https://example.com/video.mp4",
        sourceAudioUrl = null,
        sourceHeaders = emptyMap(),
        sourceResponseHeaders = emptyMap(),
        streamType = null,
        providerName = "Provider",
        streamTitle = "Source",
        streamSubtitle = null,
        initialBingeGroup = null,
        pauseDescription = null,
        onBack = {},
        onOpenInExternalPlayer = null,
        onOpenExternalUrl = null,
        modifier = Modifier,
        logo = null,
        poster = null,
        background = null,
        seasonNumber = null,
        episodeNumber = null,
        episodeTitle = null,
        episodeThumbnail = null,
        contentType = "movie",
        videoId = "tt1234567",
        parentMetaId = "tt1234567",
        parentMetaType = "movie",
        providerAddonId = null,
        torrentInfoHash = null,
        torrentFileIdx = null,
        torrentFilename = null,
        torrentTrackers = emptyList(),
        initialPositionMs = 0L,
        initialProgressFraction = null,
        subtitleExtras = subtitleExtras,
    )

    private fun testPlayerLaunch() = PlayerLaunch(
        profileId = 1,
        title = "Title",
        sourceUrl = "https://example.com/video.mp4",
        streamTitle = "Source",
        providerName = "Provider",
        contentType = "movie",
        videoId = "tt1234567",
        parentMetaId = "tt1234567",
        parentMetaType = "movie",
    )
}
