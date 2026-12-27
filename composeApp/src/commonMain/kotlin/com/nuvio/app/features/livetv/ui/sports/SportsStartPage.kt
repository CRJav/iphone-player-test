package com.nuvio.app.features.livetv.ui.sports

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SportsMma
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.features.livetv.data.LiveTvRepository
import com.nuvio.app.features.livetv.sports.ChannelMatch
import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.livetv.sports.League
import com.nuvio.app.features.livetv.sports.Side
import com.nuvio.app.features.livetv.sports.Sport
import com.nuvio.app.features.livetv.sports.SportCardFace
import com.nuvio.app.features.livetv.sports.SportCardKind
import com.nuvio.app.features.livetv.sports.SportCards
import com.nuvio.app.features.livetv.sports.SportsCatalog
import com.nuvio.app.features.livetv.sports.SportsDates
import com.nuvio.app.features.livetv.sports.SportsEvent
import com.nuvio.app.features.livetv.sports.SportsFeeds
import com.nuvio.app.features.livetv.sports.SportsFollows
import com.nuvio.app.features.livetv.sports.SportsMatcher
import com.nuvio.app.features.livetv.sports.SportsRepository
import com.nuvio.app.features.livetv.sports.SportsSettings
import com.nuvio.app.features.livetv.sports.clockText
import com.nuvio.app.features.livetv.ui.sports.fantasy.FantasyConnectCard
import com.nuvio.app.features.livetv.ui.sports.fantasy.FantasyStartCard
import com.nuvio.app.features.livetv.ui.sports.fantasy.rememberFantasyConnectOffer
import com.nuvio.app.features.livetv.ui.sports.fantasy.rememberFantasyConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.clips_title
import nuvio.composeapp.generated.resources.fights_title
import nuvio.composeapp.generated.resources.iptv_sports_live
import nuvio.composeapp.generated.resources.livetv_sports_following
import nuvio.composeapp.generated.resources.livetv_sports_getting_games
import nuvio.composeapp.generated.resources.livetv_sports_not_on_channels
import nuvio.composeapp.generated.resources.sports_start_more_line
import nuvio.composeapp.generated.resources.sports_start_no_fights_today
import nuvio.composeapp.generated.resources.sports_start_no_games_today
import nuvio.composeapp.generated.resources.sports_start_no_races_today
import nuvio.composeapp.generated.resources.sports_start_no_shows_today
import nuvio.composeapp.generated.resources.sports_start_nothing_more_today
import org.jetbrains.compose.resources.stringResource

private val SmallCardHeight = 152.dp
private val SmallCardShape = RoundedCornerShape(22.dp)
private val WideCardShape = RoundedCornerShape(24.dp)
private val StarYellow = Color(0xFFFACC15)

/**
 * A card ready to draw. [league]: its game's, or the card's only one. [overToday]: nothing is on or
 * ahead, but there were games today. [offChannels]: a game later today is left out by "Only games
 * on my channels".
 */
private class StartCard(val face: SportCardFace, val league: League?, val severalLeagues: Boolean, val overToday: Boolean, val offChannels: Boolean)

/** [others]: the sports behind More sports. */
private class StartPage(val cards: List<StartCard>, val others: List<Sport>)

/**
 * [schedule]: SportsRepository.scheduledEvents. [onlyOnMyChannels]: the setting, when there are
 * channels to go by. It leaves out the same games as on a sport's page.
 */
private fun buildStartPage(
    known: List<SportsEvent>,
    schedule: List<SportsEvent>,
    follows: SportsFollows,
    settings: SportsSettings,
    matches: Map<String, List<ChannelMatch>>,
    onlyOnMyChannels: Boolean,
    now: Long,
): StartPage {
    val real = SportCards.realEvents(known, schedule, now)
    val (shown, leftOut) = if (!onlyOnMyChannels) real to emptyList<SportsEvent>() else real.partition { ev ->
        ev.state == GameState.POST || !lookedForChannels(ev, now) || !matches[ev.id].isNullOrEmpty() || isMine(ev, follows)
    }
    val today = SportsDates.dayStart(0, now) until SportsDates.dayStart(1, now)
    val active = SportsRepository.activeLeagues(settings, follows)
    val cards = SportCards.faces(shown, follows, settings, active, now).map { face ->
        val leagues = SportCards.leagues(face.card, settings)
        // Only the leagues the card shows: one that's switched off may still have a game later today.
        val ids = SportCards.shownLeagues(face.card, settings, active).mapTo(HashSet()) { it.id }
        StartCard(
            face = face,
            league = face.event?.let { SportsCatalog.league(it.leagueId) } ?: leagues.singleOrNull(),
            severalLeagues = leagues.size > 1,
            overToday = face.kind == SportCardKind.NOTHING && shown.any { it.leagueId in ids && it.startMs in today },
            offChannels = face.kind == SportCardKind.NOTHING && leftOut.any { it.leagueId in ids && it.startMs in today },
        )
    }
    return StartPage(cards, SportCards.otherSports(settings))
}

/**
 * The Sports tab: a card per sport (see [SportCards]), two in a row. The one full-width live game is
 * drawn first wherever its sport stands in the order, and More sports fills the last row when it
 * would stand there alone, so the grid has no gaps. [onMore]: More sports was tapped.
 */
@Composable
internal fun SportsStartPage(
    known: List<SportsEvent>,
    follows: SportsFollows,
    settings: SportsSettings,
    matches: Map<String, List<ChannelMatch>>,
    now: Long,
    use24h: Boolean,
    loading: Boolean,
    problem: String?,
    actions: SportsActions,
    onMore: () -> Unit,
) {
    val updatedAt by SportsRepository.updatedAt.collectAsStateWithLifecycle()
    val extraLeagues by SportsCatalog.extraVersion.collectAsStateWithLifecycle()
    val schedule by SportsRepository.scheduledEvents.collectAsStateWithLifecycle()
    // Goes through every known game: not on the main thread. The last page stays while the next one is made.
    val hasChannels = LiveTvRepository.channels.collectAsStateWithLifecycle().value.isNotEmpty()
    val onlyMine = settings.onlyOnMyChannels && hasChannels && matches.isNotEmpty()
    // The matches only change the page while they filter it.
    val filterMatches = matches.takeIf { onlyMine }.orEmpty()
    val page by produceState<StartPage?>(null, known, schedule, follows, settings, filterMatches, onlyMine, extraLeagues, now / 60_000L) {
        value = withContext(Dispatchers.Default) { buildStartPage(known, schedule, follows, settings, filterMatches, onlyMine, now) }
    }
    val followStarter = rememberFollowStarter(actions)
    val shown = page ?: return
    val loaded = known.isNotEmpty() && (updatedAt > 0L || !loading)
    val wide = shown.cards.firstOrNull { it.face.fullWidth }
    val rest = shown.cards.filter { it !== wide }
    val fantasy = rememberFantasyConnection()
    val connectFantasy = rememberFantasyConnectOffer()
    // No keys: with keys the grid would hold on to its first card when a live one comes in above it.
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = NuvioTokens.Space.s16, end = NuvioTokens.Space.s16, top = NuvioTokens.Space.s8, bottom = nuvioSafeBottomPadding(NuvioTokens.Space.s16)),
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s12),
        verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s12),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            BoxWithConstraints {
                // Side by side where all four fit, else on a second line.
                val oneLine = maxWidth >= 600.dp
                val follow: @Composable (Modifier) -> Unit = { m ->
                    FollowAndAlertsRow(
                        followStarter, leagueIds = { startPageFollowLeagues(settings, follows) },
                        onAlerts = { actions.onOpenCardChoices(ALL_CARD_CHOICES) },
                        modifier = m,
                    )
                }
                val pages: @Composable (Modifier) -> Unit = { m ->
                    SportsPagesRow(onBigPlays = actions.onOpenBigPlays, onFights = { actions.onOpenFights(null) }, modifier = m)
                }
                if (oneLine) {
                    Row(horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8)) {
                        follow(Modifier.weight(1.2f))
                        pages(Modifier.weight(1f))
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8)) {
                        follow(Modifier)
                        pages(Modifier)
                    }
                }
            }
        }
        if (fantasy != null) {
            item(span = { GridItemSpan(maxLineSpan) }) { FantasyStartCard(onOpen = actions.onOpenFantasy) }
        } else if (connectFantasy != null) {
            item(span = { GridItemSpan(maxLineSpan) }) { FantasyConnectCard(onConnect = connectFantasy) }
        }
        if (wide != null) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                WideLiveCard(wide, matches, settings) { actions.onOpenSport(wide.face.card.id) }
            }
        }
        items(
            count = rest.size,
            span = { i -> GridItemSpan(if (i == rest.lastIndex && rest.size % 2 == 1) maxLineSpan else 1) },
        ) { i ->
            val card = rest[i]
            if (card.face.card === SportCards.more) {
                MoreSportsCard(card, shown.others, onMore)
            } else {
                SmallCard(card, settings, now, use24h, nothingLine(card, loaded, loading, problem)) { actions.onOpenSport(card.face.card.id) }
            }
        }
    }
}

/** The buttons to Big plays and Fights; null leaves one out. */
@Composable
internal fun SportsPagesRow(onBigPlays: (() -> Unit)?, onFights: (() -> Unit)?, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8)) {
        onBigPlays?.let { PagePill(stringResource(Res.string.clips_title), Icons.Filled.PlayArrow, it) }
        onFights?.let { PagePill(stringResource(Res.string.fights_title), Icons.Filled.SportsMma, it) }
    }
}

/** The look of Follow the action and Alerts (FollowActionUi). */
@Composable
private fun RowScope.PagePill(label: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        modifier = Modifier.weight(1f).height(44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.14f))
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = NuvioTokens.Space.s12),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s7, Alignment.CenterHorizontally),
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp), color = Color.White, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
        )
    }
}

/** What a card without a game says; empty when it isn't known yet. Only true lines: nothing about dates that aren't loaded. */
@Composable
private fun nothingLine(card: StartCard, loaded: Boolean, loading: Boolean, problem: String?): String = when {
    card.face.kind != SportCardKind.NOTHING -> ""
    !loaded -> if (loading) stringResource(Res.string.livetv_sports_getting_games) else ""
    problem != null -> ""
    card.offChannels -> stringResource(Res.string.livetv_sports_not_on_channels)
    card.overToday -> stringResource(Res.string.sports_start_nothing_more_today)
    else -> stringResource(
        when (card.face.card.sport) {
            Sport.FIGHTING -> Res.string.sports_start_no_fights_today
            Sport.RACING -> Res.string.sports_start_no_races_today
            Sport.WRESTLING -> Res.string.sports_start_no_shows_today
            else -> Res.string.sports_start_no_games_today
        }
    )
}

/**
 * "Today 3:30 PM", "Tomorrow 3:30 PM" or "Sun 2 Nov 3:30 PM" for a game that's still to come (the
 * phone's own days), the day alone when the time isn't known. Any other game of today: just its time.
 */
@Composable
private fun cardTime(ev: SportsEvent, now: Long, use24h: Boolean): String {
    if (!ev.hasTime) return dayWord(ev.startMs, now)
    val time = clockText(ev.startMs, use24h)
    return if (ev.state != GameState.PRE && SportsDates.dayOf(ev.startMs) == SportsDates.dayOf(now)) time else dayWord(ev.startMs, now) + " " + time
}

@Composable
private fun cardText(size: Int, weight: FontWeight): TextStyle =
    MaterialTheme.typography.labelLarge.copy(fontSize = size.sp, lineHeight = (size + 3).sp, fontWeight = weight, color = Color.White)

/** The live game across the page: the score big between the teams, then its league and where it's on. */
@Composable
private fun WideLiveCard(card: StartCard, matches: Map<String, List<ChannelMatch>>, settings: SportsSettings, onClick: () -> Unit) {
    val ev = card.face.event ?: return
    val sport = card.league?.sport ?: card.face.card.sport
    val sides = ev.ordered(sport)
    if (sides.size != 2) return
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(WideCardShape)
            .background(MaterialTheme.nuvio.colors.surface)
            .sportsCardBackground(sides, card.league, settings.cardDesign)
            .border(1.dp, Color.White.copy(alpha = 0.09f), WideCardShape)
            .clickable(onClick = onClick)
            .padding(horizontal = NuvioTokens.Space.s16, vertical = NuvioTokens.Space.s14),
        verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
    ) {
        CardHeading(card, titleSize = 17, showMark = true, live = true)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
        ) {
            CardTeam(sides[0], ranked = true, logo = 62.dp, textSize = 16, modifier = Modifier.weight(1f))
            val showScore = ev.hasScore && !settings.hideScores
            BasicText(
                text = if (showScore) scoreText(sides) else if (sport.homeFirst) "v" else "at",
                modifier = Modifier.widthIn(max = 150.dp),
                style = cardText(if (showScore) 38 else 20, FontWeight.Bold).copy(textAlign = TextAlign.Center),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                autoSize = TextAutoSize.StepBased(minFontSize = 14.sp, maxFontSize = if (showScore) 38.sp else 20.sp),
            )
            CardTeam(sides[1], ranked = true, logo = 62.dp, textSize = 16, modifier = Modifier.weight(1f))
        }
        // Your channels with the game when they're known, else the networks the feed names.
        val channels = matches[ev.id].orEmpty().let { found ->
            if (found.isEmpty()) ev.broadcasts.take(2) else SportsMatcher.groupCopies(found).take(2).map { it.first().channel.name }
        }
        Text(
            listOfNotNull(card.league?.name, channels.joinToString(", ").ifBlank { null }).joinToString(" · "),
            style = cardText(13, FontWeight.Medium).copy(color = Color(0xFFE5E7EB)),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun scoreText(sides: List<Side>): String = "${sides[0].score} – ${sides[1].score}"

/** A half-width card: the next (or another live) game, an event, or the sport's symbol with [nothingLine]. */
@Composable
private fun SmallCard(card: StartCard, settings: SportsSettings, now: Long, use24h: Boolean, nothingLine: String, onClick: () -> Unit) {
    val face = card.face
    val ev = face.event
    val sport = card.league?.sport ?: face.card.sport
    val sides = ev?.ordered(sport).orEmpty()
    if (ev != null && sides.size == 2) {
        CardFrame(
            onClick = onClick,
            background = Modifier
                .background(MaterialTheme.nuvio.colors.surface)
                .sportsCardBackground(sides, card.league, settings.cardDesign),
        ) {
            CardHeading(card, titleSize = 15, showMark = true)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s6)) {
                CardTeam(sides[0], ranked = false, logo = 50.dp, textSize = 13, modifier = Modifier.weight(1f))
                CardTeam(sides[1], ranked = false, logo = 50.dp, textSize = 13, modifier = Modifier.weight(1f))
            }
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                // Fútbol covers many leagues: the logo alone doesn't say which.
                card.league?.takeIf { card.severalLeagues }?.let { BottomLine(it.name, size = 11, weight = FontWeight.Medium) }
                if (ev.state == GameState.LIVE) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8)) {
                        LivePill()
                        if (ev.hasScore && !settings.hideScores) {
                            Text(scoreText(sides), style = cardText(15, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                } else TimeLine(cardTime(ev, now, use24h))
            }
        }
        return
    }
    CardFrame(onClick, Modifier.sportsWash(Color(face.card.colorA), Color(face.card.colorB))) {
        CardHeading(card, titleSize = 15, showMark = false)
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s4),
        ) {
            SportSymbol(face.card.sport, card.league, if (ev != null) 42.dp else 56.dp)
            if (ev != null) {
                Text(
                    eventHeadline(ev, card.league),
                    style = cardText(13, FontWeight.SemiBold),
                    textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        when {
            ev == null -> BottomLine(nothingLine)
            ev.state == GameState.LIVE -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { LivePill() }
            else -> TimeLine(cardTime(ev, now, use24h))
        }
    }
}

@Composable
private fun MoreSportsCard(card: StartCard, others: List<Sport>, onClick: () -> Unit) {
    CardFrame(onClick, Modifier.sportsWash(Color(card.face.card.colorA), Color(card.face.card.colorB))) {
        CardHeading(card, titleSize = 15, showMark = false)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8, Alignment.CenterHorizontally),
        ) {
            // Not a sport with a card of its own (WNBA's basketball, say), and no symbol twice.
            val symbols = others.filter { sport -> SportCards.all.none { it.sport == sport } }.distinctBy { it.icon }
            symbols.take(3).forEach { SportSymbol(it, null, 36.dp) }
        }
        BottomLine(stringResource(Res.string.sports_start_more_line))
    }
}

/** The half-width card's shape and size, for its heading, middle and bottom line. Taller with larger text on the phone. */
@Composable
private fun CardFrame(onClick: () -> Unit, background: Modifier, content: @Composable ColumnScope.() -> Unit) {
    val height = SmallCardHeight * LocalDensity.current.fontScale.coerceIn(1f, 1.6f)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .clip(SmallCardShape)
            .then(background)
            .border(1.dp, Color.White.copy(alpha = 0.09f), SmallCardShape)
            .clickable(onClick = onClick)
            .padding(NuvioTokens.Space.s12),
        verticalArrangement = Arrangement.SpaceBetween,
        content = content,
    )
}

/** The league's logo, the sport's name, LIVE and the star of a sport you follow. */
@Composable
private fun CardHeading(card: StartCard, titleSize: Int, showMark: Boolean, live: Boolean = false) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s6),
    ) {
        if (showMark) LeagueMark(card.league, 24.dp)
        BasicText(
            text = stringResource(card.face.card.nameRes),
            modifier = Modifier.weight(1f),
            style = cardText(titleSize, FontWeight.Bold),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = titleSize.sp),
        )
        if (live) LivePill()
        if (card.face.followed) {
            Icon(Icons.Filled.Star, contentDescription = stringResource(Res.string.livetv_sports_following), tint = StarYellow, modifier = Modifier.size(17.dp))
        }
    }
}

@Composable
private fun CardTeam(side: Side, ranked: Boolean, logo: Dp, textSize: Int, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s4)) {
        TeamLogo(side.team, logo)
        TeamName(side, ranked, cardText(textSize, FontWeight.SemiBold).copy(textAlign = TextAlign.Center), minSize = textSize - 3, maxLines = 1)
    }
}

@Composable
private fun LivePill() {
    Row(
        modifier = Modifier.clip(CircleShape).background(SportsLiveRed).padding(horizontal = NuvioTokens.Space.s8, vertical = NuvioTokens.Space.s2),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s4),
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(Color.White))
        Text(stringResource(Res.string.iptv_sports_live), style = cardText(11, FontWeight.Bold), maxLines = 1)
    }
}

@Composable
private fun BottomLine(text: String, size: Int = 13, weight: FontWeight = FontWeight.SemiBold) {
    Text(text, style = cardText(size, weight), textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
}

/** [BottomLine] for the day and time: with larger text on the phone it gets smaller instead of losing the time at its end. */
@Composable
private fun TimeLine(text: String) {
    BasicText(
        text = text,
        modifier = Modifier.fillMaxWidth(),
        style = cardText(13, FontWeight.SemiBold).copy(textAlign = TextAlign.Center),
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        autoSize = TextAutoSize.StepBased(minFontSize = 5.sp, maxFontSize = 13.sp),
    )
}

/** [league]'s logo when the app has loaded one, else the sport's own symbol (no picture files here). */
@Composable
private fun SportSymbol(sport: Sport, league: League?, size: Dp) {
    if (league != null && SportsFeeds.leagueLogos[league.id] != null) {
        LeagueMark(league, size)
    } else {
        val font = with(LocalDensity.current) { (size * 0.8f).toSp() }
        Box(Modifier.size(size).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
            Text(sport.icon, fontSize = font, lineHeight = font * 1.2f, maxLines = 1, softWrap = false)
        }
    }
}
