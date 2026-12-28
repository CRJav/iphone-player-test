package com.nuvio.app.features.accountcopy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import co.touchlab.kermit.Logger
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.collection.CollectionRepository
import com.nuvio.app.features.home.HomeCatalogSettingsRepository
import com.nuvio.app.features.party.PartyNote
import com.nuvio.app.features.party.PartySignInForm
import com.nuvio.app.features.party.net.PartyAccount
import com.nuvio.app.features.party.net.PartyServer
import com.nuvio.app.features.party.net.PartySignIn
import com.nuvio.app.features.party.net.PartySignInNeeded
import com.nuvio.app.features.profiles.NuvioProfile
import com.nuvio.app.features.profiles.ProfileRepository
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.exceptions.RestException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

private enum class CopyPart(val label: StringResource) {
    ADDONS(Res.string.addon_title),
    COLLECTIONS(Res.string.account_copy_part_collections),
    HOME_ROWS(Res.string.account_copy_part_rows),
}

/** What the picked profile has. Null: that part couldn't be read, the others can still be copied. */
private class AccountParts(
    val addons: List<AccountAddon>?,
    val collections: AccountCollections?,
    val homeRows: AccountHomeRows?,
) {
    fun count(part: CopyPart): Int? = when (part) {
        CopyPart.ADDONS -> addons?.size
        CopyPart.COLLECTIONS -> collections?.collections?.size
        CopyPart.HOME_ROWS -> homeRows?.items?.size
    }
}

private sealed interface CopyStep {
    data object Reading : CopyStep
    class PickProfile(val profiles: List<NuvioProfile>) : CopyStep
    class PickParts(val parts: AccountParts, val chosen: Set<CopyPart>? = null) : CopyStep
    class Confirm(val parts: AccountParts, val chosen: Set<CopyPart>, val replaces: List<StringResource>) : CopyStep
    data object Copying : CopyStep
    class Done(val lines: List<String>) : CopyStep
    data object Unreachable : CopyStep

    /** The account refused a session that this phone still takes for good. */
    data object SignInAgain : CopyStep
}

/** Reads with Watch Party's session and copies into the profile that was in use when the dialog opened. */
private class AccountCopyFlow(private val server: PartyServer) {
    private val log = Logger.withTag("AccountCopy")
    private val target = ProfileRepository.activeProfileId

    var step by mutableStateOf<CopyStep>(CopyStep.Reading)
        private set

    /** Whether the account refused the session in the read that is running. */
    private var refused = false

    fun signedInAgain() {
        if (step is CopyStep.SignInAgain) step = CopyStep.Reading
    }

    private fun failedStep(): CopyStep = if (refused) CopyStep.SignInAgain else CopyStep.Unreachable

    suspend fun readProfiles() {
        step = CopyStep.Reading
        refused = false
        val profiles = attempt("reading the profiles") { read(::readAccountProfiles) }
        step = if (profiles.isNullOrEmpty()) failedStep() else CopyStep.PickProfile(profiles)
    }

    suspend fun readParts(profile: NuvioProfile) {
        step = CopyStep.Reading
        refused = false
        val parts = AccountParts(
            addons = attempt("reading the add-ons") { read { readAccountAddons(it, profile) } },
            collections = attempt("reading the collections") { read { readAccountCollections(it, profile) } },
            homeRows = attempt("reading the Home rows") { read { readAccountHomeRows(it, profile) } },
        )
        step = if (CopyPart.entries.all { parts.count(it) == null }) failedStep() else CopyStep.PickParts(parts)
    }

    /** Asks first when the copy would replace what the viewer made on this phone. */
    suspend fun start(parts: AccountParts, chosen: Set<CopyPart>) {
        CollectionRepository.initialize()
        val replaces = buildList {
            if (CopyPart.COLLECTIONS in chosen && CollectionRepository.collections.value.isNotEmpty()) {
                add(Res.string.account_copy_replace_collections)
            }
            if (CopyPart.HOME_ROWS in chosen && HomeCatalogSettingsRepository.hasOwnArrangement()) {
                add(Res.string.account_copy_replace_rows)
            }
        }
        if (replaces.isEmpty()) copy(parts, chosen) else step = CopyStep.Confirm(parts, chosen, replaces)
    }

    fun backToParts(asked: CopyStep.Confirm) {
        step = CopyStep.PickParts(asked.parts, asked.chosen)
    }

    suspend fun copy(parts: AccountParts, chosen: Set<CopyPart>) {
        step = CopyStep.Copying
        val lines = mutableListOf<String>()
        if (CopyPart.ADDONS in chosen) lines += copyAddons(parts.addons.orEmpty())
        // The Home rows come last: they need to know which add-ons and collections are here.
        if (CopyPart.COLLECTIONS in chosen) parts.collections?.let { lines += copyCollections(it) }
        if (CopyPart.HOME_ROWS in chosen) parts.homeRows?.let { lines += copyHomeRows(it) }
        step = CopyStep.Done(lines)
    }

    private suspend fun copyAddons(addons: List<AccountAddon>): List<String> {
        val label = getString(CopyPart.ADDONS.label)
        val merged = attempt("copying the add-ons") { applyAccountAddons(target, addons, loadNewManifests(addons)) }
            ?: return listOf(failed(label))
        return buildList {
            add(getString(Res.string.account_copy_done_existing, label, merged.copied, merged.alreadyThere))
            if (merged.notLoaded.isNotEmpty()) add(getString(Res.string.account_copy_not_loaded, merged.notLoaded.size))
            if (merged.toAsk.isNotEmpty()) add(getString(Res.string.account_copy_asks, merged.toAsk.size))
        }
    }

    private suspend fun copyCollections(collections: AccountCollections): String {
        val label = getString(CopyPart.COLLECTIONS.label)
        val done = attempt("copying the collections") { applyAccountCollections(target, collections) } == true
        return if (done) getString(Res.string.account_copy_done, label, collections.collections.size) else failed(label)
    }

    private suspend fun copyHomeRows(homeRows: AccountHomeRows): List<String> {
        val label = getString(CopyPart.HOME_ROWS.label)
        val merged = attempt("copying the Home rows") { applyAccountHomeRows(target, homeRows) }
            ?: return listOf(failed(label))
        if (merged.copied == 0) return listOf(getString(Res.string.account_copy_rows_none, label))
        return buildList {
            add(getString(Res.string.account_copy_done, label, merged.copied))
            if (merged.hidden > 0) add(getString(Res.string.account_copy_rows_hidden, merged.hidden))
            if (HomeCatalogSettingsRepository.uiState.value.followAddonsOrder) add(getString(Res.string.account_copy_follow_order))
        }
    }

    private suspend fun failed(label: String): String = getString(Res.string.account_copy_failed_part, label)

    private suspend fun <T> read(block: suspend (SupabaseClient) -> T): T =
        withAccountCopyClient(server, ::accessToken) { client ->
            try {
                block(client)
            } catch (error: RestException) {
                if (error.statusCode != UNAUTHORIZED) throw error
                try {
                    PartyAccount.client().auth.refreshCurrentSession()
                } catch (refresh: RestException) {
                    // A refused renewal is a refused sign-in; a server in trouble (5xx) is not.
                    throw if (refresh.statusCode in 400..403) error else refresh
                }
                block(client)
            }
        }

    private suspend fun accessToken(): String =
        PartyAccount.client().auth.currentSessionOrNull()?.accessToken ?: throw PartySignInNeeded()

    /** Null when it failed. Only the kind of failure is logged: the messages hold addresses and names. */
    private suspend fun <T : Any> attempt(what: String, block: suspend () -> T?): T? =
        try {
            block()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            val status = (error as? RestException)?.statusCode
            if (status == UNAUTHORIZED) refused = true
            log.w { "Failed $what: ${error::class.simpleName} ${status ?: ""}" }
            null
        }

    private companion object {
        const val UNAUTHORIZED = 401
    }
}

/** Copies from the viewer's Nuvio account into the profile in use. Nothing is sent to the account. */
@Composable
internal fun AccountCopyDialog(server: PartyServer, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val flow = remember { AccountCopyFlow(server) }
    val signIn by PartyAccount.state.collectAsStateWithLifecycle()
    val signedIn = signIn == PartySignIn.SIGNED_IN
    val signInAgain = flow.step is CopyStep.SignInAgain
    LaunchedEffect(signedIn, signInAgain) {
        // Unreachable: the session ended while that was shown, and the viewer has signed in since.
        if (signedIn && (flow.step is CopyStep.Reading || flow.step is CopyStep.Unreachable)) flow.readProfiles()
    }
    DialogSurface(onDismissRequest = onClose, title = stringResource(Res.string.account_copy_title)) {
        val step = flow.step
        if (signInAgain || (!signedIn && step !is CopyStep.Copying && step !is CopyStep.Done)) {
            Scrolling {
                // Once the session itself has ended, the form says so.
                if (signedIn) Body(stringResource(Res.string.account_copy_sign_in_again))
                PartySignInForm(
                    note = stringResource(Res.string.account_copy_sign_in_note),
                    onSignedIn = flow::signedInAgain,
                )
            }
            CloseOnly(onClose)
            return@DialogSurface
        }
        when (step) {
            CopyStep.Reading -> Busy(stringResource(Res.string.account_copy_reading), onClose)
            is CopyStep.PickProfile -> {
                Scrolling {
                    PartyNote(stringResource(Res.string.account_copy_signed_in_note))
                    Body(stringResource(Res.string.account_copy_pick_profile))
                    step.profiles.forEach { profile ->
                        DialogButton(
                            text = profile.name.ifBlank { profile.profileIndex.toString() },
                            onClick = { scope.launch { flow.readParts(profile) } },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                CloseOnly(onClose)
            }
            is CopyStep.PickParts -> PartsStep(
                parts = step.parts,
                before = step.chosen,
                onCopy = { chosen -> scope.launch { flow.start(step.parts, chosen) } },
                onClose = onClose,
            )
            is CopyStep.Confirm -> {
                Scrolling { step.replaces.forEach { Body(stringResource(it)) } }
                DialogButtons {
                    DialogButton(text = stringResource(Res.string.action_back), onClick = { flow.backToParts(step) })
                    DialogButton(
                        text = stringResource(Res.string.account_copy_replace),
                        onClick = { scope.launch { flow.copy(step.parts, step.chosen) } },
                        style = DialogButtonStyle.Primary,
                    )
                }
            }
            CopyStep.Copying -> Busy(stringResource(Res.string.account_copy_running), onClose)
            is CopyStep.Done -> {
                Scrolling { step.lines.forEach { Body(it) } }
                DialogButtons {
                    DialogButton(
                        text = stringResource(Res.string.action_done),
                        onClick = onClose,
                        style = DialogButtonStyle.Primary,
                    )
                }
            }
            CopyStep.Unreachable -> {
                Body(stringResource(Res.string.account_copy_unreachable))
                DialogButtons {
                    DialogButton(text = stringResource(Res.string.action_close), onClick = onClose)
                    DialogButton(
                        text = stringResource(Res.string.action_retry),
                        onClick = { scope.launch { flow.readProfiles() } },
                        style = DialogButtonStyle.Primary,
                    )
                }
            }
            CopyStep.SignInAgain -> Unit // The form above.
        }
    }
}

@Composable
private fun PartsStep(
    parts: AccountParts,
    before: Set<CopyPart>?,
    onCopy: (Set<CopyPart>) -> Unit,
    onClose: () -> Unit,
) {
    // As when an add-on is added by hand: this profile has no list of its own to copy into.
    val sharesAddons = remember {
        ProfileRepository.state.value.activeProfile?.let { it.profileIndex != 1 && it.usesPrimaryAddons } == true
    }
    val possible = remember(parts) {
        CopyPart.entries.filter { part ->
            (parts.count(part) ?: 0) > 0 && !(part == CopyPart.ADDONS && sharesAddons)
        }.toSet()
    }
    var chosen by remember(parts) { mutableStateOf(before ?: possible) }
    Scrolling {
        PartyNote(stringResource(Res.string.account_copy_choose))
        CopyPart.entries.forEach { part ->
            val count = parts.count(part)
            PartRow(
                label = stringResource(part.label),
                detail = when {
                    part == CopyPart.ADDONS && sharesAddons -> stringResource(Res.string.profile_primary_addons_required)
                    count == null -> stringResource(Res.string.account_copy_unreadable)
                    else -> count.toString()
                },
                checked = part in chosen,
                enabled = part in possible,
                onChange = { on -> chosen = if (on) chosen + part else chosen - part },
            )
        }
    }
    DialogButtons {
        DialogButton(text = stringResource(Res.string.action_cancel), onClick = onClose)
        DialogButton(
            text = stringResource(Res.string.account_copy_start),
            onClick = { onCopy(chosen) },
            style = DialogButtonStyle.Primary,
            enabled = chosen.isNotEmpty(),
        )
    }
}

@Composable
private fun PartRow(
    label: String,
    detail: String,
    checked: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Body(label)
            PartyNote(detail)
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun Scrolling(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 420.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
private fun Body(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.nuvio.colors.textPrimary,
    )
}

@Composable
private fun Busy(text: String, onClose: () -> Unit) {
    Body(text)
    CloseOnly(onClose)
}

@Composable
private fun CloseOnly(onClose: () -> Unit) {
    DialogButtons {
        DialogButton(text = stringResource(Res.string.action_cancel), onClick = onClose)
    }
}
