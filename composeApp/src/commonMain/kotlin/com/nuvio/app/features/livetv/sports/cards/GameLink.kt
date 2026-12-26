package com.nuvio.app.features.livetv.sports.cards

import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.player.PlayerBusy
import com.nuvio.app.features.player.PlayerKind
import com.nuvio.app.features.player.PlayerSeamState

/**
 * Whether a tapped game notification goes to the game's channel in the open player, as a tapped card does. If not, the
 * game's page opens. A player the viewer made small leaves the page visible and can't change its channel from there.
 */
internal fun gameLinkGoesToChannel(player: PlayerSeamState, game: GameState?, startMs: Long, nowMs: Long): Boolean =
    player.open && player.kind == PlayerKind.LIVE && player.busy != PlayerBusy.PICTURE_IN_PICTURE &&
        (game == GameState.LIVE || (game == GameState.PRE && startMs - nowMs <= GAME_PLAY_LEAD_MS))

/**
 * No channel could be opened for the link: whether the player still plays, so that it stays. False: it stands still, is
 * small or is gone, and the game's page opens. Null: it can't be told yet, a stream is being opened again.
 */
internal fun gameLinkPlayerStays(player: PlayerSeamState): Boolean? {
    if (!player.open || player.kind != PlayerKind.LIVE || player.viewerPaused) return false
    return when (player.busy) {
        PlayerBusy.ERROR, PlayerBusy.ENDED, PlayerBusy.PICTURE_IN_PICTURE -> false
        PlayerBusy.PAUSED, PlayerBusy.LOADING, PlayerBusy.APP_IN_BACKGROUND -> null
        PlayerBusy.WATCH_PARTY, PlayerBusy.LOCKED, PlayerBusy.PANEL_OPEN, PlayerBusy.CONTROLS_VISIBLE, null -> true
    }
}
