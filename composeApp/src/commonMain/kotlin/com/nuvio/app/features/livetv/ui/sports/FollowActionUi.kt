package com.nuvio.app.features.livetv.ui.sports

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.LocalScreenActive
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.features.livetv.data.LiveTvRepository
import com.nuvio.app.features.livetv.sports.SportCards
import com.nuvio.app.features.livetv.sports.SportsFollows
import com.nuvio.app.features.livetv.sports.SportsLive
import com.nuvio.app.features.livetv.sports.SportsRepository
import com.nuvio.app.features.livetv.sports.SportsSettings
import com.nuvio.app.features.livetv.sports.cards.FollowStart
import com.nuvio.app.features.livetv.sports.cards.ScoreCards
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_cancel
import nuvio.composeapp.generated.resources.sports_cards_alerts
import nuvio.composeapp.generated.resources.sports_cards_finding
import nuvio.composeapp.generated.resources.sports_cards_follow
import nuvio.composeapp.generated.resources.sports_cards_follow_game
import nuvio.composeapp.generated.resources.sports_cards_no_channel
import nuvio.composeapp.generated.resources.sports_cards_no_live
import nuvio.composeapp.generated.resources.sports_cards_no_live_mine
import nuvio.composeapp.generated.resources.sports_cards_start_anyway
import nuvio.composeapp.generated.resources.sports_cards_streams_title
import nuvio.composeapp.generated.resources.sports_cards_streams_unknown
import nuvio.composeapp.generated.resources.sports_cards_streams_used
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

/**
 * The leagues the start page's Follow the action runs, as far as they can make cards: every start
 * card's, whatever you follow, and the other ones you follow, with your teams'. The engine leaves
 * out hidden leagues, and with "only my teams and leagues" on every league you don't follow.
 */
internal fun startPageFollowLeagues(settings: SportsSettings, follows: SportsFollows): Set<String> {
    val active = SportsRepository.activeLeagues(settings, follows)
    val followed = SportsRepository.followedLeagueIds(follows)
    return (SportCards.all.flatMap { SportCards.shownLeagues(it, settings, active) } + active.filter { it.id in followed })
        .filter(::makesCards).mapTo(LinkedHashSet()) { it.id }
}

/** Starting Follow the action from a page: the wait, the question about the provider's streams, and opening the channel. */
internal class FollowStarter(private val scope: CoroutineScope, private val screenActive: () -> Boolean, private val actions: () -> SportsActions) {
    var waiting by mutableStateOf(false)
        private set

    /** Set while the question shows: the leagues asked for, and whether the provider just doesn't say. */
    var question by mutableStateOf<Question?>(null)
        private set

    private var job: Job? = null

    class Question(val leagueIds: Set<String>, val unknown: Boolean)

    fun start(leagueIds: Set<String>, force: Boolean = false) {
        if (waiting) return
        question = null
        waiting = true
        job = scope.launch {
            val answer = ScoreCards.prepareFollow(leagueIds, force)
            // Stopped from here meanwhile: nothing is said then.
            ensureActive()
            // Another page came in front meanwhile: nothing opens by itself then.
            if (!screenActive()) {
                this@FollowStarter.cancel()
                return@launch
            }
            waiting = false
            when (answer) {
                is FollowStart.Play -> play(answer)
                FollowStart.Cancelled -> Unit
                FollowStart.NoLiveGame -> NuvioToastController.show(
                    getString(if (SportsRepository.settings.value.followOnlyMyLeagues) Res.string.sports_cards_no_live_mine else Res.string.sports_cards_no_live),
                )
                FollowStart.NoChannel -> NuvioToastController.show(getString(Res.string.sports_cards_no_channel))
                is FollowStart.StreamsTaken -> { question = Question(leagueIds, answer.unknown) }
            }
        }
    }

    /** As a game's Watch button does (SportsAutoplay.watch), for the channel the engine chose. */
    private suspend fun play(start: FollowStart.Play) {
        val channel = SportsRepository.matches.value[start.eventId].orEmpty().firstOrNull { it.channel.key == start.channelKey }?.channel
            ?: LiveTvRepository.displayChannels.value.firstOrNull { it.key == start.channelKey }
        if (channel == null) {
            ScoreCards.cancelFollowStart()
            NuvioToastController.show(getString(Res.string.sports_cards_no_channel))
            return
        }
        // The player knows which game this is.
        SportsLive.picked.value = channel.key to start.eventId
        actions().onPlay(channel, SportsRepository.eventById(start.eventId)?.title)
    }

    fun cancel() {
        question = null
        if (!waiting) return
        waiting = false
        job?.cancel()
        ScoreCards.cancelFollowStart()
    }
}

/** Keep it at the page, not in a list's row: scrolling the button away would stop the search for a game. */
@Composable
internal fun rememberFollowStarter(actions: SportsActions): FollowStarter {
    val scope = rememberCoroutineScope()
    val active by rememberUpdatedState(LocalScreenActive.current)
    val latest by rememberUpdatedState(actions)
    val starter = remember(scope) { FollowStarter(scope, { active }, { latest }) }
    DisposableEffect(starter) { onDispose { starter.cancel() } }
    LaunchedEffect(active) { if (!active) starter.cancel() }
    val question = starter.question
    if (question != null) {
        DialogSurface(
            onDismissRequest = starter::cancel,
            title = stringResource(Res.string.sports_cards_streams_title),
            message = stringResource(if (question.unknown) Res.string.sports_cards_streams_unknown else Res.string.sports_cards_streams_used),
        ) {
            DialogButtons {
                DialogButton(text = stringResource(Res.string.action_cancel), onClick = starter::cancel)
                DialogButton(
                    text = stringResource(Res.string.sports_cards_start_anyway),
                    style = DialogButtonStyle.Primary,
                    onClick = { starter.start(question.leagueIds, force = true) },
                )
            }
        }
    }
    return starter
}

/** Follow the action (while it looks for a game: a tap stops that) and Alerts, side by side. [covers]: the sport or league it is for, on a sport's page. */
@Composable
internal fun FollowAndAlertsRow(
    starter: FollowStarter,
    leagueIds: () -> Set<String>,
    onAlerts: () -> Unit,
    modifier: Modifier = Modifier,
    covers: String? = null,
) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8)) {
        val waiting = starter.waiting
        ActionPill(
            label = when {
                waiting -> stringResource(Res.string.sports_cards_finding)
                covers != null -> stringResource(Res.string.sports_cards_follow_game, covers)
                else -> stringResource(Res.string.sports_cards_follow)
            },
            weight = 1.7f,
            onClick = { if (waiting) starter.cancel() else starter.start(leagueIds()) },
        ) {
            if (waiting) NuvioLoadingIndicator(color = Color.White, size = 18.dp)
            else Icon(Icons.Filled.SwapHoriz, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
        }
        ActionPill(label = stringResource(Res.string.sports_cards_alerts), weight = 1f, onClick = onAlerts) {
            Icon(Icons.Filled.Notifications, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
        }
    }
}

/** The look of the sport page's Following button; a long label takes a second line. */
@Composable
private fun RowScope.ActionPill(label: String, weight: Float, onClick: () -> Unit, icon: @Composable () -> Unit) {
    Row(
        modifier = Modifier.weight(weight).heightIn(min = 44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.14f))
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = NuvioTokens.Space.s12, vertical = NuvioTokens.Space.s4),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s7, Alignment.CenterHorizontally),
    ) {
        icon()
        Text(
            label,
            style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp, lineHeight = 18.sp), color = Color.White, fontWeight = FontWeight.SemiBold,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
        )
    }
}
