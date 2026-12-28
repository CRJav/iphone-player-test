package com.nuvio.app.features.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.party.PartyRepository
import com.nuvio.app.isIphone

/**
 * On an iPhone a film or episode the viewer paused stays paused, in the new design and the old ones: when they come back
 * to the app, and when the app opens its stream again or another source for it. Only the viewer starts it again.
 * Everything else plays as ever, and in a Watch Party the party decides.
 */
internal fun keepsViewerPause(kind: PlayerKind, inParty: Boolean, iphone: Boolean = isIphone): Boolean =
    iphone && kind == PlayerKind.FILM_OR_EPISODE && !inParty

/** [keepsViewerPause] for what this player plays now. */
internal val PlayerScreenRuntime.keepsPause: Boolean
    get() = keepsPauseOutsideParty && PartyRepository.state.value.party == null

/** The same where no party decides over this film: there is none, or it watches something else. */
internal val PlayerScreenRuntime.keepsPauseOutsideParty: Boolean
    get() = keepsViewerPause(
        kind = playerKindOf(isContinuousLivePlayback, isLiveTv, args.contentType, parentMetaType),
        inParty = false,
    )

/** After a party the viewer's pause counts again; a film that plays by then goes on. */
internal fun staysPausedAfterParty(keepsPause: Boolean, viewerPaused: Boolean, isPlaying: Boolean): Boolean =
    keepsPause && viewerPaused && !isPlaying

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
    val inParty = PartyRepository.state.collectAsStateWithLifecycle().value.party != null
    LaunchedEffect(playerController, inParty) {
        playerController?.keepViewerPause(keepsPause)
    }
}
