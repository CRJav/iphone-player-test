package com.nuvio.app.features.accounthistory

import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.library.StoredLibraryPayload
import com.nuvio.app.features.watched.StoredProviderWatchedPayload
import com.nuvio.app.features.watched.StoredWatchedPayload
import com.nuvio.app.features.watchprogress.StoredWatchProgressPayload
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EarlierHistoryTest {
    private class Crash : RuntimeException()

    /** The phone's storage and files. A crash falls before or after the step with the chosen number. */
    private class Phone : HistoryPayloads {
        val texts = mutableMapOf<HistoryKind, String>()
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

        fun restart() {
            crashAt = 0
            dead = false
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

        override fun load(kind: HistoryKind): String? = texts[kind]

        override fun save(kind: HistoryKind, payload: String) = step { texts[kind] = payload }

        fun ids(): Map<HistoryKind, Set<String>> = mapOf(
            HistoryKind.PROGRESS to progress().entries.map { it.parentMetaId }.toSet(),
            HistoryKind.WATCHED to watched().items.map { it.id }.toSet() + watched().fullyWatchedSeriesKeys,
            HistoryKind.LIBRARY to library().items.map { it.id }.toSet(),
        )

        fun progress() = historyJson.decodeFromString<StoredWatchProgressPayload>(texts.getValue(HistoryKind.PROGRESS))
        fun watched() = historyJson.decodeFromString<StoredWatchedPayload>(texts.getValue(HistoryKind.WATCHED))
        fun library() = historyJson.decodeFromString<StoredLibraryPayload>(texts.getValue(HistoryKind.LIBRARY))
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
        phone.texts[HistoryKind.PROGRESS] = historyJson.encodeToString(
            StoredWatchProgressPayload(
                entries = progress.map { movie(it, 1L) },
                deltaInitialized = true,
                deltaCursorEventId = 9L,
                dirtyProgressKeys = setOf("tt1"),
            ),
        )
        phone.texts[HistoryKind.WATCHED] = historyJson.encodeToString(
            StoredWatchedPayload(
                items = watched.map { mark(it, 1L) },
                fullyWatchedSeriesKeys = series,
                providerPayloads = mapOf("other" to StoredProviderWatchedPayload(dirtyWatchedKeys = setOf("kept"))),
            ),
        )
        phone.texts[HistoryKind.LIBRARY] = historyJson.encodeToString(StoredLibraryPayload(items = library.map(::saved)))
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

    /** Crashes before and after step 1, 2, 3 ... until the work has no such step any more. */
    private fun crashEverywhere(
        start: () -> Phone,
        work: EarlierHistory.() -> EarlierHistoryState,
        check: (Phone, EarlierHistoryState, String) -> Unit,
    ) {
        listOf(false, true).forEach { afterwards ->
            var step = 1
            while (true) {
                val phone = start()
                phone.crashAt(step, afterwards)
                val crashed = try {
                    phone.history().work()
                    false
                } catch (crash: Crash) {
                    true
                }
                phone.restart()
                val where = "step $step, afterwards $afterwards"
                check(phone, phone.history().recover(), where)
                if (!crashed) break
                step += 1
            }
            // The file, the journal, three texts and the journal again.
            assertTrue(step > 5, "only $step steps")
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
    fun aPhoneThatFillsUpHalfwayGoesBack() {
        val phone = phoneWithHistory()
        val normal = phone.files.step
        var writes = 0
        phone.files.step = { action ->
            normal(action)
            writes += 1
            // The file and the journal fit, the last entry in the journal doesn't.
            if (writes == 2) phone.files.writable = false
        }
        assertEquals(EarlierHistoryState.PHONE, phone.history().setAside())
        assertEquals(everything, phone.ids())
        assertEquals(EarlierHistoryState.PHONE, phone.history().recover())
    }

    @Test
    fun aStorageThatCannotBeReadIsNotTouched() {
        val phone = phoneWithHistory()
        phone.texts[HistoryKind.WATCHED] = "{damaged"
        val before = phone.texts.toMap()
        assertEquals(EarlierHistoryState.PHONE, phone.history().setAside())
        assertEquals(before, phone.texts.toMap())
        assertTrue(phone.files.texts.isEmpty())
    }

    @Test
    fun aJournalThatCannotBeReadIsNotTakenForNone() {
        val phone = phoneWithAccount()
        val journal = phone.files.texts.keys.single { it.endsWith("journal.json") }
        phone.files.texts[journal] = "{damaged"
        val before = phone.texts.toMap()
        listOf(phone.history().recover(), phone.history().setAside(), phone.history().bringBack()).forEach {
            assertEquals(EarlierHistoryState.UNFINISHED, it)
        }
        assertEquals(before, phone.texts.toMap())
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
