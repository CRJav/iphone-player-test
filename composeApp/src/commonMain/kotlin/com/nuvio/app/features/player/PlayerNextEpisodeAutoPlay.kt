package com.nuvio.app.features.player

import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.enabledAddons
import com.nuvio.app.features.debrid.DebridSettingsRepository
import com.nuvio.app.features.debrid.DirectDebridPlayableResult
import com.nuvio.app.features.debrid.DirectDebridPlaybackResolver
import com.nuvio.app.features.debrid.toastMessage
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.downloads.DownloadItem
import com.nuvio.app.features.downloads.DownloadsRepository
import com.nuvio.app.features.player.skip.NextEpisodeInfo
import com.nuvio.app.features.player.skip.PlayerNextEpisodeRules
import com.nuvio.app.features.streams.StreamAutoPlayMode
import com.nuvio.app.features.streams.StreamAutoPlaySelector
import com.nuvio.app.features.streams.StreamAutoPlaySource
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.usenet.UsenetPlayback
import com.nuvio.app.features.watching.domain.isShortPlaceholderDuration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/** Null while it can't be told: the player loads, looks for its place or shows an error. */
internal fun PlayerScreenRuntime.isAtNextEpisodeThreshold(): Boolean? {
    if (playbackSnapshotKey != activePlaybackKey || playbackSnapshot.isLoading ||
        !initialSeekApplied || isScrubbingTimeline || errorMessage != null
    ) return null
    if (isShortPlaceholderDuration(playbackSnapshot.durationMs)) return false
    // Preload: trigger source fetch before the button appears
    if (playerSettingsUiState.preloadNextEpisodeSources && !nextEpisodePreloadTriggered && nextEpisodeInfo != null && !isNetworkOffline()) {
        val preloadLeadMs = maxOf(playerSettingsUiState.streamAutoPlayTimeoutSeconds.toLong() * 1_000L, 10_000L)
            .coerceAtMost(30_000L)
        val shouldPreloadByCard = PlayerNextEpisodeRules.shouldShowNextEpisodeCard(
            positionMs = playbackSnapshot.positionMs + preloadLeadMs,
            durationMs = playbackSnapshot.durationMs,
            skipIntervals = skipIntervals,
            thresholdMode = playerSettingsUiState.nextEpisodeThresholdMode,
            thresholdPercent = playerSettingsUiState.nextEpisodeThresholdPercent,
            thresholdMinutesBeforeEnd = playerSettingsUiState.nextEpisodeThresholdMinutesBeforeEnd,
        )
        val shouldPreloadByEnd = playbackSnapshot.durationMs > 0L &&
            (playbackSnapshot.durationMs - playbackSnapshot.positionMs) <= preloadLeadMs
        val postCreditsSkipStartMs = PlayerNextEpisodeRules.postCreditsSkipStartMs(
            skipIntervals = skipIntervals,
            durationMs = playbackSnapshot.durationMs,
        )
        val shouldPreloadByPostCreditsSkip = postCreditsSkipStartMs != null &&
            playbackSnapshot.positionMs + preloadLeadMs >= postCreditsSkipStartMs
        if (shouldPreloadByCard || shouldPreloadByEnd || shouldPreloadByPostCreditsSkip) {
            preloadNextEpisodeSources()
        }
    }
    return playbackSnapshot.isEnded || isPastNextEpisodeThreshold(playbackSnapshot.positionMs)
}

private fun PlayerScreenRuntime.isPastNextEpisodeThreshold(positionMs: Long): Boolean =
    PlayerNextEpisodeRules.shouldShowNextEpisodeCard(
        positionMs = positionMs,
        durationMs = playbackSnapshot.durationMs,
        skipIntervals = skipIntervals,
        thresholdMode = playerSettingsUiState.nextEpisodeThresholdMode,
        thresholdPercent = playerSettingsUiState.nextEpisodeThresholdPercent,
        thresholdMinutesBeforeEnd = playerSettingsUiState.nextEpisodeThresholdMinutesBeforeEnd,
    )

private const val SEEK_LANDED_MS = 2_000L

/** A seek that hasn't landed by then has failed, or never will: it no longer holds the next episode. */
internal const val NEXT_EPISODE_SEEK_LIMIT_MS = 10_000L

/** A seek of the viewer, or of a party, from [fromMs] to [targetMs]. The player tells of the old place until it has landed. */
internal class NextEpisodeSeek(private val fromMs: Long, private val targetMs: Long, private val fromEnd: Boolean) {
    /** Nearer to the target than to where it began: a source can land beside it, and one that can't seek plays on. */
    fun hasLanded(snapshot: PlayerPlaybackSnapshot): Boolean = when {
        // The end from before the seek, or a new one.
        snapshot.isEnded -> !fromEnd
        snapshot.isLoading -> false
        else -> abs(snapshot.positionMs - targetMs) <= maxOf(abs(snapshot.positionMs - fromMs), SEEK_LANDED_MS)
    }
}

/** The next episode on its way by itself stops. Whether it starts is decided again once nothing [holdsNextEpisode]. */
internal fun PlayerScreenRuntime.holdNextEpisodeByItself() {
    if (!nextEpisodeAutoPlayAutomatic) return
    if (nextEpisodeAutoPlayJob?.isActive == true || nextEpisodePreparation != null) nextEpisodeHeld = true
    cancelNextEpisodeAutoPlay()
}

/**
 * The viewer drags the timeline. The Usenet engine keeps one session: once that of the next episode opens, the one on
 * screen can't load any more. So with a Usenet link [usenetOnScreen] the next one stops before the viewer goes elsewhere.
 * One they tapped or picked goes on.
 */
internal fun PlayerScreenRuntime.scrubTimeline(
    positionMs: Long,
    usenetOnScreen: Boolean = UsenetPlayback.isEngineUrl(activeSourceUrl),
) {
    isScrubbingTimeline = true
    scrubbingPositionMs = positionMs
    if (usenetOnScreen) holdNextEpisodeByItself()
}

/**
 * As in [scrubTimeline], for a seek to before the credits. What is held then waits until the seek has landed, or for
 * [NEXT_EPISODE_SEEK_LIMIT_MS]; an episode that has ended may give no new answer, so it is decided again right then.
 */
internal fun PlayerScreenRuntime.nextEpisodeFollowsSeek(
    targetMs: Long,
    usenetOnScreen: Boolean = UsenetPlayback.isEngineUrl(activeSourceUrl),
) {
    if (!usenetOnScreen) return
    if (!isPastNextEpisodeThreshold(targetMs)) holdNextEpisodeByItself()
    if (!nextEpisodeHeld) return
    val seek = NextEpisodeSeek(playbackSnapshot.positionMs, targetMs, fromEnd = playbackSnapshot.isEnded)
    nextEpisodeSeek = seek
    scope.launch {
        delay(NEXT_EPISODE_SEEK_LIMIT_MS)
        // It has landed, or a later one has its own time.
        if (nextEpisodeSeek !== seek) return@launch
        nextEpisodeSeek = null
        followNextEpisodeThreshold()
    }
}

/** Its source is searched for, its countdown runs, or the source chosen is being prepared. */
internal val PlayerScreenRuntime.isNextEpisodeOnItsWay: Boolean
    get() = nextEpisodeAutoPlaySearching || nextEpisodeAutoPlayCountdown != null || nextEpisodePreparation != null

/** Not the next one: the viewer picked it in the list, and its source is being prepared. */
internal val PlayerScreenRuntime.isPickedEpisodeOnItsWay: Boolean
    get() = nextEpisodePreparation != null && preparesPickedEpisode

/** Longer than the two minutes Usenet may take over all its releases. */
internal const val NEXT_EPISODE_PREPARATION_LIMIT_MS = 150_000L
private const val NEXT_EPISODE_WAIT_STEP_MS = 250L

/**
 * Gets a source ready to play. For the [nextEpisode], or one the viewer picked instead, that counts as on its way, until
 * it has opened or failed; after [NEXT_EPISODE_PREPARATION_LIMIT_MS] it is given up with a message, as it holds back the
 * sleep timer. Else it is the [PlayerScreenRuntime.sourcePreparation]; one that starts another in turn is replaced by it,
 * not cancelled.
 */
internal fun PlayerScreenRuntime.launchPreparation(nextEpisode: Boolean, prepare: suspend CoroutineScope.() -> Unit): Job {
    if (!nextEpisode) {
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                prepare()
            } finally {
                if (sourcePreparation === coroutineContext[Job]) sourcePreparation = null
            }
        }
        sourcePreparation = job
        job.start()
        return job
    }
    val job = scope.launch(start = CoroutineStart.LAZY, block = prepare)
    nextEpisodePreparation = job
    scope.launch {
        val tooSlow = withTimeoutOrNull(NEXT_EPISODE_PREPARATION_LIMIT_MS) { job.join() } == null
        if (tooSlow) job.cancel()
        // Opened or cancelled, it is gone from here.
        if (nextEpisodePreparation !== job) return@launch
        nextEpisodePreparation = null
        nextEpisodeFailed(tooSlow, picked = preparesPickedEpisode)
    }
    job.start()
    return job
}

/** From now on it doesn't start by itself; a tap on its card tries again. Its source has told what went wrong, unless [tooSlow]. */
internal fun PlayerScreenRuntime.nextEpisodeFailed(tooSlow: Boolean, picked: Boolean = false) {
    if (!picked) nextEpisodeFailedId = nextEpisodeInfo?.videoId
    if (tooSlow) NuvioToastController.show(episodeTooSlowLabel)
}

/** Hands over what was prepared at [url] with [open]. When it doesn't come to play, whatever the reason, it is [drop]ped. */
internal suspend fun PlayerScreenRuntime.openOrDrop(url: String?, drop: (String) -> Unit, open: suspend () -> Unit) {
    try {
        open()
    } finally {
        if (url != null && url != activeSourceUrl) drop(url)
    }
}

/** With every later choice, and when something else plays: the source chosen before doesn't open any more. */
internal fun PlayerScreenRuntime.cancelSourcePreparation() {
    sourcePreparation?.cancel()
    sourcePreparation = null
}

/** Also when the viewer picks another source or episode meanwhile: that one opens. */
internal fun PlayerScreenRuntime.cancelNextEpisodePreparation() {
    nextEpisodePreparation?.cancel()
    nextEpisodePreparation = null
    preparesPickedEpisode = false
}

/**
 * A tap on the card while the next episode is on its way already: the same search goes on, as the viewer's choice. So the
 * episode plays also when they had paused, and nothing that holds back an automatic start drops it.
 */
internal fun PlayerScreenRuntime.viewerTakesNextEpisode() {
    if (nextEpisodeInfo?.hasAired != true) return
    cancelSourceFallback()
    sleepTimer.viewerChose()
    nextEpisodeAskedByViewer = true
    nextEpisodeAutoPlayAutomatic = false
}

/** Whether a next episode requested [automatic]ally still opens by itself, not because the viewer tapped its card since. */
internal fun PlayerScreenRuntime.opensNextByItself(automatic: Boolean): Boolean = automatic && !nextEpisodeAskedByViewer

/**
 * Whether the next episode requested during [playbackKey] may still open. Null as in [isAtNextEpisodeThreshold]. Never for
 * the [guest] of a Watch Party, also when they had tapped its card before they joined.
 */
internal fun PlayerScreenRuntime.stillWantsNextEpisode(
    playbackKey: PlaybackKey,
    nextVideoId: String,
    automatic: Boolean,
    guest: Boolean = isPartyControlLocked,
): Boolean? =
    when {
        playbackKey != activePlaybackKey || nextEpisodeInfo?.videoId != nextVideoId || guest -> false
        !opensNextByItself(automatic) -> true
        !playerSettingsUiState.streamAutoPlayNextEpisodeEnabled || nextEpisodeCardDismissed -> false
        else -> isAtNextEpisodeThreshold()
    }

/**
 * [stillWantsNextEpisode], once that can be told or the episode has ended. The caller limits the time. Reads the player
 * itself on every turn: with the app in the background no effect would start again. With [playsOnlyBuffer] the episode on
 * screen can't load any more, so nothing is waited for. A viewer who goes back has stopped it before ([scrubTimeline]).
 */
internal suspend fun PlayerScreenRuntime.awaitNextEpisode(
    playbackKey: PlaybackKey,
    nextVideoId: String,
    automatic: Boolean,
    playsOnlyBuffer: Boolean = false,
): Boolean {
    while (true) {
        stillWantsNextEpisode(playbackKey, nextVideoId, automatic)?.let { return it }
        if (playsOnlyBuffer) return true
        if (playbackSnapshot.isEnded && playbackSnapshotKey == activePlaybackKey && !isScrubbingTimeline && errorMessage == null) return true
        delay(NEXT_EPISODE_WAIT_STEP_MS)
    }
}

/**
 * Opens the prepared [episodeId]: the next one only when it still may, and by itself not while the player loads. One
 * [picked] in the list opens anyway, also for the guest of a Watch Party, who may watch something else.
 */
internal suspend fun PlayerScreenRuntime.openPreparedEpisode(
    playbackKey: PlaybackKey,
    episodeId: String,
    automatic: Boolean,
    picked: Boolean = false,
    playsOnlyBuffer: Boolean = false,
    open: () -> Unit,
) {
    currentCoroutineContext().ensureActive()
    if (picked || awaitNextEpisode(playbackKey, episodeId, automatic, playsOnlyBuffer)) open() else cancelNextEpisodeAutoPlay()
}

/** The viewer has the sources of another episode than [videoId] open in the list: the results shown there stay. */
internal fun PlayerScreenRuntime.readsSourcesOfAnother(videoId: String?): Boolean =
    showEpisodesPanel && episodeStreamsPanelState.showStreams && episodeStreamsPanelState.selectedEpisode?.id != videoId

/** Nothing starts by itself now, also as a source the viewer chose comes first. It is decided again once this is over. */
internal val PlayerScreenRuntime.holdsNextEpisode: Boolean
    get() = sleepTimer.holdsNextEpisode || sourcePreparation != null || nextEpisodeSeek != null ||
        readsSourcesOfAnother(nextEpisodeInfo?.videoId)

/**
 * The viewer opens the sources of [videoId] in the list. Those of another episode take the place of the results the search
 * for the next one reads, so that search ends, and the app starts it again only once the list is closed ([holdsNextEpisode]).
 * The sources of the next episode itself are the ones the search reads: it goes on, and a source the viewer picks ends it.
 * An episode the viewer asked for that is being prepared already needs no results any more and goes on too.
 */
internal fun PlayerScreenRuntime.viewerReadsSourcesOf(videoId: String) {
    if (videoId == nextEpisodeInfo?.videoId) return
    cancelNextEpisodePreload()
    if (nextEpisodeAutoPlayJob?.isActive != true && !(nextEpisodeAutoPlayAutomatic && isNextEpisodeOnItsWay)) return
    cancelNextEpisodeAutoPlay()
    nextEpisodeHeld = true
}

/** With every answer of the player: shows or hides the card of the next episode, and starts or stops opening it by itself. */
internal fun PlayerScreenRuntime.followNextEpisodeThreshold() {
    val isDue = if (nextEpisodeInfo == null || nextEpisodeCardDismissed || sleepTimer.hasStopped) false else isAtNextEpisodeThreshold()
    if (nextEpisodeAutoPlayAutomatic &&
        // A guest who has just joined doesn't get it, so it doesn't take the Usenet session either.
        (isDue == false || !playerSettingsUiState.streamAutoPlayNextEpisodeEnabled || isPartyControlLocked)
    ) {
        cancelNextEpisodeAutoPlay()
    }
    // A stall changes nothing, and while an episode the viewer picked is on its way the next one is out.
    if (isDue == null || isPickedEpisodeOnItsWay) return
    if (!isDue) nextEpisodeHeld = false
    // Without a network each try would only look for its download again.
    val holds = holdsNextEpisode || (nextEpisodeNeedsNetwork && isNetworkOffline())
    if (decidesNextEpisode(isDue, showNextEpisodeCard, nextEpisodeHeld, holds)) {
        showNextEpisodeCard = true
        nextEpisodeHeld = false
        nextEpisodeNeedsNetwork = false
        val autoPlayNextEpisode = playerSettingsUiState.streamAutoPlayNextEpisodeEnabled
        val nextEpisodeHasAired = nextEpisodeInfo?.hasAired == true
        when {
            // Only the party host advances episodes, so guests get neither autoplay nor the prompt.
            isPartyControlLocked -> Unit
            nextEpisodeFailedId == nextEpisodeInfo?.videoId -> Unit
            holdsNextEpisode -> nextEpisodeHeld = true
            shouldEnterStillWatchingPrompt(
                stillWatchingEnabled = playerSettingsUiState.stillWatchingEnabled,
                autoPlayNextEpisodeEnabled = autoPlayNextEpisode,
                nextEpisodeHasAired = nextEpisodeHasAired,
                consecutiveAutoPlayCount = consecutiveAutoPlayCount,
                threshold = playerSettingsUiState.stillWatchingEpisodeThreshold,
            ) -> enterStillWatchingPrompt()
            autoPlayNextEpisode && nextEpisodeHasAired -> playNextEpisode(automatic = true)
        }
    } else if (!isDue && (stillWatchingCountdown == null || nextEpisodeInfo == null)) {
        showNextEpisodeCard = false
        cancelStillWatchingPrompt()
    }
}

internal fun PlayerScreenRuntime.cancelNextEpisodeAutoPlay() {
    nextEpisodeAutoPlayJob?.cancel()
    nextEpisodeAutoPlayJob = null
    cancelNextEpisodePreparation()
    nextEpisodeAutoPlayAutomatic = false
    nextEpisodeAskedByViewer = false
    nextEpisodeAutoPlaySearching = false
    nextEpisodeAutoPlaySourceName = null
    nextEpisodeAutoPlayCountdown = null
}

internal fun CoroutineScope.launchPlayerNextEpisodeAutoPlay(
    previousJob: Job?,
    nextEpisodeInfo: NextEpisodeInfo?,
    allEpisodes: List<MetaVideo>,
    parentMetaId: String,
    parentMetaType: String,
    contentType: String?,
    settings: PlayerSettingsUiState,
    currentStreamBingeGroup: String?,
    onDownloadedEpisodeSelected: (DownloadItem, MetaVideo) -> Unit,
    /** The source auto-play picked, the episode, and the sources tried before the source. */
    onEpisodeStreamSelected: suspend (StreamItem, MetaVideo, PlayerSourceFallbackTried) -> Unit,
    onManualSelectionRequired: suspend (MetaVideo) -> Unit,
    /** There is no network, and the episode isn't downloaded. */
    onNoNetwork: () -> Unit,
    onSearchingChanged: (Boolean) -> Unit,
    onSourceNameChanged: (String?) -> Unit,
    onCountdownChanged: (Int?) -> Unit,
    onNextEpisodeCardVisibleChanged: (Boolean) -> Unit,
): Job? {
    val nextVideoId = nextEpisodeInfo?.videoId ?: return null
    val nextVideo = allEpisodes.firstOrNull { video -> video.id == nextVideoId } ?: return null
    if (nextEpisodeInfo.hasAired != true) return null

    val downloadedNextEpisode = DownloadsRepository.findPlayableDownload(
        parentMetaId = parentMetaId,
        seasonNumber = nextVideo.season,
        episodeNumber = nextVideo.episode,
        videoId = nextVideo.id,
    )
    if (downloadedNextEpisode != null) {
        onDownloadedEpisodeSelected(downloadedNextEpisode, nextVideo)
        return null
    }

    // Offline: the auto-play fan-out is a network search, so skip it entirely.
    if (isNetworkOffline()) {
        onNoNetwork()
        return null
    }

    previousJob?.cancel()
    onSearchingChanged(true)
    onSourceNameChanged(null)
    onCountdownChanged(null)

    val type = contentType ?: parentMetaType
    val request = PlayerStreamsRepository.requestToken(type, nextVideo.id, nextVideo.season, nextVideo.episode)
    // The list of episodes uses the same state: another episode's results count as none.
    fun foundStreams(): List<StreamItem> =
        PlayerStreamsRepository.episodeStreamsState.value.onlyFor(request).groups.flatMap { it.streams }
    val shouldAutoSelectInManualMode =
        settings.streamAutoPlayMode == StreamAutoPlayMode.MANUAL &&
            (
                settings.streamAutoPlayNextEpisodeEnabled ||
                    settings.streamAutoPlayPreferBingeGroup
                )

    val bingeGroupOnlyManualMode =
        shouldAutoSelectInManualMode &&
            (!settings.streamAutoPlayNextEpisodeEnabled ||
                !settings.streamAutoPlayNextEpisodeFallbackEnabled) &&
            settings.streamAutoPlayPreferBingeGroup

    val effectiveMode = if (shouldAutoSelectInManualMode) {
        StreamAutoPlayMode.FIRST_STREAM
    } else {
        settings.streamAutoPlayMode
    }
    val effectiveSource = if (shouldAutoSelectInManualMode) {
        StreamAutoPlaySource.ALL_SOURCES
    } else {
        settings.streamAutoPlaySource
    }
    val effectiveSelectedAddons = if (shouldAutoSelectInManualMode) {
        emptySet()
    } else {
        settings.streamAutoPlaySelectedAddons
    }
    val effectiveSelectedPlugins = if (shouldAutoSelectInManualMode) {
        emptySet()
    } else {
        settings.streamAutoPlaySelectedPlugins
    }
    val effectiveRegex = if (shouldAutoSelectInManualMode) {
        ""
    } else {
        settings.streamAutoPlayRegex
    }
    val preferredBingeGroup = if (settings.streamAutoPlayPreferBingeGroup) {
        currentStreamBingeGroup
    } else {
        null
    }

    return launch {
        // Connectivity may have dropped between the request and the actual search.
        if (isNetworkOffline()) {
            onSearchingChanged(false)
            onNoNetwork()
            return@launch
        }

        PlayerStreamsRepository.loadEpisodeStreams(
            type = type,
            parentMetaId = parentMetaId,
            videoId = nextVideo.id,
            season = nextVideo.season,
            episode = nextVideo.episode,
        )

        if (effectiveMode == StreamAutoPlayMode.MANUAL) {
            onSearchingChanged(false)
            onNextEpisodeCardVisibleChanged(false)
            onManualSelectionRequired(nextVideo)
            return@launch
        }

        val installedAddonNames = AddonRepository.uiState.value.addons
            .enabledAddons()
            .map { it.displayTitle }
            .toSet() + UsenetPlayback.autoPlayAddonNames()
        val debridSettings = DebridSettingsRepository.snapshot()

        val timeoutSeconds = settings.streamAutoPlayTimeoutSeconds
        var autoSelectTriggered = false
        var timeoutElapsed = false
        var selectedStream: StreamItem? = null
        val autoSelectSettled = CompletableDeferred<Unit>()

        fun settleAutoSelect() {
            if (!autoSelectSettled.isCompleted) {
                autoSelectSettled.complete(Unit)
            }
        }

        fun selectStream(stream: StreamItem) {
            autoSelectTriggered = true
            selectedStream = stream
            settleAutoSelect()
        }

        fun finishWithoutSelection() {
            autoSelectTriggered = true
            settleAutoSelect()
        }

        fun trySelectStream(streams: List<StreamItem>): StreamItem? =
            StreamAutoPlaySelector.selectAutoPlayStream(
                streams = streams,
                mode = effectiveMode,
                regexPattern = effectiveRegex,
                source = effectiveSource,
                installedAddonNames = installedAddonNames,
                selectedAddons = effectiveSelectedAddons,
                selectedPlugins = effectiveSelectedPlugins,
                preferredBingeGroup = preferredBingeGroup,
                preferBingeGroupInSelection = settings.streamAutoPlayPreferBingeGroup,
                bingeGroupOnly = bingeGroupOnlyManualMode,
                debridEnabled = debridSettings.canResolvePlayableLinks,
                activeResolverProviderId = debridSettings.activeResolverProviderId,
            )

        fun tryBingeGroupOnly(streams: List<StreamItem>): StreamItem? {
            if (preferredBingeGroup == null || !settings.streamAutoPlayPreferBingeGroup) return null
            return StreamAutoPlaySelector.selectAutoPlayStream(
                streams = streams,
                mode = effectiveMode,
                regexPattern = effectiveRegex,
                source = effectiveSource,
                installedAddonNames = installedAddonNames,
                selectedAddons = effectiveSelectedAddons,
                selectedPlugins = effectiveSelectedPlugins,
                preferredBingeGroup = preferredBingeGroup,
                preferBingeGroupInSelection = true,
                bingeGroupOnly = true,
                debridEnabled = debridSettings.canResolvePlayableLinks,
                activeResolverProviderId = debridSettings.activeResolverProviderId,
            )
        }

        val innerJob = launch {
            PlayerStreamsRepository.episodeStreamsState.collectLatest { state ->
                if (state.requestToken != request) return@collectLatest
                if (state.groups.isEmpty() && state.isAnyLoading) return@collectLatest

                val allStreams = state.groups.flatMap { it.streams }

                if (autoSelectTriggered) {
                    // Already resolved.
                } else if (timeoutElapsed) {
                    if (allStreams.isNotEmpty()) {
                        val candidate = trySelectStream(allStreams)
                        if (candidate != null) {
                            selectStream(candidate)
                        }
                    }
                } else if (allStreams.isNotEmpty()) {
                    val earlyMatch = tryBingeGroupOnly(allStreams)
                    if (earlyMatch != null) {
                        selectStream(earlyMatch)
                    }
                }

                if (!autoSelectTriggered && !state.isAnyLoading) {
                    if (allStreams.isNotEmpty()) {
                        val candidate = trySelectStream(allStreams)
                        if (candidate != null) {
                            selectStream(candidate)
                        }
                    }
                    if (!autoSelectTriggered) {
                        finishWithoutSelection()
                    }
                    return@collectLatest
                }

                if (autoSelectTriggered) return@collectLatest
            }
        }

        val timeoutMs = timeoutSeconds * 1_000L
        val isBoundedTimeout = timeoutSeconds in 1..30

        if (isBoundedTimeout) {
            // If streams are already cached (preload), autoSelectSettled
            // completes immediately. Don't wait the full timeout in that case.
            val settled = kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { autoSelectSettled.await() }
            if (settled == null) {
                timeoutElapsed = true
                if (!autoSelectTriggered) {
                    val allStreams = foundStreams()
                    if (allStreams.isNotEmpty()) {
                        val candidate = trySelectStream(allStreams)
                        if (candidate != null) {
                            selectStream(candidate)
                        }
                    }
                }
            }
            innerJob.cancel()
            if (selectedStream == null && !autoSelectTriggered) {
                finishWithoutSelection()
            }
        } else {
            timeoutElapsed = true
            if (!autoSelectTriggered) {
                val allStreams = foundStreams()
                if (allStreams.isNotEmpty()) {
                    trySelectStream(allStreams)?.let(::selectStream)
                }
            }
            val completed = withTimeoutOrNull(NEXT_EPISODE_HARD_TIMEOUT_MS) { autoSelectSettled.await() }
            innerJob.cancel()
            if (completed == null && !autoSelectTriggered) {
                val allStreams = foundStreams()
                if (allStreams.isNotEmpty()) {
                    selectedStream = trySelectStream(allStreams)
                }
                finishWithoutSelection()
            }
        }

        // A debrid result that cannot be played (expired, no longer cached, a failed resolve) moves
        // on to the next source auto selection would pick when falling back is on, the way the
        // stream screen does. Only the last failure is shown.
        val resolveRun = selectedStream?.let { stream ->
            resolveWithSourceFallback<StreamItem, DirectDebridPlayableResult>(
                first = stream,
                maxSources = if (settings.streamAutoPlayFallbackActive) settings.streamAutoPlayFallbackMaxSources else 0,
                resolve = { candidate ->
                    when (
                        val result = DirectDebridPlaybackResolver.resolveToPlayableStream(
                            candidate,
                            nextVideo.season,
                            nextVideo.episode,
                        )
                    ) {
                        is DirectDebridPlayableResult.Success -> PlayerSourceResolveAttempt.Resolved(result.stream)
                        else -> PlayerSourceResolveAttempt.Failed(result)
                    }
                },
                nextCandidate = { failed, triedKeys ->
                    nextSourceFallbackCandidate(
                        streams = foundStreams(),
                        settings = settings,
                        triedKeys = triedKeys,
                        failedAddonId = failed.addonId,
                        failedInfoHash = failed.p2pInfoHash,
                    )
                },
            )
        }
        resolveRun?.failure?.let { result ->
            result.toastMessage()?.let { NuvioToastController.show(it) }
            PlayerStreamsRepository.loadEpisodeStreams(
                type = type,
                parentMetaId = parentMetaId,
                videoId = nextVideo.id,
                season = nextVideo.season,
                episode = nextVideo.episode,
                forceRefresh = true,
            )
        }
        val selected = resolveRun?.resolved
        onSearchingChanged(false)
        if (selected != null) {
            onSourceNameChanged((selected.name?.takeIf { it.isNotBlank() } ?: selected.addonName).trim())
            for (i in 3 downTo 1) {
                onCountdownChanged(i)
                delay(1000)
            }
            // Its card goes when the episode opens. While the source is prepared, and when that fails, it stays.
            onEpisodeStreamSelected(selected, nextVideo, resolveRun.tried)
            onCountdownChanged(null)
            onSourceNameChanged(null)
        } else {
            onManualSelectionRequired(nextVideo)
            onNextEpisodeCardVisibleChanged(false)
        }
    }
}

internal fun PlayerScreenRuntime.preloadNextEpisodeSources() {
    if (nextEpisodePreloadTriggered) return
    val nextEp = nextEpisodeInfo ?: return
    if (nextEp.hasAired != true) return
    // Tried again once that list is closed.
    if (readsSourcesOfAnother(nextEp.videoId)) return
    val type = contentType ?: return
    // Offline: preloading streams is a network search; retry once connectivity returns.
    if (isNetworkOffline()) return

    nextEpisodePreloadTriggered = true
    nextEpisodePreloadJob?.cancel()
    nextEpisodePreloadJob = scope.launch {
        PlayerStreamsRepository.loadEpisodeStreams(
            type = type,
            parentMetaId = parentMetaId,
            videoId = nextEp.videoId,
            season = nextEp.season,
            episode = nextEp.episode
        )
    }
}

internal fun PlayerScreenRuntime.cancelNextEpisodePreload() {
    nextEpisodePreloadJob?.cancel()
    nextEpisodePreloadJob = null
    nextEpisodePreloadTriggered = false
}
