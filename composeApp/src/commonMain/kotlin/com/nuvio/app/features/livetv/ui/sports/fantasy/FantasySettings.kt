package com.nuvio.app.features.livetv.ui.sports.fantasy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogOption
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.livetv.sports.fantasy.FantasyConnect
import com.nuvio.app.features.livetv.sports.fantasy.FantasyConnectError
import com.nuvio.app.features.livetv.sports.fantasy.FantasyConnectState
import com.nuvio.app.features.livetv.sports.fantasy.FantasyConnection
import com.nuvio.app.features.livetv.sports.fantasy.FantasyLeagueAvailability
import com.nuvio.app.features.livetv.sports.fantasy.FantasyLive
import com.nuvio.app.features.settings.SettingsGroup
import com.nuvio.app.features.settings.SettingsGroupDivider
import com.nuvio.app.features.settings.SettingsNavigationRow
import com.nuvio.app.features.settings.SettingsSection
import com.nuvio.app.features.settings.SettingsSwitchRow
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_cancel
import nuvio.composeapp.generated.resources.fantasy_connect
import nuvio.composeapp.generated.resources.fantasy_connect_hint
import nuvio.composeapp.generated.resources.fantasy_connect_now
import nuvio.composeapp.generated.resources.fantasy_disconnect
import nuvio.composeapp.generated.resources.fantasy_disconnect_message
import nuvio.composeapp.generated.resources.fantasy_disconnect_title
import nuvio.composeapp.generated.resources.fantasy_error_no_answer
import nuvio.composeapp.generated.resources.fantasy_error_no_leagues
import nuvio.composeapp.generated.resources.fantasy_error_not_found
import nuvio.composeapp.generated.resources.fantasy_error_not_running
import nuvio.composeapp.generated.resources.fantasy_input
import nuvio.composeapp.generated.resources.fantasy_league_finished
import nuvio.composeapp.generated.resources.fantasy_league_not_drafted
import nuvio.composeapp.generated.resources.fantasy_my_team
import nuvio.composeapp.generated.resources.fantasy_pick_league
import nuvio.composeapp.generated.resources.fantasy_pick_team
import nuvio.composeapp.generated.resources.fantasy_popups
import nuvio.composeapp.generated.resources.fantasy_popups_hint
import nuvio.composeapp.generated.resources.fantasy_read_only
import nuvio.composeapp.generated.resources.fantasy_team_number
import nuvio.composeapp.generated.resources.fantasy_title
import org.jetbrains.compose.resources.stringResource

/** The connected team, or null; reads what is kept on the phone first. */
@Composable
internal fun rememberFantasyConnection(): FantasyConnection? {
    LaunchedEffect(Unit) { FantasyLive.start() }
    return FantasyLive.connection.collectAsStateWithLifecycle().value
}

/**
 * What a tap on [FantasyConnectCard] does; null when the card has no place: a team is connected, or it was hidden. The
 * dialog belongs to the page and not to the card, which leaves with its place in the list while it is still in use.
 */
@Composable
internal fun rememberFantasyConnectOffer(): (() -> Unit)? {
    val offers by FantasyLive.offersConnect.collectAsStateWithLifecycle()
    val connection = rememberFantasyConnection()
    var connecting by remember { mutableStateOf(false) }
    if (connecting) FantasyConnectDialog(onDismiss = { connecting = false })
    return if (connection == null && offers) ({ connecting = true }) else null
}

/** The group on the Sports settings screen: only "Connect Sleeper" until a team is connected. */
@Composable
internal fun FantasySettingsSection() {
    val connection = rememberFantasyConnection()
    val popupsOn by FantasyLive.popupsOn.collectAsStateWithLifecycle()
    var connecting by remember { mutableStateOf(false) }
    var disconnecting by remember { mutableStateOf(false) }
    SettingsSection(title = stringResource(Res.string.fantasy_title), isTablet = false) {
        SettingsGroup(isTablet = false) {
            if (connection == null) {
                SettingsNavigationRow(
                    title = stringResource(Res.string.fantasy_connect),
                    description = stringResource(Res.string.fantasy_connect_hint),
                    isTablet = false,
                    onClick = { connecting = true },
                )
            } else {
                ConnectedTeam(connection)
                SettingsGroupDivider(isTablet = false)
                SettingsSwitchRow(
                    title = stringResource(Res.string.fantasy_popups),
                    description = stringResource(Res.string.fantasy_popups_hint),
                    checked = popupsOn,
                    isTablet = false,
                    onCheckedChange = { FantasyLive.setPopupsOn(it) },
                )
                SettingsGroupDivider(isTablet = false)
                SettingsNavigationRow(
                    title = stringResource(Res.string.fantasy_disconnect),
                    description = null,
                    isTablet = false,
                    onClick = { disconnecting = true },
                )
            }
        }
    }
    if (connecting) FantasyConnectDialog(onDismiss = { connecting = false })
    if (disconnecting) {
        DialogSurface(
            onDismissRequest = { disconnecting = false },
            title = stringResource(Res.string.fantasy_disconnect_title),
            message = stringResource(Res.string.fantasy_disconnect_message),
        ) {
            DialogButtons {
                DialogButton(text = stringResource(Res.string.action_cancel), onClick = { disconnecting = false })
                DialogButton(
                    text = stringResource(Res.string.fantasy_disconnect),
                    style = DialogButtonStyle.Destructive,
                    onClick = {
                        FantasyLive.disconnect()
                        disconnecting = false
                    },
                )
            }
        }
    }
}

/** The team and its league, as a settings row that can't be tapped. */
@Composable
private fun ConnectedTeam(connection: FantasyConnection) {
    val tokens = MaterialTheme.nuvio
    Column(
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s2),
    ) {
        Text(
            connection.teamName ?: stringResource(Res.string.fantasy_my_team),
            style = MaterialTheme.typography.bodyLarge, color = tokens.colors.textPrimary, fontWeight = FontWeight.Medium,
        )
        if (connection.leagueName.isNotBlank()) {
            Text(connection.leagueName, style = MaterialTheme.typography.bodyMedium, color = tokens.colors.textMuted)
        }
    }
}

/**
 * Connects a Sleeper team: a username or a league's number, then the league and the team when they can't be told.
 * What is typed lives in this dialog only: never saved, not even with the screen's state.
 */
@Composable
internal fun FantasyConnectDialog(onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val connect = remember { FantasyConnect(scope) }
    val state by connect.state.collectAsStateWithLifecycle()
    var text by remember { mutableStateOf("") }
    LaunchedEffect(state) {
        when (state) {
            FantasyConnectState.Done -> onDismiss()
            is FantasyConnectState.PickLeague, is FantasyConnectState.PickTeam -> text = ""
            else -> Unit
        }
    }
    val shown = state
    DialogSurface(
        onDismissRequest = onDismiss,
        title = when (shown) {
            is FantasyConnectState.PickLeague -> stringResource(Res.string.fantasy_pick_league)
            is FantasyConnectState.PickTeam -> stringResource(Res.string.fantasy_pick_team)
            else -> stringResource(Res.string.fantasy_connect)
        },
        message = when (shown) {
            is FantasyConnectState.PickLeague -> null
            is FantasyConnectState.PickTeam -> shown.leagueName.ifBlank { null }
            else -> stringResource(Res.string.fantasy_read_only)
        },
    ) {
        when (shown) {
            is FantasyConnectState.PickLeague -> ChoiceList {
                items(shown.rows) { row ->
                    DialogOption(
                        text = row.league.name,
                        selected = false,
                        role = Role.Button,
                        enabled = row.availability == FantasyLeagueAvailability.READY,
                        description = when (row.availability) {
                            FantasyLeagueAvailability.READY -> null
                            FantasyLeagueAvailability.NOT_DRAFTED -> stringResource(Res.string.fantasy_league_not_drafted)
                            FantasyLeagueAvailability.FINISHED -> stringResource(Res.string.fantasy_league_finished)
                        },
                        onClick = { connect.pickLeague(row) },
                    )
                }
            }
            is FantasyConnectState.PickTeam -> ChoiceList {
                items(shown.teams) { team ->
                    DialogOption(
                        text = team.name ?: stringResource(Res.string.fantasy_team_number, team.rosterId),
                        selected = false,
                        role = Role.Button,
                        onClick = { connect.pickTeam(team) },
                    )
                }
            }
            else -> {
                val busy = shown is FantasyConnectState.Busy
                val submit = { if (!busy && text.isNotBlank()) connect.submit(text) }
                if (busy && text.isEmpty()) {
                    // A league or team was picked: there is nothing to type any more.
                    Box(Modifier.fillMaxWidth().padding(NuvioTokens.Space.s16), contentAlignment = Alignment.Center) { NuvioLoadingIndicator() }
                } else {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !busy,
                        singleLine = true,
                        label = { Text(stringResource(Res.string.fantasy_input)) },
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { submit() }),
                    )
                }
                if (shown is FantasyConnectState.Error) {
                    Text(
                        text = stringResource(
                            when (shown.kind) {
                                FantasyConnectError.NOT_FOUND -> Res.string.fantasy_error_not_found
                                FantasyConnectError.NO_LEAGUES -> Res.string.fantasy_error_no_leagues
                                FantasyConnectError.LEAGUE_NOT_RUNNING -> Res.string.fantasy_error_not_running
                                FantasyConnectError.NO_ANSWER -> Res.string.fantasy_error_no_answer
                            }
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.nuvio.colors.danger,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                DialogButtons {
                    DialogButton(text = stringResource(Res.string.action_cancel), onClick = onDismiss)
                    DialogButton(
                        text = stringResource(Res.string.fantasy_connect_now),
                        style = DialogButtonStyle.Primary,
                        enabled = text.isNotBlank(),
                        loading = busy,
                        onClick = submit,
                    )
                }
            }
        }
        if (shown is FantasyConnectState.PickLeague || shown is FantasyConnectState.PickTeam) {
            DialogButtons { DialogButton(text = stringResource(Res.string.action_cancel), onClick = onDismiss) }
        }
    }
}

/** A list that scrolls when the dialog can't hold it. */
@Composable
private fun ColumnScope.ChoiceList(content: LazyListScope.() -> Unit) {
    LazyColumn(
        modifier = Modifier.weight(1f, fill = false).heightIn(max = 420.dp),
        verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s6),
        content = content,
    )
}
