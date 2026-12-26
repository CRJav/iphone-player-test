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
import com.nuvio.app.features.livetv.model.LiveTvClock
import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.livetv.sports.SportsCatalog
import com.nuvio.app.features.livetv.sports.SportsRepository
import com.nuvio.app.features.livetv.sports.clockText
import com.nuvio.app.features.livetv.sports.fights.FightBout
import com.nuvio.app.features.livetv.sports.fights.FightEvent
import com.nuvio.app.features.livetv.sports.fights.FightFeed
import com.nuvio.app.features.livetv.sports.fights.FightMethod
import com.nuvio.app.features.livetv.sports.fights.FightPromotion
import com.nuvio.app.features.livetv.sports.fights.Fighter
import com.nuvio.app.features.livetv.sports.fights.fightFromGuide
import com.nuvio.app.features.livetv.sports.fights.fightLists
import com.nuvio.app.features.livetv.sports.fights.joinFights
import com.nuvio.app.features.livetv.sports.fights.replayQuery
import com.nuvio.app.features.livetv.ui.liveTvSideInsets
import com.nuvio.app.features.livetv.ui.sports.LeagueMark
import com.nuvio.app.features.livetv.ui.sports.SportsBadge
import com.nuvio.app.features.livetv.ui.sports.SportsLiveRed
import com.nuvio.app.features.livetv.ui.sports.dayWord
import com.nuvio.app.features.livetv.ui.sports.replays.FightReplaySection
import com.nuvio.app.features.livetv.ui.sports.use24h
import com.nuvio.app.features.player.PlayerLaunch
import kotlinx.coroutines.delay
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_auth_link_try_again
import nuvio.composeapp.generated.resources.fights_boxing
import nuvio.composeapp.generated.resources.fights_by_decision
import nuvio.composeapp.generated.resources.fights_by_knockout
import nuvio.composeapp.generated.resources.fights_by_submission
import nuvio.composeapp.generated.resources.fights_failed
import nuvio.composeapp.generated.resources.fights_from_guide
import nuvio.composeapp.generated.resources.fights_little_known
import nuvio.composeapp.generated.resources.fights_main_event
import nuvio.composeapp.generated.resources.fights_no_bouts
import nuvio.composeapp.generated.resources.fights_no_winner
import nuvio.composeapp.generated.resources.fights_none
import nuvio.composeapp.generated.resources.fights_opponent_unknown
import nuvio.composeapp.generated.resources.fights_other_bouts
import nuvio.composeapp.generated.resources.fights_past
import nuvio.composeapp.generated.resources.fights_round
import nuvio.composeapp.generated.resources.fights_show_result
import nuvio.composeapp.generated.resources.fights_title
import nuvio.composeapp.generated.resources.fights_winner
import nuvio.composeapp.generated.resources.iptv_sports_live
import nuvio.composeapp.generated.resources.iptv_sports_postponed
import nuvio.composeapp.generated.resources.livetv_sports_coming_up
import nuvio.composeapp.generated.resources.livetv_sports_ended
import nuvio.composeapp.generated.resources.livetv_sports_on_now
import nuvio.composeapp.generated.resources.livetv_sports_time_to_be_confirmed
import nuvio.composeapp.generated.resources.movie_status_cancelled
import org.jetbrains.compose.resources.stringResource

/** The most events in a list: schedule files can hold a whole year of weekly shows. */
private const val MOST_AHEAD = 40
private const val MOST_PAST = 25

/**
 * UFC, PFL, boxing and WWE: what's on, what's coming and what was, unfolding in place. The feeds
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
    val events = remember(read, known, picked) {
        val guide = if (!picked.usesGuide) emptyList() else known.filter { it.leagueId == picked.leagueId }.map { fightFromGuide(it, picked) }
        joinFights(read?.events.orEmpty(), guide)
    }
    val lists = remember(events, now) { fightLists(events, now) }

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
            } else if (read == null) {
                item(key = "loading") {
                    Box(Modifier.fillMaxWidth().padding(NuvioTokens.Space.s24), contentAlignment = Alignment.Center) { NuvioLoadingIndicator() }
                }
            } else if (lists.isEmpty) {
                item(key = "none") {
                    Text(stringResource(Res.string.fights_none), style = MaterialTheme.typography.bodyMedium, color = tokens.colors.textMuted, modifier = Modifier.padding(vertical = NuvioTokens.Space.s16))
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
            fightSection("ahead", lists.ahead.take(MOST_AHEAD), { stringResource(Res.string.livetv_sports_coming_up) }, card)
            fightSection("past", lists.past.take(MOST_PAST), { stringResource(Res.string.fights_past) }, card)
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
                val day = dayWord(e.startMs, now)
                Text(
                    when {
                        e.hasTime -> day + " " + clockText(e.startMs, use24h)
                        state == GameState.PRE -> day + " · " + stringResource(Res.string.livetv_sports_time_to_be_confirmed)
                        else -> day
                    },
                    style = MaterialTheme.typography.bodySmall, color = tokens.colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                e.place?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = tokens.colors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s4)) {
                when (state) {
                    GameState.LIVE -> SportsBadge(stringResource(Res.string.iptv_sports_live), SportsLiveRed)
                    GameState.POST -> SportsBadge(stringResource(Res.string.livetv_sports_ended), tokens.colors.surfaceElevated, tokens.colors.textSecondary)
                    GameState.OFF -> SportsBadge(offWord(e.postponed), tokens.colors.surfaceElevated, tokens.colors.textMuted)
                    GameState.PRE -> Unit
                }
                Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null, tint = tokens.colors.textMuted)
            }
        }
        if (open) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(start = NuvioTokens.Space.s12, end = NuvioTokens.Space.s12, bottom = NuvioTokens.Space.s12),
                verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s12),
            ) {
                FightEventDetails(e, state, hidden, onReveal, onPlay)
            }
        }
    }
}

@Composable
private fun offWord(postponed: Boolean): String =
    stringResource(if (postponed) Res.string.iptv_sports_postponed else Res.string.movie_status_cancelled)

@Composable
private fun FightEventDetails(e: FightEvent, state: GameState, hidden: Boolean, onReveal: () -> Unit, onPlay: (PlayerLaunch) -> Unit) {
    val tokens = MaterialTheme.nuvio
    val over = state == GameState.POST
    if (over) {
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
