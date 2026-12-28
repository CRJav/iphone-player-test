package com.nuvio.app.features.accounthistory

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AccountHistoryGateTest {
    private val allReads = listOf(
        AccountRead.PROFILES,
        AccountRead.PROGRESS_CURSOR, AccountRead.WATCHED_CURSOR, AccountRead.LIBRARY_CURSOR,
        AccountRead.PROGRESS, AccountRead.WATCHED, AccountRead.LIBRARY,
    )

    private fun readOnly(reason: ReadOnlyReason): HistoryGateState = HistoryGateState.ReadOnly(reason)

    /** Tries to send with a full queue and expects that nothing went out and nothing was lost. */
    private suspend fun HistoryFixture.assertNothingGoesOut(why: String) {
        pushMovie("tt100")
        deleteMovie("tt200")
        assertEquals(0, send().sent, why)
        assertEquals(0, server.writeTries, why)
        assertEquals(2, queue.count(testLink), why)
    }

    @Test
    fun aCompleteReadOpensTheGateAndTakesTheCursorsFirst() = runTest {
        val phone = HistoryFixture()
        phone.server.rows.getValue(HistoryKind.PROGRESS) += progressRow("tt1", 100)
        assertEquals(HistoryGateState.Off(), phone.gate.state.value)
        assertEquals<HistoryGateState>(HistoryGateState.Ready, phone.read())
        assertEquals(allReads, phone.server.reads)
        assertEquals(listOf("tt1"), phone.gate.rows(HistoryKind.PROGRESS)?.map { it.contentId })
        assertEquals(1, phone.copies.list(testLink).size)
        assertEquals(0, phone.server.writeTries)
    }

    @Test
    fun nothingGoesOutBeforeARead() = runTest {
        HistoryFixture().assertNothingGoesOut("never read")
    }

    @Test
    fun eachFailingReadKeepsTheGateClosed() = runTest {
        allReads.forEach { read ->
            val phone = HistoryFixture()
            phone.server.instead[read] = { throw AccountServerError(500) }
            assertEquals(readOnly(ReadOnlyReason.NOT_READ), phone.read(), read.name)
            assertNull(phone.gate.rows(HistoryKind.PROGRESS), read.name)
            phone.assertNothingGoesOut(read.name)
        }
    }

    @Test
    fun anEmptyOrStrangeAnswerIsNoRead() = runTest {
        allReads.forEach { read ->
            listOf("", "null", "{}", "\"\"", "[1]", "[{}]").forEach { body ->
                val phone = HistoryFixture()
                phone.server.instead[read] = { body }
                val state = phone.read()
                assertFalse(state == HistoryGateState.Ready, "${read.name} $body")
                phone.assertNothingGoesOut("${read.name} $body")
            }
        }
    }

    @Test
    fun aRefusedSessionAsksToSignInAgain() = runTest {
        val phone = HistoryFixture()
        phone.server.instead[AccountRead.WATCHED] = { throw AccountServerError(401) }
        assertEquals(readOnly(ReadOnlyReason.SIGN_IN_AGAIN), phone.read())
        phone.assertNothingGoesOut("401")
    }

    @Test
    fun aMissingPageIsNoRead() = runTest {
        val phone = HistoryFixture()
        repeat(1_000) { phone.server.rows.getValue(HistoryKind.WATCHED) += watchedRow("tt$it", 100) }
        assertEquals<HistoryGateState>(HistoryGateState.Ready, phone.read())
        assertEquals(1_000, phone.gate.rows(HistoryKind.WATCHED)?.size)

        val firstPage = phone.server.rows.getValue(HistoryKind.WATCHED).take(900).joinToString(",", "[", "]")
        phone.server.instead[AccountRead.WATCHED] = { params ->
            if ("\"p_page\":1," in params.toString()) firstPage else throw AccountServerError(503)
        }
        assertEquals(readOnly(ReadOnlyReason.NOT_READ), phone.read())
        phone.assertNothingGoesOut("second page")
    }

    @Test
    fun theSamePageAgainIsNoRead() = runTest {
        val phone = HistoryFixture()
        val page = (1..500).joinToString(",", "[", "]") { libraryRow("tt$it", 100) }
        phone.server.instead[AccountRead.LIBRARY] = { page }
        assertEquals(readOnly(ReadOnlyReason.NOT_READ), phone.read())
    }

    @Test
    fun aChangeBetweenTwoPagesIsNoRead() = runTest {
        val phone = HistoryFixture()
        repeat(600) { phone.server.rows.getValue(HistoryKind.LIBRARY) += libraryRow("tt$it", 100) }
        var asked = 0
        phone.server.instead[AccountRead.LIBRARY_CURSOR] = { if (asked++ == 0) "10" else "11" }
        assertEquals(readOnly(ReadOnlyReason.NOT_READ), phone.read())
    }

    @Test
    fun progressThatMayHaveBeenCutOffIsNoRead() = runTest {
        val phone = HistoryFixture()
        repeat(1_000) { phone.server.rows.getValue(HistoryKind.PROGRESS) += progressRow("tt$it", 100) }
        assertEquals(readOnly(ReadOnlyReason.TOO_MANY), phone.read())
        phone.assertNothingGoesOut("1000 rows")
    }

    @Test
    fun anAccountThatIsSuddenlyEmptyIsNoRead() = runTest {
        // Always empty: a new profile.
        val new = HistoryFixture()
        repeat(2) { assertEquals<HistoryGateState>(HistoryGateState.Ready, new.read()) }

        HistoryKind.entries.forEach { kind ->
            val phone = HistoryFixture()
            val row = when (kind) {
                HistoryKind.PROGRESS -> progressRow("tt1", 100)
                HistoryKind.WATCHED -> watchedRow("tt1", 100)
                HistoryKind.LIBRARY -> libraryRow("tt1", 100)
            }
            phone.server.rows.getValue(kind) += row
            phone.read()
            phone.server.rows.getValue(kind).clear()
            repeat(2) { assertEquals(readOnly(ReadOnlyReason.NOT_READ), phone.read(), kind.name) }
            assertNull(phone.gate.rows(kind), kind.name)
            phone.assertNothingGoesOut(kind.name)
            // The copy with the entries stays the newest one.
            assertEquals(1, phone.copies.list(testLink).size, kind.name)

            // Two ways out: an entry in the account, or the switch off and on.
            phone.server.rows.getValue(kind) += row
            assertEquals<HistoryGateState>(HistoryGateState.Ready, phone.read(), kind.name)
            phone.server.rows.getValue(kind).clear()
            val again = testLink.copy(turnedOnAtMs = phone.now + 1)
            phone.now += 1_000L
            assertEquals<HistoryGateState>(HistoryGateState.Ready, phone.gate.read(phone.server, again), kind.name)
        }
    }

    @Test
    fun withoutTheCopyOnThePhoneItStaysReadOnly() = runTest {
        val full = HistoryFixture()
        full.files.writable = false
        assertEquals(readOnly(ReadOnlyReason.COPY_NOT_SAVED), full.read())
        full.assertNothingGoesOut("not written")

        val damaged = HistoryFixture()
        damaged.files.damages = true
        assertEquals(readOnly(ReadOnlyReason.COPY_NOT_SAVED), damaged.read())
        damaged.files.damages = false
        damaged.assertNothingGoesOut("not read back")
        assertTrue(damaged.copies.list(testLink).isEmpty())
    }

    @Test
    fun anotherProfileInTheSamePlaceTurnsItOff() = runTest {
        listOf(
            """[{"id":"profile-new","profile_index":2}]""",
            """[{"id":"profile-two","profile_index":3}]""",
            """[{"id":"profile-one","profile_index":1}]""",
        ).forEach { profiles ->
            val phone = HistoryFixture()
            phone.server.profiles = profiles
            assertEquals(HistoryGateState.Off(chooseProfileAgain = true), phone.read(), profiles)
            assertEquals(listOf(AccountRead.PROFILES), phone.server.reads)
            phone.assertNothingGoesOut(profiles)
        }
    }

    @Test
    fun anotherAccountIsNeitherReadNorWritten() = runTest {
        val phone = HistoryFixture()
        assertEquals<HistoryGateState>(HistoryGateState.Ready, phone.read())
        phone.server.accountId = "account-other"
        phone.assertNothingGoesOut("another account")
        phone.server.reads.clear()
        assertEquals(HistoryGateState.Off(chooseProfileAgain = true), phone.read())
        assertTrue(phone.server.reads.isEmpty())
    }

    @Test
    fun aResetClosesTheGateAlsoInTheMiddleOfARead() = runTest {
        val phone = HistoryFixture()
        phone.read()
        phone.gate.reset()
        assertEquals(HistoryGateState.Off(), phone.gate.state.value)
        phone.assertNothingGoesOut("reset")

        val busy = HistoryFixture()
        busy.server.beforeRead = { if (it == AccountRead.LIBRARY) busy.gate.reset() }
        assertEquals(HistoryGateState.Off(), busy.read())
        busy.assertNothingGoesOut("reset while reading")
    }

    @Test
    fun theFirstCopyAndTheNewestFiveAreKept() = runTest {
        val phone = HistoryFixture()
        repeat(9) {
            // The clock goes back once; the order of the reads still counts.
            phone.now += if (it == 4) -3_600_000L else 60_000L
            assertEquals<HistoryGateState>(HistoryGateState.Ready, phone.read())
        }
        val names = phone.copies.list(testLink).map { it.name }
        assertEquals(listOf("00001", "00005", "00006", "00007", "00008", "00009"), names.map { it.split('-')[2] })
        assertTrue(names.none { testLink.accountId in it || testLink.profileId in it })
    }

    @Test
    fun theCopyHoldsTheAnswersAsTheyCame() = runTest {
        val phone = HistoryFixture()
        val row = progressRow("tt1", 100).dropLast(1) + ""","unknown_field":[1, 2]}"""
        phone.server.rows.getValue(HistoryKind.PROGRESS) += row
        phone.read()
        val text = phone.files.texts.values.single()
        assertTrue("[$row]" in text)
        historyJson.parseToJsonElement(text)
    }

    @Test
    fun readingAloneNeverWrites() = runTest {
        val phone = HistoryFixture()
        phone.server.rows.getValue(HistoryKind.LIBRARY) += listOf(libraryRow("tt1", 100), libraryRow("tt2", 100))
        phone.read()
        phone.server.rows.getValue(HistoryKind.LIBRARY).removeAt(0)
        assertEquals<HistoryGateState>(HistoryGateState.Ready, phone.read())
        phone.gate.readChanges(phone.server, testLink)
        assertEquals(0, phone.send().sent)
        assertEquals(0, phone.server.writeTries)
    }
}
