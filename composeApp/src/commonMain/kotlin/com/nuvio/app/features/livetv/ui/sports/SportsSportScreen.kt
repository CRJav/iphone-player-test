package com.nuvio.app.features.livetv.ui.sports

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.SportsMma
import androidx.compose.material.icons.filled.SportsSoccer
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.Chip
import com.nuvio.app.core.ui.LocalScreenActive
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.features.livetv.data.LiveTvRepository
import com.nuvio.app.features.livetv.data.NowNext
import com.nuvio.app.features.livetv.model.LiveTvClock
import com.nuvio.app.features.livetv.multiview.isMultiviewSupported
import com.nuvio.app.features.livetv.sports.ChannelMatch
import com.nuvio.app.features.livetv.sports.League
import com.nuvio.app.features.livetv.sports.LeagueKind
import com.nuvio.app.features.livetv.sports.LeagueNetworks
import com.nuvio.app.features.livetv.sports.Sport
import com.nuvio.app.features.livetv.sports.SportCards
import com.nuvio.app.features.livetv.sports.SportsAutoplay
import com.nuvio.app.features.livetv.sports.SportsCatalog
import com.nuvio.app.features.livetv.sports.SportsDates
import com.nuvio.app.features.livetv.sports.SportsFollows
import com.nuvio.app.features.livetv.sports.SportsRepository
import com.nuvio.app.features.livetv.sports.SportsSettings
import com.nuvio.app.features.livetv.sports.TeamInfo
import com.nuvio.app.features.livetv.sports.fights.FightPromotion
import com.nuvio.app.features.livetv.ui.liveTvSideInsets
import com.nuvio.app.features.livetv.ui.localizedGuideTitle
import com.nuvio.app.features.livetv.ui.sports.fantasy.FantasyConnectCard
import com.nuvio.app.features.livetv.ui.sports.fantasy.FantasyStartCard
import com.nuvio.app.features.livetv.ui.sports.fantasy.rememberFantasyConnectOffer
import com.nuvio.app.features.livetv.ui.sports.fantasy.rememberFantasyConnection
import com.nuvio.app.navigation.nativeNavigationBarVisible
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_back
import nuvio.composeapp.generated.resources.action_retry
import nuvio.composeapp.generated.resources.iptv_rec_watch
import nuvio.composeapp.generated.resources.livetv_sports
import nuvio.composeapp.generated.resources.livetv_sports_finished
import nuvio.composeapp.generated.resources.livetv_sports_follow
import nuvio.composeapp.generated.resources.livetv_sports_following
import nuvio.composeapp.generated.resources.livetv_sports_games
import nuvio.composeapp.generated.resources.livetv_sports_getting_games
import nuvio.composeapp.generated.resources.livetv_sports_hide_scores
import nuvio.composeapp.generated.resources.livetv_sports_no_games_ahead
import nuvio.composeapp.generated.resources.livetv_sports_no_table
import nuvio.composeapp.generated.resources.livetv_sports_open_multiview
import nuvio.composeapp.generated.resources.livetv_sports_picker_no_teams
import nuvio.composeapp.generated.resources.livetv_sports_settings
import nuvio.composeapp.generated.resources.livetv_sports_show_scores
import nuvio.composeapp.generated.resources.livetv_sports_table
import nuvio.composeapp.generated.resources.livetv_sports_teams
import nuvio.composeapp.generated.resources.livetv_sports_today
import nuvio.composeapp.generated.resources.livetv_sports_tomorrow
import nuvio.composeapp.generated.resources.livetv_sports_upcoming
import nuvio.composeapp.generated.resources.livetv_sports_yesterday
import nuvio.composeapp.generated.resources.sports_page_follow_title
import nuvio.composeapp.generated.resources.sports_page_none_on_channels
import nuvio.composeapp.generated.resources.sports_page_pick_for_table
import nuvio.composeapp.generated.resources.sports_page_pick_for_teams
import org.jetbrains.compose.resources.stringResource

private enum class SportPageTab { GAMES, TABLE, TEAMS }

/** The page's side margin. Each part has its own, so the league row can run to the edges. */
private val PageSide = NuvioTokens.Space.s16

/** A league's own channels (LeagueNetworks ids), the main one first. */
private val OWN_NETWORKS: Map<String, List<String>> = mapOf(
    "football/nfl" to listOf("nfl", "redzone"),
    "basketball/nba" to listOf("nbatv", "nbatvca"),
    "baseball/mlb" to listOf("mlb", "strikezone"),
    "hockey/nhl" to listOf("nhl"),
    "soccer/esp.1" to listOf("laliga"),
    "soccer/fra.1" to listOf("ligue1"),
)

/** The sports with fight cards, by their [SportCards] id: the promotion Fights opens at. */
private val FIGHT_PAGES: Map<String, String> = mapOf(
    "mma" to FightPromotion.UFC.key,
    "boxing" to FightPromotion.BOXING.key,
    "wwe" to FightPromotion.WWE.key,
)

/** The leagues with a team list, as Pick your teams has them. */
private fun hasTeamList(league: League): Boolean =
    league.kind == LeagueKind.TEAMS && (league.espnPath != null || league.id.startsWith("tsdb/"))

private fun followsLeague(leagueId: String, follows: SportsFollows): Boolean = leagueId in follows.pins || leagueId in follows.leagues

/** Follow or unfollow. A league can be followed in two ways (its row, or every game): unfollowing takes off both. */
private fun toggleLeagueFollow(leagueId: String, follows: SportsFollows) {
    if (!followsLeague(leagueId, follows) || leagueId in follows.pins) SportsRepository.togglePin(leagueId)
    if (leagueId in follows.leagues) SportsRepository.toggleLeague(leagueId)
}

/**
 * A start page card's own page ([sportId]: a [SportCards] id): Follow, then its games by day, its
 * table and its teams. A card with several leagues has a league row; its table, teams and own
 * channel are those of the league picked there.
 */
@Composable
fun SportsSportScreen(
    sportId: String,
    onBack: () -> Unit,
    actions: SportsActions,
    modifier: Modifier = Modifier,
) {
    val tokens = MaterialTheme.nuvio
    val repo = SportsRepository
    val screenActive = LocalScreenActive.current
    val card = remember(sportId) { SportCards.byId(sportId) }
    LaunchedEffect(Unit) { repo.start(); LiveTvRepository.ensureLoaded() }
    // Opened, or back in the app on this page: today's channel names may be due.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { LiveTvRepository.refreshIfStale() }
    SportsViewingEffect(repo::setViewing)
    val follows by repo.follows.collectAsStateWithLifecycle()
    val settings by repo.settings.collectAsStateWithLifecycle()
    val known by repo.listingKnown.collectAsStateWithLifecycle()
    val matches by repo.matches.collectAsStateWithLifecycle()
    val tables by repo.standings.collectAsStateWithLifecycle()
    val scheduledLeagues by repo.scheduledGuideLeagues.collectAsStateWithLifecycle()
    val channels by LiveTvRepository.channels.collectAsStateWithLifecycle()
    val extraLeagues by SportsCatalog.extraVersion.collectAsStateWithLifecycle()
    val use24h = use24h()
    val now by produceState(LiveTvClock.nowMs()) { while (true) { value = LiveTvClock.nowMs(); delay(30_000) } }

    // ---- which leagues
    val leagues = remember(card, settings, follows, extraLeagues) {
        card?.let { SportCards.shownLeagues(it, settings, repo.activeLeagues(settings, follows)) }.orEmpty()
    }
    val pageLeagues = remember(leagues) { leagues.mapTo(LinkedHashSet<String>()) { it.id } }
    SportsPageLeaguesEffect(pageLeagues)
    var leaguePick by rememberSaveable(sportId) { mutableStateOf<String?>(null) }
    // The league picked, or the only one; null: all of them.
    val league = leagues.singleOrNull() ?: leagues.firstOrNull { it.id == leaguePick }
    val inView = remember(leagues, league) { league?.let { listOf(it) } ?: leagues }
    val leagueIds = remember(inView) { inView.mapTo(HashSet<String>()) { it.id } }

    // ---- tabs
    var tabName by rememberSaveable(sportId) { mutableStateOf(SportPageTab.GAMES.name) }
    fun mayShowTable(l: League) = !settings.hideScores && repo.mayHaveTable(l)
    val tabs = SportPageTab.entries.filter { t ->
        when (t) {
            SportPageTab.GAMES -> true
            SportPageTab.TABLE -> inView.any(::mayShowTable)
            SportPageTab.TEAMS -> inView.any(::hasTeamList)
        }
    }
    val tab = tabs.firstOrNull { it.name == tabName } ?: SportPageTab.GAMES
    val pickable = when (tab) {
        SportPageTab.GAMES -> leagues
        SportPageTab.TABLE -> leagues.filter(::mayShowTable)
        SportPageTab.TEAMS -> leagues.filter(::hasTeamList)
    }

    // ---- games
    val onlyMine = settings.onlyOnMyChannels && channels.isNotEmpty() && matches.isNotEmpty()
    val built by produceState<SportGames?>(null, known, leagueIds, follows, matches, onlyMine, now / 60_000L) {
        value = withContext(Dispatchers.Default) { buildSportGames(known, leagueIds, follows, matches, onlyMine, now) }
    }
    val games = built?.takeIf { it.leagueIds == leagueIds }
    var wantsFinished by rememberSaveable(sportId) { mutableStateOf(false) }
    val showFinished = wantsFinished && games?.finished?.isNotEmpty() == true
    // The days before yesterday are only fetched when someone asks for them.
    LaunchedEffect(showFinished) { if (showFinished) repo.wantPast() }

    // ---- the league's table, teams and own channel
    val table = league?.let { tables[it.id] }
    val tableChoice = rememberLeagueTableChoice(league?.id, league != null && mayShowTable(league), table, follows)
    val tableLoading = tableChoice.loading
    val tableView = table?.let { leagueTableView(it, tableChoice) }
    val myTeams = remember(follows.teams) { follows.teams.mapTo(HashSet<String>()) { it.teamId } }
    var teamsRetry by remember { mutableStateOf(0) }
    var teams by remember(league?.id, teamsRetry) { mutableStateOf<List<TeamInfo>?>(null) }
    LaunchedEffect(league?.id, tab, teamsRetry) {
        if (tab == SportPageTab.TEAMS && league != null && teams == null) teams = loadPickerTeams(league, repo::teams).distinctBy { it.key }
    }
    var teamSheet by remember { mutableStateOf<TeamInfo?>(null) }
    var choosingFollow by remember { mutableStateOf(false) }
    val followStarter = rememberFollowStarter(actions)
    // A fight card or golf can't make cards, and there's nothing to move between.
    val cardLeagueIds = remember(inView) { inView.filter(::makesCards).mapTo(LinkedHashSet<String>()) { it.id } }
    val onFollow: () -> Unit = {
        if (league != null) toggleLeagueFollow(league.id, follows) else choosingFollow = true
    }

    val barColor = remember(card) { lerp(Color(card?.colorA ?: 0xFF3F4A5F), Color.Black, 0.25f) }
    val fantasy = rememberFantasyConnection()
    val connectFantasy = rememberFantasyConnectOffer()
    val fadeHeight = with(LocalDensity.current) { 330.dp.toPx() }
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(barColor, tokens.colors.background), startY = 0f, endY = fadeHeight))
            .statusBarsPadding()
            .liveTvSideInsets(),
    ) {
        SportPageBar(settings.hideScores, onBack, actions)
        SportsPageStatus(pageLeagues, use24h, Modifier.padding(horizontal = PageSide))
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = nuvioSafeBottomPadding(NuvioTokens.Space.s16)),
            // The table's rows sit close together; everything else brings its own room.
            verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s2),
        ) {
            item(key = "page-title") {
                val followed = if (league != null) followsLeague(league.id, follows) else card != null && SportCards.isFollowed(card, follows)
                SportPageTitle(
                    name = stringResource(card?.nameRes ?: Res.string.livetv_sports),
                    league = league,
                    sport = card?.sport ?: Sport.OTHER,
                    followed = followed,
                    onFollow = onFollow.takeIf { leagues.isNotEmpty() },
                )
            }
            if (card != null && cardLeagueIds.isNotEmpty()) {
                item(key = "page-follow") {
                    FollowAndAlertsRow(
                        followStarter, leagueIds = { cardLeagueIds }, onAlerts = { actions.onOpenCardChoices(card.id) },
                        modifier = Modifier.padding(horizontal = PageSide, vertical = NuvioTokens.Space.s6),
                        // The page's own title; a league picked on it is all that runs then.
                        covers = league?.name?.takeIf { leagues.size > 1 } ?: stringResource(card.nameRes),
                    )
                }
            }
            val fights = card?.let { FIGHT_PAGES[it.id] }
            if (card?.id == "nfl" || fights != null) {
                item(key = "page-more") {
                    SportsPagesRow(
                        onBigPlays = actions.onOpenBigPlays.takeIf { fights == null },
                        onFights = fights?.let { promotion -> { actions.onOpenFights(promotion) } },
                        modifier = Modifier.padding(horizontal = PageSide, vertical = NuvioTokens.Space.s6),
                    )
                }
            }
            if (card?.id == "nfl" && fantasy != null) {
                item(key = "page-fantasy") {
                    FantasyStartCard(onOpen = actions.onOpenFantasy, modifier = Modifier.padding(horizontal = PageSide, vertical = NuvioTokens.Space.s6))
                }
            } else if (card?.id == "nfl" && connectFantasy != null) {
                item(key = "page-fantasy-connect") {
                    FantasyConnectCard(onConnect = connectFantasy, modifier = Modifier.padding(horizontal = PageSide, vertical = NuvioTokens.Space.s6))
                }
            }
            if (leagues.size > 1) {
                item(key = "page-leagues") {
                    Box(Modifier.padding(vertical = NuvioTokens.Space.s6)) { LeaguePickRow(pickable, league?.id, onPick = { leaguePick = it }) }
                }
            }
            if (tabs.size > 1) item(key = "page-tabs") { SportPageTabs(tabs, tab) { tabName = it.name } }
            if (league != null) item(key = "page-network") { LeagueOwnChannel(league, settings, actions) }
            when (tab) {
                SportPageTab.GAMES -> {
                    if (league != null && hasListingSourceChoice(league, follows, scheduledLeagues)) {
                        item(key = "page-listing") { LeagueListingSource(league, follows, Modifier.padding(horizontal = PageSide, vertical = NuvioTokens.Space.s8)) }
                    }
                    if (games?.finished?.isNotEmpty() == true) {
                        item(key = "page-when") {
                            Row(Modifier.padding(horizontal = PageSide, vertical = NuvioTokens.Space.s6), horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8)) {
                                Chip(stringResource(Res.string.livetv_sports_upcoming), selected = !showFinished, onClick = { wantsFinished = false })
                                Chip(stringResource(Res.string.livetv_sports_finished), selected = showFinished, onClick = { wantsFinished = true })
                            }
                        }
                    }
                    val days = if (showFinished) games?.finished.orEmpty() else games?.ahead.orEmpty()
                    if (days.isEmpty()) {
                        item(key = "page-empty") {
                            PageNote(
                                stringResource(
                                    when {
                                        games == null || known.isEmpty() -> Res.string.livetv_sports_getting_games
                                        games.offChannels -> Res.string.sports_page_none_on_channels
                                        else -> Res.string.livetv_sports_no_games_ahead
                                    }
                                )
                            )
                        }
                    }
                    gameDays(days, if (showFinished) "past" else "next", inView.size > 1, matches, follows, settings, now, use24h, actions)
                }
                SportPageTab.TABLE -> when {
                    league == null -> item(key = "page-pick") { PageNote(stringResource(Res.string.sports_page_pick_for_table)) }
                    table == null || tableView == null -> item(key = "page-no-table") {
                        if (tableLoading) PageLoading() else PageNote(stringResource(Res.string.livetv_sports_no_table))
                    }
                    else -> {
                        if (table.hasDivisions || table.groupTabs) {
                            item(key = "page-table-chips") {
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = PageSide, vertical = NuvioTokens.Space.s6),
                                    horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
                                ) { LeagueTableChips(table, tableChoice) }
                            }
                        }
                        leagueTableItems(table, tableView, myTeams, sidePadding = NuvioTokens.Space.s12) { row -> teamSheet = repo.teamFor(league.id, row) }
                    }
                }
                SportPageTab.TEAMS -> {
                    val list = teams
                    when {
                        league == null -> item(key = "page-pick") { PageNote(stringResource(Res.string.sports_page_pick_for_teams)) }
                        list == null -> item(key = "page-teams-loading") { PageLoading() }
                        list.isEmpty() -> item(key = "page-no-teams") {
                            PageNote(stringResource(Res.string.livetv_sports_picker_no_teams))
                            Chip(stringResource(Res.string.action_retry), selected = false, onClick = { teamsRetry++ }, modifier = Modifier.padding(horizontal = PageSide))
                        }
                        else -> items(list, key = { "team/" + it.key }) { team ->
                            SportTeamRow(team, followed = follows.followedTeam(team) != null) { teamSheet = team }
                        }
                    }
                }
            }
        }
    }
    if (screenActive) {
        teamSheet?.let { t -> TeamSheet(t, actions, onDismiss = { teamSheet = null }) }
        if (choosingFollow) FollowLeaguesSheet(leagues, follows, onDismiss = { choosingFollow = false })
        GameAlertsOffer()
    }
}

/** Each day's heading and games. [part] keeps the keys of the two lists (ahead, finished) apart. */
private fun LazyListScope.gameDays(
    days: List<SportGamesDay>,
    part: String,
    showLeague: Boolean,
    matches: Map<String, List<ChannelMatch>>,
    follows: SportsFollows,
    settings: SportsSettings,
    now: Long,
    use24h: Boolean,
    actions: SportsActions,
) {
    days.forEach { day ->
        item(key = "$part-day/${day.start}") {
            Text(
                dayName(day.start, now),
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp), color = MaterialTheme.nuvio.colors.textPrimary, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = PageSide, end = PageSide, top = NuvioTokens.Space.s10, bottom = NuvioTokens.Space.s8),
            )
        }
        items(day.games, key = { "$part/" + it.id }) { ev ->
            SportGameCard(
                ev, follows, settings, now, use24h, channels = sportChannelCount(ev, matches, now), showLeague = showLeague,
                modifier = Modifier.padding(start = PageSide, end = PageSide, bottom = NuvioTokens.Space.s12),
                onHold = { actions.onOpenGame(ev) },
            ) { SportsAutoplay.selectGame(ev, actions) }
        }
    }
}

/** "Today", "Tomorrow", "Yesterday" or "Sun 2 Nov" for the day that begins at [start]. */
@Composable
private fun dayName(start: Long, now: Long): String = when (start) {
    SportsDates.dayStart(0, now) -> stringResource(Res.string.livetv_sports_today)
    SportsDates.dayStart(1, now) -> stringResource(Res.string.livetv_sports_tomorrow)
    SportsDates.dayStart(-1, now) -> stringResource(Res.string.livetv_sports_yesterday)
    else -> SportsDates.dayLabel(start + 12 * 3_600_000L)
}

// ------------------------------------------------------------------ the top

/** Back, Multiview (where there is one), scores on or off, Sports settings. iOS's own bar has Back when it's showing. */
@Composable
private fun SportPageBar(hideScores: Boolean, onBack: () -> Unit, actions: SportsActions) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = NuvioTokens.Space.s12, end = PageSide, top = NuvioTokens.Space.s4, bottom = NuvioTokens.Space.s4),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
    ) {
        if (!nativeNavigationBarVisible()) {
            Row(
                modifier = Modifier.height(44.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onBack).padding(start = NuvioTokens.Space.s4, end = NuvioTokens.Space.s12),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s6),
            ) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(Res.string.action_back), tint = Color.White, modifier = Modifier.size(20.dp))
                Text(stringResource(Res.string.livetv_sports), style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp), color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
        Spacer(Modifier.weight(1f))
        if (isMultiviewSupported) RoundIcon(Icons.Filled.GridView, stringResource(Res.string.livetv_sports_open_multiview), actions.onOpenMultiview)
        RoundIcon(
            if (hideScores) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
            stringResource(if (hideScores) Res.string.livetv_sports_show_scores else Res.string.livetv_sports_hide_scores),
        ) { SportsRepository.updateSettings { it.copy(hideScores = !it.hideScores) } }
        RoundIcon(Icons.Filled.Tune, stringResource(Res.string.livetv_sports_settings), actions.onOpenSettings)
    }
}

@Composable
private fun RoundIcon(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier.size(44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(21.dp))
    }
}

/** The logo (a drawn symbol while several leagues show), the sport's name and Follow. */
@Composable
private fun SportPageTitle(name: String, league: League?, sport: Sport, followed: Boolean, onFollow: (() -> Unit)?) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = PageSide, vertical = NuvioTokens.Space.s6),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s12),
    ) {
        val symbol = when (sport) {
            Sport.FOOTBALL -> Icons.Filled.SportsSoccer
            Sport.FIGHTING -> Icons.Filled.SportsMma
            else -> null
        }
        when {
            league != null -> LeagueMark(league, 64.dp)
            symbol != null -> Icon(symbol, contentDescription = null, tint = Color.White, modifier = Modifier.size(56.dp))
            else -> Text(sport.icon, fontSize = 40.sp)
        }
        Text(
            name,
            style = MaterialTheme.typography.displaySmall.copy(fontSize = if (name.length <= 6) 38.sp else 23.sp, lineHeight = if (name.length <= 6) 44.sp else 28.sp),
            color = Color.White, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        if (onFollow != null) {
            Row(
                modifier = Modifier.height(44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.14f)).clickable(role = Role.Button, onClick = onFollow).padding(horizontal = NuvioTokens.Space.s16),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s7),
            ) {
                Icon(if (followed) Icons.Filled.Star else Icons.Outlined.StarBorder, contentDescription = null, tint = if (followed) SportsFollowYellow else Color.White, modifier = Modifier.size(17.dp))
                Text(stringResource(if (followed) Res.string.livetv_sports_following else Res.string.livetv_sports_follow), style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp), color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
    }
}

@Composable
private fun SportPageTabs(tabs: List<SportPageTab>, selected: SportPageTab, onSelect: (SportPageTab) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = PageSide, vertical = NuvioTokens.Space.s6)
            .clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).padding(NuvioTokens.Space.s2),
    ) {
        tabs.forEach { t ->
            val on = t == selected
            Box(
                modifier = Modifier.weight(1f).height(44.dp).clip(CircleShape)
                    .background(if (on) Color(0xFFF8FAFC) else Color.Transparent)
                    .clickable(role = Role.Tab) { onSelect(t) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(
                        when (t) {
                            SportPageTab.GAMES -> Res.string.livetv_sports_games
                            SportPageTab.TABLE -> Res.string.livetv_sports_table
                            SportPageTab.TEAMS -> Res.string.livetv_sports_teams
                        }
                    ),
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp), color = if (on) Color(0xFF0A0F1C) else Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1,
                )
            }
        }
    }
}

/** The league's own channel (NFL Network, NBA TV…) when one of yours is it: tap plays it, as on Networks. */
@Composable
private fun LeagueOwnChannel(league: League, settings: SportsSettings, actions: SportsActions) {
    val ids = OWN_NETWORKS[league.id] ?: return
    val screenActive = LocalScreenActive.current
    val found by SportsRepository.leagueNetworks.collectAsStateWithLifecycle()
    val tile = remember(found, settings, ids) {
        val tiles = LeagueNetworks.tiles(found, settings, found.values.flatten().associateBy { it.key })
        ids.firstNotNullOfOrNull { id -> tiles.firstOrNull { it.network.id == id && it.lead != null } }
    } ?: return
    val lead = tile.lead ?: return
    val onNow by produceState<NowNext?>(null, lead.key, screenActive) {
        if (screenActive) while (true) {
            value = runCatching { SportsRepository.nowAndNext(listOf(lead.key)) }.getOrDefault(emptyMap<String, NowNext>())[lead.key]
            delay(60_000)
        }
    }
    val title = onNow?.now?.title
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = PageSide, vertical = NuvioTokens.Space.s6)
            .heightIn(min = 56.dp).clip(RoundedCornerShape(18.dp)).background(Color.White.copy(alpha = 0.1f))
            .clickable(role = Role.Button) { actions.onPlay(lead, title) }
            .padding(horizontal = NuvioTokens.Space.s14, vertical = NuvioTokens.Space.s8),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s12),
    ) {
        Icon(Icons.Filled.Tv, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f)) {
            Text(tile.network.name, style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp), color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (title != null) Text(localizedGuideTitle(title), style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.75f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(stringResource(Res.string.iptv_rec_watch), style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp), color = Color(0xFFE2E8F0), maxLines = 1)
        Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
    }
}

// ------------------------------------------------------------------ small parts

@Composable
private fun PageNote(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.nuvio.colors.textSecondary, modifier = Modifier.padding(horizontal = PageSide, vertical = NuvioTokens.Space.s16))
}

@Composable
private fun PageLoading() {
    Box(Modifier.fillMaxWidth().padding(NuvioTokens.Space.s24), contentAlignment = Alignment.Center) { NuvioLoadingIndicator() }
}

@Composable
private fun SportTeamRow(team: TeamInfo, followed: Boolean, onClick: () -> Unit) {
    val tokens = MaterialTheme.nuvio
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = PageSide, vertical = NuvioTokens.Space.s3)
            .heightIn(min = 56.dp).clip(tokens.shapes.compactCard).background(tokens.colors.surface).background(teamBandBrush(team, strength = 0.7f))
            .clickable(onClick = onClick)
            .padding(horizontal = NuvioTokens.Space.s10, vertical = NuvioTokens.Space.s8),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s10),
    ) {
        TeamLogo(team, 34.dp)
        Text(team.fullName, style = MaterialTheme.typography.titleSmall, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (followed) Icon(Icons.Filled.Star, contentDescription = stringResource(Res.string.livetv_sports_following), tint = SportsFollowYellow, modifier = Modifier.size(20.dp))
    }
}

/** Follow while several leagues show: which of them. Tap follows or unfollows one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FollowLeaguesSheet(leagues: List<League>, follows: SportsFollows, onDismiss: () -> Unit) {
    val tokens = MaterialTheme.nuvio
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    NuvioModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Text(
            stringResource(Res.string.sports_page_follow_title),
            style = MaterialTheme.typography.titleMedium, color = tokens.colors.textPrimary, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = PageSide, vertical = NuvioTokens.Space.s8),
        )
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
            contentPadding = PaddingValues(bottom = nuvioSafeBottomPadding(NuvioTokens.Space.s12)),
        ) {
            items(leagues, key = { it.id }) { l ->
                val followed = followsLeague(l.id, follows)
                Row(
                    modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { toggleLeagueFollow(l.id, follows) }
                        .heightIn(min = 56.dp).padding(horizontal = PageSide, vertical = NuvioTokens.Space.s8),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s12),
                ) {
                    LeagueMark(l, 32.dp)
                    Text(l.name, style = MaterialTheme.typography.bodyLarge, color = tokens.colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Icon(
                        if (followed) Icons.Filled.Star else Icons.Outlined.StarBorder,
                        contentDescription = stringResource(if (followed) Res.string.livetv_sports_following else Res.string.livetv_sports_follow),
                        tint = if (followed) SportsFollowYellow else tokens.colors.textSecondary, modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}
