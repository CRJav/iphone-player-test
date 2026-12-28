package com.nuvio.app.features.accounthistory

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogOption
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.party.PartyNote
import com.nuvio.app.features.party.PartySignInForm
import com.nuvio.app.features.party.net.PartyAccount
import com.nuvio.app.features.party.net.PartySignInNeeded
import com.nuvio.app.features.profiles.NuvioProfile
import com.nuvio.app.features.settings.SettingsSecretTextField
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** One of the account's profiles. [isTaken]: another profile of this phone is connected to it. */
private class ProfileChoice(val profile: NuvioProfile, val hasPin: Boolean, val isTaken: Boolean)

/** The account's profiles as just read. */
private class ProfileChoices(val accountId: String, val choices: List<ProfileChoice>)

private sealed interface PinProblem {
    data object Wrong : PinProblem
    class Locked(val seconds: Int) : PinProblem
    data object NoAnswer : PinProblem
}

private sealed interface TurnOnStep {
    data object Explain : TurnOnStep
    data object Reading : TurnOnStep
    class Pick(val from: ProfileChoices) : TurnOnStep

    /** [waiting] changes belong to the account profile that was chosen before. */
    class GiveUpWaiting(val from: ProfileChoices, val choice: ProfileChoice, val waiting: Int) : TurnOnStep
    class Pin(val from: ProfileChoices, val choice: ProfileChoice, val problem: PinProblem?) : TurnOnStep
    data object SignInAgain : TurnOnStep
    data object NoAnswer : TurnOnStep
    data object Failed : TurnOnStep
    data object Done : TurnOnStep
}

/** From the explanation to the chosen account profile, for one profile of this phone. */
private class TurnOnFlow(private val sync: AccountHistorySync, private val phoneProfileId: Int) {
    var step by mutableStateOf<TurnOnStep>(TurnOnStep.Explain)
        private set

    suspend fun readProfiles() {
        step = TurnOnStep.Reading
        step = askAccount(noAnswer = TurnOnStep.NoAnswer) { server ->
            val withPin = readAccountHistoryLocks(server).filter { it.pinEnabled }.map { it.profileIndex }
            val choices = readAccountHistoryProfiles(server).map { profile ->
                ProfileChoice(
                    profile = profile,
                    hasPin = profile.pinEnabled || profile.profileIndex in withPin,
                    isTaken = sync.isTaken(phoneProfileId, server.accountId, profile.id),
                )
            }
            if (choices.isEmpty()) TurnOnStep.NoAnswer else TurnOnStep.Pick(ProfileChoices(server.accountId, choices))
        }
    }

    suspend fun pick(from: ProfileChoices, choice: ProfileChoice) {
        val lost = withContext(Dispatchers.Default) {
            val before = sync.storedLink(phoneProfileId)
            val isSame = before != null && before.accountId == from.accountId &&
                before.profileId == choice.profile.id && before.profileIndex == choice.profile.profileIndex
            if (isSame) 0 else sync.status(phoneProfileId).waiting
        }
        if (lost > 0) step = TurnOnStep.GiveUpWaiting(from, choice, lost) else goOn(from, choice)
    }

    suspend fun goOn(from: ProfileChoices, choice: ProfileChoice) {
        if (choice.hasPin) step = TurnOnStep.Pin(from, choice, problem = null) else turnOn(from, choice)
    }

    suspend fun checkPin(asked: TurnOnStep.Pin, pin: String) {
        step = TurnOnStep.Reading
        var isUnlocked = false
        val next = askAccount(noAnswer = asked.with(PinProblem.NoAnswer)) { server ->
            val answer = checkAccountProfilePin(server, asked.choice.profile.profileIndex, pin)
            isUnlocked = answer.unlocked
            asked.with(if (answer.retryAfterSeconds > 0) PinProblem.Locked(answer.retryAfterSeconds) else PinProblem.Wrong)
        }
        if (isUnlocked) turnOn(asked.from, asked.choice) else step = next
    }

    private fun TurnOnStep.Pin.with(problem: PinProblem) = TurnOnStep.Pin(from, choice, problem)

    /** Goes on to the end when the dialog is closed meanwhile; the page then shows how it went. */
    private suspend fun turnOn(from: ProfileChoices, choice: ProfileChoice) {
        step = TurnOnStep.Reading
        val isOn = withContext(NonCancellable + Dispatchers.Default) {
            sync.turnOn(phoneProfileId, from.accountId, choice.profile.id, choice.profile.profileIndex)
        }
        step = if (isOn) TurnOnStep.Done else TurnOnStep.Failed
    }

    /** Of what went wrong only the kind is shown: the messages hold addresses and names. */
    private suspend fun askAccount(
        noAnswer: TurnOnStep,
        ask: suspend (AccountHistoryServer) -> TurnOnStep,
    ): TurnOnStep = withContext(Dispatchers.Default) {
        try {
            sync.signedInServer()?.let { ask(it) } ?: TurnOnStep.SignInAgain
        } catch (error: CancellationException) {
            throw error
        } catch (error: PartySignInNeeded) {
            TurnOnStep.SignInAgain
        } catch (error: AccountServerError) {
            if (error.status == UNAUTHORIZED) TurnOnStep.SignInAgain else noAnswer
        } catch (error: Throwable) {
            noAnswer
        }
    }
}

/** Says what the sync does, then has the viewer choose the account profile. Nothing is asked before "Continue". */
@Composable
internal fun AccountSyncTurnOnDialog(sync: AccountHistorySync, phoneProfileId: Int, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val flow = remember { TurnOnFlow(sync, phoneProfileId) }
    val email by PartyAccount.email.collectAsStateWithLifecycle()
    LaunchedEffect(flow.step) { if (flow.step == TurnOnStep.Done) onClose() }
    DialogSurface(onDismissRequest = onClose, title = stringResource(Res.string.account_sync_switch)) {
        when (val step = flow.step) {
            TurnOnStep.Explain -> {
                Scrolling {
                    PartyNote(stringResource(Res.string.party_account_signed_in, email.orEmpty()))
                    Body(stringResource(Res.string.account_sync_on_both_ways))
                    Body(stringResource(Res.string.account_sync_on_earlier))
                    Body(stringResource(Res.string.account_sync_on_removing))
                }
                CancelAnd(stringResource(Res.string.action_continue), onClose) { scope.launch { flow.readProfiles() } }
            }
            TurnOnStep.Reading, TurnOnStep.Done -> {
                Body(stringResource(Res.string.account_copy_reading))
                DialogButtons { DialogButton(text = stringResource(Res.string.action_close), onClick = onClose) }
            }
            is TurnOnStep.Pick -> {
                Scrolling {
                    Body(stringResource(Res.string.account_sync_pick_profile))
                    step.from.choices.forEach { choice ->
                        DialogOption(
                            text = choice.profile.shownName(),
                            selected = false,
                            onClick = { scope.launch { flow.pick(step.from, choice) } },
                            description = if (choice.isTaken) stringResource(Res.string.account_sync_profile_taken) else null,
                            enabled = !choice.isTaken,
                            role = Role.Button,
                        )
                    }
                }
                DialogButtons { DialogButton(text = stringResource(Res.string.action_cancel), onClick = onClose) }
            }
            is TurnOnStep.GiveUpWaiting -> {
                Body(stringResource(Res.string.account_sync_give_up_waiting, step.waiting))
                CancelAnd(stringResource(Res.string.action_continue), onClose) {
                    scope.launch { flow.goOn(step.from, step.choice) }
                }
            }
            is TurnOnStep.Pin -> PinStep(step, onPin = { pin -> scope.launch { flow.checkPin(step, pin) } }, onClose)
            TurnOnStep.SignInAgain -> {
                Scrolling {
                    Body(stringResource(Res.string.account_copy_sign_in_again))
                    PartySignInForm(
                        note = stringResource(Res.string.account_sync_sign_in_note),
                        onSignedIn = { scope.launch { flow.readProfiles() } },
                    )
                }
                DialogButtons { DialogButton(text = stringResource(Res.string.action_cancel), onClick = onClose) }
            }
            TurnOnStep.NoAnswer -> {
                Body(stringResource(Res.string.account_copy_unreachable))
                CancelAnd(stringResource(Res.string.action_retry), onClose) { scope.launch { flow.readProfiles() } }
            }
            TurnOnStep.Failed -> {
                Body(stringResource(Res.string.account_sync_on_failed))
                DialogButtons { DialogButton(text = stringResource(Res.string.action_close), onClick = onClose) }
            }
        }
    }
}

@Composable
private fun PinStep(step: TurnOnStep.Pin, onPin: (String) -> Unit, onClose: () -> Unit) {
    // Never saved with the screen's state, and gone after every try.
    var pin by remember(step) { mutableStateOf("") }
    fun submit() {
        if (pin.isNotEmpty()) onPin(pin)
    }
    SettingsSecretTextField(
        value = pin,
        onValueChange = { pin = it },
        label = stringResource(Res.string.pin_enter_for, step.choice.profile.shownName()),
        modifier = Modifier.fillMaxWidth(),
        keyboardActions = KeyboardActions(onDone = { submit() }),
        imeAction = ImeAction.Done,
    )
    step.problem?.let { problem ->
        Text(
            text = when (problem) {
                PinProblem.Wrong -> stringResource(Res.string.pin_incorrect)
                is PinProblem.Locked -> stringResource(Res.string.pin_locked_try_again, problem.seconds)
                PinProblem.NoAnswer -> stringResource(Res.string.account_copy_unreachable)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.nuvio.colors.danger,
        )
    }
    CancelAnd(stringResource(Res.string.action_continue), onClose, enabled = pin.isNotEmpty(), onGoOn = ::submit)
}

private fun NuvioProfile.shownName(): String = name.ifBlank { profileIndex.toString() }

@Composable
private fun CancelAnd(goOn: String, onCancel: () -> Unit, enabled: Boolean = true, onGoOn: () -> Unit) {
    DialogButtons {
        DialogButton(text = stringResource(Res.string.action_cancel), onClick = onCancel)
        DialogButton(text = goOn, onClick = onGoOn, style = DialogButtonStyle.Primary, enabled = enabled)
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
