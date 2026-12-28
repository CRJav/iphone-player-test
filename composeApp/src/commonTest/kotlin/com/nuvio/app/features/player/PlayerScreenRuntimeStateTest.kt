package com.nuvio.app.features.player

import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.Modifier
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.player.skip.NextEpisodeInfo
import com.nuvio.app.features.streams.AddonStreamGroup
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
        assertEquals(false, runtime.isAtNextEpisodeThreshold())

        runtime.activeSourceUrl = "https://example.com/another.mp4"
        runtime.updatePlaybackSnapshot(PlayerPlaybackSnapshot())
        assertEquals(0L, runtime.playbackSnapshot.durationMs)

        runtime.updatePlaybackSnapshot(PlayerPlaybackSnapshot(durationMs = 121_000L))
        runtime.updatePlaybackSnapshot(PlayerPlaybackSnapshot(isLoading = false, isEnded = true))
        assertEquals(true, runtime.isAtNextEpisodeThreshold())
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
        // By itself the next one would not open (any more).
        assertEquals(false, runtime.stillWantsNextEpisode(key, "next", automatic = true))

        runtime.playNextEpisode()

        // No second search: the job that ran goes on.
        assertSame(job, runtime.nextEpisodeAutoPlayJob)
        assertTrue(job.isActive)
        runtime.nextEpisodeCardDismissed = true
        assertEquals(true, runtime.stillWantsNextEpisode(key, "next", automatic = true))
        assertEquals(false, runtime.stillWantsNextEpisode(key, "another", automatic = true))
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

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun theGuestOfAPartyDoesNotGetTheNextEpisodeAlsoAfterATap() = runTest {
        val runtime = runtimeWithNextEpisodeOnItsWay(Job()).apply { scope = backgroundScope }
        runtime.playerSettingsUiState = runtime.playerSettingsUiState.copy(streamAutoPlayNextEpisodeEnabled = true)
        runtime.hears(inTheCredits)
        val key = runtime.activePlaybackKey
        for (automatic in listOf(true, false)) {
            assertEquals(true, runtime.stillWantsNextEpisode(key, "next", automatic, guest = false))
            assertEquals(false, runtime.stillWantsNextEpisode(key, "next", automatic, guest = true))
        }

        // A tapped one is asked for again when it is ready, one picked in the list isn't.
        val opened = mutableListOf<String>()
        runtime.openPreparedEpisode(key, "another", automatic = false) { opened += "tapped" }
        runtime.openPreparedEpisode(key, "another", automatic = false, picked = true) { opened += "picked" }
        assertEquals(listOf("picked"), opened)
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

    private val inTheCredits = PlayerPlaybackSnapshot(isLoading = false, isPlaying = true, positionMs = 1_190_000L, durationMs = 1_200_000L)

    /** What the player does with every answer of the engine. */
    private fun PlayerScreenRuntime.hears(snapshot: PlayerPlaybackSnapshot) {
        updatePlaybackSnapshot(snapshot)
        followNextEpisodeThreshold()
    }

    /** In the credits, with the next episode on its way by itself and its source being prepared until [ready]. */
    private fun PlayerScreenRuntime.preparesNextByItself(ready: CompletableDeferred<Unit>, open: () -> Unit): Job {
        playerSettingsUiState = playerSettingsUiState.copy(streamAutoPlayNextEpisodeEnabled = true)
        hears(inTheCredits)
        val key = activePlaybackKey
        return launchPreparation(nextEpisode = true) {
            ready.await()
            openPreparedEpisode(key, "next", automatic = true, open = open)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aStallKeepsThePreparationAndTheEpisodeOpensAfterIt() = runTest {
        val search = Job()
        val runtime = runtimeWithNextEpisodeOnItsWay(search).apply { scope = backgroundScope }
        val ready = CompletableDeferred<Unit>()
        var opened = 0
        val preparation = runtime.preparesNextByItself(ready) { opened += 1 }
        runtime.hears(inTheCredits.copy(isLoading = true, isPlaying = false, positionMs = 0L))
        assertTrue(runtime.isNextEpisodeOnItsWay)
        assertTrue(runtime.showNextEpisodeCard)

        // Ready while it loads.
        ready.complete(Unit)
        advanceTimeBy(5_000L)
        assertSame(preparation, runtime.nextEpisodePreparation)
        assertEquals(0, opened)

        runtime.hears(inTheCredits)
        advanceTimeBy(1_000L)
        assertEquals(1, opened)
        assertFalse(runtime.isNextEpisodeOnItsWay)
        search.cancel()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun anEpisodeThatCanNoLongerLoadGivesWayToTheNextAtOnce() = runTest {
        val search = Job()
        val runtime = runtimeWithNextEpisodeOnItsWay(search).apply { scope = backgroundScope }
        runtime.playerSettingsUiState = runtime.playerSettingsUiState.copy(streamAutoPlayNextEpisodeEnabled = true)
        runtime.hears(inTheCredits)
        runtime.hears(inTheCredits.copy(isLoading = true, isPlaying = false))
        var opened = 0
        runtime.launchPreparation(nextEpisode = true) {
            runtime.openPreparedEpisode(runtime.activePlaybackKey, "next", automatic = true, playsOnlyBuffer = true) { opened += 1 }
        }
        runCurrent()
        assertEquals(1, opened)
        search.cancel()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun goingBackOnUsenetStopsTheNextEpisodeBeforeItTakesTheSession() = runTest {
        // Dragging stops it at once, a seek only when it leads to before the credits.
        val ways = listOf<PlayerScreenRuntime.() -> Unit>(
            { scrubTimeline(1_185_000L, usenetOnScreen = true) },
            { nextEpisodeFollowsSeek(60_000L, usenetOnScreen = true) },
        )
        for (goBack in ways) {
            val search = Job()
            val runtime = runtimeWithNextEpisodeOnItsWay(search).apply { scope = backgroundScope }
            val ready = CompletableDeferred<Unit>()
            var opened = 0
            val preparation = runtime.preparesNextByItself(ready) { opened += 1 }
            runtime.nextEpisodeFollowsSeek(1_195_000L, usenetOnScreen = true)
            runtime.nextEpisodeFollowsSeek(60_000L, usenetOnScreen = false)
            runtime.scrubTimeline(60_000L, usenetOnScreen = false)
            runtime.isScrubbingTimeline = false
            assertTrue(preparation.isActive)

            runtime.goBack()
            assertTrue(preparation.isCancelled)
            assertTrue(search.isCancelled)
            assertTrue(runtime.nextEpisodeHeld)
            ready.complete(Unit)
            advanceTimeBy(1_000L)
            assertEquals(0, opened)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aStoppedNextEpisodeIsDecidedAgainOnlyWhereTheSeekLands() = runTest {
        fun runtimeAfterADragTo(targetMs: Long) = runtimeWithNextEpisodeOnItsWay(Job()).apply {
            scope = backgroundScope
            playerSettingsUiState = playerSettingsUiState.copy(streamAutoPlayNextEpisodeEnabled = true)
            hears(inTheCredits)
            scrubTimeline(targetMs, usenetOnScreen = true)
            finishTimelineScrub(targetMs)
            nextEpisodeFollowsSeek(targetMs, usenetOnScreen = true)
        }

        val inside = runtimeAfterADragTo(1_196_000L)
        // Still the old place, then the loading.
        inside.hears(inTheCredits.copy(positionMs = 1_190_250L))
        inside.hears(inTheCredits.copy(isLoading = true, positionMs = 1_196_000L))
        assertTrue(inside.holdsNextEpisode)
        assertFalse(inside.nextEpisodeAutoPlayAutomatic)
        // Landed beside the target, in the credits: it starts again.
        inside.hears(inTheCredits.copy(positionMs = 1_194_500L))
        assertFalse(inside.holdsNextEpisode)
        assertTrue(inside.nextEpisodeAutoPlayAutomatic)
        assertFalse(inside.nextEpisodeHeld)

        val before = runtimeAfterADragTo(60_000L)
        before.hears(inTheCredits)
        assertTrue(before.holdsNextEpisode)
        before.hears(inTheCredits.copy(positionMs = 60_000L))
        assertFalse(before.holdsNextEpisode)
        assertFalse(before.nextEpisodeHeld)
        assertFalse(before.showNextEpisodeCard)
        assertFalse(before.nextEpisodeAutoPlayAutomatic)
    }

    @Test
    fun aSeekThatNeverLandsHoldsTheNextEpisodeOnlyToTheEnd() {
        val seek = NextEpisodeSeek(fromMs = 1_190_000L, targetMs = 60_000L, fromEnd = false)
        assertFalse(seek.hasLanded(inTheCredits.copy(positionMs = 1_199_000L)))
        assertTrue(seek.hasLanded(inTheCredits.copy(isEnded = true)))
        // From the end back: the end from before doesn't count.
        val fromEnd = NextEpisodeSeek(fromMs = 1_200_000L, targetMs = 0L, fromEnd = true)
        assertFalse(fromEnd.hasLanded(inTheCredits.copy(isEnded = true)))
        assertTrue(fromEnd.hasLanded(inTheCredits.copy(positionMs = 0L)))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aSeekThatFailsAtTheEndHoldsTheNextEpisodeForTenSeconds() = runTest {
        val ended = inTheCredits.copy(isPlaying = false, isEnded = true, positionMs = 1_200_000L)
        val runtime = runtimeWithNextEpisodeOnItsWay(Job()).apply { scope = backgroundScope }
        runtime.playerSettingsUiState = runtime.playerSettingsUiState.copy(streamAutoPlayNextEpisodeEnabled = true)
        runtime.hears(ended)
        fun dragBack() {
            runtime.scrubTimeline(60_000L, usenetOnScreen = true)
            runtime.finishTimelineScrub(60_000L)
            runtime.nextEpisodeFollowsSeek(60_000L, usenetOnScreen = true)
        }
        dragBack()
        runtime.hears(ended)
        advanceTimeBy(6_000L)
        // A second try has its own ten seconds.
        dragBack()
        advanceTimeBy(6_000L)
        assertTrue(runtime.holdsNextEpisode)
        assertFalse(runtime.nextEpisodeAutoPlayAutomatic)

        // No new answer of the player.
        advanceTimeBy(NEXT_EPISODE_SEEK_LIMIT_MS - 6_000L + 1L)
        assertFalse(runtime.holdsNextEpisode)
        assertTrue(runtime.nextEpisodeAutoPlayAutomatic)
        // A late one doesn't hold it again.
        runtime.updatePlaybackSnapshot(ended)
        assertFalse(runtime.holdsNextEpisode)
        assertFalse(runtime.nextEpisodeHeld)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aTappedNextEpisodeGoesOnWhenTheViewerSeeksOnUsenet() = runTest {
        val runtime = runtimeWithNextEpisodeOnItsWay(Job()).apply { scope = backgroundScope }
        val tapped = runtime.preparesNextByItself(CompletableDeferred()) {}
        runtime.viewerTakesNextEpisode()
        runtime.scrubTimeline(60_000L, usenetOnScreen = true)
        runtime.nextEpisodeFollowsSeek(60_000L, usenetOnScreen = true)
        assertTrue(tapped.isActive)
        assertFalse(runtime.nextEpisodeHeld)
        tapped.cancel()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun anEpisodeThatEndsWhileItLoadsOpensTheNext() = runTest {
        val search = Job()
        val runtime = runtimeWithNextEpisodeOnItsWay(search).apply { scope = backgroundScope }
        var opened = 0
        runtime.preparesNextByItself(CompletableDeferred(Unit)) { opened += 1 }
        runtime.hears(inTheCredits.copy(isLoading = true, isPlaying = false, isEnded = true))
        advanceTimeBy(1_000L)
        assertEquals(1, opened)
        search.cancel()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun reallyBackBeforeTheThresholdStopsTheNextEpisode() = runTest {
        val search = Job()
        val runtime = runtimeWithNextEpisodeOnItsWay(search).apply { scope = backgroundScope }
        val ready = CompletableDeferred<Unit>()
        var opened = 0
        val preparation = runtime.preparesNextByItself(ready) { opened += 1 }
        runtime.hears(inTheCredits.copy(isLoading = true, positionMs = 60_000L))
        assertTrue(preparation.isActive)
        runtime.hears(inTheCredits.copy(positionMs = 60_000L))
        assertTrue(preparation.isCancelled)
        assertTrue(search.isCancelled)
        assertFalse(runtime.isNextEpisodeOnItsWay)
        assertFalse(runtime.showNextEpisodeCard)
        ready.complete(Unit)
        advanceTimeBy(1_000L)
        assertEquals(0, opened)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun afterAFailureTheNextEpisodeOnlyStartsWithATap() = runTest {
        val search = Job()
        val runtime = runtimeWithNextEpisodeOnItsWay(search).apply { scope = backgroundScope }
        // Its source fails at once.
        runtime.preparesNextByItself(CompletableDeferred(Unit)) {}
        runCurrent()
        assertFalse(runtime.isNextEpisodeOnItsWay)
        assertTrue(runtime.showNextEpisodeCard)
        // Back before the threshold and there again: the card comes back, a new start doesn't.
        runtime.hears(inTheCredits.copy(positionMs = 60_000L))
        assertFalse(runtime.showNextEpisodeCard)
        runtime.hears(inTheCredits)
        assertTrue(runtime.showNextEpisodeCard)
        assertFalse(runtime.nextEpisodeAutoPlayAutomatic)

        // The card still opens it.
        assertEquals(true, runtime.stillWantsNextEpisode(runtime.activePlaybackKey, "next", automatic = false))
        runtime.playbackSnapshot = PlayerPlaybackSnapshot()
        val episode = MetaVideo(id = "next", title = "Next", season = 1, episode = 2)
        runtime.switchToEpisodeStream(StreamItem(url = "https://example.com/next.mp4", addonName = "Addon", addonId = "addon"), episode)
        assertNull(runtime.nextEpisodeFailedId)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun anEpisodePickedInTheListIsWaitedForAndNothingElseOpens() = runTest {
        val search = Job()
        val runtime = runtimeWithNextEpisodeOnItsWay(search).apply { scope = backgroundScope }
        runtime.playerSettingsUiState = runtime.playerSettingsUiState.copy(streamAutoPlayNextEpisodeEnabled = true)
        runtime.nextEpisodeAutoPlaySearching = true
        runtime.sleepTimer.startUntilItemEnd()
        val episode = MetaVideo(id = "tt1234567:1:3", title = "Episode 3", season = 1, episode = 3)
        val prepared = StreamItem(url = "https://example.com/3.mp4", addonName = "Addon", addonId = "addon")

        // What a pick does first: the search for the next episode ends. This source has nothing to prepare or open.
        runtime.switchToEpisodeStream(StreamItem(addonName = "Addon", addonId = "addon"), episode)
        assertTrue(search.isCancelled)
        assertFalse(runtime.isNextEpisodeOnItsWay)
        val ready = CompletableDeferred<Unit>()
        val preparation = runtime.launchPreparation(nextEpisode = true) {
            ready.await()
            runtime.switchToEpisodeStream(prepared, episode, isPrepared = true)
        }
        assertTrue(runtime.isPickedEpisodeOnItsWay)

        // The old one ends meanwhile: "End of this film" waits, and the next episode stays out.
        runtime.hears(inTheCredits.copy(isPlaying = false, isEnded = true))
        assertTrue(runtime.sleepWaitsForEpisode)
        assertTrue(preparation.isActive)
        assertSame(preparation, runtime.nextEpisodePreparation)

        // Its own second call doesn't cancel it.
        runtime.playbackSnapshot = PlayerPlaybackSnapshot()
        ready.complete(Unit)
        runCurrent()
        assertEquals("https://example.com/3.mp4", runtime.activeSourceUrl)
        assertFalse(runtime.isNextEpisodeOnItsWay)
        assertFalse(runtime.sleepWaitsForEpisode)
        assertTrue(runtime.sleepTimer.atItemEnd)
    }

    @Test
    fun theResultsOfAnotherEpisodeCountAsNone() {
        val second = PlayerStreamsRepository.requestToken("series", "tt1:1:2", season = 1, episode = 2)
        val third = PlayerStreamsRepository.requestToken("series", "tt1:1:3", season = 1, episode = 3)
        val source = StreamItem(url = "https://example.com/3.mp4", addonName = "Addon", addonId = "addon")
        val group = AddonStreamGroup(addonName = "Addon", addonId = "addon", streams = listOf(source))
        val state = StreamsUiState(requestToken = third, groups = listOf(group))
        assertEquals(listOf(source), state.onlyFor(third).allStreams)
        assertTrue(state.onlyFor(second).allStreams.isEmpty())
        // Cleared, or of a search without a name.
        assertTrue(state.copy(requestToken = null).onlyFor(second).allStreams.isEmpty())
    }

    @Test
    fun theSourcesOfAnotherEpisodeEndTheSearchAndHoldTheNextStart() {
        val search = Job()
        val runtime = runtimeWithNextEpisodeOnItsWay(search)
        runtime.nextEpisodeAutoPlaySearching = true

        // The list and the search share the results of the next episode itself.
        runtime.viewerReadsSourcesOf("next")
        assertTrue(search.isActive)

        runtime.viewerReadsSourcesOf("tt1234567:1:3")
        runtime.showEpisodesPanel = true
        runtime.episodeStreamsPanelState = EpisodeStreamsPanelState(
            showStreams = true,
            selectedEpisode = MetaVideo(id = "tt1234567:1:3", title = "Episode 3", season = 1, episode = 3),
        )
        assertTrue(search.isCancelled)
        assertFalse(runtime.isNextEpisodeOnItsWay)
        assertTrue(runtime.nextEpisodeHeld)
        assertTrue(runtime.holdsNextEpisode)
        // The next answer of the player starts nothing and leaves the list alone.
        runtime.playerSettingsUiState = runtime.playerSettingsUiState.copy(streamAutoPlayNextEpisodeEnabled = true)
        runtime.hears(inTheCredits)
        assertFalse(runtime.nextEpisodeAutoPlayAutomatic)
        assertTrue(runtime.nextEpisodeHeld)

        runtime.showEpisodesPanel = false
        assertFalse(runtime.holdsNextEpisode)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun anEpisodeTheViewerAskedForIsPreparedOnWhileTheyLookAtAnother() = runTest {
        val runtime = runtimeWithNextEpisodeOnItsWay(Job().apply { complete() }).apply { scope = backgroundScope }
        val byItself = runtime.launchPreparation(nextEpisode = true) { awaitCancellation() }
        runtime.viewerReadsSourcesOf("tt1234567:1:3")
        assertTrue(byItself.isCancelled)

        val tapped = runtime.launchPreparation(nextEpisode = true) { awaitCancellation() }
        assertFalse(runtime.nextEpisodeAutoPlayAutomatic)
        runtime.viewerReadsSourcesOf("tt1234567:1:3")
        assertTrue(tapped.isActive)
        tapped.cancel()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aSourceChosenBeforeDoesNotOpenUnderANewEpisode() = runTest {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs()).apply { scope = backgroundScope }
        val old = StreamItem(url = "https://example.com/old.mp4", addonName = "Addon", addonId = "addon")
        val ready = CompletableDeferred<Unit>()
        val chosen = runtime.launchPreparation(nextEpisode = false) {
            ready.await()
            runtime.switchToSource(old, isPrepared = true)
        }
        runCurrent()
        assertSame(chosen, runtime.sourcePreparation)
        // Nothing starts by itself before it.
        assertTrue(runtime.holdsNextEpisode)

        val episode = MetaVideo(id = "tt1234567:1:3", title = "Episode 3", season = 1, episode = 3)
        runtime.switchToEpisodeStream(StreamItem(url = "https://example.com/3.mp4", addonName = "Addon", addonId = "addon"), episode)
        assertTrue(chosen.isCancelled)
        assertFalse(runtime.holdsNextEpisode)
        ready.complete(Unit)
        runCurrent()
        assertEquals("https://example.com/3.mp4", runtime.activeSourceUrl)
        assertEquals("tt1234567:1:3", runtime.activeVideoId)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aChosenSourceOpensFromItsOwnPreparationAlsoInTwoSteps() = runTest {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs()).apply { scope = backgroundScope }
        val prepared = StreamItem(url = "https://example.com/new.mp4", addonName = "Addon", addonId = "addon")
        val ready = CompletableDeferred<Unit>()
        var second: Job? = null
        val first = runtime.launchPreparation(nextEpisode = false) {
            second = runtime.launchPreparation(nextEpisode = false) {
                ready.await()
                runtime.switchToSource(prepared, isPrepared = true)
            }
        }
        runCurrent()
        // The first is over, the second is the one a later choice would cancel.
        assertTrue(first.isCompleted)
        assertFalse(first.isCancelled)
        assertSame(second, runtime.sourcePreparation)

        ready.complete(Unit)
        runCurrent()
        assertEquals("https://example.com/new.mp4", runtime.activeSourceUrl)
        assertEquals(false, second?.isCancelled)
        assertNull(runtime.sourcePreparation)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aPreparedLinkIsDroppedOnlyWhenItNeverPlays() = runTest {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs()).apply { scope = backgroundScope }
        val dropped = mutableListOf<String>()
        runtime.openOrDrop("prepared", drop = { dropped += it }) { runtime.activeSourceUrl = "prepared" }
        assertTrue(dropped.isEmpty())

        // It isn't wanted any more.
        runtime.openOrDrop("refused", drop = { dropped += it }) {}
        assertEquals(listOf("refused"), dropped)

        // Ready, and waiting for the player: another choice, the time limit or the closed player end that.
        val waiting = runtime.launchPreparation(nextEpisode = true) {
            runtime.openOrDrop("waiting", drop = { dropped += it }) { awaitCancellation() }
        }
        runCurrent()
        assertEquals(listOf("refused"), dropped)
        runtime.cancelNextEpisodeAutoPlay()
        runCurrent()
        assertTrue(waiting.isCancelled)
        assertEquals(listOf("refused", "waiting"), dropped)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun fifteenMinutesEndOnTimeAlsoDuringAPreparation() = runTest {
        val runtime = runtimeWithNextEpisodeOnItsWay(Job()).apply { scope = backgroundScope }
        runtime.viewerTakesNextEpisode()
        runtime.sleepTimer.start(15, nowMs = 0L)
        val ready = CompletableDeferred<Unit>()
        var opened = 0
        val preparation = runtime.launchPreparation(nextEpisode = true) {
            ready.await()
            opened += 1
        }
        runCurrent()
        assertTrue(runtime.isNextEpisodeOnItsWay)
        assertFalse(runtime.sleepWaitsForEpisode)

        runtime.checkSleepTimer(nowMs = 15 * 60_000L - 1L, offered = true)
        assertTrue(preparation.isActive)
        runtime.checkSleepTimer(nowMs = 15 * 60_000L, offered = true)
        assertTrue(runtime.sleepTimer.hasStopped)
        assertFalse(runtime.shouldPlay)
        assertTrue(preparation.isCancelled)
        assertFalse(runtime.isNextEpisodeOnItsWay)
        ready.complete(Unit)
        runCurrent()
        assertEquals(0, opened)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aPickedEpisodeThatFailsDoesNotHoldBackTheNextOne() = runTest {
        val runtime = runtimeWithNextEpisodeOnItsWay(Job()).apply { scope = backgroundScope }
        runtime.switchToEpisodeStream(
            StreamItem(addonName = "Addon", addonId = "addon"),
            MetaVideo(id = "tt1234567:1:3", title = "Episode 3", season = 1, episode = 3),
        )
        runtime.launchPreparation(nextEpisode = true) {}
        runCurrent()
        assertFalse(runtime.isPickedEpisodeOnItsWay)
        assertNull(runtime.nextEpisodeFailedId)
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

    private val failedUrl = "https://example.com/video.mp4"

    /** The source on screen failed, and the app looks for another one in every way at once. */
    private fun PlayerScreenRuntime.looksForAnotherSource(): List<Job> {
        val jobs = List(3) { Job() }
        sourceFallbackJob = jobs[0]
        usenetFallbackJob = jobs[1]
        linkRefreshJob = jobs[2]
        heldBackError = HeldBackError(failedUrl, "failed")
        return jobs
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun everyChoiceOfTheViewerStopsTheAppsOwnSearchForASource() = runTest {
        val episode = MetaVideo(id = "tt1234567:1:3", title = "Episode 3", season = 1, episode = 3)
        val nothingToOpen = StreamItem(addonName = "Addon", addonId = "addon")
        val choices = listOf<PlayerScreenRuntime.() -> Unit>(
            { switchToSource(nothingToOpen) },
            { switchToEpisodeStream(nothingToOpen, episode) },
            // A tap on the card, while the app searches by itself.
            {
                nextEpisodeAutoPlaySearching = true
                playNextEpisode()
            },
            // The same without a search; also what every switch of episode does.
            { playNextEpisode() },
            { restartSourceFallback("https://example.com/3.mp4", autoSelection = null) },
        )
        for (choose in choices) {
            val search = Job()
            val runtime = runtimeWithNextEpisodeOnItsWay(search).apply { scope = backgroundScope }
            val jobs = runtime.looksForAnotherSource()
            runtime.choose()
            assertTrue(jobs.all { it.isCancelled })
            assertEquals(true, runtime.heldBackError?.isDue)
            search.cancel()
        }
    }

    @Test
    fun aSwitchOfTheAppsOwnDoesNotStopItself() {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs())
        runtime.playerSettingsUiState = runtime.playerSettingsUiState.copy(streamReuseLastLinkEnabled = false)
        val jobs = runtime.looksForAnotherSource()
        val url = "https://example.com/other.mp4"
        runtime.playReplacementSource(StreamItem(url = url, addonName = "Addon", addonId = "addon"), url, "tt1234567")
        assertEquals(url, runtime.activeSourceUrl)
        assertTrue(jobs.all { it.isActive })
        jobs.forEach { it.cancel() }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun theErrorShowsAgainWhenTheChosenSourceFailsToo() = runTest {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs()).apply { scope = backgroundScope }
        runtime.looksForAnotherSource()
        // While the app still looks, nothing is due.
        runtime.showHeldBackError()
        assertNull(runtime.errorMessage)

        val ready = CompletableDeferred<Unit>()
        runtime.cancelSourceFallback()
        runtime.launchPreparation(nextEpisode = false) { ready.await() }
        runtime.showHeldBackError()
        assertNull(runtime.errorMessage)
        ready.complete(Unit)
        runCurrent()
        runtime.showHeldBackError()
        assertEquals("failed", runtime.errorMessage)

        // Not over a source that opened, and not over a film that plays after all.
        val opened = PlayerScreenRuntime(testPlayerScreenArgs())
        opened.heldBackError = HeldBackError(failedUrl, "failed", isDue = true)
        opened.activeSourceUrl = "https://example.com/new.mp4"
        opened.showHeldBackError()
        assertNull(opened.errorMessage)
        val plays = PlayerScreenRuntime(testPlayerScreenArgs())
        plays.heldBackError = HeldBackError(failedUrl, "failed", isDue = true)
        plays.updatePlaybackSnapshot(inTheCredits)
        plays.showHeldBackError()
        assertNull(plays.errorMessage)
    }

    @Test
    fun onlyASourceThatWasSlowCountsAsStartedOnceItHasLoaded() {
        val paused = inTheCredits.copy(isPlaying = false)
        fun loadedRuntimeWithError(timedOut: Boolean) = PlayerScreenRuntime(testPlayerScreenArgs()).apply {
            holdBackError(failedUrl, "failed", isDue = true, timedOut = timedOut)
            initialLoadCompleted = true
        }
        for (now in listOf(paused, paused.copy(isLoading = true))) {
            // Slow to start; since then paused, or buffering.
            val slow = loadedRuntimeWithError(timedOut = true)
            slow.updatePlaybackSnapshot(now)
            slow.showHeldBackError()
            assertNull(slow.errorMessage)
            assertNull(slow.heldBackError)

            // It told its length and then broke, before or after the first picture.
            val broken = loadedRuntimeWithError(timedOut = false)
            broken.updatePlaybackSnapshot(now)
            broken.showHeldBackError()
            assertEquals("failed", broken.errorMessage)
        }

        // Slow, and still without a length.
        val waits = loadedRuntimeWithError(timedOut = true)
        waits.updatePlaybackSnapshot(PlayerPlaybackSnapshot(isLoading = false, isPlaying = false))
        waits.showHeldBackError()
        assertEquals("failed", waits.errorMessage)
    }

    @Test
    fun aTimeThatRunsOutDoesNotHideAnErrorOfTheEngine() {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs())
        runtime.holdBackError(failedUrl, "too slow", timedOut = true)
        runtime.holdBackError(failedUrl, "broken")
        runtime.holdBackError(failedUrl, "too slow", isDue = true, timedOut = true)
        assertEquals(HeldBackError(failedUrl, "broken", isDue = true), runtime.heldBackError)
    }

    @Test
    fun aShownStartErrorGoesOnceTheSourcePlays() {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs())
        runtime.holdBackError(failedUrl, "too slow", isDue = true, timedOut = true)
        runtime.showHeldBackError()
        runtime.updatePlaybackSnapshot(PlayerPlaybackSnapshot(isLoading = true))
        assertEquals("too slow", runtime.errorMessage)
        runtime.updatePlaybackSnapshot(inTheCredits)
        assertNull(runtime.errorMessage)

        // One that comes later stays.
        runtime.errorMessage = "broke off"
        runtime.updatePlaybackSnapshot(inTheCredits)
        assertEquals("broke off", runtime.errorMessage)
    }

    @Test
    fun afterAPartyAFilmStartedByAnotherMemberGoesOnWhileItBuffers() {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs()).apply { viewerPaused = true }
        // Started again since, and it doesn't play yet.
        runtime.shouldPlay = true
        runtime.updatePlaybackSnapshot(PlayerPlaybackSnapshot(isLoading = true, isPlaying = false, durationMs = 1_200_000L))
        runtime.leavesParty(keepsPause = true)
        assertTrue(runtime.shouldPlay)
        assertFalse(runtime.viewerPaused)

        // Nobody did: the pause counts, also when the engine played on return.
        runtime.viewerPaused = true
        runtime.shouldPlay = false
        runtime.updatePlaybackSnapshot(PlayerPlaybackSnapshot(isLoading = false, isPlaying = true, durationMs = 1_200_000L))
        runtime.leavesParty(keepsPause = true)
        assertFalse(runtime.shouldPlay)
        assertTrue(runtime.viewerPaused)
    }

    @Test
    fun aSourceThatLoadsAgainDoesNotLowerTheAccountsPlace() {
        val runtime = PlayerScreenRuntime(testPlayerScreenArgs())
        val playing = PlayerPlaybackSnapshot(isLoading = false, isPlaying = true, durationMs = 7_200_000L)
        for (positionMs in 3_600_000L..3_720_000L step 5_000L) {
            runtime.updatePlaybackSnapshot(playing.copy(positionMs = positionMs))
        }
        assertTrue(runtime.playbackSessionAt(runtime.playbackSnapshot).mayLowerPlace)
        // Now a pause saves this one.
        runtime.updatePlaybackSnapshot(playing.copy(isLoading = true, isPlaying = false, positionMs = 2_000L))
        assertEquals(2_000L, runtime.playbackSnapshot.positionMs)
        assertFalse(runtime.playbackSessionAt(runtime.playbackSnapshot).mayLowerPlace)
        // The external player's place is another one.
        assertFalse(runtime.playbackSession.mayLowerPlace)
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
