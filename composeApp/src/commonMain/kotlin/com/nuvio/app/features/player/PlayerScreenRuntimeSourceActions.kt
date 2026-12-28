package com.nuvio.app.features.player

import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.debrid.DirectDebridPlayableResult
import com.nuvio.app.features.debrid.DirectDebridPlaybackResolver
import com.nuvio.app.features.debrid.toastMessage
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.downloads.DownloadItem
import com.nuvio.app.features.downloads.DownloadSubtitles
import com.nuvio.app.features.downloads.DownloadsRepository
import com.nuvio.app.features.p2p.P2pSettingsRepository
import com.nuvio.app.features.p2p.P2pStreamingEngine
import com.nuvio.app.features.servers.ServerPlayback
import com.nuvio.app.features.servers.serverPlaybackMessage
import com.nuvio.app.features.streams.StreamBehaviorHints
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.StreamLinkCacheRepository
import com.nuvio.app.features.streams.StreamsUiState
import com.nuvio.app.features.streams.YouTubeStreamResolver
import com.nuvio.app.features.usenet.UsenetPlayback
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import com.nuvio.app.features.watchprogress.buildPlaybackVideoId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.youtube_resolution_failed
import org.jetbrains.compose.resources.getString

/** Keeps portal commands and sessions out of the generic URL/engine path. */
private fun PlayerScreenRuntime.resolveStalkerForPlayer(
    stream: StreamItem,
    videoId: String?,
    nextEpisode: Boolean = false,
    onResolved: suspend (StreamItem) -> Unit,
): Boolean {
    if (stream.stalkerStream == null) {
        if (stream.url?.let(com.nuvio.app.features.livetv.stalker.StalkerGateway::isLocator) != true) return false
        NuvioToastController.show("This Stalker stream needs to be refreshed from its provider.")
        return true
    }
    if (stream.stalkerMediaPolicy != null) return false
    credentialRefreshJob?.cancel()
    credentialRefreshJob = launchPreparation(nextEpisode) {
        try { onResolved(com.nuvio.app.features.livetv.ondemand.OnDemandPlayback.resolveStreamForPlayback(stream, videoId)) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { NuvioToastController.show(com.nuvio.app.features.livetv.ondemand.OnDemandPlayback.resolutionError(failure)) }
    }
    return true
}

internal fun PlayerScreenRuntime.resolveDebridForPlayer(
    stream: StreamItem,
    season: Int?,
    episode: Int?,
    nextEpisode: Boolean = false,
    onResolved: suspend (StreamItem) -> Unit,
    onStale: () -> Unit,
): Boolean {
    if (!DirectDebridPlaybackResolver.shouldResolveToPlayableStream(stream)) return false
    launchPreparation(nextEpisode) {
        val resolved = DirectDebridPlaybackResolver.resolveToPlayableStream(
            stream = stream,
            season = season,
            episode = episode,
        )
        when (resolved) {
            is DirectDebridPlayableResult.Success -> onResolved(resolved.stream)
            else -> {
                resolved.toastMessage()?.let { NuvioToastController.show(it) }
                if (resolved == DirectDebridPlayableResult.Stale) {
                    onStale()
                }
            }
        }
    }
    return true
}

internal fun PlayerScreenRuntime.prepareServerForPlayer(
    stream: StreamItem,
    nextEpisode: Boolean = false,
    onPrepared: suspend (StreamItem) -> Unit,
): Boolean {
    if (!stream.needsServerPreparation) return false
    launchPreparation(nextEpisode) {
        runCatching { ServerPlayback.prepare(stream) }
            .onFailure { if (it is CancellationException) throw it }
            .onSuccess { onPrepared(it) }
            .onFailure { NuvioToastController.show(it.serverPlaybackMessage()) }
    }
    return true
}

/**
 * Opens a Usenet [stream] picked in the player. With Automatic Usenet fallback on, a release that
 * fails gives way to the next one in [shown], the list it was picked from.
 */
internal fun PlayerScreenRuntime.prepareUsenetForPlayer(
    stream: StreamItem,
    season: Int?,
    episode: Int?,
    shown: List<StreamItem>,
    nextEpisode: Boolean = false,
    onPrepared: suspend (StreamItem) -> Unit,
): Boolean {
    if (!stream.needsUsenetPreparation) return false
    launchPreparation(nextEpisode) {
        val (prepared, session) = try {
            val session = UsenetPlayback.fallbackSession(stream, shown)
            UsenetPlayback.prepareWithFallback(session, stream, season, episode) { message ->
                NuvioToastController.show(message)
            } to session
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            NuvioToastController.show(UsenetPlayback.failureMessage(error))
            return@launchPreparation
        }
        val url = prepared.playableDirectUrl
        openOrDrop(url, drop = UsenetPlayback::drop) { onPrepared(prepared) }
        // Until then the release that plays keeps its own.
        if (url == activeSourceUrl) usenetFallbackSession = session
    }
    return true
}

internal fun PlayerScreenRuntime.resolveYouTubeForPlayer(
    stream: StreamItem,
    nextEpisode: Boolean = false,
    onResolved: suspend (StreamItem) -> Unit,
): Boolean {
    if (stream.youTubeIdToResolve == null) return false
    launchPreparation(nextEpisode) {
        val resolved = YouTubeStreamResolver.Default.resolve(stream)
        if (resolved == null) {
            NuvioToastController.show(getString(Res.string.youtube_resolution_failed))
            return@launchPreparation
        }
        onResolved(resolved)
    }
    return true
}

internal fun PlayerScreenRuntime.p2pSentinelUrl(infoHash: String, fileIdx: Int?): String =
    "torrent://$infoHash${fileIdx?.let { "?index=$it" }.orEmpty()}"

internal fun PlayerScreenRuntime.isP2pStream(stream: StreamItem): Boolean =
    stream.needsLocalDebridResolve && stream.p2pInfoHash != null

internal fun PlayerScreenRuntime.openExternalSourceUrl(stream: StreamItem): Boolean {
    if (!stream.shouldOpenExternally) return false
    val url = stream.externalOpenUrl ?: return false
    val openExternalUrl = args.onOpenExternalUrl ?: return false
    openExternalUrl(url)
    showSourcesPanel = false
    showEpisodesPanel = false
    showChaptersPanel = false
    controlsVisible = true
    PlayerStreamsRepository.pauseSearchForPlayback()
    return true
}

internal fun StreamItem.playerSourceIdentityKey(): String? {
    serverTarget?.let { target -> return "server:${target.item.encode()}:${target.mediaSourceId.orEmpty()}" }
    // The same release before and after the Usenet engine opened it.
    nzbUrl?.trim()?.takeIf { it.isNotBlank() }?.let { nzb -> return "nzb:$nzb:${fileMustInclude.orEmpty()}" }
    p2pInfoHash?.trim()?.lowercase()?.takeIf { it.isNotBlank() }?.let { hash ->
        return "torrent:$hash:${p2pFileIdx ?: -1}"
    }

    clientResolve?.let { resolve ->
        val raw = resolve.stream?.raw
        val keyParts = listOf(
            addonId,
            resolve.service,
            resolve.serviceIndex?.toString(),
            resolve.infoHash?.trim()?.lowercase(),
            resolve.fileIdx?.toString(),
            resolve.magnetUri,
            resolve.torrentName,
            resolve.filename,
            raw?.torrentName,
            raw?.filename,
            raw?.size?.toString(),
            behaviorHints.filename,
            behaviorHints.videoSize?.toString(),
            streamLabel,
            streamSubtitle,
        ).map { it.orEmpty().trim() }
        if (keyParts.any { it.isNotBlank() }) {
            return "resolve:${keyParts.joinToString("|")}"
        }
    }

    behaviorHints.videoHash?.trim()?.takeIf { it.isNotBlank() }?.let { hash ->
        return "hash:$addonId:$hash:${behaviorHints.videoSize ?: ""}:${behaviorHints.filename.orEmpty()}"
    }

    playableDirectUrl?.trim()?.takeIf { it.isNotBlank() }?.let { url ->
        return "url:$url"
    }

    val fallbackParts = listOf(
        addonId,
        addonName,
        streamLabel,
        streamSubtitle.orEmpty(),
        behaviorHints.filename.orEmpty(),
        behaviorHints.videoSize?.toString().orEmpty(),
        sourceName.orEmpty(),
        sources.joinToString(","),
    ).map { it.trim() }
    return fallbackParts
        .takeIf { parts -> parts.any { it.isNotBlank() } }
        ?.joinToString(separator = "|", prefix = "meta:")
}

internal fun PlayerScreenRuntime.stopActiveP2pStream() {
    if (activeTorrentInfoHash != null || p2pResolvedSourceUrl != null) {
        P2pStreamingEngine.stopStream()
    }
    activeTorrentInfoHash = null
    activeTorrentFileIdx = null
    activeTorrentFilename = null
    activeTorrentTrackers = emptyList()
    p2pResolvedSourceUrl = null
    activeStreamFilename = null
}

/**
 * Filename used by the auto engine resolver for a direct stream, mirroring NuvioTV:
 * the stream's `behaviorHints.filename` when present, otherwise the URL path basename
 * (query string stripped, only when it looks like a file with an extension).
 */
internal fun streamPlaybackFilename(stream: StreamItem, url: String): String? =
    stream.behaviorHints.filename?.takeIf { it.isNotBlank() }
        ?: sourceFilenameFromUrl(url)

internal fun sourceFilenameFromUrl(url: String?): String? =
    url?.substringBefore('?')?.substringAfterLast('/')
        ?.takeIf { it.isNotBlank() && it.contains('.') }

internal fun PlayerScreenRuntime.saveP2pStreamForReuse(
    stream: StreamItem,
    videoId: String?,
    season: Int?,
    episode: Int?,
) {
    if (!playerSettingsUiState.streamReuseLastLinkEnabled || videoId == null) return
    val infoHash = stream.p2pInfoHash ?: return
    val cacheKey = StreamLinkCacheRepository.contentKey(
        type = contentType ?: parentMetaType,
        videoId = videoId,
        parentMetaId = parentMetaId,
        season = season,
        episode = episode,
    )
    StreamLinkCacheRepository.save(
        contentKey = cacheKey,
        url = "",
        streamName = stream.streamLabel,
        addonName = stream.addonName,
        addonId = stream.addonId,
        requestHeaders = emptyMap(),
        responseHeaders = emptyMap(),
        filename = stream.behaviorHints.filename,
        videoHash = stream.behaviorHints.videoHash,
        videoSize = stream.behaviorHints.videoSize,
        infoHash = infoHash,
        fileIdx = stream.p2pFileIdx,
        sources = stream.sources,
        bingeGroup = stream.behaviorHints.bingeGroup,
        addonLogo = stream.addonLogo,
        streamDescription = stream.streamSubtitle,
        stalkerSourceId = stream.stalkerSourceId,
        stalkerStreamJson = stream.stalkerStream?.encode(),
    )
}

internal fun PlayerScreenRuntime.switchToP2pSourceStream(stream: StreamItem) {
    val infoHash = stream.p2pInfoHash ?: return
    if (!P2pSettingsRepository.isVisible) return
    if (!P2pSettingsRepository.uiState.value.p2pEnabled) {
        pendingP2pSwitch = PendingPlayerP2pSwitch(stream = stream, episode = null, isAutoPlay = false)
        return
    }
    // Also when the viewer first had to allow torrents.
    cancelSourceFallback()
    opensAnother()
    val currentPositionMs = playbackSnapshot.positionMs.coerceAtLeast(0L)
    flushWatchProgress()
    stopActiveP2pStream()
    // A newer engine session has already replaced it; otherwise the source it played is left.
    UsenetPlayback.release(activeSourceUrl)
    saveP2pStreamForReuse(
        stream = stream,
        videoId = activeVideoId,
        season = activeSeasonNumber,
        episode = activeEpisodeNumber,
    )
    externalSubtitles = stream.externalSubtitles
    activeSourceUrl = p2pSentinelUrl(infoHash, stream.p2pFileIdx)
    activeSourceAudioUrl = null
    activeSourceHeaders = emptyMap()
    activeStalkerMediaPolicy = null
    activeSourceResponseHeaders = emptyMap()
    activeStreamType = null
    activeTorrentInfoHash = infoHash
    activeTorrentFileIdx = stream.p2pFileIdx
    activeTorrentFilename = stream.behaviorHints.filename
    activeSourceFilename = stream.behaviorHints.filename
    activeTorrentTrackers = stream.p2pTrackers
    activeSourceIdentityKey = stream.playerSourceIdentityKey()
    activeStreamTitle = stream.streamLabel
    activeStreamSubtitle = stream.streamSubtitle
    activeProviderName = stream.addonName
    activeProviderAddonId = stream.addonId
    activeStream = stream
    currentStreamBingeGroup = stream.behaviorHints.bingeGroup
    activeSubtitleExtras = SubtitleRequestExtras.from(stream.behaviorHints)
    currentStreamFilename = stream.behaviorHints.filename
    currentStreamInfoHash = stream.infoHash
    activeInitialPositionMs = currentPositionMs
    activeInitialProgressFraction = null
    showSourcesPanel = false
    controlsVisible = true
    PlayerStreamsRepository.pauseSearchForPlayback()
}

internal fun PlayerScreenRuntime.switchToP2pEpisodeStream(
    stream: StreamItem,
    episode: MetaVideo,
    isAutoPlay: Boolean = false,
) {
    val infoHash = stream.p2pInfoHash ?: return
    if (!P2pSettingsRepository.isVisible) return
    if (!P2pSettingsRepository.uiState.value.p2pEnabled) {
        pendingP2pSwitch = PendingPlayerP2pSwitch(stream = stream, episode = episode, isAutoPlay = isAutoPlay)
        return
    }
    countEpisodeSwitch(isAutoPlay)
    opensAnother(automatic = isAutoPlay)
    resetEpisodePanelAndNextEpisodeState()
    flushWatchProgress()
    stopActiveP2pStream()
    // A newer engine session has already replaced it; otherwise the source it played is left.
    UsenetPlayback.release(activeSourceUrl)
    val epVideoId = episode.id
    val resume = resolveEpisodeResume(epVideoId, episode)
    saveP2pStreamForReuse(
        stream = stream,
        videoId = epVideoId,
        season = episode.season,
        episode = episode.episode,
    )
    externalSubtitles = stream.externalSubtitles
    activeSourceUrl = p2pSentinelUrl(infoHash, stream.p2pFileIdx)
    // A torrent is never an auto-selected source here, so the episode has nothing to fall back from.
    restartSourceFallback(activeSourceUrl, autoSelection = null)
    activeSourceAudioUrl = null
    activeSourceHeaders = emptyMap()
    activeStalkerMediaPolicy = null
    activeSourceResponseHeaders = emptyMap()
    activeStreamType = null
    activeTorrentInfoHash = infoHash
    activeTorrentFileIdx = stream.p2pFileIdx
    activeTorrentFilename = stream.behaviorHints.filename
    activeTorrentTrackers = stream.p2pTrackers
    activeSubtitleExtras = SubtitleRequestExtras.from(stream.behaviorHints)
    applyEpisodeStreamMetadata(stream, episode, resume)
}

/** Goes on with a source the viewer chose, now [prepared], unless they have chosen something else since. */
private suspend fun PlayerScreenRuntime.openPreparedSource(prepared: StreamItem, saveForReuse: Boolean = true) {
    currentCoroutineContext().ensureActive()
    switchToSource(prepared, saveForReuse, isPrepared = true)
}

/** @param isPrepared [stream] comes back from its own preparation, which goes on here. */
internal fun PlayerScreenRuntime.switchToSource(
    stream: StreamItem,
    saveForReuse: Boolean = true,
    isPrepared: Boolean = false,
) {
    if (!isPrepared) cancelSourcePreparation()
    cancelSourceFallback()
    // Also a search, which could open the next episode while this source is prepared.
    cancelNextEpisodeAutoPlay()
    if (stream.stalkerMediaPolicy == null) credentialRefreshJob?.cancel()
    if (resolveStalkerForPlayer(stream, activeVideoId) { openPreparedSource(it, saveForReuse) }) return
    // An engine link ends with its session, so it is never kept for reuse.
    val shownSources = PlayerStreamsRepository.sourceState.value.allStreams
    if (prepareUsenetForPlayer(stream, activeSeasonNumber, activeEpisodeNumber, shownSources) { openPreparedSource(it, saveForReuse = false) }) return
    if (prepareServerForPlayer(stream) { openPreparedSource(it) }) return
    // The resolved URL expires after a few hours, so it isn't kept for reuse.
    if (resolveYouTubeForPlayer(stream) { openPreparedSource(it, saveForReuse = false) }) return
    if (
        resolveDebridForPlayer(
            stream = stream,
            season = activeSeasonNumber,
            episode = activeEpisodeNumber,
            onResolved = { openPreparedSource(it) },
            onStale = {
                val vid = activeVideoId
                if (vid != null) {
                    PlayerStreamsRepository.loadSources(
                        type = contentType ?: parentMetaType,
                        parentMetaId = parentMetaId,
                        videoId = vid,
                        season = activeSeasonNumber,
                        episode = activeEpisodeNumber,
                        forceRefresh = true,
                    )
                }
            },
        )
    ) return
    if (isP2pStream(stream)) {
        switchToP2pSourceStream(stream)
        return
    }
    if (openExternalSourceUrl(stream)) return
    val url = stream.playableDirectUrl ?: return
    val sourceIdentityKey = stream.playerSourceIdentityKey()
    if (url == activeSourceUrl) {
        activeSourceIdentityKey = sourceIdentityKey ?: activeSourceIdentityKey
        return
    }
    opensAnother()
    val currentPositionMs = playbackSnapshot.positionMs.coerceAtLeast(0L)
    flushWatchProgress()
    stopActiveP2pStream()
    // A newer engine session has already replaced it; otherwise the source it played is left.
    UsenetPlayback.release(activeSourceUrl)
    val currentVideoId = activeVideoId
    if (saveForReuse && playerSettingsUiState.streamReuseLastLinkEnabled && currentVideoId != null) {
        saveDirectStreamForReuse(stream, url, currentVideoId, activeSeasonNumber, activeEpisodeNumber)
    }
    externalSubtitles = stream.externalSubtitles
    activeSourceUrl = url
    activeSourceAudioUrl = null
    activeSourceHeaders = sanitizePlaybackHeaders(stream.behaviorHints.proxyHeaders?.request)
    activeStalkerMediaPolicy = stream.stalkerMediaPolicy
    activeSourceResponseHeaders = sanitizePlaybackResponseHeaders(stream.behaviorHints.proxyHeaders?.response)
    activeStreamType = stream.streamType
    activeSourceIdentityKey = sourceIdentityKey
    activeSourceFilename = stream.behaviorHints.filename
    activeStreamTitle = stream.streamLabel
    activeStreamSubtitle = stream.streamSubtitle
    activeStreamFilename = streamPlaybackFilename(stream, url)
    activeProviderName = stream.addonName
    activeProviderAddonId = stream.addonId
    activeStream = stream
    currentStreamBingeGroup = stream.behaviorHints.bingeGroup
    activeSubtitleExtras = SubtitleRequestExtras.from(stream.behaviorHints, url)
    currentStreamFilename = stream.behaviorHints.filename
    currentStreamInfoHash = stream.infoHash
    activeInitialPositionMs = currentPositionMs
    activeInitialProgressFraction = null
    showSourcesPanel = false
    controlsVisible = true
    PlayerStreamsRepository.pauseSearchForPlayback()
}

/**
 * @param autoSelection non-null when auto source selection picked [stream]: the sources it tried
 * before it, so the fallback to the next matching source goes on from them.
 * @param isPrepared [stream] comes back from its own preparation, which goes on here.
 */
internal fun PlayerScreenRuntime.switchToEpisodeStream(
    stream: StreamItem,
    episode: MetaVideo,
    serverResumeMs: Long? = null,
    saveForReuse: Boolean = true,
    isAutoPlay: Boolean = false,
    autoSelection: PlayerSourceFallbackTried? = null,
    isPrepared: Boolean = false,
) {
    if (!isPrepared) cancelSourcePreparation()
    // Only auto source selection for the next episode says what it tried. Else the viewer picked this one, and nothing
    // else may open instead.
    if (autoSelection == null && !isPrepared) {
        cancelNextEpisodeAutoPlay()
        cancelSourceFallback()
        preparesPickedEpisode = true
    }
    if (stream.stalkerMediaPolicy == null) credentialRefreshJob?.cancel()
    val playbackKey = activePlaybackKey
    val picked = autoSelection == null
    if (resolveStalkerForPlayer(stream, episode.id, nextEpisode = true) {
            openPreparedEpisode(playbackKey, episode.id, isAutoPlay, picked) {
                switchToEpisodeStream(it, episode, serverResumeMs, saveForReuse, isAutoPlay = isAutoPlay, autoSelection = autoSelection, isPrepared = true)
            }
        }
    ) return
    if (
        prepareUsenetForPlayer(
            stream, episode.season, episode.episode,
            shown = PlayerStreamsRepository.episodeStreamsState.value.onlyFor(sourcesRequest(episode)).allStreams,
            nextEpisode = true,
        ) { prepared ->
            // The Usenet engine keeps one session: with this one open, that of a Usenet episode on screen is closed.
            val playsOnlyBuffer = UsenetPlayback.isEngineUrl(activeSourceUrl)
            openPreparedEpisode(playbackKey, episode.id, isAutoPlay, picked, playsOnlyBuffer) {
                switchToEpisodeStream(prepared, episode, saveForReuse = false, isAutoPlay = isAutoPlay, autoSelection = autoSelection, isPrepared = true)
            }
        }
    ) return
    if (
        prepareServerForPlayer(stream, nextEpisode = true) {
            val newerResumeMs = newerServerResumeMs(it, episode)
            openPreparedEpisode(playbackKey, episode.id, isAutoPlay, picked) {
                switchToEpisodeStream(
                    it,
                    episode,
                    serverResumeMs = newerResumeMs,
                    isAutoPlay = isAutoPlay,
                    autoSelection = autoSelection,
                    isPrepared = true,
                )
            }
        }
    ) return
    if (
        resolveYouTubeForPlayer(stream, nextEpisode = true) { resolved ->
            openPreparedEpisode(playbackKey, episode.id, isAutoPlay, picked) {
                switchToEpisodeStream(
                    resolved,
                    episode,
                    saveForReuse = false,
                    isAutoPlay = isAutoPlay,
                    autoSelection = autoSelection,
                    isPrepared = true,
                )
            }
        }
    ) return
    if (
        resolveDebridForPlayer(
            stream = stream,
            season = episode.season,
            episode = episode.episode,
            nextEpisode = true,
            onResolved = { resolvedStream ->
                openPreparedEpisode(playbackKey, episode.id, isAutoPlay, picked) {
                    switchToEpisodeStream(resolvedStream, episode, isAutoPlay = isAutoPlay, autoSelection = autoSelection, isPrepared = true)
                }
            },
            onStale = {
                if (!readsSourcesOfAnother(episode.id)) {
                    PlayerStreamsRepository.loadEpisodeStreams(
                        type = contentType ?: parentMetaType,
                        parentMetaId = parentMetaId,
                        videoId = episode.id,
                        season = episode.season,
                        episode = episode.episode,
                        forceRefresh = true,
                    )
                }
            },
        )
    ) return
    // The viewer may have tapped its card while the source was prepared.
    val byItself = opensNextByItself(isAutoPlay)
    if (isP2pStream(stream)) {
        switchToP2pEpisodeStream(stream, episode, byItself)
        return
    }
    if (openExternalSourceUrl(stream)) return
    val url = stream.playableDirectUrl ?: return
    countEpisodeSwitch(byItself)
    opensAnother(automatic = byItself)
    resetEpisodePanelAndNextEpisodeState()
    flushWatchProgress()
    stopActiveP2pStream()
    // A newer engine session has already replaced it; otherwise the source it played is left.
    UsenetPlayback.release(activeSourceUrl)
    val epVideoId = episode.id
    val resume = serverResumeMs?.let { EpisodeResume(positionMs = it, fraction = null) } ?: resolveEpisodeResume(epVideoId, episode)
    if (saveForReuse && playerSettingsUiState.streamReuseLastLinkEnabled) {
        saveDirectStreamForReuse(stream, url, epVideoId, episode.season, episode.episode)
    }
    externalSubtitles = stream.externalSubtitles
    activeSourceUrl = url
    restartSourceFallback(url, autoSelection)
    activeSourceAudioUrl = null
    activeSourceHeaders = sanitizePlaybackHeaders(stream.behaviorHints.proxyHeaders?.request)
    activeStalkerMediaPolicy = stream.stalkerMediaPolicy
    activeSourceResponseHeaders = sanitizePlaybackResponseHeaders(stream.behaviorHints.proxyHeaders?.response)
    activeStreamType = stream.streamType
    activeSubtitleExtras = SubtitleRequestExtras.from(stream.behaviorHints, url)
    applyEpisodeStreamMetadata(stream, episode, resume)
}

internal fun PlayerScreenRuntime.switchToDownloadedEpisode(
    downloadItem: DownloadItem,
    episode: MetaVideo,
    isAutoPlay: Boolean = false,
) {
    val localFileUri = DownloadsRepository.playableLocalFileUri(downloadItem) ?: return
    countEpisodeSwitch(isAutoPlay)
    opensAnother(automatic = isAutoPlay)
    resetEpisodePanelAndNextEpisodeState()
    flushWatchProgress()
    stopActiveP2pStream()
    // A newer engine session has already replaced it; otherwise the source it played is left.
    UsenetPlayback.release(activeSourceUrl)

    val fallbackVideoId = buildPlaybackVideoId(
        parentMetaId = parentMetaId,
        seasonNumber = episode.season,
        episodeNumber = episode.episode,
        fallbackVideoId = episode.id,
    )
    val resolvedVideoId = episode.id.takeIf { it.isNotBlank() } ?: fallbackVideoId
    val epEntry = WatchProgressRepository.progressForVideo(
        videoId = resolvedVideoId,
        parentMetaId = parentMetaId,
        seasonNumber = episode.season,
        episodeNumber = episode.episode,
    )
        ?.takeIf { !it.isCompleted }
    val epResumeFraction = epEntry?.progressPercent
        ?.takeIf { it > 0f }
        ?.let { (it / 100f).coerceIn(0f, 1f) }
    val epResumePositionMs = epEntry?.playerResumePositionMs?.takeIf { it > 0L } ?: 0L

    externalSubtitles = DownloadSubtitles.localSubtitles(localFileUri)
    activeSourceUrl = localFileUri
    restartSourceFallback(activeSourceUrl, autoSelection = null)
    activeSourceAudioUrl = null
    activeSourceHeaders = emptyMap()
    activeStalkerMediaPolicy = null
    activeSourceResponseHeaders = emptyMap()
    activeStreamType = null
    activeSourceIdentityKey = null
    activeSourceFilename = null
    activeStreamTitle = downloadItem.streamTitle.ifBlank {
        episode.title.ifBlank { title }
    }
    activeStreamSubtitle = downloadItem.streamSubtitle
    activeStreamFilename = sourceFilenameFromUrl(localFileUri)
    activeProviderName = downloadItem.providerName.ifBlank { downloadedLabel }
    activeProviderAddonId = downloadItem.providerAddonId
    activeStream = null
    currentStreamBingeGroup = null
    activeSubtitleExtras = null
    currentStreamFilename = null
    currentStreamInfoHash = null
    activeSeasonNumber = episode.season
    activeEpisodeNumber = episode.episode
    activeEpisodeTitle = episode.title
    activeEpisodeThumbnail = episode.thumbnail
    activePauseDescription = episode.overview
    activeVideoId = resolvedVideoId
    activeInitialPositionMs = epResumePositionMs
    activeInitialProgressFraction = epResumeFraction
    controlsVisible = true
}

internal fun PlayerScreenRuntime.playNextEpisode(automatic: Boolean = false) {
    // A tap takes the next one instead of an episode picked before.
    if (isNextEpisodeOnItsWay && (automatic || !isPickedEpisodeOnItsWay)) {
        if (!automatic) viewerTakesNextEpisode()
        return
    }
    nextEpisodePreloadTriggered = false
    val playbackKey = activePlaybackKey
    val nextVideoId = nextEpisodeInfo?.takeIf { it.hasAired }?.videoId ?: return
    nextEpisodeAskedByViewer = false
    fun isCurrentRequest(): Boolean? = stillWantsNextEpisode(playbackKey, nextVideoId, automatic)
    // Its search is over. While the player loads that waits, and stays on its way.
    suspend fun opensNow(): Boolean {
        if (isCurrentRequest() == null) {
            nextEpisodeAutoPlayCountdown = null
            nextEpisodeAutoPlaySearching = true
        }
        val opens = withTimeoutOrNull(NEXT_EPISODE_PREPARATION_LIMIT_MS) { awaitNextEpisode(playbackKey, nextVideoId, automatic) }
        if (playbackKey == activePlaybackKey) nextEpisodeAutoPlaySearching = false
        if (opens == null) nextEpisodeFailed(tooSlow = true)
        return opens == true
    }
    if (isCurrentRequest() != true) return
    cancelNextEpisodePreparation()
    if (!automatic) {
        cancelSourcePreparation()
        cancelSourceFallback()
        sleepTimer.viewerChose()
    }
    nextEpisodeHeld = false
    nextEpisodeAutoPlayAutomatic = automatic

    val job = scope.launchPlayerNextEpisodeAutoPlay(
        previousJob = nextEpisodeAutoPlayJob,
        nextEpisodeInfo = nextEpisodeInfo,
        allEpisodes = playerMetaVideos,
        parentMetaId = parentMetaId,
        parentMetaType = parentMetaType,
        contentType = contentType,
        settings = playerSettingsUiState,
        currentStreamBingeGroup = currentStreamBingeGroup,
        onDownloadedEpisodeSelected = { item, episode ->
            if (isCurrentRequest() == true) switchToDownloadedEpisode(item, episode, isAutoPlay = opensNextByItself(automatic))
        },
        onEpisodeStreamSelected = { stream, episode, tried ->
            // Auto source selection picked it, whether or not the user asked for the episode.
            if (opensNow()) {
                switchToEpisodeStream(stream, episode, isAutoPlay = opensNextByItself(automatic), autoSelection = tried)
            }
        },
        onManualSelectionRequired = { nextVideo ->
            if (opensNow()) {
                nextEpisodeCardDismissed = true
                episodeStreamsPanelState = EpisodeStreamsPanelState(
                    showStreams = true,
                    selectedEpisode = nextVideo,
                )
                showEpisodesPanel = true
            }
        },
        onNoNetwork = {
            // Tried again once the network is back.
            if (playbackKey == activePlaybackKey && opensNextByItself(automatic)) {
                nextEpisodeHeld = true
                nextEpisodeNeedsNetwork = true
            }
        },
        onSearchingChanged = {
            if (playbackKey == activePlaybackKey) nextEpisodeAutoPlaySearching = it
        },
        onSourceNameChanged = {
            if (playbackKey == activePlaybackKey) nextEpisodeAutoPlaySourceName = it
        },
        onCountdownChanged = {
            if (playbackKey == activePlaybackKey) nextEpisodeAutoPlayCountdown = it
        },
        onNextEpisodeCardVisibleChanged = {
            if (playbackKey == activePlaybackKey) showNextEpisodeCard = it
        },
    )
    if (job != null) nextEpisodeAutoPlayJob = job
}

internal fun PlayerScreenRuntime.openSourcesPanel() {
    val vid = activeVideoId ?: return
    PlayerStreamsRepository.loadSources(
        type = contentType ?: parentMetaType,
        parentMetaId = parentMetaId,
        videoId = vid,
        season = activeSeasonNumber,
        episode = activeEpisodeNumber,
    )
    showSourcesPanel = true
    showEpisodesPanel = false
    showChaptersPanel = false
    controlsVisible = false
}

internal fun PlayerScreenRuntime.openEpisodesPanel() {
    if (playerMetaVideos.isEmpty()) {
        scope.launch {
            playerMetaVideos = MetaDetailsRepository.fetch(parentMetaType, parentMetaId)?.videos ?: emptyList()
        }
    }
    showEpisodesPanel = true
    showSourcesPanel = false
    showChaptersPanel = false
    controlsVisible = false
}

private fun PlayerScreenRuntime.sourcesRequest(episode: MetaVideo): String =
    PlayerStreamsRepository.requestToken(contentType ?: parentMetaType, episode.id, episode.season, episode.episode)

/** What the list shows: never the sources of another episode than the one it is open for. */
internal val PlayerScreenRuntime.shownEpisodeStreams: StreamsUiState
    get() = episodeStreamsPanelState.selectedEpisode?.let { episodeStreamsRepoState.onlyFor(sourcesRequest(it)) } ?: episodeStreamsRepoState

/** The viewer opens the sources of [episode] in the list, or loads them again. */
internal fun PlayerScreenRuntime.openEpisodeSources(episode: MetaVideo, forceRefresh: Boolean = false) {
    viewerReadsSourcesOf(episode.id)
    PlayerStreamsRepository.loadEpisodeStreams(
        type = contentType ?: parentMetaType,
        parentMetaId = parentMetaId,
        videoId = episode.id,
        season = episode.season,
        episode = episode.episode,
        forceRefresh = forceRefresh,
    )
    episodeStreamsPanelState = EpisodeStreamsPanelState(showStreams = true, selectedEpisode = episode)
}

/** The sources in the list are closed. The results stay while the search for the next episode reads them. */
internal fun PlayerScreenRuntime.closeEpisodeSources() {
    episodeStreamsPanelState = EpisodeStreamsPanelState()
    if (nextEpisodeAutoPlayJob?.isActive != true) PlayerStreamsRepository.clearEpisodeStreams()
}

private data class EpisodeResume(val positionMs: Long, val fraction: Float?)

private fun PlayerScreenRuntime.resetEpisodePanelAndNextEpisodeState() {
    showNextEpisodeCard = false
    showSourcesPanel = false
    showEpisodesPanel = false
    showChaptersPanel = false
    episodeStreamsPanelState = EpisodeStreamsPanelState()
    nextEpisodeFailedId = null
    cancelSourcePreparation()
    cancelNextEpisodeAutoPlay()
    cancelStillWatchingPrompt()
    PlayerStreamsRepository.clearEpisodeStreams()
}

private fun PlayerScreenRuntime.episodeProgress(epVideoId: String, episode: MetaVideo): WatchProgressEntry? {
    val epResumeVideoId = buildPlaybackVideoId(
        parentMetaId = parentMetaId,
        seasonNumber = episode.season,
        episodeNumber = episode.episode,
        fallbackVideoId = epVideoId,
    )
    return WatchProgressRepository.progressForVideo(
        videoId = epVideoId.takeIf { it.isNotBlank() } ?: epResumeVideoId,
        parentMetaId = parentMetaId,
        seasonNumber = episode.season,
        episodeNumber = episode.episode,
    )
}

private suspend fun PlayerScreenRuntime.newerServerResumeMs(stream: StreamItem, episode: MetaVideo): Long? =
    ServerPlayback.newerResumePositionMs(stream.playableDirectUrl, episodeProgress(episode.id, episode)?.lastUpdatedEpochMs)

private fun PlayerScreenRuntime.resolveEpisodeResume(epVideoId: String, episode: MetaVideo): EpisodeResume {
    val epEntry = episodeProgress(epVideoId, episode)?.takeIf { !it.isCompleted }
    val epResumeFraction = epEntry?.progressPercent
        ?.takeIf { it > 0f }
        ?.let { (it / 100f).coerceIn(0f, 1f) }
    val epResumePositionMs = epEntry?.playerResumePositionMs?.takeIf { it > 0L } ?: 0L
    return EpisodeResume(positionMs = epResumePositionMs, fraction = epResumeFraction)
}

private fun PlayerScreenRuntime.applyEpisodeStreamMetadata(
    stream: StreamItem,
    episode: MetaVideo,
    resume: EpisodeResume,
) {
    activeSourceIdentityKey = stream.playerSourceIdentityKey()
    activeSourceFilename = stream.behaviorHints.filename
    activeStreamTitle = stream.streamLabel
    activeStreamSubtitle = stream.streamSubtitle
    activeStreamFilename = streamPlaybackFilename(stream, stream.playableDirectUrl.orEmpty())
    activeProviderName = stream.addonName
    activeProviderAddonId = stream.addonId
    activeStream = stream
    currentStreamBingeGroup = stream.behaviorHints.bingeGroup
    currentStreamFilename = stream.behaviorHints.filename
    currentStreamInfoHash = stream.infoHash
    activeSeasonNumber = episode.season
    activeEpisodeNumber = episode.episode
    activeEpisodeTitle = episode.title
    activeEpisodeThumbnail = episode.thumbnail
    activePauseDescription = episode.overview
    activeVideoId = episode.id
    activeInitialPositionMs = resume.positionMs
    activeInitialProgressFraction = resume.fraction
    controlsVisible = true
}

internal fun PlayerScreenRuntime.saveDirectStreamForReuse(
    stream: StreamItem,
    url: String,
    videoId: String,
    season: Int?,
    episode: Int?,
) {
    if (stream.serverTarget != null || UsenetPlayback.isEngineUrl(url)) return
    val cacheKey = StreamLinkCacheRepository.contentKey(
        type = contentType ?: parentMetaType,
        videoId = videoId,
        parentMetaId = parentMetaId,
        season = season,
        episode = episode,
    )
    StreamLinkCacheRepository.save(
        contentKey = cacheKey,
        url = url,
        streamName = stream.streamLabel,
        addonName = stream.addonName,
        addonId = stream.addonId,
        requestHeaders = sanitizePlaybackHeaders(stream.behaviorHints.proxyHeaders?.request),
        responseHeaders = sanitizePlaybackResponseHeaders(stream.behaviorHints.proxyHeaders?.response),
        filename = stream.behaviorHints.filename,
        videoHash = stream.behaviorHints.videoHash,
        videoSize = stream.behaviorHints.videoSize,
        infoHash = stream.p2pInfoHash,
        fileIdx = stream.p2pFileIdx,
        bingeGroup = stream.behaviorHints.bingeGroup,
        streamType = stream.streamType,
        contentLanguage = contentLanguage,
        addonLogo = stream.addonLogo,
        streamDescription = stream.streamSubtitle,
        stalkerSourceId = stream.stalkerSourceId,
        stalkerStreamJson = stream.stalkerStream?.encode(),
        clearKeys = stream.behaviorHints.clearKeys,
    )
}
