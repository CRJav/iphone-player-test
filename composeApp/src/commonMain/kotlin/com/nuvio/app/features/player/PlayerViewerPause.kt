package com.nuvio.app.features.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.party.PartyRepository
import com.nuvio.app.isIphone

/**
 * On an iPhone a film or episode the viewer paused stays paused, in the new design and the old ones: when they come back
 * to the app, and when the app opens its stream again or another source for it. Only the viewer starts it again.
 * Everything else plays as ever, and a Watch Party decides over the film it watches, [partyPlays], not over another one.
 */
internal fun keepsViewerPause(kind: PlayerKind, plays: String, partyPlays: String?, iphone: Boolean = isIphone): Boolean =
    iphone && kind == PlayerKind.FILM_OR_EPISODE && partyPlays != plays

/** [keepsViewerPause] for what this player plays now. */
internal val PlayerScreenRuntime.keepsPause: Boolean
    get() = keepsViewerPause(
        kind = playerKindOf(isContinuousLivePlayback, isLiveTv, args.contentType, parentMetaType),
        plays = partyKey,
        partyPlays = PartyRepository.state.value.party?.media?.key,
    )

/**
 * The same for a source that is about to open. The next episode of what the party watches is still the party's: that is
 * told to it only once the episode is on screen.
 */
internal val PlayerScreenRuntime.keepsPauseWhenOpening: Boolean
    get() = keepsPause && !isNextInParty(partyPreviousKey, PartyRepository.state.value.party?.media?.key)

internal fun isNextInParty(playedBefore: String?, partyPlays: String?): Boolean = partyPlays != null && partyPlays == playedBefore

/**
 * After a party the viewer's pause counts again, unless another member has started the film since: then it goes on, also
 * when it still buffers.
 */
internal fun staysPausedAfterParty(keepsPause: Boolean, viewerPaused: Boolean, shouldPlay: Boolean): Boolean =
    viewerPaused && !(keepsPause && shouldPlay)

/** The party is over, or there was none. */
internal fun PlayerScreenRuntime.leavesParty(keepsPause: Boolean) {
    // Else a film that buffers just now would be paused at the next load by the app.
    viewerPaused = staysPausedAfterParty(keepsPause, viewerPaused, shouldPlay)
    // When the party ended with the phone locked, the engine still went by the party on return and played. It hears of the
    // pause only here, after that or before it.
    if (keepsPause && viewerPaused) {
        playerController?.pause()
        playerController?.stayPausedOnReturn()
    }
}

/** Whether a source that opens now plays. The sleep timer's pause counts like the viewer's. */
internal fun playsWhenOpened(keepsPause: Boolean, viewerPaused: Boolean, timerPaused: Boolean): Boolean =
    !timerPaused && !(keepsPause && viewerPaused)

/** What the viewer opens plays, and so does the next episode after one that has ended. Another source for the same film does not come here. */
internal fun endsViewerPause(automatic: Boolean, itemEnded: Boolean): Boolean = !automatic || itemEnded

/** Another source or episode is about to open: chosen by the viewer, or [automatic]ally the next episode. */
internal fun PlayerScreenRuntime.opensAnother(automatic: Boolean = false) {
    if (endsViewerPause(automatic, playbackSnapshot.isEnded)) viewerPaused = false
}

/** Tells the engine. On iPhone it knows best who paused: only it knows its own pause when the app goes away. */
@Composable
internal fun PlayerScreenRuntime.BindViewerPause() {
    // Read anew with every change of the party.
    val keeps = PartyRepository.state.collectAsStateWithLifecycle().value.let { keepsPause }
    LaunchedEffect(playerController, keeps) {
        playerController?.keepViewerPause(keeps)
        // The place outlasts a reload by the app too, except where a party says where the film is.
        playerController?.keepPlaceOnReload(keeps)
    }
}
