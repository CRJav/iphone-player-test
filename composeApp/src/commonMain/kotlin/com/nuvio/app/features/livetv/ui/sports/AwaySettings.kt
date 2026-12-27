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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.NuvioScreenHeader
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.features.livetv.sports.GameAlerts
import com.nuvio.app.features.livetv.sports.SportsLivePlatform
import com.nuvio.app.features.livetv.sports.SportsRepository
import com.nuvio.app.features.livetv.sports.SportsSettings
import com.nuvio.app.features.livetv.ui.liveTvSideInsets
import com.nuvio.app.features.player.AwayLog
import com.nuvio.app.features.settings.SettingsGroup
import com.nuvio.app.features.settings.SettingsGroupDivider
import com.nuvio.app.features.settings.SettingsNavigationRow
import com.nuvio.app.features.settings.SettingsSwitchRow
import com.nuvio.app.navigation.LocalUseNativeNavigation
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_clear
import nuvio.composeapp.generated.resources.sports_away_allow
import nuvio.composeapp.generated.resources.sports_away_copy
import nuvio.composeapp.generated.resources.sports_away_log
import nuvio.composeapp.generated.resources.sports_away_log_empty
import nuvio.composeapp.generated.resources.sports_away_log_hint
import nuvio.composeapp.generated.resources.sports_away_set_game
import nuvio.composeapp.generated.resources.sports_away_set_game_hint
import nuvio.composeapp.generated.resources.sports_away_set_goals
import nuvio.composeapp.generated.resources.sports_away_set_goals_hint
import nuvio.composeapp.generated.resources.sports_away_set_switch
import nuvio.composeapp.generated.resources.sports_away_set_switch_hint
import org.jetbrains.compose.resources.stringResource

/** What goes on after the app was left with the small window open: rows inside the Nuvio Home extras group. */
@Composable
internal fun AwaySettingsRows(sports: SportsSettings, onOpenLog: () -> Unit) {
    // Turned down: a switch for notifications stays off, and only the iPhone's settings can change that.
    var refused by remember { mutableStateOf(false) }
    SettingsGroupDivider(isTablet = false)
    SettingsSwitchRow(
        title = stringResource(Res.string.sports_away_set_switch),
        description = stringResource(Res.string.sports_away_set_switch_hint),
        checked = sports.switchInWindow,
        isTablet = false,
        onCheckedChange = { on -> SportsRepository.updateSettings { it.copy(switchInWindow = on) } },
    )
    SettingsGroupDivider(isTablet = false)
    SettingsSwitchRow(
        title = stringResource(Res.string.sports_away_set_goals),
        description = stringResource(Res.string.sports_away_set_goals_hint),
        checked = sports.goalNotificationsAway,
        isTablet = false,
        onCheckedChange = { on ->
            if (!on) {
                SportsRepository.updateSettings { it.copy(goalNotificationsAway = false) }
            } else {
                GameAlerts.askForNotifications { allowed ->
                    refused = !allowed
                    if (allowed) SportsRepository.updateSettings { it.copy(goalNotificationsAway = true) }
                }
            }
        },
    )
    SettingsGroupDivider(isTablet = false)
    SettingsSwitchRow(
        title = stringResource(Res.string.sports_away_set_game),
        description = stringResource(Res.string.sports_away_set_game_hint),
        checked = sports.gameNotificationsAway,
        isTablet = false,
        onCheckedChange = { on ->
            if (!on) {
                SportsRepository.updateSettings { it.copy(gameNotificationsAway = false) }
            } else {
                GameAlerts.askForNotifications { allowed ->
                    refused = !allowed
                    if (allowed) SportsRepository.updateSettings { it.copy(gameNotificationsAway = true) }
                }
            }
        },
    )
    if (refused) {
        SettingsGroupDivider(isTablet = false)
        SettingsNavigationRow(
            title = stringResource(Res.string.sports_away_allow),
            description = null,
            isTablet = false,
            onClick = { SportsLivePlatform.openNotificationSettings() },
        )
    }
    SettingsGroupDivider(isTablet = false)
    SettingsNavigationRow(
        title = stringResource(Res.string.sports_away_log),
        description = stringResource(Res.string.sports_away_log_hint),
        isTablet = false,
        onClick = onOpenLog,
    )
}

/** The lines of [AwayLog], a page inside Sports settings. */
@Composable
internal fun SmallWindowLogPage(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val lines by AwayLog.lines.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    Column(modifier.fillMaxSize().background(MaterialTheme.nuvio.colors.background).statusBarsPadding().liveTvSideInsets()) {
        // Always its own Back: the native bar's Back leaves Sports settings.
        CompositionLocalProvider(LocalUseNativeNavigation provides false) {
            NuvioScreenHeader(
                title = stringResource(Res.string.sports_away_log),
                modifier = Modifier.padding(horizontal = NuvioTokens.Space.s8),
                includeStatusBarPadding = false,
                onBack = onBack,
                singleLineTitle = true,
            )
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = NuvioTokens.Space.s16, end = NuvioTokens.Space.s16, top = NuvioTokens.Space.s8, bottom = nuvioSafeBottomPadding(NuvioTokens.Space.s16)),
            verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
        ) {
            if (lines.isEmpty()) {
                item(key = "empty") { LogLine(stringResource(Res.string.sports_away_log_empty)) }
            } else {
                item(key = "actions") {
                    SettingsGroup(isTablet = false) {
                        SettingsNavigationRow(
                            title = stringResource(Res.string.sports_away_copy),
                            description = null,
                            isTablet = false,
                            onClick = { clipboard.setText(AnnotatedString(lines.joinToString("\n"))) },
                        )
                        SettingsGroupDivider(isTablet = false)
                        SettingsNavigationRow(
                            title = stringResource(Res.string.action_clear),
                            description = null,
                            isTablet = false,
                            onClick = { AwayLog.clear() },
                        )
                    }
                }
                items(lines) { LogLine(it) }
            }
        }
    }
}

@Composable
private fun LogLine(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.nuvio.colors.textPrimary)
}
