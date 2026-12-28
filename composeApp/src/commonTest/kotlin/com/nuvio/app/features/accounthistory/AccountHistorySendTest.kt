package com.nuvio.app.features.accounthistory

import com.nuvio.app.features.library.LibraryItem
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AccountHistorySendTest {
    private fun JsonArray.ids(): List<String> = map { it.jsonObject.getValue("content_id").jsonPrimitive.content }

    @Test
    fun whatWaitsGoesUpOnceAfterARead() = runTest {
        val phone = HistoryFixture()
        assertTrue(phone.pushMovie("tt1"))
        phone.read()
        assertEquals(1, phone.send().sent)
        val write = phone.server.writes.single()
        assertEquals(AccountWrite.PUSH_PROGRESS, write.function)
        assertEquals(2, write.profileIndex)
        assertEquals(listOf("tt1"), write.items.ids())
        assertEquals(0, phone.queue.count(testLink))
        assertEquals(0, phone.send().sent)
        assertEquals(1, phone.server.writeTries)
    }

    @Test
    fun theNewestEntryWins() = runTest {
        val phone = HistoryFixture()
        val time = phone.now
        phone.server.rows.getValue(HistoryKind.PROGRESS) += listOf(
            progressRow("tt1", time - 1), progressRow("tt2", time), progressRow("tt3", time + 1),
        )
        listOf("tt1", "tt2", "tt3").forEach { phone.pushMovie(it) }
        phone.read()
        val result = phone.send()
        assertEquals(1, result.sent)
        assertEquals(2, result.dropped)
        assertEquals(0, result.waiting)
        assertEquals(listOf("tt1"), phone.server.writes.single().items.ids())
    }

    @Test
    fun anOldCopyIsBroughtUpToDateFirst() = runTest {
        val phone = HistoryFixture()
        phone.read()
        phone.now += 121_000L
        phone.pushMovie("tt1")
        phone.server.changes.getValue(HistoryKind.PROGRESS) += change(11, "upsert", progressRow("tt1", phone.now + 1))
        phone.server.reads.clear()
        val result = phone.send()
        assertEquals(1, result.dropped)
        assertEquals(0, phone.server.writeTries)
        assertEquals(
            listOf(AccountRead.PROGRESS_CHANGES, AccountRead.WATCHED_CHANGES, AccountRead.LIBRARY_CHANGES),
            phone.server.reads,
        )
        assertEquals<HistoryGateState>(HistoryGateState.Ready, phone.gate.state.value)
    }

    @Test
    fun aChangeThatCannotBeReadStopsTheWrite() = runTest {
        val phone = HistoryFixture()
        phone.read()
        phone.now += 121_000L
        phone.pushMovie("tt1")
        phone.server.instead[AccountRead.WATCHED_CHANGES] = { "" }
        assertEquals(1, phone.send().waiting)
        assertEquals(0, phone.server.writeTries)
        assertEquals<HistoryGateState>(HistoryGateState.ReadOnly(ReadOnlyReason.NOT_READ), phone.gate.state.value)
    }

    @Test
    fun aPhoneClockAheadOfTheServerSendsNothing() = runTest {
        listOf(300_001L, null).forEach { ahead ->
            val phone = HistoryFixture()
            phone.server.phoneAheadMs = ahead
            phone.pushMovie("tt1")
            phone.read()
            val result = phone.send()
            assertEquals(0, result.sent)
            assertEquals(1, result.waiting)
            assertEquals(0, phone.server.writeTries)
        }
        val almost = HistoryFixture()
        almost.server.phoneAheadMs = 300_000L
        almost.pushMovie("tt1")
        almost.read()
        assertEquals(1, almost.send().sent)
    }

    @Test
    fun anEntryFromTheFutureIsDropped() = runTest {
        val phone = HistoryFixture()
        phone.pushMovie("tt1", time = phone.now + 300_001L)
        phone.read()
        assertEquals(1, phone.send().dropped)
        assertEquals(0, phone.server.writeTries)
    }

    @Test
    fun nothingFromBeforeTheSwitchGoesUp() = runTest {
        val phone = HistoryFixture()
        assertFalse(phone.pushMovie("tt1", time = TURNED_ON - 1))
        assertEquals(0, phone.queue.count(testLink))

        // Left from an earlier time: the same account and profile, turned on again later.
        phone.pushMovie("tt2")
        val again = testLink.copy(turnedOnAtMs = phone.now + 1)
        phone.now += 1_000L
        phone.gate.read(phone.server, again)
        assertEquals(1, phone.gate.send(phone.server, again, phone.queue).dropped)
        assertEquals(0, phone.server.writeTries)
    }

    @Test
    fun aDeleteNeedsAPermitAndSendsExactlyItsKeys() = runTest {
        val phone = HistoryFixture()
        phone.server.rows.getValue(HistoryKind.PROGRESS) += listOf(progressRow("tt1", 100), progressRow("tt2", 100))
        phone.read()
        assertEquals(1, phone.deleteMovie("tt1"))
        assertEquals(1, phone.send().sent)
        val write = phone.server.writes.single()
        assertEquals(AccountWrite.DELETE_PROGRESS, write.function)
        assertEquals(JsonArray(listOf(JsonPrimitive("tt1"))), write.items)
        assertEquals(listOf("tt2"), phone.gate.rows(HistoryKind.PROGRESS)?.map { it.contentId })
    }

    @Test
    fun aDeleteLosesAgainstANewerEntryOfTheAccount() = runTest {
        val phone = HistoryFixture()
        phone.server.rows.getValue(HistoryKind.PROGRESS) += listOf(
            progressRow("tt1", phone.now + 1), progressRow("tt2", phone.now),
        )
        phone.deleteMovie("tt1")
        phone.deleteMovie("tt2")
        phone.read()
        val result = phone.send()
        assertEquals(1, result.dropped)
        assertEquals(1, result.sent)
        assertEquals(JsonArray(listOf(JsonPrimitive("tt2"))), phone.server.writes.single().items)
    }

    @Test
    fun moreThanFiftyKeysNeedAnAnswerFirst() {
        fun keys(count: Int) = (1..count).map { HistoryKey.watched("tt1", 1, it) }
        assertEquals(50, DeletePermit.forTap(keys(50), TURNED_ON, confirmed = false)?.keys?.size)
        assertNull(DeletePermit.forTap(keys(51), TURNED_ON, confirmed = false))
        assertEquals(51, DeletePermit.forTap(keys(51), TURNED_ON, confirmed = true)?.keys?.size)
        assertEquals(1, DeletePermit.forTap(keys(1) + keys(1), TURNED_ON, confirmed = false)?.keys?.size)
        val phoneOnly = listOf(HistoryKey.progress("srv1:home:5"), HistoryKey.progress("livetv-ondemand:movie:1:2"))
        assertEquals(0, DeletePermit.forTap(phoneOnly, TURNED_ON, confirmed = true)?.keys?.size)
    }

    @Test
    fun onlyTheLastChangeOfAnEntryWaits() = runTest {
        val phone = HistoryFixture()
        phone.pushMovie("tt1")
        phone.now += 1_000L
        phone.deleteMovie("tt1")
        assertEquals(WaitingAction.DELETE, phone.queue.waiting(testLink).single().action)
        assertFalse(phone.pushMovie("tt1", time = phone.now - 500L))
        phone.now += 1_000L
        assertTrue(phone.pushMovie("tt1"))
        assertEquals(WaitingAction.PUSH, phone.queue.waiting(testLink).single().action)
    }

    @Test
    fun aRefusedWriteStopsWritingAndKeepsTheEntry() = runTest {
        listOf(400, 403, 404).forEach { status ->
            val phone = HistoryFixture()
            phone.pushMovie("tt1")
            phone.read()
            phone.server.writeError = AccountServerError(status)
            val refused = HistoryGateState.ReadOnly(ReadOnlyReason.WRITE_REFUSED)
            repeat(3) { assertEquals(1, phone.send().waiting) }
            assertEquals(1, phone.server.writeTries)
            assertEquals<HistoryGateState>(refused, phone.gate.state.value)
            // The next read shows the account again but doesn't allow another try.
            assertEquals<HistoryGateState>(refused, phone.read())
            assertEquals(1, phone.send().waiting)
            assertEquals(1, phone.server.writeTries)
        }
    }

    @Test
    fun aWriteWithoutAnAnswerIsKeptForTheNextOccasion() = runTest {
        listOf(
            IllegalStateException("no network"), AccountServerError(503), AccountServerError(408), AccountServerError(429),
        ).forEach { error ->
            val phone = HistoryFixture()
            phone.pushMovie("tt1")
            phone.read()
            phone.server.writeError = error
            assertEquals(1, phone.send().waiting)
            assertEquals(1, phone.send().waiting)
            assertEquals(1, phone.server.writeTries)
            assertEquals(WaitingMark.NONE, phone.queue.waiting(testLink).single().mark)
            phone.server.writeError = null
            assertEquals(0, phone.send().sent)
            assertEquals<HistoryGateState>(HistoryGateState.Ready, phone.read())
            assertEquals(1, phone.send().sent)
        }
    }

    @Test
    fun aWriteThatWasDoneWithoutAnAnswerIsNotDoneAgain() = runTest {
        val phone = HistoryFixture()
        phone.pushMovie("tt1")
        phone.read()
        phone.server.lostAnswer = IllegalStateException("made up")
        assertEquals(1, phone.send().waiting)
        assertEquals<HistoryGateState>(HistoryGateState.ReadOnly(ReadOnlyReason.WRITE_UNANSWERED), phone.gate.state.value)
        phone.server.lostAnswer = null
        assertEquals<HistoryGateState>(HistoryGateState.Ready, phone.read())
        assertEquals(1, phone.send().dropped)
        assertEquals(1, phone.server.writeTries)
        assertEquals(1, phone.server.rows.getValue(HistoryKind.PROGRESS).size)
    }

    @Test
    fun whatFollowsAReleasedOrRemovedPlaceIsReleasedToo() {
        fun place(positionMs: Long, time: Long, mayLower: Boolean = false) = assertNotNull(
            HistoryPush.progress(movie("tt1", time).copy(lastPositionMs = positionMs), mayLower),
        )
        val phone = HistoryFixture()
        val rows = historyRows(
            HistoryKind.PROGRESS,
            "[${progressRow("tt1", 100).replace("\"position\":5000", "\"position\":3600000")}]",
        )
        fun push(push: HistoryPush) = phone.queue.push(testLink, push, phone.now, rows)
        fun rule() = phone.queue.waiting(testLink).single().rule

        assertFalse(push(place(60_000L, phone.now)))
        assertEquals(0, phone.queue.count(testLink))
        assertTrue(push(place(60_000L, phone.now, mayLower = true)))
        assertTrue(push(place(90_000L, phone.now + 1)))
        assertEquals(WaitingRule.NEWEST, rule())

        phone.queue.discard(testLink)
        phone.deleteMovie("tt1")
        assertTrue(push(place(60_000L, phone.now + 1)))
        assertEquals(WaitingRule.NEWEST, rule())
    }

    @Test
    fun aTitleTheAccountHasIsNotPushedAgain() = runTest {
        val phone = HistoryFixture()
        phone.server.rows.getValue(HistoryKind.LIBRARY) += libraryRow("tt1", 100)
        listOf("tt1", "tt2").forEach { id ->
            val item = LibraryItem(id = id, type = "Movie", name = "Made up", savedAtEpochMs = phone.now)
            phone.queue.push(testLink, assertNotNull(HistoryPush.library(item)), phone.now)
        }
        phone.read()
        val result = phone.send()
        assertEquals(1, result.dropped)
        assertEquals(1, result.sent)
        assertEquals(listOf("tt2"), phone.server.writes.single().items.ids())
        assertEquals(100L, phone.gate.rows(HistoryKind.LIBRARY)?.single { it.contentId == "tt1" }?.timeMs)
    }

    /** The next start of the app: a new gate and a new queue with the same files. */
    private suspend fun HistoryFixture.sendAfterRestart(): Pair<HistorySendResult, HistoryGateState> {
        val gate = AccountHistoryGate(copies) { now }
        gate.read(server, testLink)
        return gate.send(server, testLink, AccountHistoryQueue(files)) to gate.state.value
    }

    @Test
    fun noPermissionIsNotTheEntrysFault() = runTest {
        val phone = HistoryFixture()
        phone.pushMovie("tt1")
        phone.read()
        phone.server.writeError = AccountServerError(403)
        phone.send()
        assertEquals(WaitingMark.NONE, phone.queue.waiting(testLink).single().mark)
    }

    @Test
    fun oneBadEntryDoesNotHoldUpTheGoodOnes() = runTest {
        val phone = HistoryFixture()
        listOf("tt1", "bad1", "tt2").forEach { phone.pushMovie(it) }
        phone.server.badIds += "bad1"
        phone.read()
        assertEquals(3, phone.send().waiting)
        assertEquals(1, phone.server.writeTries)
        assertTrue(phone.queue.waiting(testLink).all { it.mark == WaitingMark.SEND_ALONE })

        // A new entry goes in a group of its own, before the marked ones.
        phone.pushMovie("tt3")
        val (result, state) = phone.sendAfterRestart()
        assertEquals(3, result.sent)
        assertEquals(0, result.waiting)
        assertEquals<HistoryGateState>(HistoryGateState.Ready, state)
        assertEquals(listOf("tt3", "tt1", "tt2"), phone.server.writes.map { it.items.ids().single() })

        // The refused one is kept, and never sent again.
        val later = AccountHistoryQueue(phone.files)
        assertEquals(1, later.refusedCount(testLink))
        val tries = phone.server.writeTries
        phone.sendAfterRestart()
        assertEquals(tries, phone.server.writeTries)
        later.discardRefused(testLink)
        assertEquals(0, AccountHistoryQueue(phone.files).waiting(testLink).size)
    }

    @Test
    fun aNewerChangeOfARefusedEntryStartsWithoutAMark() = runTest {
        val phone = HistoryFixture()
        phone.pushMovie("tt1")
        phone.queue.mark(testLink, phone.queue.waiting(testLink), WaitingMark.SET_APART)
        assertEquals(0, phone.queue.count(testLink))
        phone.now += 1_000L
        assertTrue(phone.pushMovie("tt1"))
        assertEquals(WaitingMark.NONE, phone.queue.waiting(testLink).single().mark)
        phone.read()
        assertEquals(1, phone.send().sent)
    }

    @Test
    fun threeRefusalsInARowAreNotTheEntriesFault() = runTest {
        val phone = HistoryFixture()
        listOf("bad1", "bad2", "bad3", "tt1").forEach { phone.pushMovie(it) }
        phone.server.badIds += listOf("bad1", "bad2", "bad3")
        phone.read()
        phone.send()
        val (first, closed) = phone.sendAfterRestart()
        assertEquals(0, first.sent)
        assertEquals(4, first.waiting)
        assertEquals<HistoryGateState>(HistoryGateState.ReadOnly(ReadOnlyReason.WRITE_REFUSED), closed)
        assertEquals(4, phone.server.writeTries)

        // The three have gone to the end, so the good one behind them gets its turn at the next start.
        val (second, _) = phone.sendAfterRestart()
        assertEquals(1, second.sent)
        assertEquals(3, second.waiting)
        assertEquals(0, AccountHistoryQueue(phone.files).refusedCount(testLink))
    }

    @Test
    fun anAcceptedEntryStartsTheCountAgain() = runTest {
        val phone = HistoryFixture()
        listOf("bad1", "bad2", "tt1", "bad3", "bad4").forEach { phone.pushMovie(it) }
        phone.server.badIds += listOf("bad1", "bad2", "bad3", "bad4")
        phone.read()
        phone.send()
        val (result, state) = phone.sendAfterRestart()
        assertEquals(1, result.sent)
        assertEquals(0, result.waiting)
        assertEquals<HistoryGateState>(HistoryGateState.Ready, state)
        assertEquals(4, AccountHistoryQueue(phone.files).refusedCount(testLink))
    }

    @Test
    fun aMarkedDeleteStillLosesAgainstANewerEntry() = runTest {
        val phone = HistoryFixture()
        phone.deleteMovie("tt1")
        phone.queue.mark(testLink, phone.queue.waiting(testLink), WaitingMark.SEND_ALONE)
        phone.server.rows.getValue(HistoryKind.PROGRESS) += progressRow("tt1", phone.now + 1)
        phone.read()
        assertEquals(1, phone.send().dropped)
        assertEquals(0, phone.server.writeTries)
    }

    @Test
    fun theProfileIsTheOneOfTheEvent() = runTest {
        val phone = HistoryFixture()
        val other = testLink.copy(profileId = "profile-one", profileIndex = 1)
        phone.pushMovie("tt1")
        phone.gate.read(phone.server, other)
        assertEquals(0, phone.gate.send(phone.server, other, phone.queue).sent)
        assertEquals(0, phone.send().sent)
        assertEquals(1, phone.queue.count(testLink))
        assertEquals(0, phone.server.writeTries)
    }

    @Test
    fun theQueueWaitsInItsFileForTheSameAccount() = runTest {
        val phone = HistoryFixture()
        phone.pushMovie("tt1")
        phone.deleteMovie("tt2")
        val afterRestart = AccountHistoryQueue(phone.files)
        assertEquals(phone.queue.waiting(testLink), afterRestart.waiting(testLink))
        assertEquals(0, afterRestart.count(testLink.copy(accountId = "account-other")))
        afterRestart.discard(testLink)
        assertEquals(0, AccountHistoryQueue(phone.files).count(testLink))
    }

    @Test
    fun aDamagedQueueIsPutAsideAndSendsNothing() {
        val phone = HistoryFixture()
        phone.pushMovie("tt1")
        val path = phone.files.texts.keys.single()
        // A push that lost its value must not come back as a delete.
        val damaged = phone.files.texts.getValue(path).replace("\"value\":{", "\"other\":{")
        phone.files.texts[path] = damaged
        assertEquals(0, AccountHistoryQueue(phone.files).count(testLink))
        assertEquals(damaged, phone.files.texts["$path.damaged"])
        assertFailsWith<IllegalArgumentException> { phone.queue.waiting(testLink).single().copy(value = null) }
    }

    @Test
    fun manyChangesGoInBatchesWithTheDeletesFirst() = runTest {
        val phone = HistoryFixture()
        repeat(120) { phone.pushMovie("tt$it") }
        phone.deleteMovie("tt999")
        phone.read()
        assertEquals(121, phone.send().sent)
        assertEquals(listOf(1, 50, 50, 20), phone.server.writes.map { it.items.size })
        assertEquals(AccountWrite.DELETE_PROGRESS, phone.server.writes.first().function)
        assertNotNull(phone.gate.rows(HistoryKind.PROGRESS)).let { assertEquals(120, it.size) }
    }
}
