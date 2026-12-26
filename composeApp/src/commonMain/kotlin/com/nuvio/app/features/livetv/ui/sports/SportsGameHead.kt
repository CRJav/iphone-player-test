package com.nuvio.app.features.livetv.ui.sports

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.NuvioProgressBar
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.livetv.multiview.isMultiviewSupported
import com.nuvio.app.features.livetv.sports.ChannelMatch
import com.nuvio.app.features.livetv.sports.GameExtras
import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.livetv.sports.League
import com.nuvio.app.features.livetv.sports.Side
import com.nuvio.app.features.livetv.sports.Sport
import com.nuvio.app.features.livetv.sports.SportCards
import com.nuvio.app.features.livetv.sports.SportsCatalog
import com.nuvio.app.features.livetv.sports.SportsEvent
import com.nuvio.app.features.livetv.sports.SportsFollows
import com.nuvio.app.features.livetv.sports.Standings
import com.nuvio.app.features.livetv.sports.TeamInfo
import com.nuvio.app.navigation.nativeNavigationBarVisible
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_back
import nuvio.composeapp.generated.resources.iptv_sports_live
import nuvio.composeapp.generated.resources.iptv_sports_postponed
import nuvio.composeapp.generated.resources.iptv_sports_win_chance_short
import nuvio.composeapp.generated.resources.livetv_sports
import nuvio.composeapp.generated.resources.livetv_sports_hide_scores
import nuvio.composeapp.generated.resources.livetv_sports_open_multiview
import nuvio.composeapp.generated.resources.livetv_sports_settings
import nuvio.composeapp.generated.resources.livetv_sports_show_scores
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/*
 * The top of a game's page: the header with its icons, the wash in the game's colours, the
 * scoreboard, the Watch button and the grid of the game's actions.
 */

/** Dark text on the white Watch button. */
private val WatchInk = Color(0xFF0A0F1C)
private val WatchWhite = Color(0xFFF8FAFC)

/** How far down the page the wash reaches, the status bar included. */
private val WASH_HEIGHT = 380.dp

/** Actions in one row of the grid. */
private const val ACTIONS_PER_ROW = 4

/**
 * Back with the sport's name, then Multiview (where supported), hide or show scores and Sports
 * settings. Without a background, so the wash shows behind it. When the phone's own bar shows
 * Back and the title, only the icons are drawn.
 */
@Composable
internal fun GameHeader(
    league: League?,
    hideScores: Boolean,
    onBack: () -> Unit,
    onOpenMultiview: () -> Unit,
    onToggleScores: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val nativeBar = nativeNavigationBarVisible()
    val title = league?.let { l -> SportCards.cardFor(l)?.let { stringResource(it.nameRes) } ?: l.name } ?: stringResource(Res.string.livetv_sports)
    Row(
        modifier = Modifier.fillMaxWidth()
            .padding(horizontal = NuvioTokens.Space.s16)
            .padding(top = if (nativeBar) 0.dp else tokens.spacing.screenTop, bottom = NuvioTokens.Space.s8),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
    ) {
        if (nativeBar) Spacer(Modifier.weight(1f)) else {
            Box(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(NuvioTokens.Radius.md))
                        .clickable(onClickLabel = stringResource(Res.string.action_back), role = Role.Button, onClick = onBack)
                        .padding(end = NuvioTokens.Space.s8),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s6),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(Res.string.action_back), tint = Color.White, modifier = Modifier.size(22.dp))
                    Text(title, style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (isMultiviewSupported) HeaderIcon(Icons.Filled.GridView, stringResource(Res.string.livetv_sports_open_multiview), onOpenMultiview)
        HeaderIcon(
            if (hideScores) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
            stringResource(if (hideScores) Res.string.livetv_sports_show_scores else Res.string.livetv_sports_hide_scores),
            onToggleScores,
        )
        HeaderIcon(Icons.Filled.Tune, stringResource(Res.string.livetv_sports_settings), onOpenSettings)
    }
}

@Composable
private fun HeaderIcon(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier.size(44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(21.dp)) }
}

/**
 * The cards' wash behind the top of the page (the two teams' colours, or the league's), fading into
 * the background. It leaves with the scoreboard, the first item of [listState]'s list.
 */
@Composable
internal fun GameWash(sides: List<Side>, league: League?, listState: LazyListState) {
    val background = MaterialTheme.nuvio.colors.background
    Box(
        Modifier.fillMaxWidth().height(WASH_HEIGHT)
            .graphicsLayer {
                clip = true
                val first = listState.layoutInfo.visibleItemsInfo.firstOrNull()
                alpha = when {
                    first == null -> 1f
                    listState.firstVisibleItemIndex > 0 -> 0f
                    else -> 1f - (listState.firstVisibleItemScrollOffset.toFloat() / first.size.coerceAtLeast(1)).coerceIn(0f, 1f)
                }
            }
            .sportsCardBackground(sides, league, "gradient")
            .background(Brush.verticalGradient(0.2f to background.copy(alpha = 0f), 1f to background)),
    )
}

/**
 * The scoreboard, on the page's wash: the league with the state, the two teams either side (tap one
 * for its card) with the score or the start time in the middle, then when it is and the TV networks.
 */
@Composable
internal fun Scoreboard(
    ev: SportsEvent,
    sides: List<Side>,
    follows: SportsFollows,
    tables: Map<String, Standings>,
    extras: GameExtras?,
    matches: List<ChannelMatch>,
    now: Long,
    use24h: Boolean,
    hide: Boolean,
    onTeam: (TeamInfo) -> Unit,
) {
    val league = SportsCatalog.league(ev.leagueId)
    val sport = league?.sport ?: Sport.OTHER
    val showScore = ev.hasScore && !hide
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = NuvioTokens.Space.s4),
        verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s12),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8)) {
            league?.let { Text(it.name, style = MaterialTheme.typography.titleSmall, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)) }
            if (sides.size == 2) {
                when (ev.state) {
                    GameState.LIVE -> SportsBadge(if (showScore) stringResource(Res.string.iptv_sports_live) + " " + cornerStatus(ev, use24h, hide) else stringResource(Res.string.iptv_sports_live), SportsLiveRed)
                    GameState.PRE -> SportsBadge(if (ev.hasTime) countdownLabel(ev.startMs, now) else ev.displayNote() ?: startLabel(ev, use24h), Color.Black.copy(alpha = 0.35f))
                    else -> SportsBadge(cornerStatus(ev, use24h, hide), Color.Black.copy(alpha = 0.35f))
                }
            } else {
                when (ev.state) {
                    GameState.LIVE -> SportsBadge(stringResource(Res.string.iptv_sports_live), SportsLiveRed)
                    else -> SportsBadge(cornerStatus(ev, use24h, hide), Color.Black.copy(alpha = 0.35f))
                }
            }
        }
        if (sides.size == 2) {
            val table = tables[ev.leagueId]
            Row(verticalAlignment = Alignment.CenterVertically) {
                sides.forEachIndexed { i, s ->
                    if (i == 1) {
                        if (showScore) {
                            val score = "${sides[0].score ?: "–"} – ${sides[1].score ?: "–"}"
                            Text(score, style = MaterialTheme.typography.displaySmall, fontSize = scoreSize(score), lineHeight = scoreSize(score) * 1.1f, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.padding(horizontal = NuvioTokens.Space.s4))
                        } else {
                            Text(if (ev.state == GameState.PRE && ev.hasTime) startLabel(ev, use24h) else if (sport.homeFirst) "v" else "at", style = MaterialTheme.typography.headlineSmall, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.padding(horizontal = NuvioTokens.Space.s4))
                        }
                    }
                    val followed = follows.followsTeam(ev.leagueId, s.team.id)
                    val sub = when {
                        ev.state == GameState.PRE && !hide && sport == Sport.AMERICAN_FOOTBALL ->
                            listOfNotNull(s.record, preGameLine(s, table, extras)).joinToString(" · ")
                        ev.state == GameState.PRE && !hide -> preGameLine(s, table, extras)
                        !hide -> table?.placeParts(s.team.id)?.first?.let { listOfNotNull(it, s.record).joinToString(" · ") } ?: s.record
                        else -> null
                    }
                    Column(
                        modifier = Modifier.weight(1f).clip(RoundedCornerShape(NuvioTokens.Radius.md)).clickable(onClickLabel = s.team.name) { onTeam(s.team) }.padding(vertical = NuvioTokens.Space.s4),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s6),
                    ) {
                        TeamLogo(s.team, 72.dp)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s4)) {
                            Text(
                                s.rankedName + (if (followed) " ★" else ""),
                                style = MaterialTheme.typography.titleSmall, color = Color.White,
                                fontWeight = if (!hide && ev.state == GameState.POST && s.winner) FontWeight.Black else FontWeight.Bold,
                                maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            OffenseMarker(s, sport, !hide && ev.state == GameState.LIVE, size = 20.dp)
                        }
                        sub?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center) }
                    }
                }
            }
        } else {
            Text(eventHeadline(ev, league), style = MaterialTheme.typography.titleLarge, color = Color.White, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            ev.about?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.85f), maxLines = 4, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center) }
        }
        if (ev.state == GameState.LIVE) NuvioProgressBar(progress = progressOf(ev, now), height = NuvioTokens.Space.s3, modifier = Modifier.padding(horizontal = NuvioTokens.Space.s8))
        val whenText = when (ev.state) {
            GameState.LIVE -> null
            GameState.PRE -> if (ev.hasTime) dayWord(ev.startMs, now) + " " + startLabel(ev, use24h) else ev.displayNote()
            GameState.POST -> dayWord(ev.startMs, now)
            GameState.OFF -> ev.displayStatus() ?: stringResource(Res.string.iptv_sports_postponed)
        }
        // The channel of yours the game is on first (before it starts), then the TV networks.
        val shownNetworks = (listOfNotNull(matches.firstOrNull()?.channel?.name?.takeIf { it.isNotBlank() && ev.state == GameState.PRE }) + ev.broadcasts).distinct().take(3)
        val line = listOfNotNull(whenText, ev.displaySubtitle()?.takeIf { sides.size == 2 }, shownNetworks.joinToString(", ").ifBlank { null }).joinToString(" · ")
        if (line.isNotBlank()) Text(line, style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.9f), textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        ev.situation?.takeIf { !hide }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.9f), textAlign = TextAlign.Center) }
    }
}

/** The score as large as it fits between two logos: "2 – 0", "112 – 108", "245/6 – 240/8". */
private fun scoreSize(score: String): TextUnit = when {
    score.length <= 5 -> 46.sp
    score.length <= 7 -> 38.sp
    score.length <= 9 -> 30.sp
    score.length <= 13 -> 22.sp
    else -> 16.sp
}

/** Before a game: "3rd · WWDLW · 62% win" for one side, from the table and the game's extras. */
@Composable
private fun preGameLine(s: Side, table: Standings?, x: GameExtras?): String? {
    val row = table?.find(s.team.id)?.second
    val form = x?.form?.firstOrNull { it.teamId == s.team.id || it.team.equals(s.team.name, true) }?.results?.joinToString("") { it.take(1) } ?: row?.form
    val win = if (s.home) x?.homeWin else x?.awayWin
    return listOfNotNull(row?.pos?.let { Standings.ordinal(it) }, form?.takeLast(5)?.uppercase()?.takeIf { it.isNotEmpty() }, win?.let { stringResource(Res.string.iptv_sports_win_chance_short, it.roundToInt()) })
        .joinToString(" · ").ifBlank { null }
}

/** Watch (or play the replay), across the page. */
@Composable
internal fun GameWatchButton(label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp).clip(RoundedCornerShape(27.dp)).background(WatchWhite).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = NuvioTokens.Space.s16),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = WatchInk, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(NuvioTokens.Space.s8))
        Text(label, style = MaterialTheme.typography.titleMedium, color = WatchInk, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** One action of the grid. [on]: whether it's switched on; null for one that only opens something. */
internal class GameAction(val icon: ImageVector, val label: String, val on: Boolean? = null, val onClick: () -> Unit)

/** The game's actions, four in a row, icon over label. Plain rows: the page itself scrolls. */
@Composable
internal fun GameActionGrid(actions: List<GameAction>) {
    Column(verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8)) {
        actions.chunked(ACTIONS_PER_ROW).forEach { row ->
            Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8)) {
                row.forEach { GameActionTile(it, Modifier.weight(1f).fillMaxHeight()) }
                repeat(ACTIONS_PER_ROW - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun GameActionTile(action: GameAction, modifier: Modifier) {
    val tokens = MaterialTheme.nuvio
    val on = action.on
    val color = if (on == true) tokens.colors.onAccent else Color.White
    Column(
        modifier = modifier.heightIn(min = 68.dp).clip(RoundedCornerShape(16.dp))
            .background(if (on == true) tokens.colors.accent else Color.White.copy(alpha = 0.1f))
            .semantics { if (on != null) selected = on }
            .clickable(role = Role.Button, onClick = action.onClick)
            .padding(horizontal = NuvioTokens.Space.s2, vertical = NuvioTokens.Space.s8),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s6, Alignment.CenterVertically),
    ) {
        Icon(action.icon, contentDescription = null, tint = color, modifier = Modifier.size(21.dp))
        Text(action.label, style = MaterialTheme.typography.labelMedium, color = color, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}
