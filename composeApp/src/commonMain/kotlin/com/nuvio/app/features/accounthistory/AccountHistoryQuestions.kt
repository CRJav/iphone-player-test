package com.nuvio.app.features.accounthistory

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.nuvio
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** Before the switch goes off for one profile of this phone. */
@Composable
internal fun AccountSyncTurnOffDialog(sync: AccountHistorySync, phoneProfileId: Int, onClose: () -> Unit) {
    LeaveDialog(
        sync = sync,
        title = Res.string.account_sync_off_title,
        action = Res.string.account_sync_turn_off,
        phoneProfiles = { listOf(phoneProfileId) },
        texts = { listOf(Res.string.account_sync_off_text) },
        leave = { sync.turnOff(phoneProfileId) },
        whyNot = sync::whyNotOff,
        onClose = onClose,
    )
}

/**
 * Before a sign-out, wherever its button is: the session is the sync's and Watch Party's. [afterwards] runs
 * only when nobody is signed in any more, and to its end like the sign-out itself. [forGood]: this phone's profiles
 * are emptied then, so the links that stopped by themselves go too, and what waits for them is counted.
 */
@Composable
internal fun AccountSignOutDialog(
    sync: AccountHistorySync,
    onClose: () -> Unit,
    forGood: Boolean = false,
    afterwards: suspend () -> Unit = {},
) {
    LeaveDialog(
        sync = sync,
        title = Res.string.account_sync_sign_out_title,
        action = Res.string.settings_account_sign_out,
        phoneProfiles = { if (forGood) sync.linked() else sync.turnedOn() },
        texts = { profiles ->
            listOfNotNull(
                Res.string.account_sync_sign_out_text,
                Res.string.account_sync_sign_out_all_profiles.takeIf { profiles.isNotEmpty() },
            )
        },
        leave = { if (forGood) sync.leaveForGood(empty = afterwards) else sync.signOut().also { if (it) afterwards() } },
        whyNot = { if (forGood) sync.whyNotEmptied() else sync.whyNotOff(it) },
        onClose = onClose,
    )
}

/** After a turning off or a sign-out that came to no end. */
internal fun AccountHistorySync.whyNotOff(phoneProfiles: List<Int>): StringResource =
    if (phoneProfiles.any { status(it).isOn }) Res.string.account_sync_not_saved else Res.string.account_sync_earlier_not_back

/** After [AccountHistorySync.leaveForGood] said no. */
internal fun AccountHistorySync.whyNotEmptied(): StringResource =
    if (turnedOn().isNotEmpty()) Res.string.account_sync_not_saved else Res.string.account_sync_cannot_empty

/** What the viewer is asked about, counted when the dialog opens. */
private class Leaving(val phoneProfiles: List<Int>, val waiting: Int, val refused: Int)

@Composable
private fun LeaveDialog(
    sync: AccountHistorySync,
    title: StringResource,
    action: StringResource,
    phoneProfiles: () -> List<Int>,
    texts: (List<Int>) -> List<StringResource>,
    leave: suspend () -> Boolean,
    whyNot: (List<Int>) -> StringResource,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var leaving by remember { mutableStateOf<Leaving?>(null) }
    var isBusy by remember { mutableStateOf(false) }
    // Why nothing was turned off; then the dialog only says so.
    var problem by remember { mutableStateOf<StringResource?>(null) }
    LaunchedEffect(Unit) {
        leaving = withContext(Dispatchers.Default) {
            val profiles = phoneProfiles()
            val states = profiles.map(sync::status)
            Leaving(profiles, states.sumOf { it.waiting }, states.sumOf { it.refused })
        }
    }

    fun go(profiles: List<Int>, sendFirst: Boolean) {
        if (isBusy) return
        isBusy = true
        scope.launch {
            // To the end, also when the page is left meanwhile: the viewer has decided.
            val found = withContext(NonCancellable + Dispatchers.Default) {
                when {
                    // Every profile gets its try, whatever becomes of the others.
                    sendFirst && profiles.map { sync.sendFirst(it) }.any { !it } -> Res.string.account_sync_not_sent
                    leave() -> null
                    else -> whyNot(profiles)
                }
            }
            isBusy = false
            if (found == null) onClose() else problem = found
        }
    }

    DialogSurface(onDismissRequest = onClose, title = stringResource(title)) {
        val now = leaving
        val found = problem
        when {
            found != null -> {
                Line(stringResource(found))
                DialogButtons { DialogButton(text = stringResource(Res.string.action_close), onClick = onClose) }
            }
            now != null -> {
                texts(now.phoneProfiles).forEach { Line(stringResource(it)) }
                if (now.refused > 0) Line(stringResource(Res.string.account_sync_ask_refused, now.refused))
                if (now.waiting > 0) Line(stringResource(Res.string.account_sync_ask_waiting, now.waiting))
                DialogButtons {
                    DialogButton(text = stringResource(Res.string.action_cancel), onClick = onClose, enabled = !isBusy)
                    if (now.waiting > 0) {
                        DialogButton(
                            text = stringResource(Res.string.account_sync_dont_send),
                            onClick = { go(now.phoneProfiles, sendFirst = false) },
                            enabled = !isBusy,
                        )
                        DialogButton(
                            text = stringResource(Res.string.account_sync_send_first),
                            onClick = { go(now.phoneProfiles, sendFirst = true) },
                            style = DialogButtonStyle.Primary,
                            loading = isBusy,
                        )
                    } else {
                        DialogButton(
                            text = stringResource(action),
                            onClick = { go(now.phoneProfiles, sendFirst = false) },
                            style = DialogButtonStyle.Primary,
                            loading = isBusy,
                        )
                    }
                }
            }
        }
    }
}

/** Before changes that wait, or that the account refused, are dropped. */
@Composable
internal fun AccountSyncDiscardDialog(
    text: StringResource,
    count: Int,
    action: StringResource,
    onDiscard: () -> Unit,
    onClose: () -> Unit,
) {
    DialogSurface(onDismissRequest = onClose, title = stringResource(action)) {
        Line(stringResource(text, count))
        DialogButtons {
            DialogButton(text = stringResource(Res.string.action_cancel), onClick = onClose)
            DialogButton(
                text = stringResource(action),
                onClick = {
                    onDiscard()
                    onClose()
                },
                style = DialogButtonStyle.Destructive,
            )
        }
    }
}

/**
 * Asks when one tap would delete more than [DeletePermit.ASK_ABOVE] entries in the account. One place for
 * the whole app; the pages' own taps only fill [AccountHistorySync.question].
 */
@Composable
internal fun AccountHistoryDeleteQuestion(sync: AccountHistorySync) {
    val question by sync.question.collectAsStateWithLifecycle()
    question?.let { asked ->
        val onCancel = { sync.answer(asked, confirmed = false) }
        DialogSurface(onDismissRequest = onCancel, title = stringResource(Res.string.account_sync_delete_title)) {
            Line(stringResource(Res.string.account_sync_delete_text, asked.keys.size))
            DialogButtons {
                DialogButton(text = stringResource(Res.string.action_cancel), onClick = onCancel)
                DialogButton(
                    text = stringResource(Res.string.action_remove),
                    onClick = { sync.answer(asked, confirmed = true) },
                    style = DialogButtonStyle.Destructive,
                )
            }
        }
    }
}

@Composable
private fun Line(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.nuvio.colors.textPrimary,
    )
}
