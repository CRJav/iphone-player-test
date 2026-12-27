package com.nuvio.app.features.livetv.ui.sports

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.NuvioProgressBar
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.livetv.sports.ChannelMatch
import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.livetv.sports.Side
import com.nuvio.app.features.livetv.sports.Sport
import com.nuvio.app.features.livetv.sports.SportsCatalog
import com.nuvio.app.features.livetv.sports.SportsDates
import com.nuvio.app.features.livetv.sports.SportsEvent
import com.nuvio.app.features.livetv.sports.SportsEventListings
import com.nuvio.app.features.livetv.sports.SportsFollows
import com.nuvio.app.features.livetv.sports.SportsMatcher
import com.nuvio.app.features.livetv.sports.SportsRecordings
import com.nuvio.app.features.livetv.sports.SportsRepository
import com.nuvio.app.features.livetv.sports.SportsSettings
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.iptv_sports_live
import nuvio.composeapp.generated.resources.livetv_sports_not_on_channels
import nuvio.composeapp.generated.resources.livetv_sports_on_now
import nuvio.composeapp.generated.resources.livetv_sports_recording_set
import nuvio.composeapp.generated.resources.livetv_sports_you_follow_team
import nuvio.composeapp.generated.resources.livetv_ui_channels_n
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

// A sport's page: its games by day, and the card a two-team game has there.

private const val HOUR_MS = 3_600_000L

/** One day's games; [start] is that day's midnight on the phone. */
internal class SportGamesDay(val start: Long, val games: List<SportsEvent>)

/**
 * The games of [leagueIds]. [ahead]: today (with today's results at its end) and the days after it.
 * [finished]: the last week's results, newest first. [offChannels]: "Only on my channels" left out
 * games that would be in [ahead].
 */
internal class SportGames(
    val leagueIds: Set<String>,
    val ahead: List<SportGamesDay>,
    val finished: List<SportGamesDay>,
    val offChannels: Boolean,
)

/** [known]: SportsRepository.listingKnown. [onlyOnMyChannels]: the setting, when there are channels to go by. */
internal fun buildSportGames(
    known: List<SportsEvent>,
    leagueIds: Set<String>,
    follows: SportsFollows,
    matches: Map<String, List<ChannelMatch>>,
    onlyOnMyChannels: Boolean,
    now: Long,
): SportGames {
    val today = SportsDates.dayOf(now)
    val oldest = SportsDates.dayStart(-SportsRepository.DAYS_BACK, now)
    val ahead = HashMap<Long, MutableList<SportsEvent>>()
    val finished = HashMap<Long, MutableList<SportsEvent>>()
    var offChannels = false
    val events = SportsEventListings.visibleKnown(known.filter { it.leagueId in leagueIds }, follows, now).distinctBy { it.id }
    for (ev in events) {
        if (isOver(ev, now, today)) {
            // A date without a time: the day it ended.
            val day = SportsDates.dayOf(if (ev.hasTime) ev.startMs else minOf(ev.endMs ?: ev.startMs, now))
            if (day < oldest) continue
            finished.getOrPut(day) { ArrayList() } += ev
            if (day == today) ahead.getOrPut(today) { ArrayList() } += ev
        } else {
            if (onlyOnMyChannels && lookedForChannels(ev, now) && matches[ev.id].isNullOrEmpty() && !isMine(ev, follows)) {
                offChannels = true
                continue
            }
            // On since an earlier day: with today's.
            ahead.getOrPut(maxOf(SportsDates.dayOf(ev.startMs), today)) { ArrayList() } += ev
        }
    }
    fun turn(ev: SportsEvent) = when (ev.state) {
        GameState.LIVE -> 0
        GameState.PRE, GameState.OFF -> 1
        GameState.POST -> 2
    }
    val soonest = compareBy<SportsEvent>({ turn(it) }, { it.startMs }, { it.id })
    val latest = compareByDescending<SportsEvent> { it.startMs }.thenBy { it.id }
    return SportGames(
        leagueIds = leagueIds,
        ahead = ahead.entries.sortedBy { it.key }.map { SportGamesDay(it.key, it.value.sortedWith(soonest)) },
        finished = finished.entries.sortedByDescending { it.key }.map { SportGamesDay(it.key, it.value.sortedWith(latest)) },
        offChannels = offChannels,
    )
}

/** Over, or an old listing that never went live (its day has passed). */
private fun isOver(ev: SportsEvent, now: Long, today: Long): Boolean = when (ev.state) {
    GameState.POST -> true
    GameState.LIVE -> false
    GameState.OFF -> ev.startMs < today
    // A date only counts until 30 hours after that day began, as on the start page.
    GameState.PRE -> if (ev.hasTime) ev.startMs < today else now >= maxOf(ev.endMs ?: 0L, ev.startMs + 30 * HOUR_MS)
}

/** Channels are only looked for around now (SportsMatcher): a later game isn't "not on your channels" yet. */
internal fun lookedForChannels(ev: SportsEvent, now: Long): Boolean =
    ev.state != GameState.OFF && ev.startMs in (now - 8 * HOUR_MS)..(now + SportsMatcher.AHEAD_MS)

/** How many of your channels show [ev]; null: over, or not looked for yet. */
internal fun sportChannelCount(ev: SportsEvent, matches: Map<String, List<ChannelMatch>>, now: Long): Int? = when {
    matches.isEmpty() || ev.state == GameState.POST -> null
    else -> matches[ev.id]?.size ?: if (lookedForChannels(ev, now)) 0 else null
}

/**
 * A two-team game on a sport's page: the teams with their records at the sides, the time or the
 * score between them, then how many of your channels show it and the reminder bell. Anything
 * without two teams (a race, a fight card, a show) has [GameCard].
 */
@Composable
internal fun SportGameCard(
    ev: SportsEvent,
    follows: SportsFollows,
    settings: SportsSettings,
    now: Long,
    use24h: Boolean,
    /** How many of your channels show it (null: not looked yet). */
    channels: Int?,
    /** On when the page has more than one league's games. */
    showLeague: Boolean,
    modifier: Modifier = Modifier,
    /** Held: the game's page, when a tap plays it. */
    onHold: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val league = SportsCatalog.league(ev.leagueId)
    val sport = league?.sport ?: Sport.OTHER
    val sides = ev.ordered(sport)
    if (sides.size != 2) {
        GameCard(ev, follows, now, use24h, settings.hideScores, channels = channels, modifier = modifier, showLeague = showLeague, onHold = onHold, onClick = onClick)
        return
    }
    val showScore = ev.hasScore && !settings.hideScores
    val muted = Color.White.copy(alpha = 0.82f)
    val hasWinner = showScore && ev.state == GameState.POST && sides.any { it.winner }
    val bell = ev.state == GameState.PRE && ev.hasTime
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(tokens.colors.surface)
            .sportsCardBackground(sides, league, settings.cardDesign)
            .gameCardClicks(ev, settings, now, onHold, onClick)
            .padding(horizontal = NuvioTokens.Space.s14, vertical = NuvioTokens.Space.s12),
        verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s6),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s6)) {
            SportCardSide(sides[0], ev, sport, follows, settings.hideScores, dim = hasWinner && !sides[0].winner, muted = muted, modifier = Modifier.weight(1f))
            Column(
                modifier = Modifier.widthIn(min = 84.dp, max = 130.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s3),
            ) {
                if (ev.state == GameState.LIVE) SportsBadge(stringResource(Res.string.iptv_sports_live), SportsLiveRed)
                Text(
                    text = when {
                        showScore -> "${sides[0].score} – ${sides[1].score}"
                        ev.state == GameState.LIVE -> stringResource(Res.string.livetv_sports_on_now)
                        else -> cornerStatus(ev, use24h, settings.hideScores)
                    },
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = if (showScore) 24.sp else 19.sp, lineHeight = if (showScore) 28.sp else 23.sp),
                    color = Color.White, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                val under = when {
                    showScore -> cornerStatus(ev, use24h, settings.hideScores)
                    ev.state != GameState.PRE -> null
                    else -> ev.broadcasts.firstOrNull() ?: if (ev.hasTime) null else ev.displayNote()
                }
                if (!under.isNullOrBlank()) {
                    Text(under, style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp), color = muted, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (showLeague && league != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s4)) {
                        LeagueMark(league, 16.dp)
                        Text(league.short, style = MaterialTheme.typography.labelSmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            SportCardSide(sides[1], ev, sport, follows, settings.hideScores, dim = hasWinner && !sides[1].winner, muted = muted, modifier = Modifier.weight(1f))
        }
        ev.situation?.takeIf { !settings.hideScores && ev.state == GameState.LIVE }?.let {
            Text(it, style = MaterialTheme.typography.labelSmall, color = muted, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
        }
        if (ev.state == GameState.LIVE) NuvioProgressBar(progress = progressOf(ev, now), height = NuvioTokens.Space.s3)
        val recording = ev.state != GameState.POST && ev.hasTime && SportsRecordings.forEvent(ev) != null
        if (channels != null || bell || recording) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8)) {
                if (channels != null) SportChannelsPill(channels)
                if (recording) Icon(Icons.Filled.FiberManualRecord, contentDescription = stringResource(Res.string.livetv_sports_recording_set), tint = SportsLiveRed, modifier = Modifier.size(NuvioTokens.Icon.xs))
                Spacer(Modifier.weight(1f))
                if (bell) ReminderBell(ev, reminded = follows.reminders.any { it.eventId == ev.id }, size = 44.dp)
            }
        }
    }
}

/** A team at the side of the card: logo, name and record (left out with Hide scores: it gives results away). */
@Composable
private fun SportCardSide(side: Side, ev: SportsEvent, sport: Sport, follows: SportsFollows, hideScores: Boolean, dim: Boolean, muted: Color, modifier: Modifier) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s3)) {
        TeamLogo(side.team, 58.dp)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s4)) {
            if (follows.followsTeam(ev.leagueId, side.team.id)) {
                Icon(Icons.Filled.Star, contentDescription = stringResource(Res.string.livetv_sports_you_follow_team), tint = SportsFollowYellow, modifier = Modifier.size(14.dp))
            }
            TeamName(
                side, ranked = true,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontSize = 15.sp, color = if (dim) muted else Color.White,
                    fontWeight = if (dim) FontWeight.Medium else FontWeight.Bold, textAlign = TextAlign.Center,
                ),
                minSize = 12, maxLines = 2, modifier = Modifier.weight(1f, fill = false),
            )
            OffenseMarker(side, sport, showOffense = !hideScores && ev.state == GameState.LIVE)
        }
        side.record?.takeIf { it.isNotBlank() && !hideScores }?.let {
            Text(it, style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp), color = muted, maxLines = 1)
        }
    }
}

/** "2 channels" with a little TV, or that none of yours show it. */
@Composable
private fun SportChannelsPill(count: Int) {
    Row(
        modifier = Modifier.heightIn(min = 26.dp).clip(CircleShape).background(Color(0xFF0A0F1C).copy(alpha = 0.6f)).padding(horizontal = 9.dp, vertical = NuvioTokens.Space.s4),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s5),
    ) {
        if (count > 0) Icon(Icons.Filled.Tv, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
        Text(
            if (count > 0) pluralStringResource(Res.plurals.livetv_ui_channels_n, count, count) else stringResource(Res.string.livetv_sports_not_on_channels),
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp), color = if (count > 0) Color.White else Color.White.copy(alpha = 0.75f), fontWeight = FontWeight.SemiBold, maxLines = 1,
        )
    }
}

/** The star of a team or league you follow. */
internal val SportsFollowYellow = Color(0xFFFACC15)
