package com.nuvio.app.features.livetv.ui.sports.fantasy

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import com.nuvio.app.core.ui.Chip
import com.nuvio.app.core.ui.LocalScreenActive
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.core.ui.NuvioPrimaryButton
import com.nuvio.app.core.ui.NuvioScreenHeader
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.livetv.sports.SportsEvent
import com.nuvio.app.features.livetv.sports.SportsRepository
import com.nuvio.app.features.livetv.sports.fantasy.FantasyLive
import com.nuvio.app.features.livetv.sports.fantasy.FantasyPanel
import com.nuvio.app.features.livetv.sports.fantasy.FantasyPanelState
import com.nuvio.app.features.livetv.sports.fantasy.FantasyPanelStatus
import com.nuvio.app.features.livetv.sports.fantasy.FantasyRow
import com.nuvio.app.features.livetv.sports.fantasy.FantasyStat
import com.nuvio.app.features.livetv.sports.fantasy.FantasyStatKind
import com.nuvio.app.features.livetv.sports.fantasy.fantasyTotalText
import com.nuvio.app.features.livetv.ui.liveTvSideInsets
import com.nuvio.app.features.livetv.ui.sports.SportsBadge
import com.nuvio.app.features.livetv.ui.sports.SportsLiveRed
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_auth_link_try_again
import nuvio.composeapp.generated.resources.fantasy_connect
import nuvio.composeapp.generated.resources.fantasy_connect_hint
import nuvio.composeapp.generated.resources.fantasy_failed
import nuvio.composeapp.generated.resources.fantasy_my_team
import nuvio.composeapp.generated.resources.fantasy_no_opponent
import nuvio.composeapp.generated.resources.fantasy_no_week
import nuvio.composeapp.generated.resources.fantasy_open_game
import nuvio.composeapp.generated.resources.fantasy_opponent
import nuvio.composeapp.generated.resources.fantasy_player_unknown
import nuvio.composeapp.generated.resources.fantasy_playing
import nuvio.composeapp.generated.resources.fantasy_stat_carries
import nuvio.composeapp.generated.resources.fantasy_stat_extra_points
import nuvio.composeapp.generated.resources.fantasy_stat_field_goals
import nuvio.composeapp.generated.resources.fantasy_stat_interceptions
import nuvio.composeapp.generated.resources.fantasy_stat_pass_td
import nuvio.composeapp.generated.resources.fantasy_stat_pass_yards
import nuvio.composeapp.generated.resources.fantasy_stat_points_allowed
import nuvio.composeapp.generated.resources.fantasy_stat_receptions
import nuvio.composeapp.generated.resources.fantasy_stat_rush_yards
import nuvio.composeapp.generated.resources.fantasy_stat_sacks
import nuvio.composeapp.generated.resources.fantasy_stat_touchdowns
import nuvio.composeapp.generated.resources.fantasy_stat_yards
import nuvio.composeapp.generated.resources.fantasy_title
import nuvio.composeapp.generated.resources.fantasy_to_play
import nuvio.composeapp.generated.resources.fantasy_week
import nuvio.composeapp.generated.resources.fantasy_week_after
import nuvio.composeapp.generated.resources.fantasy_week_before
import nuvio.composeapp.generated.resources.iptv_sports_live
import nuvio.composeapp.generated.resources.layout_ratings_hide
import nuvio.composeapp.generated.resources.livetv_sports_ended
import org.jetbrains.compose.resources.stringResource

private val StartCardShape = RoundedCornerShape(24.dp)

/** The engine works for the page and the card only while they are the screen in front. [details]: as [FantasyLive.view]. [onOpened]: just after it was asked to. */
@Composable
private fun FantasyViewingEffect(details: Boolean, onOpened: () -> Unit = {}) {
    // A page of its own stays there under the game opened from it on the iPhone: only its lifecycle tells.
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val active = LocalScreenActive.current && lifecycleState.isAtLeast(Lifecycle.State.STARTED)
    val opened by rememberUpdatedState(onOpened)
    DisposableEffect(active) {
        val view = if (active) FantasyLive.view(details) else null
        if (active) opened()
        onDispose { view?.close() }
    }
}

/**
 * The connected Sleeper team's week: both totals, who still plays, and the lineup with each player's points. A tap on a
 * player opens his game ([onOpenGame]). Fantasy points show with Hide scores on too; no game's score is ever on this page.
 */
@Composable
internal fun FantasyPage(onBack: () -> Unit, onOpenGame: (SportsEvent) -> Unit, modifier: Modifier = Modifier) {
    val tokens = MaterialTheme.nuvio
    val connection = rememberFantasyConnection()
    val state by FantasyLive.panel.collectAsStateWithLifecycle()
    val settings by SportsRepository.settings.collectAsStateWithLifecycle()
    // Closing the view goes back to this week: back from a player's game, the week that was shown returns.
    var week by rememberSaveable { mutableIntStateOf(0) }
    var connecting by remember { mutableStateOf(false) }
    FantasyViewingEffect(details = true, onOpened = { if (week != 0) FantasyLive.showWeek(week) })
    fun show(offset: Int) {
        week = offset
        FantasyLive.showWeek(offset)
    }

    Column(modifier = modifier.fillMaxSize().background(tokens.colors.background).statusBarsPadding().liveTvSideInsets()) {
        NuvioScreenHeader(
            title = stringResource(Res.string.fantasy_title),
            topPadding = tokens.spacing.screenTop,
            onBack = onBack,
            modifier = Modifier.padding(horizontal = NuvioTokens.Space.s8),
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = NuvioTokens.Space.s16, end = NuvioTokens.Space.s16, bottom = nuvioSafeBottomPadding(NuvioTokens.Space.s16)),
            verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
        ) {
            if (connection == null) {
                item(key = "connect") {
                    Column(verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s16)) {
                        PageText(stringResource(Res.string.fantasy_connect_hint))
                        NuvioPrimaryButton(text = stringResource(Res.string.fantasy_connect), onClick = { connecting = true })
                    }
                }
                return@LazyColumn
            }
            item(key = "week") { WeekBar(state, onShow = ::show) }
            val panel = state.panel
            when (state.status) {
                FantasyPanelStatus.LOADING -> item(key = "loading") {
                    Box(Modifier.fillMaxWidth().padding(NuvioTokens.Space.s24), contentAlignment = Alignment.Center) { NuvioLoadingIndicator() }
                }
                FantasyPanelStatus.FAILED -> item(key = "failed") {
                    Column(verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8)) {
                        PageText(stringResource(Res.string.fantasy_failed))
                        Chip(stringResource(Res.string.compose_auth_link_try_again), selected = false, onClick = { FantasyLive.retry() })
                    }
                }
                FantasyPanelStatus.NO_WEEK -> item(key = "none") { PageText(stringResource(Res.string.fantasy_no_week)) }
                FantasyPanelStatus.READY -> if (panel != null) {
                    item(key = "totals") { Totals(panel) }
                    lineup("mine", panel.rows, settings.hideScores, onOpenGame) { panel.myTeamName ?: stringResource(Res.string.fantasy_my_team) }
                    lineup("opponent", panel.opponentRows, settings.hideScores, onOpenGame) { panel.opponentTeamName ?: stringResource(Res.string.fantasy_opponent) }
                }
            }
        }
    }
    if (connecting) FantasyConnectDialog(onDismiss = { connecting = false })
}

@Composable
private fun PageText(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.nuvio.colors.textMuted, modifier = Modifier.padding(vertical = NuvioTokens.Space.s8))
}

/** The league over the week, between the arrows to the week before and after. */
@Composable
private fun WeekBar(state: FantasyPanelState, onShow: (Int) -> Unit) {
    val tokens = MaterialTheme.nuvio
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onShow(state.offset - 1) }, enabled = state.hasWeekBefore) {
            ArrowIcon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, stringResource(Res.string.fantasy_week_before), enabled = state.hasWeekBefore)
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            state.panel?.let { panel ->
                Text(
                    stringResource(Res.string.fantasy_week, panel.week),
                    style = MaterialTheme.typography.titleMedium, color = tokens.colors.textPrimary, fontWeight = FontWeight.Bold,
                )
                if (panel.leagueName.isNotBlank()) {
                    Text(
                        panel.leagueName, style = MaterialTheme.typography.bodySmall, color = tokens.colors.textMuted,
                        textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        IconButton(onClick = { onShow(state.offset + 1) }, enabled = state.hasWeekAfter) {
            ArrowIcon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, stringResource(Res.string.fantasy_week_after), enabled = state.hasWeekAfter)
        }
    }
}

@Composable
private fun ArrowIcon(icon: ImageVector, label: String, enabled: Boolean) {
    val tokens = MaterialTheme.nuvio
    Icon(icon, contentDescription = label, tint = tokens.colors.textPrimary.copy(alpha = if (enabled) 1f else tokens.opacity.disabled))
}

@Composable
private fun Totals(panel: FantasyPanel) {
    val tokens = MaterialTheme.nuvio
    Column(
        modifier = Modifier.fillMaxWidth().clip(tokens.shapes.card).background(tokens.colors.surface).padding(NuvioTokens.Space.s16),
        verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
    ) {
        BothTotals(panel)
        StillPlaying(panel)
    }
}

/** My team and its opponent beside each other, each name over its total. */
@Composable
private fun BothTotals(panel: FantasyPanel) {
    val opponentPoints = panel.opponentPoints
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s16)) {
        TeamTotal(panel.myTeamName ?: stringResource(Res.string.fantasy_my_team), panel.myPoints, Modifier.weight(1f))
        if (opponentPoints != null) {
            TeamTotal(panel.opponentTeamName ?: stringResource(Res.string.fantasy_opponent), opponentPoints, Modifier.weight(1f))
        } else {
            Text(
                stringResource(Res.string.fantasy_no_opponent),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.nuvio.colors.textMuted, modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun TeamTotal(name: String, points: Int, modifier: Modifier) {
    val tokens = MaterialTheme.nuvio
    Column(modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s2)) {
        Text(name, style = MaterialTheme.typography.bodyMedium, color = tokens.colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        // Shrinks before it breaks: a total is never cut off, whatever the text size.
        BasicText(
            text = fantasyTotalText(points),
            style = MaterialTheme.typography.headlineMedium.copy(color = tokens.colors.textPrimary, fontWeight = FontWeight.Bold),
            maxLines = 1,
            softWrap = false,
            autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = 28.sp),
        )
    }
}

/** "Playing now: 2 · Still to play: 3"; nothing once all have played. */
@Composable
private fun StillPlaying(panel: FantasyPanel) {
    if (panel.liveCount == 0 && panel.toPlayCount == 0) return
    Text(
        stringResource(Res.string.fantasy_playing, panel.liveCount) + " · " + stringResource(Res.string.fantasy_to_play, panel.toPlayCount),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.nuvio.colors.textMuted,
    )
}

private fun LazyListScope.lineup(
    key: String,
    rows: List<FantasyRow>,
    hideScores: Boolean,
    onOpenGame: (SportsEvent) -> Unit,
    team: @Composable () -> String,
) {
    if (rows.isEmpty()) return
    item(key = "title:$key") {
        Text(
            team(),
            style = MaterialTheme.typography.titleMedium, color = MaterialTheme.nuvio.colors.textPrimary, fontWeight = FontWeight.Bold,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = NuvioTokens.Space.s12).semantics { heading() },
        )
    }
    // No keys: a lineup could name a player twice, and nothing moves in it.
    items(rows.size) { PlayerRow(rows[it], hideScores, onOpenGame) }
}

@Composable
private fun PlayerRow(row: FantasyRow, hideScores: Boolean, onOpenGame: (SportsEvent) -> Unit) {
    val tokens = MaterialTheme.nuvio
    val gameId = row.gameId
    val openGame = stringResource(Res.string.fantasy_open_game)
    // What a defense let in is the other team's score, or close to it.
    val stats = row.stats.filterNot { hideScores && it.kind == FantasyStatKind.POINTS_ALLOWED }.map { statText(it) }
    val about = (listOfNotNull(row.team) + stats.joinToString(", ")).filter { it.isNotEmpty() }.joinToString(" · ")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(tokens.shapes.card)
            .background(tokens.colors.surface)
            .then(
                if (gameId == null) Modifier.semantics(mergeDescendants = true) {}
                else Modifier.clickable(onClickLabel = openGame, role = Role.Button) { SportsRepository.eventById(gameId)?.let(onOpenGame) }
            )
            .padding(horizontal = NuvioTokens.Space.s12, vertical = NuvioTokens.Space.s10),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s10),
    ) {
        Text(
            row.position.orEmpty(),
            style = MaterialTheme.typography.labelMedium, color = tokens.colors.textMuted, fontWeight = FontWeight.Bold, maxLines = 1,
            modifier = Modifier.widthIn(min = 34.dp),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s2)) {
            Text(
                row.name ?: stringResource(Res.string.fantasy_player_unknown),
                style = MaterialTheme.typography.bodyLarge, color = tokens.colors.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (about.isNotEmpty()) {
                Text(about, style = MaterialTheme.typography.bodySmall, color = tokens.colors.textMuted, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s4)) {
            Text(fantasyTotalText(row.points), style = MaterialTheme.typography.titleMedium, color = tokens.colors.textPrimary, fontWeight = FontWeight.Bold, maxLines = 1)
            when (row.gameState) {
                GameState.LIVE -> SportsBadge(stringResource(Res.string.iptv_sports_live), SportsLiveRed)
                GameState.POST -> SportsBadge(stringResource(Res.string.livetv_sports_ended), tokens.colors.surfaceElevated, tokens.colors.textSecondary)
                GameState.PRE, GameState.OFF, null -> Unit
            }
        }
    }
}

@Composable
private fun statText(stat: FantasyStat): String = stringResource(
    when (stat.kind) {
        FantasyStatKind.PASS_YARDS -> Res.string.fantasy_stat_pass_yards
        FantasyStatKind.PASS_TD -> Res.string.fantasy_stat_pass_td
        FantasyStatKind.INTERCEPTIONS_THROWN, FantasyStatKind.DEF_INTERCEPTIONS -> Res.string.fantasy_stat_interceptions
        FantasyStatKind.QB_RUSH_YARDS, FantasyStatKind.RUSHING_YARDS -> Res.string.fantasy_stat_rush_yards
        FantasyStatKind.RECEPTIONS -> Res.string.fantasy_stat_receptions
        FantasyStatKind.RECEIVING_YARDS -> Res.string.fantasy_stat_yards
        FantasyStatKind.CARRIES -> Res.string.fantasy_stat_carries
        FantasyStatKind.TOUCHDOWNS -> Res.string.fantasy_stat_touchdowns
        FantasyStatKind.FIELD_GOALS -> Res.string.fantasy_stat_field_goals
        FantasyStatKind.EXTRA_POINTS -> Res.string.fantasy_stat_extra_points
        FantasyStatKind.SACKS -> Res.string.fantasy_stat_sacks
        FantasyStatKind.POINTS_ALLOWED -> Res.string.fantasy_stat_points_allowed
    },
    stat.value,
)

/** This week's two totals on the start page and the NFL page; draws nothing, and asks for nothing, while no team is connected. */
@Composable
internal fun FantasyStartCard(onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val connection = rememberFantasyConnection() ?: return
    FantasyViewingEffect(details = false)
    val tokens = MaterialTheme.nuvio
    val state by FantasyLive.panel.collectAsStateWithLifecycle()
    // The page's other week can still be there for a moment after Back.
    val panel = state.panel?.takeIf { state.offset == 0 }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(StartCardShape)
            .background(tokens.colors.surface)
            .border(1.dp, tokens.colors.textPrimary.copy(alpha = 0.09f), StartCardShape)
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(horizontal = NuvioTokens.Space.s16, vertical = NuvioTokens.Space.s14),
        verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
    ) {
        val title = stringResource(Res.string.fantasy_title)
        Text(
            if (panel == null) title else title + " · " + stringResource(Res.string.fantasy_week, panel.week),
            style = MaterialTheme.typography.titleMedium, color = tokens.colors.textPrimary, fontWeight = FontWeight.Bold,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        if (panel != null) {
            BothTotals(panel)
            StillPlaying(panel)
        } else {
            Text(
                connection.teamName ?: stringResource(Res.string.fantasy_my_team),
                style = MaterialTheme.typography.bodyMedium, color = tokens.colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            when (state.status) {
                FantasyPanelStatus.FAILED -> CardNote(stringResource(Res.string.fantasy_failed))
                FantasyPanelStatus.NO_WEEK -> CardNote(stringResource(Res.string.fantasy_no_week))
                FantasyPanelStatus.LOADING, FantasyPanelStatus.READY -> Unit
            }
        }
    }
}

/** In the place of [FantasyStartCard] until a team is connected: a tap opens the connect dialog ([onConnect]), "Hide" takes it away for good. */
@Composable
internal fun FantasyConnectCard(onConnect: () -> Unit, modifier: Modifier = Modifier) {
    val tokens = MaterialTheme.nuvio
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(StartCardShape)
            .background(tokens.colors.surface)
            .border(1.dp, tokens.colors.textPrimary.copy(alpha = 0.09f), StartCardShape)
            .clickable(role = Role.Button, onClick = onConnect)
            .padding(start = NuvioTokens.Space.s16, end = NuvioTokens.Space.s6, top = NuvioTokens.Space.s14, bottom = NuvioTokens.Space.s14),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s3)) {
            Text(
                stringResource(Res.string.fantasy_connect),
                style = MaterialTheme.typography.titleMedium, color = tokens.colors.textPrimary, fontWeight = FontWeight.Bold,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            CardNote(stringResource(Res.string.fantasy_connect_hint))
        }
        Text(
            stringResource(Res.string.layout_ratings_hide),
            style = MaterialTheme.typography.labelMedium, color = tokens.colors.textMuted, maxLines = 1,
            modifier = Modifier
                .clip(RoundedCornerShape(NuvioTokens.Radius.lg))
                .clickable(role = Role.Button) { FantasyLive.hideConnectOffer() }
                .padding(horizontal = NuvioTokens.Space.s10, vertical = NuvioTokens.Space.s12),
        )
    }
}

@Composable
private fun CardNote(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.nuvio.colors.textMuted)
}
