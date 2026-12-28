package com.nuvio.app.features.player

import com.nuvio.app.isIphone

/**
 * Who gets the player's new design: films and episodes on an iPhone, while its switch is on.
 * Live TV, catch-up, recordings and sports clips are another [PlayerKind] and keep the player as it was.
 */
internal fun usesNewPlayerDesign(enabled: Boolean, kind: PlayerKind, iphone: Boolean = isIphone): Boolean =
    enabled && iphone && kind == PlayerKind.FILM_OR_EPISODE

/** [usesNewPlayerDesign] for what this player plays now. */
internal val PlayerScreenRuntime.hasNewDesign: Boolean
    get() = usesNewPlayerDesign(
        enabled = playerSettingsUiState.newPlayerDesign,
        kind = playerKindOf(isContinuousLivePlayback, isLiveTv, args.contentType, parentMetaType),
    )
