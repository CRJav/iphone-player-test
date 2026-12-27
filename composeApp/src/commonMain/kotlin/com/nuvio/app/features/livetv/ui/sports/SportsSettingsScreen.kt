package com.nuvio.app.features.livetv.ui.sports

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogOption
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.NuvioScreen
import com.nuvio.app.core.ui.NuvioScreenHeader
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.features.livetv.data.LiveTvRepository
import com.nuvio.app.features.livetv.sports.ChannelRegions
import com.nuvio.app.features.livetv.sports.League
import com.nuvio.app.features.livetv.sports.SportsAutoplay
import com.nuvio.app.features.livetv.sports.SportsAutoplayMode
import com.nuvio.app.features.livetv.sports.SportsCatalog
import com.nuvio.app.features.livetv.sports.SportsRepository
import com.nuvio.app.features.livetv.sports.SportsScoreDelay
import com.nuvio.app.features.livetv.sports.SportsSettings
import com.nuvio.app.features.livetv.sports.probe.sportsProbeSupported
import com.nuvio.app.features.livetv.ui.ChoiceDialog
import com.nuvio.app.features.livetv.ui.ValueLabel
import com.nuvio.app.features.livetv.ui.liveTvSideInsets
import com.nuvio.app.features.livetv.ui.sports.clips.OwnClipListSection
import com.nuvio.app.features.livetv.ui.sports.fantasy.FantasySettingsSection
import com.nuvio.app.features.settings.IosAvailabilityCopy
import com.nuvio.app.features.settings.IosAvailabilityNoticeRow
import com.nuvio.app.features.settings.SettingsGroup
import com.nuvio.app.features.settings.SettingsGroupDivider
import com.nuvio.app.features.settings.SettingsNavigationRow
import com.nuvio.app.features.settings.SettingsSection
import com.nuvio.app.features.settings.SettingsSwitchRow
import com.nuvio.app.features.settings.iosAvailabilityContent
import com.nuvio.app.isIos
import com.nuvio.app.navigation.LocalUseNativeNavigation
import com.nuvio.app.navigation.nativeNavigationBarVisible
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_cancel
import nuvio.composeapp.generated.resources.action_clear
import nuvio.composeapp.generated.resources.livetv_game_alerts_scores_word
import nuvio.composeapp.generated.resources.livetv_goal_popups
import nuvio.composeapp.generated.resources.livetv_goal_popups_description
import nuvio.composeapp.generated.resources.livetv_sports_automatic_region
import nuvio.composeapp.generated.resources.livetv_sports_autoplay
import nuvio.composeapp.generated.resources.livetv_sports_autoplay_check
import nuvio.composeapp.generated.resources.livetv_sports_autoplay_check_hint
import nuvio.composeapp.generated.resources.livetv_sports_autoplay_hint
import nuvio.composeapp.generated.resources.livetv_sports_autoplay_immediate
import nuvio.composeapp.generated.resources.livetv_sports_autoplay_immediate_hint
import nuvio.composeapp.generated.resources.livetv_sports_autoplay_limit
import nuvio.composeapp.generated.resources.livetv_sports_autoplay_limit_hint
import nuvio.composeapp.generated.resources.livetv_sports_autoplay_off
import nuvio.composeapp.generated.resources.livetv_sports_autoplay_off_hint
import nuvio.composeapp.generated.resources.livetv_sports_best_channel_first
import nuvio.composeapp.generated.resources.livetv_sports_best_channel_first_description
import nuvio.composeapp.generated.resources.livetv_sports_channels_from
import nuvio.composeapp.generated.resources.livetv_sports_clear_fixes
import nuvio.composeapp.generated.resources.livetv_sports_clear_fixes_description
import nuvio.composeapp.generated.resources.livetv_sports_edit_league_list
import nuvio.composeapp.generated.resources.livetv_sports_exclude_title_hint
import nuvio.composeapp.generated.resources.livetv_sports_excluded_titles
import nuvio.composeapp.generated.resources.livetv_sports_hide_scores
import nuvio.composeapp.generated.resources.livetv_sports_hide_scores_description
import nuvio.composeapp.generated.resources.livetv_sports_include_hidden_groups
import nuvio.composeapp.generated.resources.livetv_sports_include_hidden_groups_description
import nuvio.composeapp.generated.resources.livetv_sports_only_my_channels
import nuvio.composeapp.generated.resources.livetv_sports_only_my_channels_description
import nuvio.composeapp.generated.resources.livetv_sports_region
import nuvio.composeapp.generated.resources.livetv_sports_score_chip
import nuvio.composeapp.generated.resources.livetv_sports_score_chip_description
import nuvio.composeapp.generated.resources.livetv_sports_score_delay
import nuvio.composeapp.generated.resources.livetv_sports_score_delay_description
import nuvio.composeapp.generated.resources.livetv_sports_score_delay_minutes
import nuvio.composeapp.generated.resources.livetv_sports_score_delay_off
import nuvio.composeapp.generated.resources.livetv_sports_score_delay_one_minute
import nuvio.composeapp.generated.resources.livetv_sports_score_delay_seconds
import nuvio.composeapp.generated.resources.livetv_sports_settings
import nuvio.composeapp.generated.resources.livetv_sports_show
import nuvio.composeapp.generated.resources.livetv_sports_show_condensed
import nuvio.composeapp.generated.resources.livetv_sports_show_condensed_description
import nuvio.composeapp.generated.resources.livetv_sports_show_description
import nuvio.composeapp.generated.resources.livetv_sports_show_highlights
import nuvio.composeapp.generated.resources.livetv_sports_show_highlights_description
import nuvio.composeapp.generated.resources.livetv_ui_none
import nuvio.composeapp.generated.resources.mobile_card_design
import nuvio.composeapp.generated.resources.mobile_card_design_desc
import nuvio.composeapp.generated.resources.settings_group_look
import nuvio.composeapp.generated.resources.sports_channel_checks
import nuvio.composeapp.generated.resources.sports_channel_checks_description
import nuvio.composeapp.generated.resources.sports_channel_checks_idle
import nuvio.composeapp.generated.resources.sports_channel_checks_idle_description
import nuvio.composeapp.generated.resources.sports_channel_checks_off
import nuvio.composeapp.generated.resources.sports_channel_checks_off_description
import nuvio.composeapp.generated.resources.sports_channel_checks_preview
import nuvio.composeapp.generated.resources.sports_channel_checks_preview_description
import nuvio.composeapp.generated.resources.sports_settings_corner_card
import nuvio.composeapp.generated.resources.sports_settings_corner_card_description
import nuvio.composeapp.generated.resources.sports_settings_following
import nuvio.composeapp.generated.resources.sports_settings_following_description
import nuvio.composeapp.generated.resources.sports_settings_group_after
import nuvio.composeapp.generated.resources.sports_settings_group_alerts
import nuvio.composeapp.generated.resources.sports_settings_group_channels
import nuvio.composeapp.generated.resources.sports_settings_group_tapping
import nuvio.composeapp.generated.resources.sports_settings_group_teams
import nuvio.composeapp.generated.resources.sports_settings_league_list_description
import nuvio.composeapp.generated.resources.sports_settings_pinned_scores
import nuvio.composeapp.generated.resources.sports_settings_pinned_scores_description
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What is open over the Sports settings list. */
private enum class SportsSettingsDialog { ScoreDelay, ChannelsFrom, ChannelChecks, ForgetFixes, Autoplay, AutoplayChecks, LeagueList, Region, CardDesign, IosAvailability, CardSeconds, FollowQuiet, FollowOrder }

/**
 * Every Sports setting, on one page: opened from the Sports page's settings icon and from
 * Settings › Live TV. The teams and leagues you follow open as a page inside it.
 * [onOpenLeague]: a league you follow was tapped (its own page is outside this screen).
 * [cardChoices]: only the score card choices ([ScoreCardChoicesPage]), for Alerts on a sport's page.
 */
@Composable
fun SportsSettingsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenLeague: (League) -> Unit = {},
    cardChoices: String? = null,
) {
    if (cardChoices != null) {
        ScoreCardChoicesPage(cardChoices, onBack = onBack, modifier = modifier)
        return
    }
    val sports by SportsRepository.settings.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    var showFollowing by rememberSaveable { mutableStateOf(false) }
    var showCardChoices by rememberSaveable { mutableStateOf(false) }
    var showWindowLog by rememberSaveable { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<SportsSettingsDialog?>(null) }
    // Preferred groups are picked from the loaded channels.
    LaunchedEffect(Unit) { LiveTvRepository.ensureLoaded() }

    PlatformBackHandler(enabled = showFollowing) { showFollowing = false }
    if (showFollowing) {
        SportsSettingsFollowing(onBack = { showFollowing = false }, onOpenLeague = onOpenLeague, modifier = modifier)
        return
    }

    PlatformBackHandler(enabled = showCardChoices) { showCardChoices = false }
    if (showCardChoices) {
        ScoreCardChoicesPage(ALL_CARD_CHOICES, onBack = { showCardChoices = false }, modifier = modifier)
        return
    }

    PlatformBackHandler(enabled = showWindowLog) { showWindowLog = false }
    if (showWindowLog) {
        SmallWindowLogPage(onBack = { showWindowLog = false }, modifier = modifier)
        return
    }

    // The native bar is hidden on this page, so the title keeps clear of the status bar: the list must not add it again.
    val topPadding = if (nativeNavigationBarVisible()) null else MaterialTheme.nuvio.spacing.screenTop
    NuvioScreen(modifier = modifier, topPadding = topPadding, listState = listState, titleAddsStatusBar = true) {
        stickyHeader {
            NuvioScreenHeader(title = stringResource(Res.string.livetv_sports_settings), onBack = onBack)
        }
        item(key = "cards") {
            ScoreCardsSection(
                sports,
                onOpenChoices = { showCardChoices = true },
                onOpenTime = { dialog = SportsSettingsDialog.CardSeconds },
                onOpenQuiet = { dialog = SportsSettingsDialog.FollowQuiet },
                onOpenOrder = { dialog = SportsSettingsDialog.FollowOrder },
                onOpenLog = { showWindowLog = true },
            )
        }
        item(key = "scores") { ScoresSection(sports, onOpen = { dialog = it }) }
        item(key = "alerts") { AlertsSection(onOpen = { dialog = it }) }
        item(key = "channels") { ChannelsSection(sports, onOpen = { dialog = it }) }
        item(key = "tapping") { TappingSection(sports, onOpen = { dialog = it }) }
        item(key = "teams") { TeamsSection(sports, onOpen = { dialog = it }, onOpenFollowing = { showFollowing = true }) }
        item(key = "after") { AfterSection(sports) }
        item(key = "look") { LookSection(sports, onOpen = { dialog = it }) }
        item(key = "bigplays") { OwnClipListSection() }
        item(key = "fantasy") { FantasySettingsSection() }
    }
    dialog?.let { SportsSettingsDialogs(it, sports, onDismiss = { dialog = null }) }
}

private fun update(transform: (SportsSettings) -> SportsSettings) = SportsRepository.updateSettings(transform)

@Composable
private fun ScoresSection(sports: SportsSettings, onOpen: (SportsSettingsDialog) -> Unit) {
    SettingsSection(title = stringResource(Res.string.livetv_game_alerts_scores_word), isTablet = false) {
        SettingsGroup(isTablet = false) {
            SettingsSwitchRow(
                title = stringResource(Res.string.livetv_sports_hide_scores),
                description = stringResource(Res.string.livetv_sports_hide_scores_description),
                checked = sports.hideScores,
                isTablet = false,
                onCheckedChange = { on -> update { it.copy(hideScores = on) } },
            )
            if (!sports.hideScores) {
                SettingsGroupDivider(isTablet = false)
                SettingsNavigationRow(
                    title = stringResource(Res.string.livetv_sports_score_delay),
                    description = stringResource(Res.string.livetv_sports_score_delay_description),
                    isTablet = false,
                    trailingContent = { ValueLabel(scoreDelayLabel(sports.scoreDelaySeconds)) },
                    onClick = { onOpen(SportsSettingsDialog.ScoreDelay) },
                )
            }
            SettingsGroupDivider(isTablet = false)
            SettingsSwitchRow(
                title = stringResource(Res.string.livetv_sports_score_chip),
                description = stringResource(Res.string.livetv_sports_score_chip_description),
                checked = sports.scoreOnInfoBar,
                isTablet = false,
                onCheckedChange = { on -> update { it.copy(scoreOnInfoBar = on) } },
            )
            SettingsGroupDivider(isTablet = false)
            SettingsSwitchRow(
                title = stringResource(Res.string.sports_settings_corner_card),
                description = stringResource(Res.string.sports_settings_corner_card_description),
                checked = sports.cornerCard != false,
                isTablet = false,
                onCheckedChange = { on -> update { it.copy(cornerCard = on) } },
            )
            SettingsGroupDivider(isTablet = false)
            SettingsSwitchRow(
                title = stringResource(Res.string.sports_settings_pinned_scores),
                description = stringResource(Res.string.sports_settings_pinned_scores_description),
                checked = sports.pinnedScores != false,
                isTablet = false,
                onCheckedChange = { on -> update { it.copy(pinnedScores = on) } },
            )
            if (!sports.hideScores) {
                SettingsGroupDivider(isTablet = false)
                SettingsSwitchRow(
                    title = stringResource(Res.string.livetv_goal_popups),
                    description = stringResource(Res.string.livetv_goal_popups_description),
                    checked = sports.goalPopups,
                    isTablet = false,
                    onCheckedChange = { on -> update { it.copy(goalPopups = on) } },
                )
            }
        }
    }
}

@Composable
private fun AlertsSection(onOpen: (SportsSettingsDialog) -> Unit) {
    SettingsSection(title = stringResource(Res.string.sports_settings_group_alerts), isTablet = false) {
        Column(verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s12)) {
            GameAlertsSettings()
            if (isIos) {
                SettingsGroup(isTablet = false) {
                    IosAvailabilityNoticeRow(
                        topic = IosAvailabilityCopy.sportsUpdates,
                        isTablet = false,
                        onClick = { onOpen(SportsSettingsDialog.IosAvailability) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ChannelsSection(sports: SportsSettings, onOpen: (SportsSettingsDialog) -> Unit) {
    SettingsSection(title = stringResource(Res.string.sports_settings_group_channels), isTablet = false) {
        SettingsGroup(isTablet = false) {
            SettingsSwitchRow(
                title = stringResource(Res.string.livetv_sports_only_my_channels),
                description = stringResource(Res.string.livetv_sports_only_my_channels_description),
                checked = sports.onlyOnMyChannels,
                isTablet = false,
                onCheckedChange = { on -> update { it.copy(onlyOnMyChannels = on) } },
            )
            SettingsGroupDivider(isTablet = false)
            SettingsSwitchRow(
                title = stringResource(Res.string.livetv_sports_include_hidden_groups),
                description = stringResource(Res.string.livetv_sports_include_hidden_groups_description),
                checked = sports.includeHiddenGroups,
                isTablet = false,
                onCheckedChange = { on -> update { it.copy(includeHiddenGroups = on) } },
            )
            SettingsGroupDivider(isTablet = false)
            SettingsNavigationRow(
                title = stringResource(Res.string.livetv_sports_channels_from),
                description = stringResource(ChannelRegions.name(sports.channelRegion)),
                isTablet = false,
                onClick = { onOpen(SportsSettingsDialog.ChannelsFrom) },
            )
            SettingsGroupDivider(isTablet = false)
            SportsPreferredGroupsRow(settings = sports, isTablet = false)
            SettingsGroupDivider(isTablet = false)
            SettingsSwitchRow(
                title = stringResource(Res.string.livetv_sports_best_channel_first),
                description = stringResource(Res.string.livetv_sports_best_channel_first_description),
                checked = sports.bestChannelFirst,
                isTablet = false,
                onCheckedChange = { on -> update { it.copy(bestChannelFirst = on) } },
            )
            if (isIos && !sportsProbeSupported) {
                SettingsGroupDivider(isTablet = false)
                IosAvailabilityNoticeRow(
                    topic = IosAvailabilityCopy.sportsChecks,
                    isTablet = false,
                    onClick = { onOpen(SportsSettingsDialog.IosAvailability) },
                )
            }
            if (sportsProbeSupported) {
                SettingsGroupDivider(isTablet = false)
                val mode = sportsChannelCheckMode(sports.autoCheckChannels, sports.checkChannelsDuringPlayback)
                SettingsNavigationRow(
                    title = stringResource(Res.string.sports_channel_checks),
                    description = stringResource(Res.string.sports_channel_checks_description),
                    isTablet = false,
                    trailingContent = { ValueLabel(stringResource(mode.label)) },
                    onClick = { onOpen(SportsSettingsDialog.ChannelChecks) },
                )
            }
            SettingsGroupDivider(isTablet = false)
            SettingsNavigationRow(
                title = stringResource(Res.string.livetv_sports_clear_fixes),
                description = stringResource(Res.string.livetv_sports_clear_fixes_description),
                isTablet = false,
                onClick = { onOpen(SportsSettingsDialog.ForgetFixes) },
            )
        }
    }
}

@Composable
private fun TappingSection(sports: SportsSettings, onOpen: (SportsSettingsDialog) -> Unit) {
    SettingsSection(title = stringResource(Res.string.sports_settings_group_tapping), isTablet = false) {
        SettingsGroup(isTablet = false) {
            SettingsNavigationRow(
                title = stringResource(Res.string.livetv_sports_autoplay),
                description = stringResource(Res.string.livetv_sports_autoplay_hint),
                isTablet = false,
                trailingContent = { ValueLabel(stringResource(sports.gameAutoplay.titleResource())) },
                onClick = { onOpen(SportsSettingsDialog.Autoplay) },
            )
            if (sports.gameAutoplay == SportsAutoplayMode.CHECK) {
                SettingsGroupDivider(isTablet = false)
                SettingsNavigationRow(
                    title = stringResource(Res.string.livetv_sports_autoplay_limit),
                    description = stringResource(Res.string.livetv_sports_autoplay_limit_hint),
                    isTablet = false,
                    trailingContent = { ValueLabel(sports.gameAutoplayChecks.toString()) },
                    onClick = { onOpen(SportsSettingsDialog.AutoplayChecks) },
                )
            }
        }
    }
}

@Composable
private fun TeamsSection(sports: SportsSettings, onOpen: (SportsSettingsDialog) -> Unit, onOpenFollowing: () -> Unit) {
    val follows by SportsRepository.follows.collectAsStateWithLifecycle()
    val excluded = follows.excludedGuideTitles.size
    SettingsSection(title = stringResource(Res.string.sports_settings_group_teams), isTablet = false) {
        SettingsGroup(isTablet = false) {
            SettingsNavigationRow(
                title = stringResource(Res.string.sports_settings_following),
                description = stringResource(Res.string.sports_settings_following_description),
                isTablet = false,
                onClick = onOpenFollowing,
            )
            SettingsGroupDivider(isTablet = false)
            SettingsNavigationRow(
                title = stringResource(Res.string.livetv_sports_edit_league_list),
                description = stringResource(Res.string.sports_settings_league_list_description),
                isTablet = false,
                onClick = { onOpen(SportsSettingsDialog.LeagueList) },
            )
            SettingsGroupDivider(isTablet = false)
            SettingsNavigationRow(
                title = stringResource(Res.string.livetv_sports_region),
                description = stringResource(SportsCatalog.regionName(SportsCatalog.regionOf(sports))),
                isTablet = false,
                onClick = { onOpen(SportsSettingsDialog.Region) },
            )
            SettingsGroupDivider(isTablet = false)
            // Added and removed on the same page as the teams, leagues and names.
            SettingsNavigationRow(
                title = stringResource(Res.string.livetv_sports_excluded_titles),
                description = stringResource(Res.string.livetv_sports_exclude_title_hint),
                isTablet = false,
                trailingContent = { ValueLabel(if (excluded == 0) stringResource(Res.string.livetv_ui_none) else excluded.toString()) },
                onClick = onOpenFollowing,
            )
        }
    }
}

@Composable
private fun AfterSection(sports: SportsSettings) {
    SettingsSection(title = stringResource(Res.string.sports_settings_group_after), isTablet = false) {
        SettingsGroup(isTablet = false) {
            SettingsSwitchRow(
                title = stringResource(Res.string.livetv_sports_show_highlights),
                description = stringResource(Res.string.livetv_sports_show_highlights_description),
                checked = sports.showHighlights,
                isTablet = false,
                onCheckedChange = { on -> update { it.copy(showHighlights = on) } },
            )
            SettingsGroupDivider(isTablet = false)
            SettingsSwitchRow(
                title = stringResource(Res.string.livetv_sports_show_condensed),
                description = stringResource(Res.string.livetv_sports_show_condensed_description),
                checked = sports.showCondensed,
                isTablet = false,
                onCheckedChange = { on -> update { it.copy(showCondensed = on) } },
            )
        }
    }
}

@Composable
private fun LookSection(sports: SportsSettings, onOpen: (SportsSettingsDialog) -> Unit) {
    SettingsSection(title = stringResource(Res.string.settings_group_look), isTablet = false) {
        SettingsGroup(isTablet = false) {
            SettingsNavigationRow(
                title = stringResource(Res.string.mobile_card_design),
                description = stringResource(Res.string.mobile_card_design_desc),
                isTablet = false,
                trailingContent = { ValueLabel(sports.cardDesign.replaceFirstChar { it.uppercase() }) },
                onClick = { onOpen(SportsSettingsDialog.CardDesign) },
            )
            SettingsGroupDivider(isTablet = false)
            SettingsSwitchRow(
                title = stringResource(Res.string.livetv_sports_show),
                description = stringResource(Res.string.livetv_sports_show_description),
                checked = sports.showInSidebar,
                isTablet = false,
                onCheckedChange = { on -> SportsRepository.setShowInSidebar(on) },
            )
        }
    }
}

@Composable
private fun SportsSettingsDialogs(dialog: SportsSettingsDialog, sports: SportsSettings, onDismiss: () -> Unit) {
    when (dialog) {
        SportsSettingsDialog.ScoreDelay -> ChoiceDialog(
            title = stringResource(Res.string.livetv_sports_score_delay),
            options = SportsScoreDelay.CHOICES.map { it to scoreDelayLabel(it) },
            selected = sports.scoreDelaySeconds,
            onDismiss = onDismiss,
        ) { v -> update { it.copy(scoreDelaySeconds = v) } }
        SportsSettingsDialog.ChannelsFrom -> ChoiceDialog(
            title = stringResource(Res.string.livetv_sports_channels_from),
            options = ChannelRegions.all.map { (code, name) -> code to stringResource(name) },
            selected = sports.channelRegion,
            onDismiss = onDismiss,
        ) { v -> update { it.copy(channelRegion = v) } }
        SportsSettingsDialog.ChannelChecks -> SportsChannelChecksDialog(
            selected = sportsChannelCheckMode(sports.autoCheckChannels, sports.checkChannelsDuringPlayback),
            onDismiss = onDismiss,
        )
        SportsSettingsDialog.ForgetFixes -> DialogSurface(
            onDismissRequest = onDismiss,
            title = stringResource(Res.string.livetv_sports_clear_fixes),
            message = stringResource(Res.string.livetv_sports_clear_fixes_description),
        ) {
            DialogButtons {
                DialogButton(text = stringResource(Res.string.action_cancel), onClick = onDismiss)
                DialogButton(text = stringResource(Res.string.action_clear), style = DialogButtonStyle.Primary, onClick = { SportsRepository.clearFixes(); onDismiss() })
            }
        }
        SportsSettingsDialog.Autoplay -> ChoiceDialog(
            title = stringResource(Res.string.livetv_sports_autoplay),
            options = SportsAutoplayMode.entries.map { it to stringResource(it.titleResource()) + " · " + stringResource(it.hintResource()) },
            selected = sports.gameAutoplay,
            onDismiss = onDismiss,
        ) { v -> update { it.copy(gameAutoplayChoice = v) } }
        SportsSettingsDialog.AutoplayChecks -> ChoiceDialog(
            title = stringResource(Res.string.livetv_sports_autoplay_limit),
            options = SportsAutoplay.checkChoices.map { it to it.toString() },
            selected = sports.gameAutoplayChecks,
            onDismiss = onDismiss,
        ) { v -> update { it.copy(gameAutoplayChecks = v) } }
        SportsSettingsDialog.LeagueList -> LeaguesSheet(onDismiss = onDismiss)
        SportsSettingsDialog.Region -> {
            val automatic = stringResource(Res.string.livetv_sports_automatic_region, stringResource(SportsCatalog.regionName(SportsCatalog.deviceRegion())))
            ChoiceDialog(
                title = stringResource(Res.string.livetv_sports_region),
                options = listOf("" to automatic) + SportsCatalog.regions.map { (code, name) -> code to stringResource(name) },
                selected = sports.region,
                onDismiss = onDismiss,
            ) { v -> update { it.copy(region = v) } }
        }
        SportsSettingsDialog.CardDesign -> ChoiceDialog(
            title = stringResource(Res.string.mobile_card_design),
            options = listOf("gradient", "split", "ghost", "studio").map { key -> key to key.replaceFirstChar { it.uppercase() } },
            selected = sports.cardDesign,
            onDismiss = onDismiss,
        ) { v -> update { it.copy(cardDesign = v) } }
        SportsSettingsDialog.IosAvailability -> IosAvailabilitySheet(onDismiss)
        SportsSettingsDialog.CardSeconds -> CardSecondsDialog(sports, onDismiss)
        SportsSettingsDialog.FollowQuiet -> FollowQuietDialog(sports, onDismiss)
        SportsSettingsDialog.FollowOrder -> FollowOrderSheet(sports, onDismiss)
    }
}

/** What works differently on iPhone (the page the availability notes in Settings open). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun IosAvailabilitySheet(onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    NuvioModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, fullHeight = true) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(start = NuvioTokens.Space.s16, end = NuvioTokens.Space.s16, bottom = nuvioSafeBottomPadding(NuvioTokens.Space.s16)),
            verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s12),
        ) {
            iosAvailabilityContent(isTablet = false)
        }
    }
}

/**
 * The Sports page's Following list, as a page of Sports settings. Not a sheet: iPhone shows one
 * native sheet at a time, and this list opens the team pickers.
 */
@Composable
private fun SportsSettingsFollowing(onBack: () -> Unit, onOpenLeague: (League) -> Unit, modifier: Modifier) {
    val settings by SportsRepository.settings.collectAsStateWithLifecycle()
    val follows by SportsRepository.follows.collectAsStateWithLifecycle()
    var pickTeams by remember { mutableStateOf(false) }
    val actions = remember(onOpenLeague) {
        SportsActions(onPlay = { _, _ -> }, onPlayCatchup = { _, _ -> }, onOpenGame = {}, onOpenLeague = onOpenLeague)
    }
    Column(modifier.fillMaxSize().background(MaterialTheme.nuvio.colors.background).statusBarsPadding().liveTvSideInsets()) {
        // Always its own Back: the native bar's Back leaves Sports settings.
        CompositionLocalProvider(LocalUseNativeNavigation provides false) {
            NuvioScreenHeader(
                title = stringResource(Res.string.sports_settings_following),
                modifier = Modifier.padding(horizontal = NuvioTokens.Space.s8),
                includeStatusBarPadding = false,
                onBack = onBack,
                singleLineTitle = true,
            )
        }
        SportsFollowingTab(follows, actions, onPickTeams = { pickTeams = true })
    }
    if (pickTeams) PickYourTeamsSheet(settings, follows, onDismiss = { pickTeams = false })
}

private enum class SportsChannelCheckMode(val label: StringResource, val description: StringResource) {
    OFF(Res.string.sports_channel_checks_off, Res.string.sports_channel_checks_off_description),
    IDLE(Res.string.sports_channel_checks_idle, Res.string.sports_channel_checks_idle_description),
    WITH_PREVIEW(Res.string.sports_channel_checks_preview, Res.string.sports_channel_checks_preview_description),
}

private fun sportsChannelCheckMode(enabled: Boolean, withPreview: Boolean): SportsChannelCheckMode = when {
    !enabled -> SportsChannelCheckMode.OFF
    withPreview -> SportsChannelCheckMode.WITH_PREVIEW
    else -> SportsChannelCheckMode.IDLE
}

@Composable
private fun SportsChannelChecksDialog(selected: SportsChannelCheckMode, onDismiss: () -> Unit) {
    DialogSurface(
        onDismissRequest = onDismiss,
        title = stringResource(Res.string.sports_channel_checks),
        message = stringResource(Res.string.sports_channel_checks_description),
    ) {
        SportsChannelCheckMode.entries.forEach { mode ->
            DialogOption(
                text = stringResource(mode.label),
                description = stringResource(mode.description),
                selected = mode == selected,
                onClick = {
                    SportsRepository.updateSettings {
                        it.copy(
                            autoCheckChannels = mode != SportsChannelCheckMode.OFF,
                            checkChannelsDuringPlayback = mode == SportsChannelCheckMode.WITH_PREVIEW,
                        )
                    }
                    onDismiss()
                },
            )
        }
        DialogButtons { DialogButton(text = stringResource(Res.string.action_cancel), onClick = onDismiss) }
    }
}

/** "Off", "30 seconds", "2 minutes": for the score delay, and for Follow the action's quiet time. */
@Composable
internal fun scoreDelayLabel(seconds: Int): String = when {
    seconds <= 0 -> stringResource(Res.string.livetv_sports_score_delay_off)
    seconds < 60 -> stringResource(Res.string.livetv_sports_score_delay_seconds, seconds)
    seconds == 60 -> stringResource(Res.string.livetv_sports_score_delay_one_minute)
    else -> stringResource(Res.string.livetv_sports_score_delay_minutes, seconds / 60)
}

private fun SportsAutoplayMode.titleResource(): StringResource = when (this) {
    SportsAutoplayMode.OFF -> Res.string.livetv_sports_autoplay_off
    SportsAutoplayMode.IMMEDIATE -> Res.string.livetv_sports_autoplay_immediate
    SportsAutoplayMode.CHECK -> Res.string.livetv_sports_autoplay_check
}

private fun SportsAutoplayMode.hintResource(): StringResource = when (this) {
    SportsAutoplayMode.OFF -> Res.string.livetv_sports_autoplay_off_hint
    SportsAutoplayMode.IMMEDIATE -> Res.string.livetv_sports_autoplay_immediate_hint
    SportsAutoplayMode.CHECK -> Res.string.livetv_sports_autoplay_check_hint
}
