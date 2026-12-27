package com.nuvio.app.features.livetv.ui.sports

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.NuvioScreenHeader
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.features.livetv.sports.League
import com.nuvio.app.features.livetv.sports.LeagueKind
import com.nuvio.app.features.livetv.sports.Sport
import com.nuvio.app.features.livetv.sports.SportCards
import com.nuvio.app.features.livetv.sports.SportsCatalog
import com.nuvio.app.features.livetv.sports.SportsFollows
import com.nuvio.app.features.livetv.sports.SportsRepository
import com.nuvio.app.features.livetv.sports.SportsSettings
import com.nuvio.app.features.livetv.sports.cards.CardChoiceWording
import com.nuvio.app.features.livetv.sports.cards.FollowedCards
import com.nuvio.app.features.livetv.sports.cards.LeagueCardChoice
import com.nuvio.app.features.livetv.sports.cards.OtherCards
import com.nuvio.app.features.livetv.sports.cards.SOCCER_CHOICE_KEY
import com.nuvio.app.features.livetv.sports.cards.cardChoiceKey
import com.nuvio.app.features.livetv.sports.cards.cardChoiceWording
import com.nuvio.app.features.livetv.sports.cards.decodeCardChoice
import com.nuvio.app.features.livetv.sports.cards.encodeCardChoice
import com.nuvio.app.features.livetv.ui.ChoiceDialog
import com.nuvio.app.features.livetv.ui.ValueLabel
import com.nuvio.app.features.livetv.ui.liveTvSideInsets
import com.nuvio.app.features.settings.SettingsGroup
import com.nuvio.app.features.settings.SettingsGroupDivider
import com.nuvio.app.features.settings.SettingsNavigationRow
import com.nuvio.app.features.settings.SettingsSection
import com.nuvio.app.features.settings.SettingsSwitchRow
import com.nuvio.app.navigation.LocalUseNativeNavigation
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.livetv_sports_score_delay_seconds
import nuvio.composeapp.generated.resources.livetv_ui_none
import nuvio.composeapp.generated.resources.sports_card_futbol
import nuvio.composeapp.generated.resources.sports_cards_level_big
import nuvio.composeapp.generated.resources.sports_cards_level_clutch
import nuvio.composeapp.generated.resources.sports_cards_level_every_ball
import nuvio.composeapp.generated.resources.sports_cards_level_every_basket
import nuvio.composeapp.generated.resources.sports_cards_level_every_play
import nuvio.composeapp.generated.resources.sports_cards_level_every_shot
import nuvio.composeapp.generated.resources.sports_cards_level_goals
import nuvio.composeapp.generated.resources.sports_cards_level_runs
import nuvio.composeapp.generated.resources.sports_cards_level_scores
import nuvio.composeapp.generated.resources.sports_cards_other_games
import nuvio.composeapp.generated.resources.sports_cards_set_big
import nuvio.composeapp.generated.resources.sports_cards_set_big_hint
import nuvio.composeapp.generated.resources.sports_cards_set_cards
import nuvio.composeapp.generated.resources.sports_cards_set_cards_hint
import nuvio.composeapp.generated.resources.sports_cards_set_group
import nuvio.composeapp.generated.resources.sports_cards_set_leagues
import nuvio.composeapp.generated.resources.sports_cards_set_leagues_hint
import nuvio.composeapp.generated.resources.sports_cards_set_mine
import nuvio.composeapp.generated.resources.sports_cards_set_mine_hint
import nuvio.composeapp.generated.resources.sports_cards_set_order
import nuvio.composeapp.generated.resources.sports_cards_set_order_hint
import nuvio.composeapp.generated.resources.sports_cards_set_quiet
import nuvio.composeapp.generated.resources.sports_cards_set_quiet_hint
import nuvio.composeapp.generated.resources.sports_cards_set_time
import nuvio.composeapp.generated.resources.sports_cards_set_time_hint
import nuvio.composeapp.generated.resources.sports_cards_teams
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What the card choices page shows when it isn't opened for one sport (its argument is a [SportCards] id otherwise). */
internal const val ALL_CARD_CHOICES = ""

/** The leagues with a choice of their own on the page, switched on or not; soccer's shared one comes after them. */
private val MAIN_CARD_LEAGUES = listOf("football/nfl", "football/college-football", "basketball/nba", "baseball/mlb", "hockey/nhl")

/**
 * Whether [league]'s games can make cards: two teams with a whole number each, or a race. Not
 * cricket ("212/4"), fight cards, golf and tennis, or shows that are only in the guide.
 */
internal fun makesCards(league: League): Boolean =
    league.id.startsWith("racing/") || (league.kind == LeagueKind.TEAMS && !league.guideOnly && league.sport != Sport.CRICKET)

/** One choice on the page: a league, or all of soccer. */
private class CardChoiceRow(val key: String, val name: String)

/** [cards]: a sport's [SportCards] id, or [ALL_CARD_CHOICES]. */
private fun cardChoiceRows(cards: String, settings: SportsSettings, follows: SportsFollows, soccer: String): List<CardChoiceRow> {
    val active = SportsRepository.activeLeagues(settings, follows)
    fun row(league: League): CardChoiceRow {
        val key = cardChoiceKey(league.id)
        return CardChoiceRow(key, if (key == SOCCER_CHOICE_KEY) soccer else league.name)
    }
    val card = SportCards.byId(cards)
    val rows = if (card != null) {
        SportCards.shownLeagues(card, settings, active).filter(::makesCards).map(::row)
    } else {
        MAIN_CARD_LEAGUES.mapNotNull { SportsCatalog.league(it) }.map(::row) +
            CardChoiceRow(SOCCER_CHOICE_KEY, soccer) +
            active.filter(::makesCards).map(::row)
    }
    return rows.distinctBy { it.key }
}

/** The group on the Sports settings screen. With the switch off, only what works without it shows. */
@Composable
internal fun ScoreCardsSection(
    sports: SportsSettings,
    onOpenChoices: () -> Unit,
    onOpenTime: () -> Unit,
    onOpenQuiet: () -> Unit,
    onOpenOrder: () -> Unit,
    onOpenLog: () -> Unit,
) {
    SettingsSection(title = stringResource(Res.string.sports_cards_set_group), isTablet = false) {
        SettingsGroup(isTablet = false) {
            ScoreCardsSwitch(sports)
            if (sports.scoreCards) {
                SettingsGroupDivider(isTablet = false)
                SettingsNavigationRow(
                    title = stringResource(Res.string.sports_cards_set_leagues),
                    description = stringResource(Res.string.sports_cards_set_leagues_hint),
                    isTablet = false,
                    onClick = onOpenChoices,
                )
                SettingsGroupDivider(isTablet = false)
                SettingsNavigationRow(
                    title = stringResource(Res.string.sports_cards_set_time),
                    description = stringResource(Res.string.sports_cards_set_time_hint),
                    isTablet = false,
                    trailingContent = { ValueLabel(stringResource(Res.string.livetv_sports_score_delay_seconds, sports.cardSeconds)) },
                    onClick = onOpenTime,
                )
            }
            SettingsGroupDivider(isTablet = false)
            SettingsSwitchRow(
                title = stringResource(Res.string.sports_cards_set_mine),
                description = stringResource(Res.string.sports_cards_set_mine_hint),
                checked = sports.followOnlyMyLeagues,
                isTablet = false,
                onCheckedChange = { on -> SportsRepository.updateSettings { it.copy(followOnlyMyLeagues = on) } },
            )
            SettingsGroupDivider(isTablet = false)
            SettingsNavigationRow(
                title = stringResource(Res.string.sports_cards_set_quiet),
                description = stringResource(Res.string.sports_cards_set_quiet_hint),
                isTablet = false,
                trailingContent = { ValueLabel(scoreDelayLabel(sports.followQuietMinutes * 60)) },
                onClick = onOpenQuiet,
            )
            SettingsGroupDivider(isTablet = false)
            SettingsNavigationRow(
                title = stringResource(Res.string.sports_cards_set_order),
                description = stringResource(Res.string.sports_cards_set_order_hint),
                isTablet = false,
                onClick = onOpenOrder,
            )
            AwaySettingsRows(sports, onOpenLog)
            // These are cards too.
            if (sports.scoreCards) {
                SettingsGroupDivider(isTablet = false)
                SettingsSwitchRow(
                    title = stringResource(Res.string.sports_cards_set_big),
                    description = stringResource(Res.string.sports_cards_set_big_hint),
                    checked = sports.bigPlaysWhileFollowing,
                    isTablet = false,
                    onCheckedChange = { on -> SportsRepository.updateSettings { it.copy(bigPlaysWhileFollowing = on) } },
                )
            }
        }
    }
}

@Composable
private fun ScoreCardsSwitch(sports: SportsSettings) {
    SettingsSwitchRow(
        title = stringResource(Res.string.sports_cards_set_cards),
        description = stringResource(Res.string.sports_cards_set_cards_hint),
        checked = sports.scoreCards,
        isTablet = false,
        onCheckedChange = { on -> SportsRepository.updateSettings { it.copy(scoreCards = on) } },
    )
}

@Composable
internal fun CardSecondsDialog(sports: SportsSettings, onDismiss: () -> Unit) {
    ChoiceDialog(
        title = stringResource(Res.string.sports_cards_set_time),
        options = SportsSettings.CARD_SECONDS.map { it to stringResource(Res.string.livetv_sports_score_delay_seconds, it) },
        selected = sports.cardSeconds,
        onDismiss = onDismiss,
    ) { v -> SportsRepository.updateSettings { it.copy(cardSeconds = v) } }
}

@Composable
internal fun FollowQuietDialog(sports: SportsSettings, onDismiss: () -> Unit) {
    ChoiceDialog(
        title = stringResource(Res.string.sports_cards_set_quiet),
        options = SportsSettings.FOLLOW_QUIET_MINUTES.map { it to scoreDelayLabel(it * 60) },
        selected = sports.followQuietMinutes,
        onDismiss = onDismiss,
    ) { v -> SportsRepository.updateSettings { it.copy(followQuietMinutes = v) } }
}

/** Which of a league's two choices is open. */
private class OpenCardChoice(val row: CardChoiceRow, val followed: Boolean)

/**
 * Cards per league, a page inside Sports settings: the switch, then for each league what the games
 * of your teams and the other games make. [cards]: only one sport's leagues (Alerts on its page).
 */
@Composable
internal fun ScoreCardChoicesPage(cards: String, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val sports by SportsRepository.settings.collectAsStateWithLifecycle()
    val follows by SportsRepository.follows.collectAsStateWithLifecycle()
    val extraLeagues by SportsCatalog.extraVersion.collectAsStateWithLifecycle()
    val soccer = stringResource(Res.string.sports_card_futbol)
    val rows = remember(cards, sports, follows, extraLeagues, soccer) { cardChoiceRows(cards, sports, follows, soccer) }
    var open by remember { mutableStateOf<OpenCardChoice?>(null) }
    Column(modifier.fillMaxSize().background(MaterialTheme.nuvio.colors.background).statusBarsPadding().liveTvSideInsets()) {
        // Always its own Back: the native bar's Back leaves Sports settings.
        CompositionLocalProvider(LocalUseNativeNavigation provides false) {
            NuvioScreenHeader(
                title = stringResource(Res.string.sports_cards_set_leagues),
                modifier = Modifier.padding(horizontal = NuvioTokens.Space.s8),
                includeStatusBarPadding = false,
                onBack = onBack,
                singleLineTitle = true,
            )
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = NuvioTokens.Space.s16, end = NuvioTokens.Space.s16, top = NuvioTokens.Space.s8, bottom = nuvioSafeBottomPadding(NuvioTokens.Space.s16)),
            verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s16),
        ) {
            item(key = "switch") { SettingsGroup(isTablet = false) { ScoreCardsSwitch(sports) } }
            if (sports.scoreCards) items(rows, key = { "cards/" + it.key }) { row ->
                val choice = decodeCardChoice(sports.cardChoices[row.key])
                val wording = cardChoiceWording(row.key)
                SettingsSection(title = row.name, isTablet = false) {
                    SettingsGroup(isTablet = false) {
                        // A race has no teams, so nothing about it can be followed.
                        if (!row.key.startsWith("racing/")) {
                            SettingsNavigationRow(
                                title = stringResource(Res.string.sports_cards_teams),
                                description = null,
                                isTablet = false,
                                trailingContent = { ValueLabel(stringResource(choice.followed.shownFor(wording).resource(wording))) },
                                onClick = { open = OpenCardChoice(row, followed = true) },
                            )
                            SettingsGroupDivider(isTablet = false)
                        }
                        SettingsNavigationRow(
                            title = stringResource(Res.string.sports_cards_other_games),
                            description = null,
                            isTablet = false,
                            trailingContent = { ValueLabel(stringResource(choice.other.shownFor(wording).resource(wording))) },
                            onClick = { open = OpenCardChoice(row, followed = false) },
                        )
                    }
                }
            }
        }
    }
    open?.let { CardChoiceDialog(it, sports, onDismiss = { open = null }) }
}

@Composable
private fun CardChoiceDialog(open: OpenCardChoice, sports: SportsSettings, onDismiss: () -> Unit) {
    val key = open.row.key
    val wording = cardChoiceWording(key)
    val choice = decodeCardChoice(sports.cardChoices[key])
    if (open.followed) {
        ChoiceDialog(
            title = open.row.name + " · " + stringResource(Res.string.sports_cards_teams),
            options = FollowedCards.entries.filter { it == it.shownFor(wording) }.map { it to stringResource(it.resource(wording)) },
            selected = choice.followed.shownFor(wording),
            onDismiss = onDismiss,
        ) { v -> saveCardChoice(key) { it.copy(followed = v) } }
    } else {
        ChoiceDialog(
            title = open.row.name + " · " + stringResource(Res.string.sports_cards_other_games),
            options = OtherCards.entries.filter { it == it.shownFor(wording) }.map { it to stringResource(it.resource(wording)) },
            selected = choice.other.shownFor(wording),
            onDismiss = onDismiss,
        ) { v -> saveCardChoice(key) { it.copy(other = v) } }
    }
}

private fun saveCardChoice(key: String, change: (LeagueCardChoice) -> LeagueCardChoice) = SportsRepository.updateSettings {
    it.copy(cardChoices = it.cardChoices + (key to encodeCardChoice(change(decodeCardChoice(it.cardChoices[key])))))
}

/** The level a league really has: without a play list ([wording] null) the big-play levels make score cards only (see cardModeFor). */
private fun FollowedCards.shownFor(wording: CardChoiceWording?): FollowedCards =
    if (wording == null && this != FollowedCards.NONE) FollowedCards.SCORES else this

private fun OtherCards.shownFor(wording: CardChoiceWording?): OtherCards =
    if (wording == null && this != OtherCards.NONE) OtherCards.SCORES else this

private fun FollowedCards.resource(wording: CardChoiceWording?): StringResource = when (this) {
    FollowedCards.ALL -> when (wording) {
        CardChoiceWording.BASKETBALL -> Res.string.sports_cards_level_every_basket
        CardChoiceWording.BASEBALL -> Res.string.sports_cards_level_every_ball
        CardChoiceWording.HOCKEY, CardChoiceWording.SOCCER -> Res.string.sports_cards_level_every_shot
        CardChoiceWording.FOOTBALL, null -> Res.string.sports_cards_level_every_play
    }
    FollowedCards.BIG -> Res.string.sports_cards_level_big
    FollowedCards.SCORES -> scoresResource(wording)
    FollowedCards.NONE -> Res.string.livetv_ui_none
}

private fun OtherCards.resource(wording: CardChoiceWording?): StringResource = when (this) {
    OtherCards.BIG -> Res.string.sports_cards_level_big
    OtherCards.SCORES -> scoresResource(wording)
    OtherCards.NONE -> Res.string.livetv_ui_none
}

private fun scoresResource(wording: CardChoiceWording?): StringResource = when (wording) {
    CardChoiceWording.BASKETBALL -> Res.string.sports_cards_level_clutch
    CardChoiceWording.BASEBALL -> Res.string.sports_cards_level_runs
    CardChoiceWording.HOCKEY, CardChoiceWording.SOCCER -> Res.string.sports_cards_level_goals
    CardChoiceWording.FOOTBALL, null -> Res.string.sports_cards_level_scores
}
