package com.nuvio.app.features.livetv.ui.sports.replays

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.nuvio.app.features.livetv.sports.SportsEvent
import com.nuvio.app.features.livetv.sports.replays.FightReplayQuery
import com.nuvio.app.features.player.PlayerLaunch

/** Full replays of a finished fight evening. Searches while it is shown and stops when it leaves. */
@Composable
internal fun FightReplaySection(query: FightReplayQuery, onPlay: (PlayerLaunch) -> Unit, modifier: Modifier = Modifier) {
}

/** Full replays of a finished game. Searches while it is shown and stops when it leaves. */
@Composable
internal fun GameReplaySection(event: SportsEvent, onPlay: (PlayerLaunch) -> Unit, modifier: Modifier = Modifier) {
}
