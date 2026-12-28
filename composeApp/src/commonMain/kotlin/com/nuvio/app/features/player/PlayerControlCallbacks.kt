package com.nuvio.app.features.player

import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.party.PartyRepository
import com.nuvio.app.features.player.skip.creditsStartSeconds
import com.nuvio.app.features.servers.ServerStreams
import com.nuvio.app.isIos

// What the player's buttons and its settings menu both do. An action that is null is not offered now.

internal fun PlayerScreenRuntime.openAudioPanel() {
    refreshTracks()
    showAudioModal = true
}

internal fun PlayerScreenRuntime.openSubtitlePanel() {
    refreshTracks()
    showSubtitleModal = true
}

internal val PlayerScreenRuntime.videoSettingsAction: (() -> Unit)?
    get() = if (isIos) {
        {
            showVideoSettingsModal = true
            controlsVisible = true
        }
    } else {
        null
    }

internal val PlayerScreenRuntime.sourcesAction: (() -> Unit)?
    get() = if (activeVideoId != null) { { openSourcesPanel() } } else null

internal val PlayerScreenRuntime.chaptersAction: (() -> Unit)?
    get() = if (chapters.isNotEmpty()) { { openChaptersPanel() } } else null

@Composable
internal fun PlayerScreenRuntime.partyAction(): (() -> Unit)? =
    if (partyOffered && PartyRepository.available.collectAsStateWithLifecycle().value) {
        { openPartyPanel() }
    } else {
        null
    }

internal val PlayerScreenRuntime.externalPlayerAction: (() -> Unit)?
    get() = args.onOpenInExternalPlayer
        // External players cannot be handed ClearKey keys (or a portal's single-use links).
        ?.takeUnless { activeStalkerMediaPolicy != null || ServerStreams.isServerSourceId(activeProviderAddonId) || activeStream?.behaviorHints?.clearKeys != null }
        ?.let { openExternal ->
            {
                val loadedSubtitles = addonSubtitles
                    .takeIf { it.isNotEmpty() }
                    ?.map { sub ->
                        SubtitleInput(
                            url = sub.url,
                            name = buildString {
                                if (!sub.addonName.isNullOrBlank()) append("[${sub.addonName}] ")
                                append(sub.display)
                            },
                            lang = sub.language,
                        )
                    }
                PlayerStreamsRepository.pauseSearchForPlayback()
                openExternal(
                    ExternalPlayerPlaybackRequest(
                        sourceUrl = activeSourceUrl,
                        title = title,
                        streamTitle = activeStreamTitle,
                        sourceHeaders = activeSourceHeaders,
                        resumePositionMs = playbackSnapshot.positionMs,
                        durationMs = playbackSnapshot.durationMs.takeIf { it > 0L },
                        playbackSession = playbackSession,
                        subtitles = loadedSubtitles,
                        season = activeSeasonNumber,
                        episode = activeEpisodeNumber,
                        episodeTitle = activeEpisodeTitle,
                        contentEndSeconds = contentEndMarkerIntervals().creditsStartSeconds(),
                    ),
                )
            }
        }

internal val PlayerScreenRuntime.submitIntroAction: (() -> Unit)?
    get() = if (
        isSeries &&
        playerSettingsUiState.introSubmitEnabled &&
        playerSettingsUiState.introDbApiKey.isNotBlank()
    ) {
        { showSubmitIntroModal = true }
    } else {
        null
    }

internal val PlayerScreenRuntime.switchEngineAction: (() -> Unit)?
    get() = if (playerController?.playbackEngine != null && !playingSavedPlaylistDocument) {
        { showSwitchEngineConfirm = true }
    } else {
        null
    }
