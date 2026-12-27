package com.nuvio.app.features.livetv.ui.sports.fights

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.Chip
import com.nuvio.app.core.ui.LocalScreenActive
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.core.ui.NuvioScreenHeader
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.data.LiveTvRepository
import com.nuvio.app.features.livetv.home.LocalHomeLiveRowActions
import com.nuvio.app.features.livetv.model.LiveTvClock
import com.nuvio.app.features.livetv.sports.ChannelMatch
import com.nuvio.app.features.livetv.sports.ChannelNameTags
import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.livetv.sports.SportCards
import com.nuvio.app.features.livetv.sports.SportsCatalog
import com.nuvio.app.features.livetv.sports.SportsDates
import com.nuvio.app.features.livetv.sports.SportsMatcher
import com.nuvio.app.features.livetv.sports.SportsRepository
import com.nuvio.app.features.livetv.sports.clockText
import com.nuvio.app.features.livetv.sports.fights.DaysAway
import com.nuvio.app.features.livetv.sports.fights.FightBout
import com.nuvio.app.features.livetv.sports.fights.FightEvent
import com.nuvio.app.features.livetv.sports.fights.FightFeed
import com.nuvio.app.features.livetv.sports.fights.FightKeeper
import com.nuvio.app.features.livetv.sports.fights.FightMethod
import com.nuvio.app.features.livetv.sports.fights.FightPromotion
import com.nuvio.app.features.livetv.sports.fights.FightTab
import com.nuvio.app.features.livetv.sports.fights.Fighter
import com.nuvio.app.features.livetv.sports.fights.daysAway
import com.nuvio.app.features.livetv.sports.fights.fightFromGuide
import com.nuvio.app.features.livetv.sports.fights.fightLists
import com.nuvio.app.features.livetv.sports.fights.firstTab
import com.nuvio.app.features.livetv.sports.fights.joinFights
import com.nuvio.app.features.livetv.sports.fights.reminderIsOutdated
import com.nuvio.app.features.livetv.sports.fights.replayQuery
import com.nuvio.app.features.livetv.sports.fights.sportsEventOf
import com.nuvio.app.features.livetv.sports.fights.wasYesterday
import com.nuvio.app.features.livetv.ui.liveTvSideInsets
import com.nuvio.app.features.livetv.ui.sports.LeagueMark
import com.nuvio.app.features.livetv.ui.sports.SportsBadge
import com.nuvio.app.features.livetv.ui.sports.SportsLiveRed
import com.nuvio.app.features.livetv.ui.sports.replays.FightReplaySection
import com.nuvio.app.features.livetv.ui.sports.use24h
import com.nuvio.app.features.player.PlayerLaunch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_play
import nuvio.composeapp.generated.resources.compose_auth_link_try_again
import nuvio.composeapp.generated.resources.fights_boxing
import nuvio.composeapp.generated.resources.fights_by_decision
import nuvio.composeapp.generated.resources.fights_by_knockout
import nuvio.composeapp.generated.resources.fights_by_submission
import nuvio.composeapp.generated.resources.fights_channels_later
import nuvio.composeapp.generated.resources.fights_failed
import nuvio.composeapp.generated.resources.fights_from_guide
import nuvio.composeapp.generated.resources.fights_in_days
import nuvio.composeapp.generated.resources.fights_in_weeks
import nuvio.composeapp.generated.resources.fights_little_known
import nuvio.composeapp.generated.resources.fights_main_event
import nuvio.composeapp.generated.resources.fights_no_bouts
import nuvio.composeapp.generated.resources.fights_no_channel
import nuvio.composeapp.generated.resources.fights_no_result
import nuvio.composeapp.generated.resources.fights_no_winner
import nuvio.composeapp.generated.resources.fights_none_ahead
import nuvio.composeapp.generated.resources.fights_none_past
import nuvio.composeapp.generated.resources.fights_opponent_unknown
import nuvio.composeapp.generated.resources.fights_other_bouts
import nuvio.composeapp.generated.resources.fights_round
import nuvio.composeapp.generated.resources.fights_show_result
import nuvio.composeapp.generated.resources.fights_shown_by
import nuvio.composeapp.generated.resources.fights_tab_replays
import nuvio.composeapp.generated.resources.fights_title
import nuvio.composeapp.generated.resources.fights_upcoming
import nuvio.composeapp.generated.resources.fights_winner
import nuvio.composeapp.generated.resources.iptv_sports_live
import nuvio.composeapp.generated.resources.iptv_sports_maybe_label
import nuvio.composeapp.generated.resources.iptv_sports_postponed
import nuvio.composeapp.generated.resources.livetv_calendar_open
import nuvio.composeapp.generated.resources.livetv_sports_coming_up
import nuvio.composeapp.generated.resources.livetv_sports_ended
import nuvio.composeapp.generated.resources.livetv_sports_finding_channels
import nuvio.composeapp.generated.resources.livetv_sports_on_now
import nuvio.composeapp.generated.resources.livetv_sports_remind
import nuvio.composeapp.generated.resources.livetv_sports_reminded
import nuvio.composeapp.generated.resources.livetv_sports_time_to_be_confirmed
import nuvio.composeapp.generated.resources.livetv_sports_today
import nuvio.composeapp.generated.resources.livetv_sports_tomorrow
import nuvio.composeapp.generated.resources.livetv_sports_watch_on
import nuvio.composeapp.generated.resources.livetv_sports_yesterday
import nuvio.composeapp.generated.resources.movie_status_cancelled
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** The most events in a list: schedule files can hold a whole year of weekly shows. */
private const val MOST_AHEAD = 40
private const val MOST_PAST = 60 // was 25: two months of the weekly shows

/**
 * UFC, PFL, boxing and WWE: what's on, and under it either what was, with its replays, or what's
 * coming, each unfolding in place. The feeds
 * are only asked while this page is in front (see [FightFeed]), and after a failure only again when
 * asked to. [promotion]: the chip it opens on ("ufc", "pfl", "boxing", "wwe").
 */
@Composable
internal fun FightsScreen(
    onBack: () -> Unit,
    onPlay: (PlayerLaunch) -> Unit,
    modifier: Modifier = Modifier,
    promotion: String? = null,
) {
    val tokens = MaterialTheme.nuvio
    val settings by SportsRepository.settings.collectAsStateWithLifecycle()
    val known by SportsRepository.known.collectAsStateWithLifecycle()
    val kept by FightFeed.kept.collectAsStateWithLifecycle()
    val use24h = use24h()
    val now by produceState(LiveTvClock.nowMs()) { while (true) { value = LiveTvClock.nowMs(); delay(30_000) } }
    var pickedKey by rememberSaveable { mutableStateOf(promotion ?: FightPromotion.UFC.key) }
    val picked = FightPromotion.entries.firstOrNull { it.key == pickedKey } ?: FightPromotion.UFC
    // Event ids, one per line: kept while a replay plays.
    var unfolded by rememberSaveable { mutableStateOf("") }
    var revealed by rememberSaveable { mutableStateOf("") }
    // The tab the viewer picked, "" for none: it stays, also for another promotion.
    var pickedTab by rememberSaveable { mutableStateOf("") }
    var failed by remember { mutableStateOf(emptySet<FightPromotion>()) }
    var attempt by remember { mutableStateOf(0) }

    val inFront = LocalScreenActive.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(picked, attempt, inFront, lifecycle) {
        if (!inFront) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // After a failure nothing is asked until "Try again".
            while (picked !in failed) {
                if (FightFeed.read(picked)) {
                    val next = FightFeed.kept.value[picked]?.nextAt ?: 0L
                    delay((next - LiveTvClock.nowMs()).coerceAtLeast(5_000L))
                } else {
                    failed = failed + picked
                }
            }
        }
    }

    val read = kept[picked]
    val scheduled by SportsRepository.scheduledEvents.collectAsStateWithLifecycle()
    val guide = remember(known, scheduled, picked) {
        if (!picked.usesGuide) emptyList()
        else {
            val listed = known.filter { it.leagueId == picked.leagueId }
            val planned = scheduled.filter { it.leagueId == picked.leagueId }
            // Without TV reruns: they would be kept as past events. Every event of a schedule is a real one.
            (SportCards.realEvents(listed, planned, LiveTvClock.nowMs()) + planned).distinctBy { it.id }.map { fightFromGuide(it, picked) }
        }
    }
    val profile by LiveTvPreferences.activeProfile.collectAsStateWithLifecycle()
    val seen by produceState(emptyList<FightEvent>(), guide, picked, profile) {
        value = if (picked.usesGuide) FightKeeper.seen(profile, picked, guide) else emptyList()
    }
    // What is listed now goes before what was seen earlier. The state can still hold another promotion's.
    val events = remember(read, guide, seen, picked) { joinFights(read?.events.orEmpty(), guide + seen.filter { it.promotion == picked }) }
    val lists = remember(events, now) { fightLists(events, now) }
    val tab = FightTab.entries.firstOrNull { it.name == pickedTab } ?: firstTab(lists, now)
    // What the phone kept shows at once, before the feed has answered.
    val answered = read != null && read.nextAt > read.readAt
    // Sports follows its own events' reminders itself; those only this page knows would ring at the old time.
    LaunchedEffect(events, answered) {
        if (!answered) return@LaunchedEffect
        val at = LiveTvClock.nowMs()
        SportsRepository.follows.value.reminders.forEach { r ->
            val e = events.firstOrNull { (it.sportsId ?: it.id) == r.eventId } ?: return@forEach
            if (!reminderIsOutdated(e, r.startMs, at) || SportsRepository.eventById(r.eventId) != null) return@forEach
            SportsRepository.dropReminder(r.eventId)
            if (e.state == GameState.OFF) return@forEach
            val event = sportsEventOf(e, at)
            val switches = r.autoSwitch
            if (switches != null) SportsRepository.setAutoSwitch(event, switches) else SportsRepository.toggleReminder(event)
        }
    }

    Column(modifier = modifier.fillMaxSize().background(tokens.colors.background).statusBarsPadding().liveTvSideInsets()) {
        NuvioScreenHeader(
            title = stringResource(Res.string.fights_title),
            topPadding = MaterialTheme.nuvio.spacing.screenTop,
            onBack = onBack,
            modifier = Modifier.padding(horizontal = NuvioTokens.Space.s8),
        )
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = NuvioTokens.Space.s12, vertical = NuvioTokens.Space.s6),
            horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
        ) {
            FightPromotion.entries.forEach { p ->
                val label = when (p) {
                    FightPromotion.UFC -> "UFC"
                    FightPromotion.PFL -> "PFL"
                    FightPromotion.BOXING -> stringResource(Res.string.fights_boxing)
                    FightPromotion.WWE -> "WWE"
                }
                Chip(label, selected = p == picked, onClick = { pickedKey = p.key })
            }
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = NuvioTokens.Space.s16, end = NuvioTokens.Space.s16, bottom = nuvioSafeBottomPadding(NuvioTokens.Space.s16)),
            verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
        ) {
            if (picked in failed) {
                item(key = "failed") {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = NuvioTokens.Space.s8),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s12),
                    ) {
                        Text(stringResource(Res.string.fights_failed), style = MaterialTheme.typography.bodyMedium, color = tokens.colors.textMuted, modifier = Modifier.weight(1f))
                        Chip(stringResource(Res.string.compose_auth_link_try_again), selected = false, onClick = { failed = failed - picked; attempt++ })
                    }
                }
            } else if (read == null || (!answered && (if (tab == FightTab.REPLAYS) lists.past else lists.ahead).isEmpty())) {
                item(key = "loading") {
                    Box(Modifier.fillMaxWidth().padding(NuvioTokens.Space.s24), contentAlignment = Alignment.Center) { NuvioLoadingIndicator() }
                }
            }
            val card: @Composable (FightEvent) -> Unit = { e ->
                FightEventCard(
                    e = e,
                    now = now,
                    use24h = use24h,
                    open = unfolded.hasLine(e.id),
                    hidden = settings.hideScores && !revealed.hasLine(e.id) && e.hasSpoilers(now),
                    onToggle = { unfolded = if (unfolded.hasLine(e.id)) unfolded.withoutLine(e.id) else unfolded.withLine(e.id) },
                    onReveal = { revealed = revealed.withLine(e.id) },
                    onPlay = onPlay,
                )
            }
            fightSection("on", lists.on, { stringResource(Res.string.livetv_sports_on_now) }, card)
            item(key = "tabs") {
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = NuvioTokens.Space.s6), horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8)) {
                    Chip(stringResource(Res.string.fights_tab_replays), selected = tab == FightTab.REPLAYS, onClick = { pickedTab = FightTab.REPLAYS.name })
                    Chip(stringResource(Res.string.livetv_sports_coming_up), selected = tab == FightTab.AHEAD, onClick = { pickedTab = FightTab.AHEAD.name })
                }
            }
            val shown = if (tab == FightTab.REPLAYS) lists.past.take(MOST_PAST) else lists.ahead.take(MOST_AHEAD)
            items(shown, key = { it.id }) { card(it) }
            // Not while it is still loading, or right under "Couldn't load".
            if (shown.isEmpty() && answered && picked !in failed) {
                item(key = "none") {
                    Text(
                        stringResource(if (tab == FightTab.REPLAYS) Res.string.fights_none_past else Res.string.fights_none_ahead),
                        style = MaterialTheme.typography.bodyMedium, color = tokens.colors.textMuted, modifier = Modifier.padding(vertical = NuvioTokens.Space.s16),
                    )
                }
            }
            if (picked.usesGuide && read != null) {
                item(key = "little") {
                    Text(stringResource(Res.string.fights_little_known), style = MaterialTheme.typography.bodySmall, color = tokens.colors.textMuted, modifier = Modifier.padding(vertical = NuvioTokens.Space.s8))
                }
            }
        }
    }
}

private fun String.hasLine(id: String): Boolean = id in split('\n')
private fun String.withLine(id: String): String = if (isEmpty()) id else this + "\n" + id
private fun String.withoutLine(id: String): String = split('\n').filter { it != id }.joinToString("\n")

private fun LazyListScope.fightSection(key: String, events: List<FightEvent>, title: @Composable () -> String, card: @Composable (FightEvent) -> Unit) {
    if (events.isEmpty()) return
    item(key = "title:$key") {
        Text(
            title(), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.nuvio.colors.textPrimary, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = NuvioTokens.Space.s12, bottom = NuvioTokens.Space.s2),
        )
    }
    items(events, key = { it.id }) { card(it) }
}

@Composable
private fun FightEventCard(
    e: FightEvent,
    now: Long,
    use24h: Boolean,
    open: Boolean,
    /** Hide scores is on, there is a result, and it wasn't asked for. */
    hidden: Boolean,
    onToggle: () -> Unit,
    onReveal: () -> Unit,
    onPlay: (PlayerLaunch) -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val state = e.stateAt(now)
    Column(modifier = Modifier.fillMaxWidth().clip(tokens.shapes.card).background(tokens.colors.surface)) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(NuvioTokens.Space.s12),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s12),
        ) {
            val main = e.mainEvent
            if (main != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s4)) {
                    FighterFace(main.first, 40.dp)
                    FighterFace(main.second, 40.dp)
                }
            } else {
                LeagueMark(SportsCatalog.league(e.promotion.leagueId), 40.dp)
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s3)) {
                Text(e.title, style = MaterialTheme.typography.titleSmall, color = tokens.colors.textPrimary, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    fightDate(e, state, now, use24h),
                    style = MaterialTheme.typography.bodySmall, color = tokens.colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                e.place?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = tokens.colors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                if (e.saysNoResult(now, hidden)) Text(stringResource(Res.string.fights_no_result), style = MaterialTheme.typography.bodySmall, color = tokens.colors.textMuted)
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s4)) {
                when (state) {
                    GameState.LIVE -> SportsBadge(stringResource(Res.string.iptv_sports_live), SportsLiveRed)
                    GameState.POST -> SportsBadge(stringResource(Res.string.livetv_sports_ended), tokens.colors.surfaceElevated, tokens.colors.textSecondary)
                    GameState.OFF -> SportsBadge(offWord(e.postponed), tokens.colors.surfaceElevated, tokens.colors.textMuted)
                    // A day without a time: on that day it can have begun.
                    GameState.PRE -> if (now < e.startMs) SportsBadge(stringResource(Res.string.fights_upcoming), tokens.colors.accent.copy(alpha = 0.22f), tokens.colors.accent)
                }
                Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null, tint = tokens.colors.textMuted)
            }
        }
        if (open) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(start = NuvioTokens.Space.s12, end = NuvioTokens.Space.s12, bottom = NuvioTokens.Space.s12),
                verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s12),
            ) {
                FightEventDetails(e, state, now, hidden, onReveal, onPlay)
            }
        }
    }
}

/** "In 3 weeks · Sun 2 Nov 19:30": how far off the day is stands in front of the date, so that it isn't taken for today's. */
@Composable
private fun fightDate(e: FightEvent, state: GameState, now: Long, use24h: Boolean): String {
    val away = daysAway(e.startMs, now)
    val word = when (away) {
        null -> null
        DaysAway.Today -> stringResource(Res.string.livetv_sports_today)
        DaysAway.Tomorrow -> stringResource(Res.string.livetv_sports_tomorrow)
        is DaysAway.Days -> pluralStringResource(Res.plurals.fights_in_days, away.count, away.count)
        is DaysAway.Weeks -> pluralStringResource(Res.plurals.fights_in_weeks, away.count, away.count)
    }
    val day = when {
        word != null -> word + " · " + SportsDates.dayLabel(e.startMs)
        wasYesterday(e.startMs, now) -> stringResource(Res.string.livetv_sports_yesterday)
        else -> SportsDates.dayLabel(e.startMs)
    }
    return when {
        e.hasTime -> day + " " + clockText(e.startMs, use24h)
        state == GameState.PRE -> day + " · " + stringResource(Res.string.livetv_sports_time_to_be_confirmed)
        else -> day
    }
}

@Composable
private fun offWord(postponed: Boolean): String =
    stringResource(if (postponed) Res.string.iptv_sports_postponed else Res.string.movie_status_cancelled)

@Composable
private fun FightEventDetails(e: FightEvent, state: GameState, now: Long, hidden: Boolean, onReveal: () -> Unit, onPlay: (PlayerLaunch) -> Unit) {
    val tokens = MaterialTheme.nuvio
    val over = state == GameState.POST
    if (state != GameState.OFF) FightWatch(e, state, now)
    if (e.mayHaveReplay(now)) {
        val query = remember(e) { replayQuery(e) }
        FightReplaySection(query, onPlay, Modifier.fillMaxWidth())
    }
    if (hidden) Chip(stringResource(Res.string.fights_show_result), selected = false, onClick = onReveal)

    // The own words of an event that began can tell how it ended.
    val text = if (hidden) null else if (!over) e.description else e.result ?: e.description
    if (text != null) Text(text, style = MaterialTheme.typography.bodyMedium, color = tokens.colors.textSecondary)

    val main = e.mainEvent
    if (main != null) {
        FightHeading(stringResource(Res.string.fights_main_event))
        MainBout(main, hidden)
    }
    val others = e.bouts.filter { it !== main }
    if (others.isNotEmpty()) {
        if (main != null) FightHeading(stringResource(Res.string.fights_other_bouts))
        others.forEach { BoutRow(it, hidden) }
    }
    if (!over && e.bouts.isEmpty() && e.description == null && e.result == null) {
        Text(stringResource(Res.string.fights_no_bouts), style = MaterialTheme.typography.bodyMedium, color = tokens.colors.textMuted)
    }
    if (e.fromGuide) Text(stringResource(Res.string.fights_from_guide), style = MaterialTheme.typography.bodySmall, color = tokens.colors.textMuted)
}

/** Where to watch it while it is to come or on, its reminder, and its page in Sports when it has one. */
@Composable
private fun FightWatch(e: FightEvent, state: GameState, now: Long) {
    val rowActions = LocalHomeLiveRowActions.current
    val tokens = MaterialTheme.nuvio
    val event = remember(e, state) { sportsEventOf(e, now) }
    val known by SportsRepository.known.collectAsStateWithLifecycle()
    // Its own page has the rest: every channel, and catch-up afterwards.
    val listed = remember(known, event.id) { known.firstOrNull { it.id == event.id } }
    val open = state != GameState.POST
    if (open) {
        val matches by SportsRepository.matches.collectAsStateWithLifecycle()
        val found = matches[event.id].orEmpty()
        // A full search drops the channels of an event the Sports pages don't know: the last ones stay until a search
        // for this event finds none.
        var lastFound by remember(event.id) { mutableStateOf(emptyList<ChannelMatch>()) }
        LaunchedEffect(event.id, found) { if (found.isNotEmpty()) lastFound = found }
        val channels = found.ifEmpty { lastFound }
        // The TV guide is known about two days ahead.
        val near = now >= e.startMs - SportsMatcher.AHEAD_MS
        var looking by remember(event.id) { mutableStateOf(false) }
        val inFront = LocalScreenActive.current
        LaunchedEffect(event.id, near, found.isEmpty(), inFront) {
            if (!near || !inFront || found.isNotEmpty()) return@LaunchedEffect
            looking = true
            try {
                LiveTvRepository.ensureLoaded()
                // Every minute, as an event's own page does. A channel that is found ends this effect.
                for (round in 1..10) {
                    val searched = try {
                        if (SportsRepository.findChannelsForGame(event) == 0) lastFound = emptyList()
                        true
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // The channels are still loading, or have just changed.
                        false
                    }
                    looking = !searched
                    delay(if (searched) 60_000L else 5_000L)
                }
            } finally {
                looking = false
            }
        }
        FightHeading(stringResource(Res.string.livetv_sports_watch_on))
        channels.take(MOST_CHANNELS).forEach { FightChannelRow(it, e.title) }
        if (channels.isEmpty()) {
            Text(
                stringResource(if (!near) Res.string.fights_channels_later else if (looking) Res.string.livetv_sports_finding_channels else Res.string.fights_no_channel),
                style = MaterialTheme.typography.bodyMedium, color = tokens.colors.textMuted,
            )
        }
        if (e.broadcasts.isNotEmpty()) {
            Text(stringResource(Res.string.fights_shown_by, e.broadcasts.joinToString(", ")), style = MaterialTheme.typography.bodySmall, color = tokens.colors.textSecondary)
        }
    }
    val canRemind = open && e.hasTime && now < e.startMs
    if (canRemind || listed != null) {
        Row(horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8)) {
            if (canRemind) {
                val follows by SportsRepository.follows.collectAsStateWithLifecycle()
                val reminded = follows.reminders.any { it.eventId == event.id }
                Chip(stringResource(if (reminded) Res.string.livetv_sports_reminded else Res.string.livetv_sports_remind), selected = reminded, onClick = { SportsRepository.toggleReminder(event) })
            }
            if (listed != null) Chip(stringResource(Res.string.livetv_calendar_open), selected = false, onClick = { rowActions.openGame?.invoke(listed) })
        }
    }
}

private const val MOST_CHANNELS = 4

@Composable
private fun FightChannelRow(match: ChannelMatch, title: String) {
    val rowActions = LocalHomeLiveRowActions.current
    val tokens = MaterialTheme.nuvio
    val name = remember(match.channel.name) { ChannelNameTags.split(match.channel.name).second }
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(NuvioTokens.Radius.lg)).background(tokens.colors.surfaceElevated)
            .clickable(onClickLabel = stringResource(Res.string.action_play)) { rowActions.playChannel?.invoke(match.channel, title) }
            .padding(NuvioTokens.Space.s10),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s12),
    ) {
        Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = tokens.colors.textPrimary)
        Column(modifier = Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyMedium, color = tokens.colors.textPrimary, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val detail = listOfNotNull(match.channel.sourceName.takeIf { it.isNotBlank() }, match.quality).joinToString(" · ")
            if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.labelSmall, color = tokens.colors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!match.sure) SportsBadge(stringResource(Res.string.iptv_sports_maybe_label), tokens.colors.surface, tokens.colors.textSecondary)
    }
}

@Composable
private fun FightHeading(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.nuvio.colors.textMuted, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun MainBout(bout: FightBout, hidden: Boolean) {
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(NuvioTokens.Radius.lg)).background(MaterialTheme.nuvio.colors.surfaceElevated).padding(NuvioTokens.Space.s12),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s12)) {
            listOf(bout.first, bout.second).forEach { f ->
                Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s4)) {
                    FighterFace(f, 84.dp)
                    FighterWords(f, bout, hidden, TextAlign.Center, large = true)
                }
            }
        }
        BoutWords(bout, hidden)
    }
}

@Composable
private fun BoutRow(bout: FightBout, hidden: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth().alpha(if (bout.state == GameState.OFF) NuvioTokens.Opacity.muted else NuvioTokens.Opacity.visible),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s6),
    ) {
        FighterFace(bout.first, 40.dp)
        Column(modifier = Modifier.weight(1f)) { FighterWords(bout.first, bout, hidden, TextAlign.Start, large = false) }
        Column(modifier = Modifier.widthIn(max = 92.dp), horizontalAlignment = Alignment.CenterHorizontally) { BoutWords(bout, hidden) }
        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) { FighterWords(bout.second, bout, hidden, TextAlign.End, large = false) }
        FighterFace(bout.second, 40.dp)
    }
}

/** The name, then "Winner" or the record (which may already count this bout, so it hides with the result). */
@Composable
private fun FighterWords(f: Fighter, bout: FightBout, hidden: Boolean, align: TextAlign, large: Boolean) {
    val tokens = MaterialTheme.nuvio
    val decided = !hidden && bout.state == GameState.POST && (bout.first.winner || bout.second.winner)
    val won = decided && f.winner
    Text(
        f.name ?: stringResource(Res.string.fights_opponent_unknown),
        style = if (large) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodySmall,
        color = if (f.name == null || (decided && !won)) tokens.colors.textMuted else tokens.colors.textPrimary,
        fontWeight = if (decided && !won) FontWeight.Medium else FontWeight.Bold,
        textAlign = align, maxLines = 3, overflow = TextOverflow.Ellipsis,
    )
    val under = when {
        hidden -> null
        won -> stringResource(Res.string.fights_winner)
        else -> f.record
    }
    if (under != null) {
        Text(under, style = MaterialTheme.typography.labelSmall, color = if (won) tokens.colors.accent else tokens.colors.textMuted, textAlign = align, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Between or under the two names: the weight class, and how it ended. */
@Composable
private fun BoutWords(bout: FightBout, hidden: Boolean) {
    val tokens = MaterialTheme.nuvio
    @Composable
    fun line(text: String) =
        Text(text, style = MaterialTheme.typography.labelSmall, color = tokens.colors.textMuted, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
    bout.weight?.let { line(it) }
    when (bout.state) {
        GameState.OFF -> line(offWord(bout.postponed))
        GameState.LIVE -> SportsBadge(stringResource(Res.string.iptv_sports_live), SportsLiveRed)
        GameState.POST -> if (!hidden) {
            if (!bout.first.winner && !bout.second.winner) line(stringResource(Res.string.fights_no_winner))
            when (bout.method) {
                FightMethod.DECISION -> line(stringResource(Res.string.fights_by_decision))
                FightMethod.KNOCKOUT -> line(stringResource(Res.string.fights_by_knockout))
                FightMethod.SUBMISSION -> line(stringResource(Res.string.fights_by_submission))
                null -> Unit
            }
            if (bout.round != null && bout.clock != null) line(stringResource(Res.string.fights_round, bout.round, bout.clock))
        }
        GameState.PRE -> Unit
    }
}

/** The fighter's photo, else the flag, else the initials. */
@Composable
private fun FighterFace(f: Fighter, size: Dp) {
    val tokens = MaterialTheme.nuvio
    val pictures = remember(f.photo, f.flag) { listOfNotNull(f.photo, f.flag) }
    var at by remember(pictures) { mutableStateOf(0) }
    val shown = at
    Box(modifier = Modifier.size(size).clip(CircleShape).background(tokens.colors.borderDefault), contentAlignment = Alignment.Center) {
        val picture = pictures.getOrNull(shown)
        if (picture != null) {
            AsyncImage(
                model = picture, contentDescription = null, modifier = Modifier.fillMaxSize(),
                // The head is at the top of the photo.
                alignment = Alignment.TopCenter, contentScale = ContentScale.Crop,
                onError = { if (at == shown) at = shown + 1 },
            )
        } else {
            val initials = f.name?.split(' ')?.filter { it.isNotBlank() }?.let { w -> if (w.size > 1) w.first().take(1) + w.last().take(1) else w.firstOrNull()?.take(2) }
            Text(initials?.uppercase() ?: "?", style = MaterialTheme.typography.labelMedium, color = tokens.colors.textPrimary, fontWeight = FontWeight.Bold)
        }
    }
}
