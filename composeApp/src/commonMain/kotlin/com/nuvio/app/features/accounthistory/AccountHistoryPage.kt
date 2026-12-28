package com.nuvio.app.features.accounthistory

import com.nuvio.app.features.party.net.PartySignIn

/** What the sign-in form on the page says about itself. */
internal enum class AccountForm {
    /** Without a sync, as everywhere else. */
    PLAIN,

    /** Signing in alone syncs nothing. */
    SWITCH_IS_OFF,

    /** The sync is on and goes on after the sign-in. */
    SYNC_GOES_ON,
}

/** One plain sentence about where the sync stands. */
internal enum class AccountLine {
    NOT_READ_YET,
    READING,
    UP_TO_DATE,
    STILL_TO_SEND,
    SIGN_IN_AGAIN,
    NOT_COMPLETE,
    TOO_MANY,
    COPY_NOT_SAVED,
    WRITE_REFUSED,
    WRITE_UNANSWERED,
    STOPPED_OTHER_ACCOUNT,
    STOPPED_PROFILE_CHANGED,
    STOPPED_HISTORY_UNFINISHED,
    EARLIER_NOT_BACK,
}

/** What the page "Nuvio account" shows. */
internal data class AccountPage(
    /** Null: no form. */
    val form: AccountForm?,
    /** Who is signed in, with the sign-out. */
    val hasAccount: Boolean,
    /** Null: no switch. */
    val switchIsOn: Boolean?,
    val lines: List<AccountLine>,
    /** Above 0 with the button "Don't send them". */
    val waiting: Int,
    /** Above 0 with the button "Discard". */
    val refused: Int,
)

/** [status] is null without a sync: then the page has only the sign-in that Watch Party has too. */
internal fun accountPage(signIn: PartySignIn, status: AccountHistoryStatus?): AccountPage {
    val isSignedIn = signIn == PartySignIn.SIGNED_IN
    val lines = status?.lines(isSignedIn).orEmpty()
    return AccountPage(
        form = when {
            // The account can refuse a session that this phone still takes for good.
            isSignedIn && AccountLine.SIGN_IN_AGAIN !in lines -> null
            status == null -> AccountForm.PLAIN
            status.isOn -> AccountForm.SYNC_GOES_ON
            else -> AccountForm.SWITCH_IS_OFF
        },
        hasAccount = isSignedIn,
        // It can be turned off without a sign-in, but not on. Until it is off completely it can be turned off again.
        switchIsOn = status?.run { isOn || stopped == HistoryStop.TURNING_OFF }?.takeIf { it || isSignedIn },
        lines = lines,
        waiting = status?.waiting ?: 0,
        refused = status?.refused ?: 0,
    )
}

private fun AccountHistoryStatus.lines(isSignedIn: Boolean): List<AccountLine> = listOfNotNull(
    when {
        isOn && !isSignedIn -> AccountLine.SIGN_IN_AGAIN
        isOn -> gate.line(waiting)
        else -> stopped?.line()
    },
    AccountLine.EARLIER_NOT_BACK.takeIf { isUnfinished },
)

private fun HistoryGateState.line(waiting: Int): AccountLine = when (this) {
    is HistoryGateState.Off -> AccountLine.NOT_READ_YET
    HistoryGateState.Reading -> AccountLine.READING
    HistoryGateState.Ready -> if (waiting == 0) AccountLine.UP_TO_DATE else AccountLine.STILL_TO_SEND
    is HistoryGateState.ReadOnly -> when (reason) {
        ReadOnlyReason.SIGN_IN_AGAIN -> AccountLine.SIGN_IN_AGAIN
        ReadOnlyReason.NOT_READ -> AccountLine.NOT_COMPLETE
        ReadOnlyReason.TOO_MANY -> AccountLine.TOO_MANY
        ReadOnlyReason.COPY_NOT_SAVED -> AccountLine.COPY_NOT_SAVED
        ReadOnlyReason.WRITE_REFUSED -> AccountLine.WRITE_REFUSED
        ReadOnlyReason.WRITE_UNANSWERED -> AccountLine.WRITE_UNANSWERED
    }
}

/** Null: the line about the earlier history says it. */
private fun HistoryStop.line(): AccountLine? = when (this) {
    HistoryStop.OTHER_ACCOUNT -> AccountLine.STOPPED_OTHER_ACCOUNT
    HistoryStop.PROFILE_CHANGED -> AccountLine.STOPPED_PROFILE_CHANGED
    HistoryStop.HISTORY_UNFINISHED -> AccountLine.STOPPED_HISTORY_UNFINISHED
    HistoryStop.TURNING_OFF -> null
}
