package com.nuvio.app.features.accounthistory

import com.nuvio.app.features.party.net.PartySignIn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AccountHistoryPageTest {
    private val off = AccountHistoryStatus(
        isOn = false,
        stopped = null,
        isUnfinished = false,
        gate = HistoryGateState.Off(),
        waiting = 0,
        refused = 0,
    )
    private val on = off.copy(isOn = true, gate = HistoryGateState.Ready)

    private fun line(status: AccountHistoryStatus): AccountLine = accountPage(PartySignIn.SIGNED_IN, status).lines.single()

    @Test
    fun withoutASyncThereIsOnlyTheSignInOfToday() {
        PartySignIn.entries.forEach { signIn ->
            val page = accountPage(signIn, status = null)
            assertNull(page.switchIsOn)
            assertTrue(page.lines.isEmpty())
            assertEquals(signIn == PartySignIn.SIGNED_IN, page.hasAccount)
            assertEquals(if (page.hasAccount) null else AccountForm.PLAIN, page.form)
            assertEquals(0, page.waiting + page.refused)
        }
    }

    @Test
    fun theSwitchIsOffUntilTheViewerTurnsItOn() {
        val signedIn = accountPage(PartySignIn.SIGNED_IN, off)
        assertEquals(false, signedIn.switchIsOn)
        assertNull(signedIn.form)
        assertTrue(signedIn.lines.isEmpty())
        val signedOut = accountPage(PartySignIn.SIGNED_OUT, off)
        assertNull(signedOut.switchIsOn)
        assertEquals(AccountForm.SWITCH_IS_OFF, signedOut.form)
        assertFalse(signedOut.hasAccount)
    }

    @Test
    fun everyStateOfTheSyncHasItsLine() {
        val lines = mapOf(
            HistoryGateState.Off() to AccountLine.NOT_READ_YET,
            HistoryGateState.Reading to AccountLine.READING,
            HistoryGateState.Ready to AccountLine.UP_TO_DATE,
            HistoryGateState.ReadOnly(ReadOnlyReason.SIGN_IN_AGAIN) to AccountLine.SIGN_IN_AGAIN,
            HistoryGateState.ReadOnly(ReadOnlyReason.NOT_READ) to AccountLine.NOT_COMPLETE,
            HistoryGateState.ReadOnly(ReadOnlyReason.TOO_MANY) to AccountLine.TOO_MANY,
            HistoryGateState.ReadOnly(ReadOnlyReason.COPY_NOT_SAVED) to AccountLine.COPY_NOT_SAVED,
            HistoryGateState.ReadOnly(ReadOnlyReason.WRITE_REFUSED) to AccountLine.WRITE_REFUSED,
            HistoryGateState.ReadOnly(ReadOnlyReason.WRITE_UNANSWERED) to AccountLine.WRITE_UNANSWERED,
        )
        assertEquals(ReadOnlyReason.entries.size + 3, lines.size)
        lines.forEach { (gate, expected) -> assertEquals(expected, line(on.copy(gate = gate))) }
        assertEquals(AccountLine.STILL_TO_SEND, line(on.copy(waiting = 2)))
        assertEquals(AccountLine.UP_TO_DATE, line(on.copy(refused = 2)))
    }

    @Test
    fun aSyncThatTurnedItselfOffSaysWhy() {
        val lines = mapOf(
            HistoryStop.OTHER_ACCOUNT to AccountLine.STOPPED_OTHER_ACCOUNT,
            HistoryStop.PROFILE_CHANGED to AccountLine.STOPPED_PROFILE_CHANGED,
            HistoryStop.HISTORY_UNFINISHED to AccountLine.STOPPED_HISTORY_UNFINISHED,
        )
        assertEquals(HistoryStop.entries.toSet() - HistoryStop.TURNING_OFF, lines.keys)
        lines.forEach { (reason, expected) ->
            val stopped = off.copy(stopped = reason, waiting = 3)
            assertEquals(expected, line(stopped))
            assertEquals(false, accountPage(PartySignIn.SIGNED_IN, stopped).switchIsOn)
            assertEquals(3, accountPage(PartySignIn.SIGNED_IN, stopped).waiting)
            assertEquals(
                listOf(expected, AccountLine.EARLIER_NOT_BACK),
                accountPage(PartySignIn.SIGNED_IN, stopped.copy(isUnfinished = true)).lines,
            )
        }
        assertEquals(AccountLine.EARLIER_NOT_BACK, line(off.copy(isUnfinished = true)))
    }

    @Test
    fun aTurningOffThatIsNotDoneCanBeTriedAgain() {
        val turningOff = off.copy(stopped = HistoryStop.TURNING_OFF, isUnfinished = true)
        assertEquals(AccountLine.EARLIER_NOT_BACK, line(turningOff))
        PartySignIn.entries.forEach { assertEquals(true, accountPage(it, turningOff).switchIsOn) }
    }

    @Test
    fun aLostSignInAsksForItAgainAndLeavesTheSwitch() {
        listOf(PartySignIn.EXPIRED, PartySignIn.SIGNED_OUT).forEach { signIn ->
            val page = accountPage(signIn, on.copy(waiting = 1, refused = 2))
            assertEquals(listOf(AccountLine.SIGN_IN_AGAIN), page.lines)
            assertEquals(AccountForm.SYNC_GOES_ON, page.form)
            assertEquals(true, page.switchIsOn)
            assertFalse(page.hasAccount)
            assertEquals(1 to 2, page.waiting to page.refused)
        }
        // Refused by the account, while this phone still takes the session for good.
        val refused = accountPage(
            PartySignIn.SIGNED_IN,
            on.copy(gate = HistoryGateState.ReadOnly(ReadOnlyReason.SIGN_IN_AGAIN)),
        )
        assertEquals(AccountForm.SYNC_GOES_ON, refused.form)
        assertTrue(refused.hasAccount)
        assertEquals(true, refused.switchIsOn)
    }
}
