package com.nuvio.app.features.accounthistory

import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.watchprogress.StoredWatchProgressPayload
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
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

private class Crash : RuntimeException()

/** A phone that keeps its places in memory and writes them back, as the repositories do. */
private class SyncPhone(private val scope: CoroutineScope) : PhoneHistory, HistoryAccount {
    var now = TURNED_ON
    val server = FakeAccountServer { now }

    /** Who is signed in; null: nobody. */
    var session: FakeAccountServer? = server
    var sessionAsked = 0

    /** Until it is completed nobody learns who is signed in. */
    var sessionComes: CompletableDeferred<Unit>? = null
    var signedOut = false

    val files = FakeFiles().also { it.step = ::step }
    val storage = mutableMapOf<Pair<Int, HistoryKind>, String>()
    val marks = mutableMapOf<Int, String>()
    private val memory = mutableMapOf<Int, List<WatchProgressEntry>>()
    private val epochs = mutableMapOf<Int, Long>()
    var active = 1
        private set
    var ownSource = true

    private var steps = 0
    private var crashAt = 0
    private var afterwards = false
    var isDead = false
        private set

    lateinit var sync: AccountHistorySync
        private set

    init {
        storage[1 to HistoryKind.PROGRESS] = text(listOf(movie("tt1", 5L), onDemand))
        storage[2 to HistoryKind.PROGRESS] = text(listOf(movie("tt2", 5L)))
        start()
    }

    /** A new run of the app: only files and storage are left. */
    fun start() {
        crashAt = 0
        isDead = false
        memory.clear()
        epochs.clear()
        sync = AccountHistorySync(files, ::payloads, this, this, { active }, { now }, scope)
        load(active)
    }

    fun activate(id: Int) {
        active = id
        load(id)
    }

    fun crashAt(step: Int, afterwards: Boolean) {
        steps = 0
        crashAt = step
        this.afterwards = afterwards
    }

    private fun step(action: () -> Unit) {
        if (isDead) throw Crash()
        steps += 1
        val now = steps == crashAt
        if (!now || afterwards) action()
        if (now) {
            isDead = true
            throw Crash()
        }
    }

    private fun payloads(id: Int): HistoryPayloads = object : HistoryPayloads {
        override fun load(kind: HistoryKind): String? = storage[id to kind]
        override fun save(kind: HistoryKind, payload: String) = step { storage[id to kind] = payload }
        override fun loadMark(): String? = marks[id]
        override fun saveMark(mark: String) = step { marks[id] = mark }
        override fun removeMark() = step { marks.remove(id) }
        override fun flush(): Boolean = true
    }

    /** What the wipe does with the histories. */
    fun emptyStorage() = storage.keys.toList().forEach { storage[it] = text(emptyList()) }

    private fun text(entries: List<WatchProgressEntry>) =
        historyJson.encodeToString(StoredWatchProgressPayload(entries = entries))

    private fun stored(id: Int): List<WatchProgressEntry> =
        historyJson.decodeFromString<StoredWatchProgressPayload>(storage.getValue(id to HistoryKind.PROGRESS)).entries

    private fun load(id: Int) {
        epochs[id] = sync.epoch(id)
        memory[id] = stored(id)
    }

    private fun change(id: Int, entries: List<WatchProgressEntry>) {
        if (id == active) memory[id] = entries
        save(id, epochs[id] ?: sync.epoch(id), entries)
    }

    fun save(id: Int, epoch: Long, entries: List<WatchProgressEntry>): Boolean =
        sync.store(id, epoch) { step { storage[id to HistoryKind.PROGRESS] = text(entries) } }

    fun watch(
        title: String,
        id: Int = active,
        send: Boolean = true,
        positionMs: Long = 5_000L,
        mayLower: Boolean = false,
    ): Boolean {
        val entry = movie(title, now).copy(lastPositionMs = positionMs, durationMs = 7_200_000L)
        return play(entry, id, send, mayLower)
    }

    fun play(entry: WatchProgressEntry, id: Int = active, send: Boolean = true, mayLower: Boolean = false): Boolean {
        val isOn = sync.played(id, entry, mayLower, send)
        change(id, progressEntries(id).filterNot { it.parentMetaId == entry.parentMetaId } + entry)
        return isOn
    }

    /** What a clean-up does, and a tap inside its delete. */
    fun leave(title: String) {
        val (gone, others) = progressEntries(active).partition { it.parentMetaId == title }
        change(active, others)
        sync.progressLeft(active, gone)
    }

    fun titles(id: Int = active): Set<String> = stored(id).map { it.parentMetaId }.toSet()

    fun positionOf(title: String): Long = stored(active).single { it.parentMetaId == title }.lastPositionMs

    /** The titles that went up, each with the account profile's place. */
    fun sent(): List<Pair<Int, String>> = server.writes.filter { it.function == AccountWrite.PUSH_PROGRESS }.flatMap { write ->
        write.items.map { write.profileIndex to it.jsonObject.getValue("content_id").jsonPrimitive.content }
    }

    suspend fun turnOn(id: Int = active): Boolean = sync.turnOn(id, "account-one", "profile-two", 2)

    override fun finishWriting(phoneProfileId: Int) = Unit

    override fun loadAgain(phoneProfileId: Int) {
        if (phoneProfileId == active) load(phoneProfileId)
    }

    override fun show(phoneProfileId: Int, rows: (HistoryKind) -> List<HistoryRow>?) {
        if (phoneProfileId != active) return
        rows(HistoryKind.PROGRESS)?.let { change(active, progressToShow(progressEntries(active), it)) }
    }

    fun progressEntries(phoneProfileId: Int): List<WatchProgressEntry> =
        memory[phoneProfileId]?.takeIf { phoneProfileId == active } ?: stored(phoneProfileId)

    override fun usesOwnSource(): Boolean = ownSource
    override fun posterPattern(): String = ""

    override suspend fun server(): AccountHistoryServer? {
        sessionAsked += 1
        sessionComes?.await()
        return session
    }

    override suspend fun signOut() {
        signedOut = true
        session = null
    }

    companion object {
        const val ON_DEMAND = "livetv-ondemand:movie:list:7"
        val onDemand = movie(ON_DEMAND, 5L)
        val own = setOf("tt1", ON_DEMAND)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class AccountHistorySyncTest {
    private val own = SyncPhone.own
    private val onDemand = SyncPhone.ON_DEMAND

    private fun FakeAccountServer.has(vararg titles: String) {
        rows.getValue(HistoryKind.PROGRESS) += titles.map { progressRow(it, 100L) }
    }

    private fun saved(id: String) = LibraryItem(id = id, type = "movie", name = "Made up", savedAtEpochMs = TURNED_ON)

    @Test
    fun neverTurnedOnAsksNothingAndMovesNothing() = runTest {
        val phone = SyncPhone(this)
        val before = phone.storage.toMap()
        var changed = 0
        HistoryOccasion.entries.forEach { phone.sync.occasion(1, it) }
        assertFalse(phone.sync.played(1, movie("tt5", phone.now), mayLower = false, send = true))
        assertFalse(phone.sync.marked(1, listOf(mark("tt5", phone.now)), playback = null, send = true))
        assertFalse(phone.sync.saved(1, saved("tt5")))
        assertFalse(phone.sync.libraryRemoved(1, listOf(saved("tt5"))))
        assertFalse(phone.sync.progressLeft(1, listOf(movie("tt1", 5L))))
        assertFalse(phone.sync.marksLeft(1, listOf(mark("tt1", 5L))))
        phone.sync.delete(phone.sync.tap(), List(60) { HistoryKey.progress("tt$it") }) { changed += 1 }
        runCurrent()
        assertEquals(1, changed)
        assertNull(phone.sync.question.value)
        assertEquals(0, phone.sessionAsked)
        assertTrue(phone.server.reads.isEmpty())
        assertEquals(0, phone.server.writeTries)
        assertTrue(phone.files.texts.isEmpty())
        assertTrue(phone.marks.isEmpty())
        assertEquals(before, phone.storage.toMap())
        assertEquals(0L, phone.sync.epoch(1))
        assertTrue(phone.save(1, 0L, listOf(movie("tt6", 5L))))
        assertEquals(setOf("tt6"), phone.titles())
    }

    @Test
    fun turningOnShowsTheAccountAndTurningOffBringsThePhonesOwnBack() = runTest {
        val phone = SyncPhone(this)
        phone.server.has("tt100")
        assertTrue(phone.turnOn())
        assertEquals(setOf(onDemand, "tt100"), phone.titles())
        assertEquals(0, phone.server.writeTries)
        phone.start()
        assertEquals(setOf(onDemand, "tt100"), phone.titles())
        assertTrue(phone.sync.status(1).isOn)

        assertTrue(phone.sync.turnOff(1))
        assertEquals(own, phone.titles())
        assertNull(phone.sync.storedLink(1))
        phone.server.reads.clear()
        phone.sync.occasion(1, HistoryOccasion.NORMAL)
        assertTrue(phone.server.reads.isEmpty())
        phone.start()
        assertEquals(own, phone.titles())
        assertFalse(phone.sync.status(1).isOn)
    }

    @Test
    fun aCrashBetweenAnyTwoStepsLosesNothing() = runTest {
        listOf(false, true).forEach { afterwards ->
            listOf(false, true).forEach { turningOff ->
                var step = 1
                while (true) {
                    val phone = SyncPhone(this)
                    phone.server.has("tt100")
                    if (turningOff) assertTrue(phone.turnOn())
                    phone.crashAt(step, afterwards)
                    try {
                        if (turningOff) phone.sync.turnOff(1) else phone.turnOn()
                    } catch (_: Crash) {
                    }
                    val crashed = phone.isDead
                    phone.start()
                    val where = "off $turningOff, step $step, afterwards $afterwards"
                    if (phone.sync.status(1).isOn) {
                        assertEquals(setOf(onDemand), phone.titles() - "tt100", where)
                        assertTrue(phone.sync.turnOff(1), where)
                    }
                    assertEquals(own, phone.titles(), where)
                    assertFalse(phone.sync.status(1).isUnfinished, where)
                    phone.start()
                    assertEquals(own, phone.titles(), where)
                    if (!crashed) break
                    step += 1
                }
                assertTrue(step > 4, "only $step steps")
            }
        }
    }

    @Test
    fun anAccountThatIsSuddenlyEmptyTakesNothingOffThePhone() = runTest {
        val phone = SyncPhone(this)
        phone.server.has("tt100")
        phone.turnOn()
        phone.server.rows.values.forEach { it.clear() }
        phone.start()
        phone.now += 1_000L
        phone.watch("tt5")
        runCurrent()
        assertEquals<HistoryGateState>(HistoryGateState.ReadOnly(ReadOnlyReason.NOT_READ), phone.sync.status(1).gate)
        assertEquals(setOf(onDemand, "tt100", "tt5"), phone.titles())
        assertEquals(0, phone.server.writeTries)

        // The viewer did empty the account: off and on again.
        assertTrue(phone.sync.turnOff(1))
        phone.now += 1_000L
        assertTrue(phone.turnOn())
        assertEquals<HistoryGateState>(HistoryGateState.Ready, phone.sync.status(1).gate)
        assertEquals(setOf(onDemand), phone.titles())
    }

    @Test
    fun aFullPhoneStaysOff() = runTest {
        val phone = SyncPhone(this)
        phone.files.writable = false
        assertFalse(phone.turnOn())
        assertEquals(own, phone.titles())
        assertTrue(phone.server.reads.isEmpty())
    }

    @Test
    fun aSaveFromBeforeTheExchangeIsDropped() = runTest {
        val phone = SyncPhone(this)
        val before = phone.sync.epoch(1)
        phone.turnOn()
        assertFalse(phone.save(1, before, listOf(movie("tt1", 5L))))
        assertEquals(setOf(onDemand), phone.titles())
        val during = phone.sync.epoch(1)
        phone.sync.turnOff(1)
        assertFalse(phone.save(1, during, emptyList()))
        assertEquals(own, phone.titles())
    }

    @Test
    fun anotherAccountTurnsItOffAndKeepsWhatWaits() = runTest {
        val phone = SyncPhone(this)
        phone.turnOn()
        phone.server.writeError = IllegalStateException("made up")
        phone.now += 1_000L
        phone.watch("tt5")
        runCurrent()
        assertEquals(1, phone.sync.status(1).waiting)

        val other = FakeAccountServer { phone.now }.also { it.accountId = "account-two" }
        phone.session = other
        phone.sync.occasion(1, HistoryOccasion.NORMAL)
        phone.start()
        val status = phone.sync.status(1)
        assertFalse(status.isOn)
        assertEquals(HistoryStop.OTHER_ACCOUNT, status.stopped)
        assertEquals(1, status.waiting)
        assertEquals(own, phone.titles())
        assertTrue(other.reads.isEmpty())
        assertEquals(0, other.writeTries)
        assertFalse(phone.watch("tt6"))

        // The old account again: only what was watched with it goes up.
        phone.session = phone.server
        phone.server.writeError = null
        phone.now += 1_000L
        assertTrue(phone.turnOn())
        assertEquals(listOf(2 to "tt5"), phone.sent())
        assertNull(phone.sync.status(1).stopped)
    }

    /** With a change that waits, and a file that can't be read, so that the history can't come back. */
    private suspend fun phoneThatCannotTurnOff(scope: CoroutineScope): Pair<SyncPhone, String> {
        val phone = SyncPhone(scope)
        phone.turnOn()
        phone.now += 1_000L
        phone.watch("tt5", send = false)
        val path = phone.files.texts.keys.single { it.endsWith("earlier.json") }
        val text = phone.files.texts.getValue(path)
        phone.files.texts[path] = "{damaged"
        assertFalse(phone.sync.turnOff(1))
        return phone to text
    }

    @Test
    fun aTurningOffThatFailsStaysLinkedAndSilentUntilTheHistoryIsBack() = runTest {
        listOf(false, true).forEach { byRestart ->
            val (phone, text) = phoneThatCannotTurnOff(this)
            repeat(2) {
                val status = phone.sync.status(1)
                assertFalse(status.isOn)
                assertTrue(status.isUnfinished)
                assertEquals(HistoryStop.TURNING_OFF, status.stopped)
                assertEquals(1, status.waiting)
                phone.server.reads.clear()
                phone.now += 200_000L
                HistoryOccasion.entries.forEach { phone.sync.occasion(1, it) }
                assertFalse(phone.sync.played(1, movie("tt6", phone.now), mayLower = false, send = true))
                runCurrent()
                assertTrue(phone.server.reads.isEmpty())
                assertEquals(0, phone.server.writeTries)
                assertFalse(phone.turnOn())
                assertFalse(phone.sync.turnOff(1))
                phone.start()
            }

            val path = phone.files.texts.keys.single { it.endsWith("earlier.json") }
            phone.files.texts[path] = text
            if (byRestart) phone.start() else assertTrue(phone.sync.turnOff(1))
            val status = phone.sync.status(1)
            assertNull(status.stopped)
            assertFalse(status.isUnfinished)
            assertNull(phone.sync.storedLink(1))
            assertEquals(own, phone.titles())
            // What waited is gone too, also for the same account profile.
            phone.now += 1_000L
            assertTrue(phone.turnOn())
            assertEquals(0, phone.sync.status(1).waiting)
            assertTrue(phone.sent().isEmpty())
        }
    }

    @Test
    fun aCrashWithTheHistoryBackAndTheLinkStillThereEndsInOff() = runTest {
        val phone = SyncPhone(this)
        phone.turnOn()
        val link = phone.files.texts.keys.single { it.startsWith("$LINKS_FOLDER/") }
        // The steps before the link is removed: its mark, two marks and one text of the history, what waits.
        phone.crashAt(6, afterwards = false)
        assertFailsWith<Crash> { phone.sync.turnOff(1) }
        assertTrue(link in phone.files.texts)
        assertEquals("PHONE", phone.marks[1])
        phone.server.reads.clear()
        phone.start()
        assertFalse(link in phone.files.texts)
        assertEquals(own, phone.titles())
        assertFalse(phone.sync.status(1).isOn)
        assertNull(phone.sync.status(1).stopped)
        phone.sync.occasion(1, HistoryOccasion.NORMAL)
        assertTrue(phone.server.reads.isEmpty())
    }

    @Test
    fun aTurningOffThatCannotBeSavedLeavesTheSyncOn() = runTest {
        val phone = SyncPhone(this)
        phone.server.has("tt100")
        phone.turnOn()
        phone.files.writable = false
        assertFalse(phone.sync.turnOff(1))
        assertTrue(phone.sync.status(1).isOn)
        assertEquals(setOf(onDemand, "tt100"), phone.titles())
        assertFalse(phone.sync.signOut())
        assertFalse(phone.signedOut)
        phone.files.writable = true
        assertTrue(phone.sync.turnOff(1))
        assertEquals(own, phone.titles())
    }

    @Test
    fun signingOutWorksWhileAHistoryIsStillToComeBack() = runTest {
        val (phone, _) = phoneThatCannotTurnOff(this)
        assertTrue(phone.sync.signOut())
        assertTrue(phone.signedOut)
        assertEquals(HistoryStop.TURNING_OFF, phone.sync.status(1).stopped)
    }

    @Test
    fun aProfileThatIsGoneOrReplacedTurnsItOff() = runTest {
        listOf(
            """[{"id":"profile-one","profile_index":1}]""",
            """[{"id":"profile-one","profile_index":1},{"id":"profile-new","profile_index":2}]""",
        ).forEach { profiles ->
            val phone = SyncPhone(this)
            phone.turnOn()
            phone.server.profiles = profiles
            phone.start()
            phone.now += 1_000L
            phone.watch("tt5")
            runCurrent()
            assertEquals(HistoryStop.PROFILE_CHANGED, phone.sync.status(1).stopped)
            assertEquals(1, phone.sync.status(1).waiting)
            assertEquals(0, phone.server.writeTries)
            assertEquals(own, phone.titles())
        }
    }

    @Test
    fun anEarlierHistoryThatCannotBeReadTurnsItOffAndSaysSo() = runTest {
        val phone = SyncPhone(this)
        phone.turnOn()
        phone.marks[1] = "damaged"
        repeat(2) {
            phone.start()
            val status = phone.sync.status(1)
            assertFalse(status.isOn)
            assertTrue(status.isUnfinished)
            assertEquals(HistoryStop.HISTORY_UNFINISHED, status.stopped)
        }
    }

    @Test
    fun aLinkThatIsOnWithoutAHistorySetAsideTurnsItOffAndWritesNoFile() = runTest {
        listOf("PHONE", null).forEach { mark ->
            val phone = SyncPhone(this)
            phone.turnOn()
            val link = phone.files.texts.entries.single { it.key.startsWith("$LINKS_FOLDER/") }.toPair()
            assertTrue(phone.sync.turnOff(1))
            val path = phone.files.texts.keys.single { it.endsWith("earlier.json") }
            val file = phone.files.texts.getValue(path)
            // Something new since, so that another file would be a different one.
            phone.watch("tt7")
            phone.files.texts += link
            if (mark == null) phone.marks.clear() else phone.marks[1] = mark
            repeat(2) {
                phone.start()
                val status = phone.sync.status(1)
                assertFalse(status.isOn)
                assertEquals(HistoryStop.HISTORY_UNFINISHED, status.stopped)
                // The history is there, so the page doesn't say that it is still to come back.
                assertFalse(status.isUnfinished)
                assertEquals(own + "tt7", phone.titles())
                assertEquals(file, phone.files.texts[path])
            }
            phone.now += 1_000L
            assertTrue(phone.turnOn())
            assertEquals(setOf(onDemand), phone.titles())
            assertTrue(phone.sync.turnOff(1))
            assertEquals(own + "tt7", phone.titles())
            assertNull(phone.sync.status(1).stopped)
        }
    }

    @Test
    fun twoPhoneProfilesHaveTheirOwnAccountProfiles() = runTest {
        val phone = SyncPhone(this)
        assertTrue(phone.turnOn())
        phone.activate(2)
        assertTrue(phone.sync.isTaken(2, "account-one", "profile-two"))
        assertFalse(phone.turnOn())
        assertEquals(setOf("tt2"), phone.titles())
        assertTrue(phone.sync.turnOn(2, "account-one", "profile-one", 1))
        phone.now += 1_000L
        phone.watch("tt5")
        runCurrent()
        phone.activate(1)
        phone.watch("tt6")
        runCurrent()
        assertEquals(listOf(1 to "tt5", 2 to "tt6"), phone.sent())
        phone.sync.turnOff(1)
        assertEquals(own, phone.titles(1))
        assertTrue(phone.sync.status(2).isOn)
        assertEquals(setOf("tt5"), phone.titles(2))
    }

    @Test
    fun anEventBelongsToTheProfileItHappenedIn() = runTest {
        val phone = SyncPhone(this)
        phone.turnOn()
        phone.activate(2)
        phone.now += 1_000L
        assertTrue(phone.watch("tt5", id = 1))
        assertFalse(phone.watch("tt6", id = 2))
        runCurrent()
        assertEquals(listOf(2 to "tt5"), phone.sent())
        assertEquals(setOf("tt2", "tt6"), phone.titles(2))
        assertEquals(setOf(onDemand, "tt5"), phone.titles(1))
    }

    @Test
    fun whatHappensOfflineGoesUpLater() = runTest {
        val phone = SyncPhone(this)
        phone.server.has("tt100")
        phone.turnOn()
        phone.server.beforeRead = { throw IllegalStateException("made up") }
        phone.start()
        phone.now += 1_000L
        phone.watch("tt5")
        runCurrent()
        assertEquals(1, phone.sync.status(1).waiting)
        assertEquals(setOf(onDemand, "tt100", "tt5"), phone.titles())
        phone.server.beforeRead = {}
        phone.now += 120_001L
        phone.sync.occasion(1, HistoryOccasion.NORMAL)
        assertEquals(listOf(2 to "tt5"), phone.sent())
        assertEquals(0, phone.sync.status(1).waiting)
        assertEquals(setOf(onDemand, "tt100", "tt5"), phone.titles())
    }

    @Test
    fun aPlaceSavedWhilePlayingWaitsForTheNextEvent() = runTest {
        val phone = SyncPhone(this)
        phone.turnOn()
        phone.now += 1_000L
        phone.watch("tt5", send = false)
        runCurrent()
        assertEquals(0, phone.server.writeTries)
        phone.start()
        phone.sync.occasion(1, HistoryOccasion.NORMAL)
        assertEquals(listOf(2 to "tt5"), phone.sent())
    }

    private fun placeRow(positionMs: Long, time: Long = 100L) =
        progressRow("tt100", time).replace("\"position\":5000", "\"position\":$positionMs")

    @Test
    fun aPlaceFarBeforeTheAccountsIsHeldBackUntilItIsReleased() = runTest {
        val phone = SyncPhone(this)
        phone.server.rows.getValue(HistoryKind.PROGRESS) += placeRow(3_600_000L)
        phone.turnOn()
        phone.now += 1_000L
        // The resume failed. While it plays, and at the end of a playback that was not released.
        phone.watch("tt100", positionMs = 60_000L, send = false)
        assertEquals(0, phone.sync.status(1).waiting)
        assertEquals(60_000L, phone.positionOf("tt100"))
        phone.watch("tt100", positionMs = 90_000L)
        advanceTimeBy(1_001L)
        assertEquals(0, phone.server.writeTries)
        assertEquals(0, phone.sync.status(1).waiting)
        assertEquals(3_600_000L, phone.positionOf("tt100"))

        // Five minutes less is no more than a look back.
        phone.now += 1_000L
        phone.watch("tt100", positionMs = 3_300_000L)
        runCurrent()
        assertEquals(1, phone.server.writeTries)
        phone.now += 1_000L
        phone.watch("tt100", positionMs = 120_000L, mayLower = true)
        runCurrent()
        assertEquals(2, phone.server.writeTries)
        assertEquals(120_000L, phone.positionOf("tt100"))
    }

    @Test
    fun aPlaceSavedOfflineIsJudgedAgainstWhatIsReadLater() = runTest {
        listOf(false, true).forEach { mayLower ->
            val phone = SyncPhone(this)
            phone.turnOn()
            phone.start()
            phone.session = null
            phone.now += 1_000L
            phone.watch("tt100", positionMs = 60_000L, mayLower = mayLower)
            runCurrent()
            assertEquals(1, phone.sync.status(1).waiting)
            phone.server.rows.getValue(HistoryKind.PROGRESS) += placeRow(3_600_000L)
            phone.session = phone.server
            phone.sync.occasion(1, HistoryOccasion.NORMAL)
            assertEquals(if (mayLower) 1 else 0, phone.server.writeTries)
            assertEquals(0, phone.sync.status(1).waiting)
            assertEquals(if (mayLower) 60_000L else 3_600_000L, phone.positionOf("tt100"))
        }
    }

    @Test
    fun aPlaceUnderAnOlderKeyOfTheAccountHoldsALowOneBackToo() = runTest {
        val phone = SyncPhone(this)
        phone.turnOn()
        phone.start()
        phone.session = null
        phone.now += 1_000L
        phone.watch("tt100", positionMs = 60_000L)
        // The account has never had this key, so the delete goes up as before.
        phone.sync.delete(phone.sync.tap(), listOf(HistoryKey.progress("tt101"))) {}
        runCurrent()
        assertEquals(2, phone.sync.status(1).waiting)
        phone.server.rows.getValue(HistoryKind.PROGRESS) +=
            placeRow(3_600_000L).replace("\"progress_key\":\"tt100\"", "\"progress_key\":\"tt100:older\"")
        phone.session = phone.server
        phone.sync.occasion(1, HistoryOccasion.NORMAL)
        assertEquals(listOf(AccountWrite.DELETE_PROGRESS), phone.server.writes.map { it.function })
        assertEquals(0, phone.sync.status(1).waiting)
        assertEquals(3_600_000L, phone.positionOf("tt100"))
    }

    @Test
    fun aHeldPlaceDoesNotTakeThePlaceOfAGoodOneThatWaits() = runTest {
        val phone = SyncPhone(this)
        phone.turnOn()
        phone.start()
        phone.session = null
        phone.now += 1_000L
        phone.watch("tt100", positionMs = 3_600_000L)
        phone.now += 1_000L
        phone.watch("tt100", positionMs = 60_000L)
        phone.session = phone.server
        phone.sync.occasion(1, HistoryOccasion.NORMAL)
        assertEquals(1, phone.server.writeTries)
        assertEquals(3_600_000L, phone.positionOf("tt100"))
    }

    @Test
    fun aLostSessionKeepsTheLinkAndWhatWaits() = runTest {
        val phone = SyncPhone(this)
        phone.turnOn()
        val link = phone.sync.linkWhenOn(1)
        phone.session = null
        phone.now += 1_000L
        phone.sync.occasion(1, HistoryOccasion.NORMAL)
        phone.watch("tt5")
        runCurrent()
        assertTrue(phone.sync.status(1).isOn)
        assertEquals(1, phone.sync.status(1).waiting)
        assertEquals(0, phone.server.writeTries)
        phone.session = phone.server
        phone.sync.occasion(1, HistoryOccasion.NORMAL)
        assertEquals(listOf(2 to "tt5"), phone.sent())
        assertEquals(link, phone.sync.linkWhenOn(1))
    }

    @Test
    fun signingOutBringsEveryHistoryBackFirst() = runTest {
        val phone = SyncPhone(this)
        phone.turnOn()
        phone.start()
        assertTrue(phone.sync.signOut())
        assertTrue(phone.signedOut)
        assertEquals(own, phone.titles())
        assertNull(phone.sync.storedLink(1))
    }

    @Test
    fun signingOutCountsTheProfilesThatAreOn() = runTest {
        val phone = SyncPhone(this)
        assertTrue(phone.sync.turnedOn().isEmpty())
        phone.turnOn()
        phone.sync.turnOn(2, "account-one", "profile-one", 1)
        assertEquals(listOf(1, 2), phone.sync.turnedOn())
        phone.sync.turnOff(1)
        assertEquals(listOf(2), phone.sync.turnedOn())
    }

    @Test
    fun emptyingThePhoneTakesAStoppedLinkToo() = runTest {
        listOf(false, true).forEach { forGood ->
            val phone = SyncPhone(this)
            phone.turnOn()
            phone.now += 1_000L
            phone.watch("tt5", send = false)
            phone.session = FakeAccountServer { phone.now }.also { it.accountId = "account-two" }
            phone.sync.occasion(1, HistoryOccasion.NORMAL)
            assertEquals(HistoryStop.OTHER_ACCOUNT, phone.sync.status(1).stopped)
            assertTrue(phone.sync.turnedOn().isEmpty())
            assertEquals(listOf(1), phone.sync.linked())
            assertEquals(1, phone.sync.linked().sumOf { phone.sync.status(it).waiting })

            assertTrue(if (forGood) phone.sync.leaveForGood {} else phone.sync.signOut())
            assertTrue(phone.signedOut)
            assertEquals(own, phone.titles())
            phone.start()
            // A normal sign-out leaves the other account's changes to wait for it.
            assertEquals(if (forGood) emptyList<Int>() else listOf(1), phone.sync.linked())
            assertEquals(if (forGood) 0 else 1, phone.sync.status(1).waiting)
        }
    }

    @Test
    fun aPhoneIsNotEmptiedWhileAHistoryIsStillToComeBack() = runTest {
        val (phone, _) = phoneThatCannotTurnOff(this)
        assertFalse(phone.sync.leaveForGood {})
        assertFalse(phone.signedOut)
        assertEquals(1, phone.sync.status(1).waiting)
    }

    @Test
    fun aHistoryWithoutAReadableLinkKeepsThePhoneFromBeingEmptied() = runTest {
        val phone = SyncPhone(this)
        phone.turnOn()
        val earlier = phone.files.texts.keys.single { it.endsWith("earlier.json") }
        val text = phone.files.texts.getValue(earlier)
        phone.files.texts[earlier] = "{damaged"
        phone.files.texts[phone.files.texts.keys.single { it.startsWith("$LINKS_FOLDER/") }] = "{damaged"
        // Known only from its mark and its folder; the profile in use is another one.
        phone.activate(2)
        phone.start()
        assertTrue(phone.sync.linked().isEmpty())
        val before = phone.files.texts.toMap()
        assertFalse(phone.sync.leaveForGood {})
        phone.sync.phoneEmptied()
        assertEquals(before, phone.files.texts.toMap())
        assertEquals("SET_ASIDE", phone.marks[1])
        assertFalse(phone.signedOut)

        // It can be read again: that is enough, without another start.
        phone.files.texts[earlier] = text
        assertTrue(phone.sync.leaveForGood {})
        assertEquals(own, phone.titles(1))
        // No link was there, so the session isn't the sync's to end.
        assertFalse(phone.signedOut)
        phone.emptyStorage()
        phone.sync.phoneEmptied()
        assertTrue(phone.files.texts.isEmpty())
        assertTrue(phone.marks.isEmpty())
    }

    @Test
    fun aMarkThatCannotBeReadKeepsThePhoneFromBeingEmptied() = runTest {
        val phone = SyncPhone(this)
        phone.marks[5] = "damaged"
        assertFalse(phone.sync.leaveForGood {})
        phone.marks.clear()
        assertTrue(phone.sync.leaveForGood {})
        assertEquals(0, phone.sessionAsked)
        assertFalse(phone.signedOut)
    }

    @Test
    fun aLinkDamagedWhileTheSyncRunsIsStillTurnedOff() = runTest {
        val phone = SyncPhone(this)
        phone.turnOn()
        phone.files.texts[phone.files.texts.keys.single { it.startsWith("$LINKS_FOLDER/") }] = "{damaged"
        assertEquals(listOf(1), phone.sync.linked())
        assertTrue(phone.sync.leaveForGood {})
        assertTrue(phone.signedOut)
        assertEquals(own, phone.titles())
    }

    @Test
    fun aKillWhileThePhoneIsEmptiedBringsNoHistoryBack() = runTest {
        listOf(false, true).forEach { afterwards ->
            var step = 1
            while (true) {
                val phone = SyncPhone(this)
                phone.server.has("tt100")
                phone.turnOn()
                // So that there is a file of the hidden entries too.
                phone.leave("tt100")
                assertTrue(phone.sync.leaveForGood {})
                phone.emptyStorage()
                phone.crashAt(step, afterwards)
                try {
                    phone.sync.phoneEmptied()
                } catch (_: Crash) {
                }
                val crashed = phone.isDead
                val where = "step $step, afterwards $afterwards"
                repeat(2) {
                    phone.start()
                    assertTrue(phone.titles().isEmpty(), where)
                    assertFalse(phone.sync.status(1).isOn, where)
                    assertFalse(phone.sync.status(1).isUnfinished, where)
                }
                if (!crashed) {
                    assertTrue(phone.files.texts.isEmpty())
                    assertTrue(phone.marks.isEmpty())
                    break
                }
                step += 1
            }
            assertTrue(step > 5, "only $step steps")
        }
    }

    @Test
    fun aSyncStillBeingTurnedOnIsTurnedOffBeforeThePhoneIsEmptied() = runTest {
        val phone = SyncPhone(this)
        val sessionComes = CompletableDeferred<Unit>()
        phone.sessionComes = sessionComes
        val turningOn = async { phone.turnOn() }
        runCurrent()
        val leaving = async {
            phone.sync.leaveForGood {
                assertTrue(phone.sync.linked().isEmpty())
                phone.emptyStorage()
                phone.sync.phoneEmptied()
            }
        }
        runCurrent()
        assertFalse(leaving.isCompleted)
        sessionComes.complete(Unit)
        assertTrue(turningOn.await())
        assertTrue(leaving.await())
        assertTrue(phone.titles().isEmpty())
        assertTrue(phone.files.texts.isEmpty())
        assertTrue(phone.marks.isEmpty())
    }

    @Test
    fun noSyncIsTurnedOnWhileThePhoneIsEmptied() = runTest {
        val phone = SyncPhone(this)
        assertTrue(phone.sync.leaveForGood { assertFalse(phone.turnOn()) })
        assertNull(phone.sync.storedLink(1))
        assertEquals(own, phone.titles())
        // The server refused, or nothing could be emptied: afterwards it can be turned on again.
        assertFailsWith<Crash> { phone.sync.leaveForGood { throw Crash() } }
        assertTrue(phone.turnOn())
        val (stuck, _) = phoneThatCannotTurnOff(this)
        var isEmptied = false
        assertFalse(stuck.sync.leaveForGood { isEmptied = true })
        assertFalse(isEmptied)
    }

    @Test
    fun aRunGoesOnAfterThePhoneWasEmptied() = runTest {
        val phone = SyncPhone(this)
        phone.turnOn()
        assertTrue(phone.sync.leaveForGood {})
        val epoch = phone.sync.epoch(1)
        phone.emptyStorage()
        phone.sync.phoneEmptied()
        // A repository that loaded just before still saves.
        assertEquals(epoch, phone.sync.epoch(1))
        assertTrue(phone.save(1, epoch, listOf(movie("tt6", 5L))))
        phone.session = phone.server
        phone.now += 1_000L
        assertTrue(phone.turnOn())
        assertTrue(phone.titles().isEmpty())
        assertTrue(phone.sync.turnOff(1))
        assertEquals(setOf("tt6"), phone.titles())
    }

    @Test
    fun aSyncThatIsOnKeepsItsFilesWhoeverEmptiesThePhone() = runTest {
        val phone = SyncPhone(this)
        phone.turnOn()
        val before = phone.files.texts.toMap()
        phone.sync.phoneEmptied()
        assertEquals(before, phone.files.texts.toMap())
        assertTrue(phone.sync.status(1).isOn)
        assertTrue(phone.sync.turnOff(1))
        assertEquals(own, phone.titles())
    }

    @Test
    fun removingACardLeavesOneDeleteWaitingForEachOfItsPlaces() = runTest {
        val phone = SyncPhone(this)
        phone.turnOn()
        val link = checkNotNull(phone.sync.linkWhenOn(1))
        phone.session = null
        phone.now += 1_000L
        phone.watch("tt100", send = false)
        phone.watch("tt101", send = false)
        val keys = placesOfCard("tt100", listOf("tt101"), phone.progressEntries(1))
        phone.sync.delete(phone.sync.tap(), keys) { listOf("tt100", "tt101").forEach(phone::leave) }
        runCurrent()
        val waiting = AccountHistoryQueue(phone.files).waiting(link).associate { it.key.id to it.action }
        // The twin is alike by name only: its place still goes up, and it is hidden here.
        assertEquals(mapOf("tt100" to WaitingAction.DELETE, "tt101" to WaitingAction.PUSH), waiting)
        assertEquals(setOf(onDemand), phone.titles())
    }

    @Test
    fun sendingFirstSaysWhetherAnythingStillWaits() = runTest {
        val phone = SyncPhone(this)
        phone.turnOn()
        phone.now += 1_000L
        phone.watch("tt5", send = false)
        phone.session = null
        assertFalse(phone.sync.sendFirst(1))
        assertTrue(phone.sync.status(1).isOn)
        assertEquals(1, phone.sync.status(1).waiting)
        phone.session = phone.server
        assertTrue(phone.sync.sendFirst(1))
        assertEquals(listOf(2 to "tt5"), phone.sent())
    }

    @Test
    fun aNewRefusalIsNotTakenForSent() = runTest {
        val phone = SyncPhone(this)
        phone.turnOn()
        phone.now += 1_000L
        phone.watch("bad1", send = false)
        phone.server.badIds += "bad1"
        // Refused as a group first; after the next start by itself, and then nothing waits any more.
        assertFalse(phone.sync.sendFirst(1))
        phone.start()
        assertFalse(phone.sync.sendFirst(1))
        assertEquals(0, phone.sync.status(1).waiting)
        assertEquals(1, phone.sync.status(1).refused)
        // Now the viewer has seen it.
        assertTrue(phone.sync.sendFirst(1))
    }

    @Test
    fun whatWaitsAndWhatWasRefusedAreDiscardedApart() = runTest {
        val phone = SyncPhone(this)
        phone.turnOn()
        phone.now += 1_000L
        phone.watch("bad1", send = false)
        phone.server.badIds += "bad1"
        phone.sync.sendFirst(1)
        phone.start()
        phone.sync.sendFirst(1)
        phone.session = null
        phone.watch("tt5", send = false)
        phone.sync.discardWaiting(1)
        runCurrent()
        assertEquals(0, phone.sync.status(1).waiting)
        assertEquals(1, phone.sync.status(1).refused)
        phone.watch("tt6", send = false)
        phone.sync.discardRefused(1)
        runCurrent()
        assertEquals(1, phone.sync.status(1).waiting)
        assertEquals(0, phone.sync.status(1).refused)
        assertTrue(phone.sent().isEmpty())
    }

    @Test
    fun whatWasDiscardedLeavesThePhoneToo() = runTest {
        val phone = SyncPhone(this)
        phone.server.has("tt100")
        phone.turnOn()
        phone.now += 1_000L
        phone.watch("tt5", send = false)
        phone.sync.discardWaiting(1)
        runCurrent()
        assertEquals(setOf(onDemand, "tt100"), phone.titles())
        assertEquals(0, phone.server.writeTries)
    }

    @Test
    fun theStatusIsGivenOnOnlyWhenItChanges() = runTest {
        val phone = SyncPhone(this)
        val seen = mutableListOf<AccountHistoryStatus>()
        val watching = launch { seen += phone.sync.statusUpdates(1).take(2).toList() }
        advanceTimeBy(10_000L)
        assertTrue(seen.isEmpty())
        phone.turnOn()
        advanceTimeBy(1_001L)
        assertEquals(listOf(false, true), seen.map { it.isOn })
        assertTrue(watching.isCompleted)
    }

    @Test
    fun nothingIsReadAgainWithinTwoMinutes() = runTest {
        val phone = SyncPhone(this)
        phone.turnOn()
        phone.server.reads.clear()
        phone.now += 120_000L
        HistoryOccasion.entries.forEach { phone.sync.occasion(1, it) }
        assertTrue(phone.server.reads.isEmpty())
        phone.now += 1L
        phone.sync.occasion(1, HistoryOccasion.EVENT)
        assertEquals(
            listOf(AccountRead.PROGRESS_CHANGES, AccountRead.WATCHED_CHANGES, AccountRead.LIBRARY_CHANGES),
            phone.server.reads,
        )
    }

    @Test
    fun afterADayEverythingIsReadAgainAndNothingIsSentBefore() = runTest {
        val phone = SyncPhone(this)
        phone.server.has("tt100")
        phone.turnOn()
        phone.now += 24 * 60 * 60_000L
        phone.server.reads.clear()
        phone.sync.occasion(1, HistoryOccasion.NORMAL)
        assertFalse(AccountRead.PROGRESS in phone.server.reads)

        // The changes read just now don't make the complete read any younger.
        phone.now += 121_000L
        phone.watch("tt5", send = false)
        phone.server.reads.clear()
        phone.server.instead[AccountRead.WATCHED] = { throw AccountServerError(503) }
        phone.sync.occasion(1, HistoryOccasion.NORMAL)
        assertTrue(AccountRead.PROFILES in phone.server.reads)
        assertEquals<HistoryGateState>(HistoryGateState.ReadOnly(ReadOnlyReason.NOT_READ), phone.sync.status(1).gate)
        assertEquals(0, phone.server.writeTries)
        assertEquals(setOf(onDemand, "tt100", "tt5"), phone.titles())

        phone.server.instead.clear()
        phone.now += 121_000L
        phone.sync.occasion(1, HistoryOccasion.NORMAL)
        assertEquals(listOf(2 to "tt5"), phone.sent())

        // Another profile has its place meanwhile: no write reaches it.
        phone.server.profiles = """[{"id":"profile-new","profile_index":2}]"""
        phone.now += 24 * 60 * 60_000L + 1L
        phone.watch("tt6", send = false)
        phone.sync.occasion(1, HistoryOccasion.NORMAL)
        assertEquals(HistoryStop.PROFILE_CHANGED, phone.sync.status(1).stopped)
        assertEquals(1, phone.server.writeTries)
    }

    @Test
    fun aFailedReadIsTriedAgainAfterTwoMinutesOrAtOnceForTheViewer() = runTest {
        val phone = SyncPhone(this)
        phone.turnOn()
        phone.start()
        phone.server.beforeRead = { throw IllegalStateException("made up") }
        phone.sync.occasion(1, HistoryOccasion.EVENT)
        phone.server.beforeRead = {}
        phone.server.reads.clear()
        phone.now += 120_000L
        phone.sync.occasion(1, HistoryOccasion.EVENT)
        phone.sync.occasion(1, HistoryOccasion.NORMAL)
        assertTrue(phone.server.reads.isEmpty())
        phone.now += 1L
        phone.sync.occasion(1, HistoryOccasion.NORMAL)
        assertTrue(AccountRead.PROGRESS in phone.server.reads)
        assertEquals<HistoryGateState>(HistoryGateState.Ready, phone.sync.status(1).gate)

        phone.start()
        phone.server.beforeRead = { throw IllegalStateException("made up") }
        phone.sync.occasion(1, HistoryOccasion.NORMAL)
        phone.server.beforeRead = {}
        phone.sync.occasion(1, HistoryOccasion.VIEWER)
        assertEquals<HistoryGateState>(HistoryGateState.Ready, phone.sync.status(1).gate)
    }

    @Test
    fun aFailedReadEndsInAnotherWithoutTheViewer() = runTest {
        val phone = SyncPhone(this)
        phone.turnOn()
        phone.start()
        phone.server.beforeRead = { throw IllegalStateException("made up") }
        val inFront = MutableStateFlow(true)
        backgroundScope.launch { phone.sync.keepUpToDate(1, inFront, MutableStateFlow(true)) }
        runCurrent()
        phone.server.beforeRead = {}
        phone.server.reads.clear()
        // Control Center: gone and back at once.
        phone.now += 5_000L
        inFront.value = false
        runCurrent()
        inFront.value = true
        runCurrent()
        assertTrue(phone.server.reads.isEmpty())

        phone.now += OCCASION_EVERY_MS
        advanceTimeBy(OCCASION_EVERY_MS)
        runCurrent()
        assertEquals<HistoryGateState>(HistoryGateState.Ready, phone.sync.status(1).gate)
    }

    @Test
    fun aSessionAfterALostOneReadsAtOnceAlsoAfterAFailedRead() = runTest {
        val phone = SyncPhone(this)
        phone.turnOn()
        phone.start()
        phone.server.beforeRead = { throw AccountServerError(401) }
        phone.sync.occasion(1, HistoryOccasion.NORMAL)
        phone.server.beforeRead = {}
        phone.sync.sessionLost()
        phone.sync.occasion(1, HistoryOccasion.NORMAL)
        assertEquals<HistoryGateState>(HistoryGateState.Ready, phone.sync.status(1).gate)
    }

    @Test
    fun aRefusalIsNotRetriedByEvents() = runTest {
        val refused = SyncPhone(this)
        refused.turnOn()
        refused.server.writeError = AccountServerError(403)
        refused.now += 1_000L
        refused.watch("tt5")
        runCurrent()
        assertEquals<HistoryGateState>(HistoryGateState.ReadOnly(ReadOnlyReason.WRITE_REFUSED), refused.sync.status(1).gate)

        val signedOut = SyncPhone(this)
        signedOut.turnOn()
        signedOut.server.beforeRead = { throw AccountServerError(401) }
        signedOut.now += 121_000L
        signedOut.sync.occasion(1, HistoryOccasion.NORMAL)
        signedOut.server.beforeRead = {}
        assertEquals<HistoryGateState>(HistoryGateState.ReadOnly(ReadOnlyReason.SIGN_IN_AGAIN), signedOut.sync.status(1).gate)

        listOf(refused, signedOut).forEach { phone ->
            phone.server.reads.clear()
            phone.now += 600_000L
            phone.sync.occasion(1, HistoryOccasion.EVENT)
            assertTrue(phone.server.reads.isEmpty())
        }
        // Read again, but the refusal stays and nothing more is written.
        refused.sync.occasion(1, HistoryOccasion.NORMAL)
        assertEquals<HistoryGateState>(HistoryGateState.ReadOnly(ReadOnlyReason.WRITE_REFUSED), refused.sync.status(1).gate)
        assertEquals(1, refused.server.writeTries)
    }

    @Test
    fun showingAndCleaningUpNeverWrite() = runTest {
        val phone = SyncPhone(this)
        phone.server.has("tt100", "tt101")
        phone.turnOn()
        phone.leave("tt100")
        runCurrent()
        phone.now += 121_000L
        phone.sync.occasion(1, HistoryOccasion.NORMAL)
        assertEquals(setOf(onDemand, "tt101"), phone.titles())
        assertEquals(0, phone.sync.status(1).waiting)

        // Played on a TV since: it shows again.
        phone.server.changes.getValue(HistoryKind.PROGRESS) += change(11, "upsert", progressRow("tt100", 200L))
        phone.now += 121_000L
        phone.sync.occasion(1, HistoryOccasion.NORMAL)
        assertEquals(setOf(onDemand, "tt100", "tt101"), phone.titles())
        assertEquals(0, phone.server.writeTries)
    }

    @Test
    fun aCleanUpHidesWhatStillWaitsToo() = runTest {
        val phone = SyncPhone(this)
        phone.turnOn()
        phone.now += 1_000L
        phone.watch("tt5", send = false)
        phone.leave("tt5")
        phone.sync.occasion(1, HistoryOccasion.NORMAL)
        assertEquals(listOf(2 to "tt5"), phone.sent())
        assertEquals(setOf(onDemand), phone.titles())
    }

    @Test
    fun markingASeasonLeavesTheAccountsOwnMarksAsTheyAre() = runTest {
        val phone = SyncPhone(this)
        val marks = phone.server.rows.getValue(HistoryKind.WATCHED)
        marks += listOf(watchedRow("tt1", 100L, episode = 1), watchedRow("tt1", 100L, episode = 2))
        phone.turnOn()
        phone.now += 1_000L
        // Taken off this phone without a tap, so it is hidden here.
        phone.sync.marksLeft(1, listOf(mark("tt1", 100L, episode = 2)))
        assertEquals(1, phone.files.list(HIDDEN_FOLDER).size)
        phone.sync.marked(1, (1..3).map { mark("tt1", phone.now, episode = it) }, playback = null, send = true)
        runCurrent()
        val sent = phone.server.writes.single()
        assertEquals(AccountWrite.PUSH_WATCHED, sent.function)
        assertEquals(listOf(JsonPrimitive(3)), sent.items.map { it.jsonObject["episode"] })
        assertEquals(0, phone.sync.status(1).waiting)
        assertEquals("{}", phone.files.texts.entries.single { it.key.startsWith(HIDDEN_FOLDER) }.value)

        // The end of a playback is a new viewing and gives that episode a new time.
        phone.now += 1_000L
        val playback = movie("tt1", phone.now)
            .copy(contentType = "series", parentMetaType = "series", seasonNumber = 1, episodeNumber = 1)
        phone.sync.marked(1, listOf(mark("tt1", phone.now, episode = 1)), playback, send = true)
        runCurrent()
        assertEquals(listOf(JsonPrimitive(1)), phone.server.writes.last().items.map { it.jsonObject["episode"] })
    }

    @Test
    fun marksMadeOfflineDontTakeThePlaceOfTheAccountsEither() = runTest {
        val phone = SyncPhone(this)
        phone.turnOn()
        phone.start()
        phone.session = null
        phone.now += 1_000L
        phone.sync.marked(1, (1..2).map { mark("tt1", phone.now, episode = it) }, playback = null, send = true)
        runCurrent()
        assertEquals(2, phone.sync.status(1).waiting)
        phone.server.rows.getValue(HistoryKind.WATCHED) += watchedRow("tt1", 100L, episode = 1)
        phone.session = phone.server
        phone.sync.occasion(1, HistoryOccasion.NORMAL)
        assertEquals(listOf(JsonPrimitive(2)), phone.server.writes.single().items.map { it.jsonObject["episode"] })
        assertEquals(0, phone.sync.status(1).waiting)
    }

    @Test
    fun aTapDeletesOnlyWhatIsThere() = runTest {
        val phone = SyncPhone(this)
        phone.server.has("tt100", "tt101")
        phone.turnOn()
        phone.now += 1_000L
        phone.sync.delete(phone.sync.tap(), listOf("tt100", "tt999").map(HistoryKey::progress)) { phone.leave("tt100") }
        runCurrent()
        val write = phone.server.writes.single()
        assertEquals(AccountWrite.DELETE_PROGRESS, write.function)
        assertEquals(listOf(JsonPrimitive("tt100")), write.items.toList())
        assertEquals(setOf(onDemand, "tt101"), phone.titles())
        assertTrue(phone.files.list(HIDDEN_FOLDER).isEmpty())
    }

    @Test
    fun removingACardLeavesItsTwinInTheAccount() = runTest {
        val phone = SyncPhone(this)
        phone.server.has("tt100", "tt101")
        phone.turnOn()
        phone.now += 1_000L
        val keys = placesOfCard("tt100", listOf("tt101"), phone.progressEntries(1))
        phone.sync.delete(phone.sync.tap(), keys) { listOf("tt100", "tt101").forEach(phone::leave) }
        runCurrent()
        assertEquals(listOf(JsonPrimitive("tt100")), phone.server.writes.single().items.toList())
        assertEquals(setOf(onDemand), phone.titles())
        phone.start()
        phone.sync.occasion(1, HistoryOccasion.NORMAL)
        assertEquals(setOf(onDemand), phone.titles())

        // Played on a TV since: the twin shows again.
        phone.server.changes.getValue(HistoryKind.PROGRESS) += change(11, "upsert", progressRow("tt101", phone.now))
        phone.now += 121_000L
        phone.sync.occasion(1, HistoryOccasion.NORMAL)
        assertEquals(setOf(onDemand, "tt101"), phone.titles())
        assertEquals(1, phone.server.writeTries)
    }

    @Test
    fun aFilmOfTheSameTitleLeavesTheOtherAsItIs() = runTest {
        val phone = SyncPhone(this)
        phone.turnOn()
        phone.now += 1_000L
        // The entries of these tests all have one title.
        phone.watch("tt100")
        phone.sync.marked(1, listOf(mark("tt100", phone.now)), playback = null, send = true)
        runCurrent()
        fun card() = phone.progressEntries(1).single { it.parentMetaId == "tt100" }
        fun account(kind: HistoryKind) = phone.server.rows.getValue(kind).filter { "tt100" in it }
        val before = card()
        val places = account(HistoryKind.PROGRESS)
        val marks = account(HistoryKind.WATCHED)
        assertEquals(1 to 1, places.size to marks.size)
        val triesBefore = phone.server.writeTries

        val source = "livetv-ondemand:movie:list:9"
        listOf(
            movie("tmdb:7", 0L).copy(videoId = source, providerAddonId = "livetv-ondemand"),
            movie("tmdb:8", 0L),
        ).forEach { film ->
            phone.now += 1_000L
            phone.play(film.copy(lastUpdatedEpochMs = phone.now))
            phone.now += 1_000L
            val finished = film.copy(lastUpdatedEpochMs = phone.now, lastPositionMs = film.durationMs)
            phone.play(finished)
            val mark = mark(film.parentMetaId, phone.now).copy(videoId = finished.videoId.takeIf { finished.staysOnPhone() })
            phone.sync.marked(1, listOf(mark), playback = finished, send = true)
            runCurrent()
            assertEquals(before, card())
            phone.now += 1_000L
            val keys = placesOfCard(film.parentMetaId, listOf("tt100"), phone.progressEntries(1))
            phone.sync.delete(phone.sync.tap(), keys) { phone.leave(film.parentMetaId) }
            runCurrent()
            phone.sync.occasion(1, HistoryOccasion.NORMAL)
            assertEquals(before, card())
            assertEquals(places, account(HistoryKind.PROGRESS))
            assertEquals(marks, account(HistoryKind.WATCHED))
            assertEquals(setOf(onDemand, "tt100"), phone.titles())
            // The one from On Demand has no id of the account's: nothing of it was sent.
            if (film.parentMetaId == "tmdb:7") assertEquals(triesBefore, phone.server.writeTries)
        }
        // The add-on's went up under its own id, and its mark stays there after the place is removed.
        assertTrue(2 to "tmdb:8" in phone.sent())
        assertTrue(phone.server.rows.getValue(HistoryKind.WATCHED).any { "tmdb:8" in it })
    }

    @Test
    fun aTapMeansNothingAfterAChangeOfProfileOrLink() = runTest {
        val phone = SyncPhone(this)
        phone.server.has("tt100")
        phone.turnOn()
        var changed = 0
        val tap = phone.sync.tap()
        phone.activate(2)
        phone.sync.delete(tap, listOf(HistoryKey.progress("tt100"))) { changed += 1 }
        phone.activate(1)
        phone.sync.turnOff(1)
        phone.sync.delete(tap, listOf(HistoryKey.progress("tt100"))) { changed += 1 }
        runCurrent()
        assertEquals(0, changed)
        assertEquals(0, phone.server.writeTries)
    }

    @Test
    fun aTrackerAsSourceDeletesNothingInTheAccount() = runTest {
        val phone = SyncPhone(this)
        phone.server.has("tt100")
        phone.turnOn()
        phone.ownSource = false
        var changed = 0
        phone.sync.delete(phone.sync.tap(), listOf(HistoryKey.progress("tt100"))) { changed += 1 }
        assertTrue(phone.sync.libraryRemoved(1, listOf(saved("tt100"))))
        runCurrent()
        assertEquals(1, changed)
        assertEquals(0, phone.server.writeTries)
    }

    @Test
    fun moreThanFiftyWaitForTheAnswer() = runTest {
        val phone = SyncPhone(this)
        val titles = List(51) { "tt${100 + it}" }
        phone.server.has(*titles.toTypedArray())
        phone.turnOn()
        phone.now += 1_000L
        var changed = 0
        fun ask(): HistoryQuestion {
            phone.sync.delete(phone.sync.tap(), titles.map(HistoryKey::progress)) { changed += 1 }
            return assertNotNull(phone.sync.question.value)
        }
        phone.sync.answer(ask(), confirmed = false)
        runCurrent()
        assertEquals(0, changed)
        assertEquals(0, phone.server.writeTries)
        val question = ask()
        assertEquals(51, question.keys.size)
        repeat(2) { phone.sync.answer(question, confirmed = true) }
        runCurrent()
        assertEquals(1, changed)
        assertEquals(51, phone.server.writes.sumOf { it.items.size })
        assertNull(phone.sync.question.value)
    }

    @Test
    fun withoutALinkNoOccasionAsksForTheSession() = runTest {
        val phone = SyncPhone(this)
        val before = phone.storage.toMap()
        val inFront = MutableStateFlow(true)
        val signedIn = MutableStateFlow(true)
        backgroundScope.launch { phone.sync.keepUpToDate(1, inFront, signedIn) }
        runCurrent()
        phone.now += OCCASION_EVERY_MS
        advanceTimeBy(OCCASION_EVERY_MS + 1L)
        listOf(inFront, signedIn).forEach { state ->
            listOf(false, true).forEach {
                state.value = it
                runCurrent()
            }
        }
        assertEquals(0, phone.sessionAsked)
        assertTrue(phone.server.reads.isEmpty())
        assertEquals(before, phone.storage.toMap())
        assertTrue(phone.files.texts.isEmpty())
    }

    @Test
    fun theAccountIsAskedAtTheStartTheReturnAndEveryFifteenMinutesInFront() = runTest {
        val phone = SyncPhone(this)
        phone.turnOn()
        phone.start()
        phone.server.reads.clear()
        val inFront = MutableStateFlow(true)
        val signedIn = MutableStateFlow(true)
        fun changesRead() = phone.server.reads.count { it == AccountRead.PROGRESS_CHANGES }
        backgroundScope.launch { phone.sync.keepUpToDate(1, inFront, signedIn) }
        runCurrent()
        assertEquals(1, phone.server.reads.count { it == AccountRead.PROGRESS })
        assertEquals(0, changesRead())

        phone.now += OCCASION_EVERY_MS
        advanceTimeBy(OCCASION_EVERY_MS)
        runCurrent()
        assertEquals(1, changesRead())

        inFront.value = false
        runCurrent()
        phone.now += OCCASION_EVERY_MS
        advanceTimeBy(OCCASION_EVERY_MS)
        runCurrent()
        assertEquals(1, changesRead())

        inFront.value = true
        runCurrent()
        assertEquals(2, changesRead())
        assertEquals(1, phone.server.reads.count { it == AccountRead.PROGRESS })
    }

    @Test
    fun aLostSessionClosesTheGateAndASignInReadsAgain() = runTest {
        val phone = SyncPhone(this)
        phone.turnOn()
        val signedIn = MutableStateFlow(true)
        backgroundScope.launch { phone.sync.keepUpToDate(1, MutableStateFlow(true), signedIn) }
        runCurrent()
        phone.server.reads.clear()
        signedIn.value = false
        runCurrent()
        assertEquals<HistoryGateState>(HistoryGateState.Off(), phone.sync.status(1).gate)
        assertTrue(phone.sync.status(1).isOn)
        assertTrue(phone.server.reads.isEmpty())
        signedIn.value = true
        runCurrent()
        assertEquals<HistoryGateState>(HistoryGateState.Ready, phone.sync.status(1).gate)
        assertTrue(AccountRead.PROGRESS in phone.server.reads)
    }

    @Test
    fun aChangeOfProfileDuringAnOccasionLeavesItWithItsOwnProfile() = runTest {
        val phone = SyncPhone(this)
        phone.server.has("tt100")
        phone.turnOn()
        phone.start()
        phone.now += 1_000L
        phone.watch("tt5", send = false)
        val before = phone.titles(1)
        var occasions: Job? = null
        phone.server.beforeRead = { read ->
            if (read == AccountRead.LIBRARY) {
                occasions?.cancel()
                phone.activate(2)
            }
        }
        occasions = backgroundScope.launch {
            phone.sync.keepUpToDate(1, MutableStateFlow(true), MutableStateFlow(true))
        }
        runCurrent()
        // It ran to its end, into the account profile of the event and nothing else.
        assertEquals(listOf(2 to "tt5"), phone.sent())
        assertEquals(1, phone.server.writeTries)
        assertEquals(setOf("tt2"), phone.titles(2))
        assertEquals(before, phone.titles(1))
        assertNull(phone.sync.linkWhenOn(2))
    }

    @Test
    fun aPosterServicesAddressStaysHere() {
        val service = "made-up-service/key-1/"
        val item = saved("tt1").copy(poster = service + "tt1.jpg", rawPosterUrl = "own.jpg", banner = "banner.jpg")
        assertEquals(item.copy(poster = null), item.withoutPosterOf("$service{id}.jpg"))
        assertEquals(item, item.withoutPosterOf(""))
    }
}
