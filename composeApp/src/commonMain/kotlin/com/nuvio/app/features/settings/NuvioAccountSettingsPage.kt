package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.accounthistory.AccountForm
import com.nuvio.app.features.accounthistory.AccountHistory
import com.nuvio.app.features.accounthistory.AccountHistorySync
import com.nuvio.app.features.accounthistory.AccountLine
import com.nuvio.app.features.accounthistory.AccountPage
import com.nuvio.app.features.accounthistory.AccountSyncDiscardDialog
import com.nuvio.app.features.accounthistory.AccountSyncTurnOffDialog
import com.nuvio.app.features.accounthistory.AccountSyncTurnOnDialog
import com.nuvio.app.features.accounthistory.HistoryOccasion
import com.nuvio.app.features.accounthistory.accountPage
import com.nuvio.app.features.party.PartyAccountRow
import com.nuvio.app.features.party.PartySignInForm
import com.nuvio.app.features.party.net.PartyAccount
import com.nuvio.app.features.party.net.PartyServer
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** False in a build without the account's server: then there is nothing to sign in to. */
internal val nuvioAccountPageAvailable: Boolean
    get() = PartyServer.current != null

/** The sign-in that Watch Party and the history sync share, and the sync's switch once there is a sync. */
internal fun LazyListScope.nuvioAccountSettingsContent(isTablet: Boolean) {
    item {
        val sync = AccountHistory.sync
        val scope = rememberCoroutineScope()
        val signIn by PartyAccount.state.collectAsStateWithLifecycle()
        val profiles by ProfileRepository.state.collectAsStateWithLifecycle()
        val phoneProfileId = remember(profiles.activeProfile) { ProfileRepository.activeProfileId }
        val status by remember(sync, phoneProfileId) {
            sync?.statusUpdates(phoneProfileId)?.flowOn(Dispatchers.Default) ?: flowOf(null)
        }.collectAsStateWithLifecycle(initialValue = null)
        val page = accountPage(signIn, status)
        Column(verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s16)) {
            SettingsSection(title = stringResource(Res.string.compose_settings_page_nuvio_account), isTablet = isTablet) {
                SettingsGroup(isTablet = isTablet) {
                    page.form?.let { form ->
                        PartySignInForm(
                            modifier = Modifier.padding(NuvioTokens.Space.s16),
                            note = stringResource(form.note()),
                            onSignedIn = {
                                // The account may have refused the session before; a sign-in is a reason to read again.
                                if (sync != null) {
                                    scope.launch {
                                        withContext(NonCancellable + Dispatchers.Default) {
                                            sync.occasion(phoneProfileId, HistoryOccasion.VIEWER)
                                        }
                                    }
                                }
                            },
                        )
                    }
                    if (page.hasAccount) PartyAccountRow(Modifier.padding(NuvioTokens.Space.s16))
                }
            }
            if (sync != null) SyncGroup(sync, phoneProfileId, page, isTablet)
        }
    }
}

@Composable
private fun SyncGroup(sync: AccountHistorySync, phoneProfileId: Int, page: AccountPage, isTablet: Boolean) {
    var turning by remember(phoneProfileId) { mutableStateOf<Boolean?>(null) }
    var discarding by remember(phoneProfileId) { mutableStateOf<Discarding?>(null) }
    val hasDetails = page.lines.isNotEmpty() || page.waiting > 0 || page.refused > 0
    if (page.switchIsOn != null || hasDetails) {
        SettingsGroup(isTablet = isTablet) {
            page.switchIsOn?.let { isOn ->
                SettingsSwitchRow(
                    title = stringResource(Res.string.account_sync_switch),
                    description = stringResource(Res.string.account_sync_switch_description),
                    checked = isOn,
                    isTablet = isTablet,
                    // Only asks; the switch follows the sync itself.
                    onCheckedChange = { turning = it },
                )
            }
            if (hasDetails) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(NuvioTokens.Space.s16),
                    verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s12),
                ) {
                    page.lines.forEach { PageText(stringResource(it.text())) }
                    if (page.waiting > 0) {
                        CountRow(
                            text = stringResource(Res.string.account_sync_waiting, page.waiting),
                            action = stringResource(Res.string.account_sync_dont_send_them),
                            onClick = { discarding = Discarding.WAITING },
                        )
                    }
                    if (page.refused > 0) {
                        CountRow(
                            text = stringResource(Res.string.account_sync_refused, page.refused),
                            action = stringResource(Res.string.account_sync_discard),
                            onClick = { discarding = Discarding.REFUSED },
                        )
                    }
                    if (page.switchIsOn == true) PageText(stringResource(Res.string.account_sync_copies))
                }
            }
        }
    }
    val onTurned = { turning = null }
    when (turning) {
        true -> AccountSyncTurnOnDialog(sync, phoneProfileId, onTurned)
        false -> AccountSyncTurnOffDialog(sync, phoneProfileId, onTurned)
        null -> Unit
    }
    val onDiscarded = { discarding = null }
    when (discarding) {
        Discarding.WAITING -> AccountSyncDiscardDialog(
            text = Res.string.account_sync_discard_waiting_text,
            count = page.waiting,
            action = Res.string.account_sync_dont_send_them,
            onDiscard = { sync.discardWaiting(phoneProfileId) },
            onClose = onDiscarded,
        )
        Discarding.REFUSED -> AccountSyncDiscardDialog(
            text = Res.string.account_sync_discard_refused_text,
            count = page.refused,
            action = Res.string.account_sync_discard,
            onDiscard = { sync.discardRefused(phoneProfileId) },
            onClose = onDiscarded,
        )
        null -> Unit
    }
}

private enum class Discarding { WAITING, REFUSED }

@Composable
private fun CountRow(text: String, action: String, onClick: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8)) {
        PageText(text)
        DialogButton(text = action, onClick = onClick)
    }
}

@Composable
private fun PageText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.nuvio.colors.textSecondary,
    )
}

private fun AccountForm.note(): StringResource = when (this) {
    AccountForm.PLAIN -> Res.string.party_account_note
    AccountForm.SWITCH_IS_OFF -> Res.string.account_sync_sign_in_note
    AccountForm.SYNC_GOES_ON -> Res.string.account_sync_sign_in_again_note
}

private fun AccountLine.text(): StringResource = when (this) {
    AccountLine.NOT_READ_YET -> Res.string.account_sync_not_read_yet
    AccountLine.READING -> Res.string.account_copy_reading
    AccountLine.UP_TO_DATE -> Res.string.account_sync_up_to_date
    AccountLine.STILL_TO_SEND -> Res.string.account_sync_still_to_send
    AccountLine.SIGN_IN_AGAIN -> Res.string.account_copy_sign_in_again
    AccountLine.NOT_COMPLETE -> Res.string.account_sync_not_complete
    AccountLine.TOO_MANY -> Res.string.account_sync_too_many
    AccountLine.COPY_NOT_SAVED -> Res.string.account_sync_copy_not_saved
    AccountLine.WRITE_REFUSED -> Res.string.account_sync_write_refused
    AccountLine.WRITE_UNANSWERED -> Res.string.account_sync_write_unanswered
    AccountLine.STOPPED_OTHER_ACCOUNT -> Res.string.account_sync_stopped_other_account
    AccountLine.STOPPED_PROFILE_CHANGED -> Res.string.account_sync_stopped_profile
    AccountLine.STOPPED_HISTORY_UNFINISHED -> Res.string.account_sync_stopped_unfinished
    AccountLine.EARLIER_NOT_BACK -> Res.string.account_sync_earlier_not_back
}
