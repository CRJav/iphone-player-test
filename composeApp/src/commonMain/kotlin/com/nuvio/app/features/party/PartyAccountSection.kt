package com.nuvio.app.features.party

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.accounthistory.AccountHistory
import com.nuvio.app.features.accounthistory.AccountSignOutDialog
import com.nuvio.app.features.party.net.PartyAccount
import com.nuvio.app.features.party.net.PartySignIn
import com.nuvio.app.features.party.net.PartySignInResult
import com.nuvio.app.features.party.net.PartyStore
import com.nuvio.app.features.settings.SettingsSecretTextField
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_auth_password
import nuvio.composeapp.generated.resources.compose_auth_sign_in
import nuvio.composeapp.generated.resources.party_account_expired
import nuvio.composeapp.generated.resources.party_account_name
import nuvio.composeapp.generated.resources.party_account_note
import nuvio.composeapp.generated.resources.party_account_refused
import nuvio.composeapp.generated.resources.party_account_signed_in
import nuvio.composeapp.generated.resources.party_account_unreachable
import nuvio.composeapp.generated.resources.settings_account_email
import nuvio.composeapp.generated.resources.settings_account_sign_out
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** Signs in for Watch Party, the copy from the account and the history sync. The rest of the app never sees this account. */
@Composable
internal fun PartySignInForm(
    modifier: Modifier = Modifier,
    note: String = stringResource(Res.string.party_account_note),
    onSignedIn: () -> Unit = {},
) {
    val tokens = MaterialTheme.nuvio
    val signIn by PartyAccount.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf(PartyAccount.email.value.orEmpty()) }
    // Never saved with the screen's state, and gone after every try.
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<StringResource?>(null) }

    fun submit() {
        if (busy || email.isBlank() || password.isEmpty()) return
        val typed = password
        password = ""
        busy = true
        problem = null
        scope.launch {
            try {
                problem = when (PartyAccount.signIn(email, typed)) {
                    PartySignInResult.OK -> null
                    PartySignInResult.REFUSED -> Res.string.party_account_refused
                    PartySignInResult.UNREACHABLE -> Res.string.party_account_unreachable
                }
                if (problem == null) onSignedIn()
            } finally {
                busy = false
            }
        }
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (signIn == PartySignIn.EXPIRED) {
            Text(
                text = stringResource(Res.string.party_account_expired),
                style = MaterialTheme.typography.bodyLarge,
                color = tokens.colors.textPrimary,
            )
        }
        PartyNote(note)
        OutlinedTextField(
            value = email,
            onValueChange = { email = it },
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy,
            singleLine = true,
            label = { Text(stringResource(Res.string.settings_account_email)) },
            keyboardOptions = KeyboardOptions(
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Email,
                imeAction = ImeAction.Next,
            ),
        )
        SettingsSecretTextField(
            value = password,
            onValueChange = { password = it },
            label = stringResource(Res.string.compose_auth_password),
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy,
            keyboardActions = KeyboardActions(onDone = { submit() }),
            imeAction = ImeAction.Done,
        )
        problem?.let { text ->
            Text(
                text = stringResource(text),
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.colors.danger,
            )
        }
        DialogButton(
            text = stringResource(Res.string.compose_auth_sign_in),
            onClick = ::submit,
            style = DialogButtonStyle.Primary,
            enabled = email.isNotBlank() && password.isNotEmpty(),
            loading = busy,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Who is signed in for parties, the name others see, and signing out on this phone. */
@Composable
internal fun PartyAccountRow(modifier: Modifier = Modifier) {
    val tokens = MaterialTheme.nuvio
    val email by PartyAccount.email.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(PartyRepository.ownName.value) }
    var busy by remember { mutableStateOf(false) }
    val sync = AccountHistory.sync
    var asking by remember { mutableStateOf(false) }
    if (sync != null && asking) AccountSignOutDialog(sync, onClose = { asking = false })
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = name,
            onValueChange = { value ->
                name = value.take(PartyStore.NAME_LENGTH)
                PartyRepository.setOwnName(name)
            },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(stringResource(Res.string.party_account_name)) },
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(Res.string.party_account_signed_in, email.orEmpty()),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = tokens.colors.textMuted,
            )
            DialogButton(
                text = stringResource(Res.string.settings_account_sign_out),
                onClick = {
                    if (sync != null && sync.turnedOn().isNotEmpty()) {
                        // The session is the history sync's too: that asks first, and ends with it.
                        asking = true
                    } else if (!busy) {
                        busy = true
                        scope.launch {
                            try {
                                PartyRepository.signOut()
                            } finally {
                                busy = false
                            }
                        }
                    }
                },
                loading = busy,
            )
        }
    }
}
