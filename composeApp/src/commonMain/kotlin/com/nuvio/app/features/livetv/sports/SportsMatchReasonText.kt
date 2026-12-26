package com.nuvio.app.features.livetv.sports

import androidx.compose.runtime.Composable
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.iptv_sports_replay_condensed
import nuvio.composeapp.generated.resources.iptv_sports_replay_full_game
import nuvio.composeapp.generated.resources.livetv_sports_from_addon
import nuvio.composeapp.generated.resources.livetv_sports_highlights
import nuvio.composeapp.generated.resources.livetv_sports_match_channel_name
import nuvio.composeapp.generated.resources.livetv_sports_match_guide
import nuvio.composeapp.generated.resources.livetv_sports_match_league_network
import nuvio.composeapp.generated.resources.livetv_sports_match_listed_by_espn
import nuvio.composeapp.generated.resources.livetv_sports_match_your_channel
import nuvio.composeapp.generated.resources.livetv_sports_match_your_pick
import nuvio.composeapp.generated.resources.livetv_sports_video_condensed_game
import nuvio.composeapp.generated.resources.livetv_sports_video_play
import nuvio.composeapp.generated.resources.livetv_sports_video_recap
import nuvio.composeapp.generated.resources.livetv_sports_video_replay
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** A match reason in the current language, for showing on screen. */
@Composable
fun MatchReason.text(): String = when (this) {
    is MatchReason.Guide -> stringResource(Res.string.livetv_sports_match_guide, title)
    MatchReason.ChannelName -> stringResource(Res.string.livetv_sports_match_channel_name)
    is MatchReason.ListedByEspn -> stringResource(Res.string.livetv_sports_match_listed_by_espn, network)
    is MatchReason.YourChannel -> stringResource(Res.string.livetv_sports_match_your_channel, label)
    MatchReason.YourPick -> stringResource(Res.string.livetv_sports_match_your_pick)
    MatchReason.LeagueNetwork -> stringResource(Res.string.livetv_sports_match_league_network)
    is MatchReason.FromAddon -> stringResource(Res.string.livetv_sports_from_addon, addon)
    is MatchReason.Video -> videoReasonText(kind, from, clock)
    is MatchReason.Legacy -> text
}

/** A replay or highlight kind in the current language. */
@Composable
fun videoKindText(kind: VideoKind): String = stringResource(videoKindRes(kind))

internal fun videoKindRes(kind: VideoKind): StringResource =
    when (kind) {
        VideoKind.FULL_GAME -> Res.string.iptv_sports_replay_full_game
        VideoKind.REPLAY -> Res.string.livetv_sports_video_replay
        VideoKind.CONDENSED -> Res.string.iptv_sports_replay_condensed
        VideoKind.CONDENSED_GAME -> Res.string.livetv_sports_video_condensed_game
        VideoKind.RECAP -> Res.string.livetv_sports_video_recap
        VideoKind.HIGHLIGHTS -> Res.string.livetv_sports_highlights
        VideoKind.PLAY -> Res.string.livetv_sports_video_play
    }

/**
 * This video named by its kind ([kindText]) and [ev]'s teams instead of its own title, which can
 * give the result away: for Hide scores, in the player too.
 */
internal fun ChannelMatch.withNeutralName(ev: SportsEvent, sides: List<Side>, kindText: String): ChannelMatch {
    val teams = if (sides.size == 2) sides.joinToString(" – ") { it.team.name } else ev.title
    return copy(channel = channel.copy(name = "$kindText: $teams"))
}

@Composable
private fun videoReasonText(kind: VideoKind, from: String, clock: String?): String =
    listOfNotNull(videoKindText(kind), from, clock).joinToString(" · ")
