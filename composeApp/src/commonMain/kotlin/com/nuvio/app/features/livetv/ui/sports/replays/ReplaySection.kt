package com.nuvio.app.features.livetv.ui.sports.replays

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.LocalScreenActive
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.data.ProviderStreams
import com.nuvio.app.features.livetv.data.StreamProvider
import com.nuvio.app.features.livetv.model.LiveTvClock
import com.nuvio.app.features.livetv.ondemand.OnDemandPlayback
import com.nuvio.app.features.livetv.ondemand.OnDemandRepository
import com.nuvio.app.features.livetv.ondemand.VodItem
import com.nuvio.app.features.livetv.parental.ParentalControls
import com.nuvio.app.features.livetv.sports.League
import com.nuvio.app.features.livetv.sports.Side
import com.nuvio.app.features.livetv.sports.SportsCatalog
import com.nuvio.app.features.livetv.sports.SportsDates
import com.nuvio.app.features.livetv.sports.SportsEvent
import com.nuvio.app.features.livetv.sports.SportsRepository
import com.nuvio.app.features.livetv.sports.replays.FightReplayQuery
import com.nuvio.app.features.livetv.sports.replays.GameReplayQuery
import com.nuvio.app.features.livetv.sports.replays.ReplayFind
import com.nuvio.app.features.livetv.sports.replays.ReplayPolicy
import com.nuvio.app.features.livetv.sports.replays.ReplaySearch
import com.nuvio.app.features.livetv.sports.replays.VodReplays
import com.nuvio.app.features.livetv.sports.replays.nextReplayLook
import com.nuvio.app.features.livetv.stalker.StalkerRouteMismatchException
import com.nuvio.app.features.livetv.stalker.StalkerRoutingException
import com.nuvio.app.features.livetv.ui.sports.SportsBadge
import com.nuvio.app.features.livetv.ui.sports.sportsCardBackground
import com.nuvio.app.features.player.PlayerLaunch
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_cancel
import nuvio.composeapp.generated.resources.action_play
import nuvio.composeapp.generated.resources.iptv_search_show_more
import nuvio.composeapp.generated.resources.iptv_sports_maybe_label
import nuvio.composeapp.generated.resources.iptv_sports_replay_full_game
import nuvio.composeapp.generated.resources.livetv_od_could_not_open
import nuvio.composeapp.generated.resources.replays_full_event
import nuvio.composeapp.generated.resources.replays_heading
import nuvio.composeapp.generated.resources.replays_looking
import nuvio.composeapp.generated.resources.replays_none
import nuvio.composeapp.generated.resources.replays_only_maybe
import nuvio.composeapp.generated.resources.replays_play_anyway
import nuvio.composeapp.generated.resources.sports_cards_streams_title
import nuvio.composeapp.generated.resources.sports_cards_streams_unknown
import nuvio.composeapp.generated.resources.sports_cards_streams_used
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

/**
 * Full replays of a fight evening that has begun. Searches while it is shown and stops when it leaves; for two days
 * after the start it looks again every quarter of an hour while there is none.
 */
@Composable
internal fun FightReplaySection(query: FightReplayQuery, onPlay: (PlayerLaunch) -> Unit, modifier: Modifier = Modifier) {
    val search = remember(query) { ReplaySearch.of(query) }
    val league = remember(query.promotion) {
        SportsCatalog.league(if (query.promotion == "ufc" || query.promotion == "pfl") "mma/${query.promotion}" else "guide/${query.promotion}")
    }
    ReplaySection(search, query.eventName, emptyList(), league, Res.string.replays_full_event, emptySet(), saysNone = true, againUntilMs = query.startMs + 48 * 3_600_000L, onPlay, modifier)
}

/** Full replays of a finished game. Searches while it is shown and stops when it leaves. */
@Composable
internal fun GameReplaySection(event: SportsEvent, onPlay: (PlayerLaunch) -> Unit, modifier: Modifier = Modifier) {
    val query = remember(event) { GameReplayQuery.of(event) } ?: return
    val search = remember(query) { ReplaySearch.of(query) }
    val sides = remember(event) { event.ordered(query.league.sport) }
    // The add-ons' own replays stand above: the same video isn't listed again.
    val fromAddons = SportsRepository.vodMatches.collectAsStateWithLifecycle().value[event.id].orEmpty()
    val shownAbove = remember(fromAddons) { fromAddons.mapNotNullTo(HashSet()) { m -> m.channel.url.takeIf { it.isNotBlank() }?.let(::address) } }
    // With the day: Continue watching takes two films of one name for the same one.
    val neutralTitle = remember(event) { sides.joinToString(" – ") { it.team.name } + " · " + SportsDates.dayLabel(event.startMs) }
    // The page itself says so when there is nothing to watch again.
    ReplaySection(search, neutralTitle, sides, query.league, Res.string.iptv_sports_replay_full_game, shownAbove, saysNone = false, againUntilMs = null, onPlay, modifier)
}

/** The least time between two searches of an open page. */
private const val SEARCH_PAUSE_MS = 60_000L

/** An address without what differs between two links to one file. */
private fun address(url: String): String = url.substringAfter("://").substringBefore('|').substringBefore('?')

/** [neutralTitle]: the title with Hide scores on, as a file's own name can give the result away. */
@Composable
private fun ReplaySection(
    search: ReplaySearch,
    neutralTitle: String,
    sides: List<Side>,
    league: League?,
    fullTag: StringResource,
    shownAbove: Set<String>,
    saysNone: Boolean,
    /** Until when an open page looks again by itself; null: never. */
    againUntilMs: Long?,
    onPlay: (PlayerLaunch) -> Unit,
    modifier: Modifier,
) {
    val tokens = MaterialTheme.nuvio
    val active = LocalScreenActive.current
    val profile by LiveTvPreferences.activeProfile.collectAsStateWithLifecycle()
    val version by OnDemandRepository.version.collectAsStateWithLifecycle()
    val playlists by LiveTvPreferences.playlists.collectAsStateWithLifecycle()
    val user by LiveTvPreferences.userState.collectAsStateWithLifecycle()
    val settings by LiveTvPreferences.settings.collectAsStateWithLifecycle()
    val unlocked by ParentalControls.unlocked.collectAsStateWithLifecycle()
    val hideScores = SportsRepository.settings.collectAsStateWithLifecycle().value.hideScores
    val policy = remember(profile, version, playlists, user, settings, unlocked) { ReplayPolicy.of(profile, version, playlists, user, settings, unlocked) }
    val starter = rememberReplayStarter(onPlay)
    if (!policy.hasProviders) return

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Null: still looking.
    var found by remember(search.query, policy) { mutableStateOf(VodReplays.kept(search, policy)) }
    var more by remember(search.query) { mutableStateOf(false) }
    LaunchedEffect(search.query, policy, active) {
        if (!active) return@LaunchedEffect
        if (found == null) found = VodReplays.find(search, policy)
        if (againUntilMs == null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val now = LiveTvClock.nowMs()
                val wait = nextReplayLook(VodReplays.searchedAt(search, policy) ?: now, againUntilMs, now, found.orEmpty().any { it.sure }) ?: break
                delay(wait)
                found = VodReplays.find(search, policy)
                // A search that couldn't read the film lists leaves no time behind: never one right after the other.
                delay(SEARCH_PAUSE_MS)
            }
        }
    }
    val list = remember(found, shownAbove) {
        if (shownAbove.isEmpty()) found
        else found?.filter { f -> OnDemandRepository.movieUrl(f.item)?.let(::address)?.let { it !in shownAbove } ?: true }
    }
    if (list != null && list.isEmpty() && !saysNone) return

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8)) {
        Text(stringResource(Res.string.replays_heading), style = MaterialTheme.typography.titleSmall, color = tokens.colors.textPrimary, fontWeight = FontWeight.Bold)
        if (list == null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8)) {
                NuvioLoadingIndicator(size = 18.dp)
                Text(stringResource(Res.string.replays_looking), style = MaterialTheme.typography.bodyMedium, color = tokens.colors.textMuted)
            }
            return@Column
        }
        if (list.none { it.sure }) {
            Text(
                stringResource(if (list.isEmpty()) Res.string.replays_none else Res.string.replays_only_maybe),
                style = MaterialTheme.typography.bodyMedium, color = tokens.colors.textMuted,
            )
        }
        val shown = if (more) list else list.take(SHOWN_FIRST)
        shown.forEach { f ->
            ReplayFilmRow(
                find = f,
                title = if (hideScores) neutralTitle else f.item.displayTitle,
                source = playlists.firstOrNull { it.id == f.item.playlistId }?.name,
                sides = sides, league = league, fullTag = fullTag,
                waiting = starter.waiting == f.item.uid,
                onPlay = { starter.play(f.item, neutralTitle.takeIf { hideScores }) },
            )
        }
        if (list.size > shown.size) {
            Text(
                stringResource(Res.string.iptv_search_show_more, list.size - shown.size),
                style = MaterialTheme.typography.labelLarge, color = tokens.colors.accent, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(NuvioTokens.Radius.sm)).clickable { more = true }
                    .padding(horizontal = NuvioTokens.Space.s4, vertical = NuvioTokens.Space.s10),
            )
        }
    }
}

private const val SHOWN_FIRST = 4

/** The game page's replay row. No poster: a provider's picture can show the result. */
@Composable
private fun ReplayFilmRow(find: ReplayFind, title: String, source: String?, sides: List<Side>, league: League?, fullTag: StringResource, waiting: Boolean, onPlay: () -> Unit) {
    val tokens = MaterialTheme.nuvio
    Row(
        modifier = Modifier.fillMaxWidth().clip(tokens.shapes.card).background(tokens.colors.surface)
            .clickable(onClickLabel = stringResource(Res.string.action_play), onClick = onPlay)
            .padding(NuvioTokens.Space.s10),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s12),
    ) {
        Box(
            modifier = Modifier.width(88.dp).height(50.dp).clip(RoundedCornerShape(NuvioTokens.Radius.md)).sportsCardBackground(sides, league, "gradient"),
            contentAlignment = Alignment.Center,
        ) {
            if (waiting) NuvioLoadingIndicator(color = Color.White, size = 24.dp)
            else Box(Modifier.size(28.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s2)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = tokens.colors.textPrimary, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val detail = listOfNotNull(source?.takeIf { it.isNotBlank() }, VodReplays.quality(find.item)).joinToString(" · ")
            if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.labelSmall, color = tokens.colors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (find.sure) SportsBadge(stringResource(fullTag), tokens.colors.accent.copy(alpha = 0.22f), tokens.colors.accent)
            else SportsBadge(stringResource(Res.string.iptv_sports_maybe_label), Color.White.copy(alpha = 0.14f), tokens.colors.textSecondary)
        }
    }
}

/** Opening a replay: one question to the provider about its streams, and one to the viewer when none may be free. */
private class ReplayStarter(private val scope: CoroutineScope, private val screenActive: () -> Boolean, private val onPlay: () -> (PlayerLaunch) -> Unit) {
    /** The film being opened (its uid). */
    var waiting by mutableStateOf<String?>(null)
        private set
    var question by mutableStateOf<Question?>(null)
        private set
    private var job: Job? = null

    class Question(val item: VodItem, val neutralTitle: String?, val unknown: Boolean)

    /** [neutralTitle]: shown in the player instead of the file's name; null leaves everything as it is. */
    fun play(item: VodItem, neutralTitle: String?, anyway: Boolean = false) {
        if (waiting != null) return
        question = null
        waiting = item.uid
        job = scope.launch {
            try {
                open(item, neutralTitle, anyway)
            } finally {
                waiting = null
            }
        }
    }

    private suspend fun open(item: VodItem, neutralTitle: String?, anyway: Boolean) {
        val url = if (VodReplays.isAllowed(item)) withContext(Dispatchers.Default) { OnDemandRepository.movieUrl(item) } else null
        if (url == null) {
            NuvioToastController.show(getString(Res.string.livetv_od_could_not_open))
            return
        }
        if (!anyway) {
            val provider = StreamProvider.of(item.playlistId, url, LiveTvPreferences.playlists.value)
            val count = ProviderStreams.fresh(provider)
            if (!count.known || count.isFull(ProviderStreams.besidesPlayer()[provider] ?: 0)) {
                if (screenActive()) question = Question(item, neutralTitle, unknown = !count.known)
                return
            }
        }
        val launch = try {
            OnDemandPlayback.launch(item, null, null, ProfileRepository.activeProfileId, OnDemandRepository.isAdult(item))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: StalkerRoutingException) {
            NuvioToastController.show(failure.message.orEmpty())
            return
        } catch (failure: StalkerRouteMismatchException) {
            NuvioToastController.show(failure.message.orEmpty())
            return
        } catch (_: Exception) {
            null
        }
        if (launch == null) {
            NuvioToastController.show(getString(Res.string.livetv_od_could_not_open))
            return
        }
        // Another page came in front meanwhile: nothing opens by itself then.
        if (!screenActive()) return
        onPlay()(
            if (neutralTitle == null) launch
            else launch.copy(title = neutralTitle, streamTitle = neutralTitle, poster = null, background = null, sourceFilename = null)
        )
    }

    fun cancel() {
        question = null
        job?.cancel()
    }
}

@Composable
private fun rememberReplayStarter(onPlay: (PlayerLaunch) -> Unit): ReplayStarter {
    val scope = rememberCoroutineScope()
    val active by rememberUpdatedState(LocalScreenActive.current)
    val latest by rememberUpdatedState(onPlay)
    val lifecycle by rememberUpdatedState(LocalLifecycleOwner.current.lifecycle)
    // Not with the app in the background or under another page either: a film would start there unseen.
    val starter = remember(scope) { ReplayStarter(scope, { active && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }, { latest }) }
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
                    text = stringResource(Res.string.replays_play_anyway),
                    style = DialogButtonStyle.Primary,
                    onClick = { starter.play(question.item, question.neutralTitle, anyway = true) },
                )
            }
        }
    }
    return starter
}
