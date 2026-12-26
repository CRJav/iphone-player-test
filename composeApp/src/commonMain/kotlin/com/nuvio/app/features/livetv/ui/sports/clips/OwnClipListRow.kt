package com.nuvio.app.features.livetv.ui.sports.clips

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.NuvioInputField
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.livetv.sports.clips.OwnClipListAddress
import com.nuvio.app.features.livetv.ui.ValueLabel
import com.nuvio.app.features.settings.SettingsGroup
import com.nuvio.app.features.settings.SettingsNavigationRow
import com.nuvio.app.features.settings.SettingsSection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_cancel
import nuvio.composeapp.generated.resources.action_save
import nuvio.composeapp.generated.resources.clips_own_hint
import nuvio.composeapp.generated.resources.clips_own_invalid
import nuvio.composeapp.generated.resources.clips_own_not_saved
import nuvio.composeapp.generated.resources.clips_own_set
import nuvio.composeapp.generated.resources.clips_own_title
import nuvio.composeapp.generated.resources.clips_title
import nuvio.composeapp.generated.resources.livetv_ui_none
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The Big plays group on the Sports settings screen: one row, empty by default. The row never shows the address itself. */
@Composable
internal fun OwnClipListSection() {
    /** Null until it is read. */
    var address by remember { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { address = withContext(Dispatchers.Default) { OwnClipListAddress.read() } }
    SettingsSection(title = stringResource(Res.string.clips_title), isTablet = false) {
        SettingsGroup(isTablet = false) {
            SettingsNavigationRow(
                title = stringResource(Res.string.clips_own_title),
                description = stringResource(Res.string.clips_own_hint),
                enabled = address != null,
                isTablet = false,
                trailingContent = {
                    ValueLabel(stringResource(if (address.isNullOrEmpty()) Res.string.livetv_ui_none else Res.string.clips_own_set))
                },
                onClick = { open = true },
            )
        }
    }
    if (open) OwnClipListDialog(address.orEmpty(), onDismiss = { open = false }, onSaved = { address = it; open = false })
}

@Composable
private fun OwnClipListDialog(address: String, onDismiss: () -> Unit, onSaved: (String) -> Unit) {
    var text by remember { mutableStateOf(address) }
    var problem by remember { mutableStateOf<StringResource?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    DialogSurface(
        onDismissRequest = onDismiss,
        title = stringResource(Res.string.clips_own_title),
        message = stringResource(Res.string.clips_own_hint),
    ) {
        NuvioInputField(value = text, onValueChange = { text = it; problem = null }, placeholder = "https://")
        problem?.let {
            Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.nuvio.colors.danger)
        }
        DialogButtons {
            DialogButton(text = stringResource(Res.string.action_cancel), onClick = onDismiss)
            DialogButton(
                text = stringResource(Res.string.action_save),
                style = DialogButtonStyle.Primary,
                enabled = !saving,
                onClick = {
                    val clean = OwnClipListAddress.clean(text)
                    if (clean == null) {
                        problem = Res.string.clips_own_invalid
                    } else {
                        saving = true
                        scope.launch {
                            val saved = withContext(Dispatchers.Default) { OwnClipListAddress.write(clean) }
                            saving = false
                            if (saved) onSaved(clean) else problem = Res.string.clips_own_not_saved
                        }
                    }
                },
            )
        }
    }
}
