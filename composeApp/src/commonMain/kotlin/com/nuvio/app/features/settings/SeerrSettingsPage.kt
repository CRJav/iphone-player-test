package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.Chip
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.seerr.SeerrAccount
import com.nuvio.app.features.seerr.SeerrLogin
import com.nuvio.app.features.seerr.SeerrRepository
import com.nuvio.app.features.seerr.SeerrSignInProblem
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_auth_email
import nuvio.composeapp.generated.resources.compose_auth_password
import nuvio.composeapp.generated.resources.compose_auth_sign_in
import nuvio.composeapp.generated.resources.compose_settings_page_seerr
import nuvio.composeapp.generated.resources.livetv_field_username
import nuvio.composeapp.generated.resources.seerr_account_description
import nuvio.composeapp.generated.resources.seerr_account_local
import nuvio.composeapp.generated.resources.seerr_account_title
import nuvio.composeapp.generated.resources.seerr_address
import nuvio.composeapp.generated.resources.seerr_address_help
import nuvio.composeapp.generated.resources.seerr_error_address
import nuvio.composeapp.generated.resources.seerr_error_disabled
import nuvio.composeapp.generated.resources.seerr_error_email
import nuvio.composeapp.generated.resources.seerr_error_jellyfin
import nuvio.composeapp.generated.resources.seerr_error_no_access
import nuvio.composeapp.generated.resources.seerr_error_other
import nuvio.composeapp.generated.resources.seerr_error_redirect
import nuvio.composeapp.generated.resources.seerr_error_unreachable
import nuvio.composeapp.generated.resources.seerr_error_wrong
import nuvio.composeapp.generated.resources.seerr_session_ended
import nuvio.composeapp.generated.resources.seerr_signed_in_as
import nuvio.composeapp.generated.resources.settings_account_sign_out
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

internal fun LazyListScope.seerrSettingsContent(isTablet: Boolean) {
    item {
        val login by remember {
            SeerrRepository.ensureLoaded()
            SeerrRepository.login
        }.collectAsStateWithLifecycle()
        SettingsSection(title = stringResource(Res.string.compose_settings_page_seerr), isTablet = isTablet) {
            SettingsGroup(isTablet = isTablet) {
                login?.let {
                    SeerrLoginRow(it)
                    SettingsGroupDivider(isTablet = isTablet)
                }
                if (login?.cookie == null) {
                    // After a refused session the address is known: only the user signs in again.
                    SeerrSignInForm(knownAddress = login?.address, isTablet = isTablet)
                }
                if (login != null) {
                    SignInTextButton(stringResource(Res.string.settings_account_sign_out), onClick = SeerrRepository::signOut)
                }
            }
        }
    }
}

@Composable
private fun SeerrLoginRow(login: SeerrLogin) {
    val colors = MaterialTheme.nuvio.colors
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s4),
    ) {
        Text(
            text = if (login.cookie == null) login.user else stringResource(Res.string.seerr_signed_in_as, login.user),
            style = MaterialTheme.typography.bodyLarge,
            color = colors.textPrimary,
        )
        Text(text = login.address, style = MaterialTheme.typography.bodyMedium, color = colors.textMuted)
        if (login.cookie == null) {
            Text(
                text = stringResource(Res.string.seerr_session_ended),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.danger,
            )
        }
    }
}

@Composable
private fun SeerrSignInForm(knownAddress: String?, isTablet: Boolean) {
    val tokens = MaterialTheme.nuvio
    val scope = rememberCoroutineScope()
    var account by rememberSaveable { mutableStateOf(SeerrAccount.JELLYFIN) }
    var typedAddress by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var connecting by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<SeerrSignInProblem?>(null) }
    val address = knownAddress ?: typedAddress
    val canConnect = !connecting && address.isNotBlank() && name.isNotBlank()

    fun connect() {
        if (!canConnect) return
        connecting = true
        problem = null
        scope.launch {
            try {
                problem = SeerrRepository.signIn(address, account, name.trim(), password)
                if (problem == null) password = ""
            } finally {
                connecting = false
            }
        }
    }

    SettingsChipRow(
        title = stringResource(Res.string.seerr_account_title),
        description = stringResource(Res.string.seerr_account_description),
        isTablet = isTablet,
    ) {
        SeerrAccount.entries.forEach { entry ->
            Chip(
                label = when (entry) {
                    SeerrAccount.JELLYFIN -> "Jellyfin"
                    SeerrAccount.LOCAL -> stringResource(Res.string.seerr_account_local)
                },
                selected = account == entry,
                enabled = !connecting,
                onClick = {
                    account = entry
                    problem = null
                },
            )
        }
    }
    Column(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s12),
    ) {
        if (knownAddress == null) {
            OutlinedTextField(
                value = typedAddress,
                onValueChange = {
                    typedAddress = it
                    problem = null
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !connecting,
                singleLine = true,
                label = { Text(stringResource(Res.string.seerr_address)) },
                supportingText = { Text(stringResource(Res.string.seerr_address_help)) },
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Next,
                ),
                shape = tokens.shapes.button,
                colors = sheetFieldColors(),
            )
        }
        OutlinedTextField(
            value = name,
            onValueChange = {
                name = it
                problem = null
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = !connecting,
            singleLine = true,
            label = {
                Text(
                    stringResource(
                        when (account) {
                            SeerrAccount.JELLYFIN -> Res.string.livetv_field_username
                            SeerrAccount.LOCAL -> Res.string.compose_auth_email
                        },
                    ),
                )
            },
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                imeAction = ImeAction.Next,
            ),
            shape = tokens.shapes.button,
            colors = sheetFieldColors(),
        )
        SettingsSecretTextField(
            value = password,
            onValueChange = {
                password = it
                problem = null
            },
            label = stringResource(Res.string.compose_auth_password),
            modifier = Modifier.fillMaxWidth(),
            enabled = !connecting,
            shape = tokens.shapes.button,
            colors = sheetFieldColors(),
            imeAction = ImeAction.Done,
            keyboardActions = KeyboardActions(onDone = { connect() }),
        )
        SignInErrorText(problem?.let { stringResource(it.message()) })
        SignInPrimaryButton(
            text = stringResource(Res.string.compose_auth_sign_in),
            enabled = canConnect,
            loading = connecting,
            onClick = ::connect,
        )
    }
}

private fun SeerrSignInProblem.message(): StringResource = when (this) {
    SeerrSignInProblem.ADDRESS -> Res.string.seerr_error_address
    SeerrSignInProblem.UNREACHABLE -> Res.string.seerr_error_unreachable
    SeerrSignInProblem.REDIRECT -> Res.string.seerr_error_redirect
    SeerrSignInProblem.NEEDS_EMAIL -> Res.string.seerr_error_email
    SeerrSignInProblem.WRONG -> Res.string.seerr_error_wrong
    SeerrSignInProblem.NO_ACCESS -> Res.string.seerr_error_no_access
    SeerrSignInProblem.DISABLED -> Res.string.seerr_error_disabled
    SeerrSignInProblem.JELLYFIN_UNREACHABLE -> Res.string.seerr_error_jellyfin
    SeerrSignInProblem.OTHER -> Res.string.seerr_error_other
}
