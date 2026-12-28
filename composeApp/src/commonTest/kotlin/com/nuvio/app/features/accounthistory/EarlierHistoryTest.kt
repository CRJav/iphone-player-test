package com.nuvio.app.features.accounthistory

import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.library.StoredLibraryPayload
import com.nuvio.app.features.watched.StoredProviderWatchedPayload
import com.nuvio.app.features.watched.StoredWatchedPayload
import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watchprogress.StoredWatchProgressPayload
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EarlierHistoryTest {
    private class Crash : RuntimeException()

    /**
     * The phone's storage and files. A crash falls before or after the step with the chosen number. The storage
     * reads back at once, but until the next flush a crash can lose any of its values.
     */
    private class Phone : HistoryPayloads {
        /** By the name of the kind, and the mark. */
        private val memory = mutableMapOf<String, String>()
        private val disk = mutableMapOf<String, String>()
        val files = FakeFiles().also { it.step = ::step }
        private var steps = 0
        private var crashAt = 0
        private var afterwards = false
        private var dead = false

        fun history() = EarlierHistory(files, this, phoneProfileId = 1)

        fun crashAt(step: Int, afterwards: Boolean) {
            steps = 0
            crashAt = step
            this.afterwards = afterwards
        }

        /**
         * A new run of the app. Of the values that were not flushed, those survive whose bit is set in
         * [survivors]. False: there were none for the highest of its bits.
         */
        fun restart(survivors: Int = -1): Boolean {
            crashAt = 0
            dead = false
            val pending = memory.keys.filter { memory[it] != disk[it] }.sorted()
            pending.forEachIndexed { index, key -> if ((survivors shr index) and 1 == 1) disk[key] = memory.getValue(key) }
            memory.clear()
            memory += disk
            return survivors < (1 shl pending.size)
        }

        /** After the crash nothing happens any more, whatever still tries. */
        private fun step(action: () -> Unit) {
            if (dead) throw Crash()
            steps += 1
            val now = steps == crashAt
            if (!now || afterwards) action()
            if (now) {
                dead = true
                throw Crash()
            }
        }

        override fun load(kind: HistoryKind): String? = memory[kind.name]
        override fun save(kind: HistoryKind, payload: String) = step { memory[kind.name] = payload }
        override fun loadMark(): String? = memory[MARK]
        override fun saveMark(mark: String) = step { memory[MARK] = mark }
        override fun removeMark(): Unit = error("not done here")
        override fun flush(): Boolean {
            step { disk += memory }
            return true
        }

        /** What was there long before. */
        fun has(kind: HistoryKind, text: String) {
            memory[kind.name] = text
            disk[kind.name] = text
        }

        fun damageMark() {
            memory[MARK] = "damaged"
            disk[MARK] = "damaged"
        }

        fun texts(): Map<String, String> = memory.toMap()

        private fun text(kind: HistoryKind) = memory.getValue(kind.name)

        fun ids(): Map<HistoryKind, Set<String>> = mapOf(
            HistoryKind.PROGRESS to progress().entries.map { it.parentMetaId }.toSet(),
            HistoryKind.WATCHED to watched().items.map { it.id }.toSet() + watched().fullyWatchedSeriesKeys,
            HistoryKind.LIBRARY to library().items.map { it.id }.toSet(),
        )

        fun progress() = historyJson.decodeFromString<StoredWatchProgressPayload>(text(HistoryKind.PROGRESS))
        fun watched() = historyJson.decodeFromString<StoredWatchedPayload>(text(HistoryKind.WATCHED))
        fun library() = historyJson.decodeFromString<StoredLibraryPayload>(text(HistoryKind.LIBRARY))

        private companion object {
            const val MARK = "mark"
        }
    }

    private val onDemand = "livetv-ondemand:movie:list:7"
    private val server = "srv1:home:5"
    private val stays = mapOf(
        HistoryKind.PROGRESS to setOf(onDemand, server),
        HistoryKind.WATCHED to setOf(server, "series:srv1:home:6:-1:-1"),
        HistoryKind.LIBRARY to setOf(server),
    )
    private val everything = mapOf(
        HistoryKind.PROGRESS to stays.getValue(HistoryKind.PROGRESS) + setOf("tt1", "tmdb:2"),
        HistoryKind.WATCHED to stays.getValue(HistoryKind.WATCHED) + setOf("tt3", "series:tt4:-1:-1"),
        HistoryKind.LIBRARY to stays.getValue(HistoryKind.LIBRARY) + setOf("tt5"),
    )

    private fun saved(id: String) = LibraryItem(id = id, type = "movie", name = "Made up", savedAtEpochMs = 1L)

    private fun fill(phone: Phone, progress: Set<String>, watched: Set<String>, series: Set<String>, library: Set<String>) {
        phone.has(
            HistoryKind.PROGRESS,
            historyJson.encodeToString(
                StoredWatchProgressPayload(
                    entries = progress.map { movie(it, 1L) },
                    deltaInitialized = true,
                    deltaCursorEventId = 9L,
                    dirtyProgressKeys = setOf("tt1"),
                ),
            ),
        )
        phone.has(
            HistoryKind.WATCHED,
            historyJson.encodeToString(
                StoredWatchedPayload(
                    items = watched.map { mark(it, 1L) },
                    fullyWatchedSeriesKeys = series,
                    providerPayloads = mapOf("other" to StoredProviderWatchedPayload(dirtyWatchedKeys = setOf("kept"))),
                ),
            ),
        )
        phone.has(HistoryKind.LIBRARY, historyJson.encodeToString(StoredLibraryPayload(items = library.map(::saved))))
    }

    private fun phoneWithHistory() = Phone().also { phone ->
        fill(
            phone,
            progress = everything.getValue(HistoryKind.PROGRESS),
            watched = setOf(server, "tt3"),
            series = setOf("series:srv1:home:6:-1:-1", "series:tt4:-1:-1"),
            library = everything.getValue(HistoryKind.LIBRARY),
        )
    }

    /** What the storage holds after some time with the account: its entries beside those of the phone. */
    private fun phoneWithAccount() = phoneWithHistory().also { phone ->
        assertEquals(EarlierHistoryState.SET_ASIDE, phone.history().setAside())
        fill(
            phone,
            progress = stays.getValue(HistoryKind.PROGRESS) + "tt100",
            watched = setOf(server, "tt100"),
            series = setOf("series:srv1:home:6:-1:-1", "series:tt100:-1:-1"),
            library = setOf(server, "tt100"),
        )
    }

    @Test
    fun onlyWhatCouldGoUpIsSetAside() {
        val phone = phoneWithHistory()
        assertEquals(EarlierHistoryState.PHONE, phone.history().recover())
        assertEquals(EarlierHistoryState.SET_ASIDE, phone.history().setAside())
        assertEquals(stays, phone.ids())
        assertEquals(EarlierHistoryState.SET_ASIDE, phone.history().recover())
        assertTrue(phone.progress().dirtyProgressKeys.isEmpty())
        assertEquals(false, phone.progress().deltaInitialized)
        assertEquals(setOf("kept"), phone.watched().providerPayloads["other"]?.dirtyWatchedKeys)
    }

    @Test
    fun bringingBackRemovesTheAccountsEntries() {
        val phone = phoneWithAccount()
        assertEquals(EarlierHistoryState.PHONE, phone.history().bringBack())
        assertEquals(everything, phone.ids())
        assertEquals(EarlierHistoryState.PHONE, phone.history().recover())
        // A second time changes nothing.
        assertEquals(EarlierHistoryState.PHONE, phone.history().bringBack())
        assertEquals(everything, phone.ids())
    }

    @Test
    fun aCrashAtAnyStepOfSettingAsideEndsInOneCompleteState() {
        crashEverywhere(::phoneWithHistory, { setAside() }) { phone, state, where ->
            when (state) {
                EarlierHistoryState.PHONE -> assertEquals(everything, phone.ids(), where)
                EarlierHistoryState.SET_ASIDE -> {
                    assertEquals(stays, phone.ids(), where)
                    assertEquals(EarlierHistoryState.PHONE, phone.history().bringBack(), where)
                    assertEquals(everything, phone.ids(), where)
                }
                EarlierHistoryState.UNFINISHED -> error("unfinished at $where")
            }
        }
    }

    @Test
    fun aCrashAtAnyStepOfBringingBackEndsInOneCompleteState() {
        val withAccount = phoneWithAccount().ids()
        crashEverywhere(::phoneWithAccount, { bringBack() }) { phone, state, where ->
            when (state) {
                EarlierHistoryState.PHONE -> assertEquals(everything, phone.ids(), where)
                EarlierHistoryState.SET_ASIDE -> {
                    assertEquals(withAccount, phone.ids(), where)
                    assertEquals(EarlierHistoryState.PHONE, phone.history().bringBack(), where)
                    assertEquals(everything, phone.ids(), where)
                }
                EarlierHistoryState.UNFINISHED -> error("unfinished at $where")
            }
        }
    }

    /**
     * Crashes before and after step 1, 2, 3 ... until the work has no such step any more, each time with every
     * choice of the values that reached the disk without a flush.
     */
    private fun crashEverywhere(
        start: () -> Phone,
        work: EarlierHistory.() -> EarlierHistoryState,
        check: (Phone, EarlierHistoryState, String) -> Unit,
    ) {
        listOf(false, true).forEach { afterwards ->
            var step = 1
            while (true) {
                var crashed = false
                var survivors = 0
                while (true) {
                    val phone = start()
                    phone.crashAt(step, afterwards)
                    crashed = try {
                        phone.history().work()
                        false
                    } catch (crash: Crash) {
                        true
                    }
                    if (!phone.restart(survivors)) break
                    val where = "step $step, afterwards $afterwards, survivors $survivors"
                    check(phone, phone.history().recover(), where)
                    // What was finished is on the disk: another end of the app changes nothing.
                    val texts = phone.texts()
                    phone.restart(survivors = 0)
                    assertEquals(texts, phone.texts(), where)
                    survivors += 1
                }
                if (!crashed) break
                step += 1
            }
            // Three texts, two marks and the flushes between them.
            assertTrue(step > 8, "only $step steps")
        }
    }

    @Test
    fun aFullPhoneChangesNothing() {
        val phone = phoneWithHistory()
        phone.files.writable = false
        assertEquals(EarlierHistoryState.PHONE, phone.history().setAside())
        assertEquals(everything, phone.ids())

        val damaged = phoneWithHistory()
        damaged.files.damages = true
        assertEquals(EarlierHistoryState.PHONE, damaged.history().setAside())
        assertEquals(everything, damaged.ids())
    }

    @Test
    fun afterTheFileAFullPhoneIsNoObstacle() {
        val phone = phoneWithAccount()
        phone.files.writable = false
        assertEquals(EarlierHistoryState.PHONE, phone.history().bringBack())
        assertEquals(everything, phone.ids())
    }

    @Test
    fun turningOnAgainNeverWritesOverAHistoryThatIsNotBack() {
        val phone = phoneWithAccount()
        val before = phone.files.texts.toMap()
        assertEquals(EarlierHistoryState.SET_ASIDE, phone.history().setAside())
        assertEquals(before, phone.files.texts.toMap())

        // Off and on again, and the app is killed at any step of the second time.
        crashEverywhere(::phoneWithAccount, { bringBack().also { setAside() } }) { again, state, where ->
            if (state == EarlierHistoryState.SET_ASIDE) assertEquals(EarlierHistoryState.PHONE, again.history().bringBack(), where)
            assertEquals(everything, again.ids(), where)
        }
    }

    @Test
    fun aFileThatCannotBeReadIsKeptAndNothingIsTouched() {
        val phone = phoneWithAccount()
        val path = phone.files.texts.keys.single()
        phone.files.texts[path] = "{damaged"
        val before = phone.texts()
        repeat(2) { assertEquals(EarlierHistoryState.UNFINISHED, phone.history().bringBack()) }
        assertEquals(EarlierHistoryState.SET_ASIDE, phone.history().setAside())
        assertEquals("{damaged", phone.files.texts[path])
        assertEquals(before, phone.texts())
    }

    @Test
    fun aStorageThatCannotBeReadIsNotTouched() {
        val phone = phoneWithHistory()
        phone.has(HistoryKind.WATCHED, "{damaged")
        val before = phone.texts()
        assertEquals(EarlierHistoryState.PHONE, phone.history().setAside())
        assertEquals(before, phone.texts())
        assertTrue(phone.files.texts.isEmpty())
    }

    @Test
    fun aMarkThatCannotBeReadIsNotTakenForNone() {
        val phone = phoneWithAccount()
        phone.damageMark()
        val before = phone.texts()
        val file = phone.files.texts.toMap()
        listOf(phone.history().recover(), phone.history().setAside(), phone.history().bringBack()).forEach {
            assertEquals(EarlierHistoryState.UNFINISHED, it)
        }
        assertEquals(before, phone.texts())
        assertEquals(file, phone.files.texts.toMap())
    }

    @Test
    fun ofTwoEntriesWithOneKeyTheNewerComesBack() {
        fun joined(kind: HistoryKind, own: String, kept: String): String {
            val text = checkNotNull(joinPayloads(kind, own, kept))
            // Joining what is joined changes nothing.
            assertEquals(text, joinPayloads(kind, own, text), kind.name)
            return text
        }
        // The same film from On Demand stays on the phone and has the same key.
        listOf(Triple(1L, 2L, 2L), Triple(2L, 1L, 2L), Triple(1L, 1L, 1L)).forEach { (ownTime, keptTime, expected) ->
            val expectedName = if (keptTime > ownTime) "kept" else "own"

            val places = { list: List<WatchProgressEntry> -> historyJson.encodeToString(StoredWatchProgressPayload(entries = list)) }
            val progress = historyJson.decodeFromString<StoredWatchProgressPayload>(
                joined(
                    HistoryKind.PROGRESS,
                    places(listOf(movie("tmdb:7", ownTime, "own"), movie("tt1", 1L))),
                    places(listOf(movie(onDemand, 1L), movie("tmdb:7", keptTime, "kept").copy(videoId = onDemand))),
                ),
            ).entries
            assertEquals(listOf("tmdb:7", "tt1", onDemand), progress.map { it.parentMetaId })
            assertEquals(expectedName to expected, progress.first().run { title to lastUpdatedEpochMs })

            val marks = { list: List<WatchedItem> -> historyJson.encodeToString(StoredWatchedPayload(items = list)) }
            val watched = historyJson.decodeFromString<StoredWatchedPayload>(
                joined(
                    HistoryKind.WATCHED,
                    marks(listOf(mark("tmdb:7", ownTime).copy(name = "own"), mark("tt1", 1L))),
                    marks(listOf(mark(server, 1L), mark("tmdb:7", keptTime).copy(name = "kept", videoId = onDemand))),
                ),
            ).items
            assertEquals(listOf("tmdb:7", "tt1", server), watched.map { it.id })
            assertEquals(expectedName to expected, watched.first().run { name to markedAtEpochMs })

            val titles = { list: List<LibraryItem> -> historyJson.encodeToString(StoredLibraryPayload(items = list)) }
            val library = historyJson.decodeFromString<StoredLibraryPayload>(
                joined(
                    HistoryKind.LIBRARY,
                    titles(listOf(saved("tt5").copy(name = "own", savedAtEpochMs = ownTime), saved("tt6"))),
                    titles(listOf(saved(server), saved("tt5").copy(name = "kept", savedAtEpochMs = keptTime))),
                ),
            ).items
            assertEquals(listOf("tt5", "tt6", server), library.map { it.id })
            assertEquals(expectedName to expected, library.first().run { name to savedAtEpochMs })
        }
    }

    @Test
    fun whatWasWatchedOnDemandMeanwhileIsNotLostToAnOlderPlace() {
        val phone = phoneWithHistory()
        assertEquals(EarlierHistoryState.SET_ASIDE, phone.history().setAside())
        val newer = movie("tmdb:2", 9L, "newer").copy(videoId = onDemand)
        phone.has(HistoryKind.PROGRESS, historyJson.encodeToString(StoredWatchProgressPayload(entries = listOf(newer))))
        assertEquals(EarlierHistoryState.PHONE, phone.history().bringBack())
        assertEquals("newer", phone.progress().entries.single { it.parentMetaId == "tmdb:2" }.title)
    }

    /** Films with every usual field left out, as many as fit into [bytes]. */
    private fun films(bytes: Int): String {
        val one = storedLength(1)
        val text = small.encodeToString(
            StoredWatchProgressPayload(entries = List((bytes - 100) / (storedLength(2) - one)) { movie("tt${it + 1_000_000}", 1L) }),
        )
        assertTrue(text.length in bytes - 1_000..bytes)
        return text
    }

    private val small = Json { encodeDefaults = false }

    private fun storedLength(count: Int): Int =
        small.encodeToString(StoredWatchProgressPayload(entries = List(count) { movie("tt${it + 1_000_000}", 1L) })).length

    @Test
    fun aLargeHistoryGoesAndComesBackWithoutGettingLonger() {
        val phone = phoneWithHistory()
        val text = films(1_900_000)
        phone.has(HistoryKind.PROGRESS, text)
        assertEquals(EarlierHistoryState.SET_ASIDE, phone.history().setAside())
        assertTrue(phone.progress().entries.isEmpty())
        assertEquals(EarlierHistoryState.PHONE, phone.history().bringBack())
        assertEquals(text, phone.texts().getValue(HistoryKind.PROGRESS.name))
        // With all fields written out, as before, it might not have fitted any more.
        val writtenOut = historyJson.encodeToString(historyJson.decodeFromString<StoredWatchProgressPayload>(text))
        assertTrue(writtenOut.length * 2L > 4L * 1024 * 1024)
    }

    @Test
    fun oneLetterOutsideAsciiMeanwhileDoesNotKeepALargeHistoryAway() {
        val phone = phoneWithHistory()
        val text = films(1_900_000)
        phone.has(HistoryKind.PROGRESS, text)
        assertEquals(EarlierHistoryState.SET_ASIDE, phone.history().setAside())
        val added = movie(onDemand, 9L, "Caf\u00e9")
        phone.has(HistoryKind.PROGRESS, historyJson.encodeToString(StoredWatchProgressPayload(entries = listOf(added))))
        assertEquals(EarlierHistoryState.PHONE, phone.history().bringBack())
        val before = historyJson.decodeFromString<StoredWatchProgressPayload>(text).entries.size
        assertEquals(before + 1, phone.progress().entries.size)
        // Now the whole text takes twice its length.
        val together = phone.texts().getValue(HistoryKind.PROGRESS.name)
        assertEquals(together.length * 2L, storedBytes(together))
    }

    @Test
    fun aHistoryThatNoLongerFitsStaysInTheFile() {
        fun onDemandOf(bytes: Int): String {
            fun entries(count: Int) = small.encodeToString(
                StoredWatchProgressPayload(entries = List(count) { movie("livetv-ondemand:movie:list:${it + 1_000_000}", 1L) }),
            )
            return entries((bytes - 100) / (entries(2).length - entries(1).length))
        }
        val phone = phoneWithHistory()
        val text = films(1_900_000)
        phone.has(HistoryKind.PROGRESS, text)
        assertEquals(EarlierHistoryState.SET_ASIDE, phone.history().setAside())
        phone.has(HistoryKind.PROGRESS, onDemandOf(2_400_000))
        val storage = phone.texts()
        val file = phone.files.texts.toMap()
        repeat(2) { assertEquals(EarlierHistoryState.UNFINISHED, phone.history().bringBack()) }
        // Not even the mark: the next start finds the same.
        assertEquals(storage, phone.texts())
        assertEquals(file, phone.files.texts.toMap())
        assertEquals(EarlierHistoryState.SET_ASIDE, phone.history().recover())

        // With less added meanwhile there is room for it.
        phone.has(HistoryKind.PROGRESS, onDemandOf(2_200_000))
        val added = phone.progress().entries.size
        assertEquals(EarlierHistoryState.PHONE, phone.history().bringBack())
        val before = historyJson.decodeFromString<StoredWatchProgressPayload>(text).entries.size
        assertEquals(before + added, phone.progress().entries.size)
    }

    @Test
    fun aHistoryThatMightNotFitBackInIsNotSetAside() {
        val phone = phoneWithHistory()
        // All plain ASCII, so it would fit now.
        phone.has(HistoryKind.PROGRESS, films(2_000_000))
        val before = phone.texts()
        assertEquals(EarlierHistoryState.PHONE, phone.history().setAside())
        assertEquals(before, phone.texts())
        assertTrue(phone.files.texts.isEmpty())
        // One letter outside ASCII doubles the space.
        assertEquals(3L, storedBytes("abc"))
        assertEquals(6L, storedBytes("ab\u00e9"))
    }

    @Test
    fun aPhoneWithoutAnyHistoryWorksToo() {
        val phone = Phone()
        assertEquals(EarlierHistoryState.SET_ASIDE, phone.history().setAside())
        fill(phone, setOf("tt100"), setOf("tt100"), emptySet(), setOf("tt100"))
        assertEquals(EarlierHistoryState.PHONE, phone.history().bringBack())
        assertTrue(phone.ids().values.all { it.isEmpty() })
    }
}
