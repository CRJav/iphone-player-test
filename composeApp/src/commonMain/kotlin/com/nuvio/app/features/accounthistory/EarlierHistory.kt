package com.nuvio.app.features.accounthistory

import co.touchlab.kermit.Logger
import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.library.LibraryStorage
import com.nuvio.app.features.library.StoredLibraryPayload
import com.nuvio.app.features.watched.StoredWatchedPayload
import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watched.WatchedStorage
import com.nuvio.app.features.watched.watchedItemKey
import com.nuvio.app.features.watchprogress.StoredWatchProgressPayload
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.features.watchprogress.WatchProgressStorage
import com.nuvio.app.features.watchprogress.resolvedProgressKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString

/** The three texts in which one phone profile keeps its history. */
internal interface HistoryPayloads {
    fun load(kind: HistoryKind): String?
    fun save(kind: HistoryKind, payload: String)
}

internal class StoredHistoryPayloads(private val phoneProfileId: Int) : HistoryPayloads {
    override fun load(kind: HistoryKind): String? = when (kind) {
        HistoryKind.PROGRESS -> WatchProgressStorage.loadPayload(phoneProfileId)
        HistoryKind.WATCHED -> WatchedStorage.loadPayload(phoneProfileId)
        HistoryKind.LIBRARY -> LibraryStorage.loadPayload(phoneProfileId)
    }

    override fun save(kind: HistoryKind, payload: String) = when (kind) {
        HistoryKind.PROGRESS -> WatchProgressStorage.savePayload(phoneProfileId, payload)
        HistoryKind.WATCHED -> WatchedStorage.savePayload(phoneProfileId, payload)
        HistoryKind.LIBRARY -> LibraryStorage.savePayload(phoneProfileId, payload)
    }
}

internal enum class EarlierHistoryState {
    /** The phone's own history is in place. */
    PHONE,

    /** It is in the file, and the account's has its place. */
    SET_ASIDE,

    /** Neither could be completed now: the sync stays off, and the next start tries again. */
    UNFINISHED,
}

/**
 * Sets the phone's own history aside while the account's is shown, and brings it back at sign-out.
 *
 * Two files. "earlier" holds what was set aside; it is written and read back before anything is removed.
 * "journal" says where the change stands, together with the texts that belong in the storage. Writing the
 * journal is the one step that decides: before it the old state is complete, after it [recover] brings
 * the storage to the new one, as often as needed. So no crash between two steps loses anything.
 *
 * The repositories keep their lists in memory and write them back: they must be still while this runs
 * and load again afterwards.
 */
internal class EarlierHistory(
    private val files: AccountHistoryFiles,
    private val payloads: HistoryPayloads,
    phoneProfileId: Int,
) {
    private val log = Logger.withTag("AccountHistory")
    private val folder = "$EARLIER_FOLDER/$phoneProfileId"
    private val earlierPath = "$folder/$EARLIER"
    private val journalPath = "$folder/$JOURNAL"

    /** Finishes what a crash cut off. For every start of the app, before the repositories load. */
    fun recover(): EarlierHistoryState {
        // A journal that is there but can't be read must not look like none.
        if (JOURNAL !in files.list(folder) && files.read(journalPath) == null) return EarlierHistoryState.PHONE
        val journal = readJournal() ?: return unfinished("reading the journal")
        return when (journal.step) {
            JournalStep.SET_ASIDE -> EarlierHistoryState.SET_ASIDE
            JournalStep.REMOVING -> finishRemoving(journal)
            JournalStep.RETURNING -> finishReturning(journal)
        }
    }

    /**
     * Moves everything that could go to the account out of the storage. What never goes there stays.
     * Anything but [EarlierHistoryState.SET_ASIDE] means: leave the sync off.
     */
    fun setAside(): EarlierHistoryState {
        val before = recover()
        if (before != EarlierHistoryState.PHONE) return before
        val split = splitStorage() ?: return EarlierHistoryState.PHONE
        if (!writeAndCheck(earlierPath, historyJson.encodeToString(split.moving))) return notStarted("saving the earlier history")
        val journal = Journal(JournalStep.REMOVING, split.staying)
        if (!writeAndCheck(journalPath, historyJson.encodeToString(journal))) {
            files.delete(journalPath)
            return if (JOURNAL in files.list(folder)) unfinished("taking the journal back") else notStarted("writing the journal")
        }
        return finishRemoving(journal)
    }

    /**
     * Puts the phone's own history back. The account's entries go; what the phone keeps to itself, such
     * as On Demand, comes along as it is now. The file stays until the next time, as a second copy.
     */
    fun bringBack(): EarlierHistoryState {
        val before = recover()
        if (before != EarlierHistoryState.SET_ASIDE) return before
        val staying = splitStorage()?.staying ?: return unfinished("reading the storage")
        val together = joinedWithEarlier(staying) ?: return unfinished("reading the earlier history")
        val journal = Journal(JournalStep.RETURNING, together)
        if (!writeAndCheck(journalPath, historyJson.encodeToString(journal))) {
            files.write(journalPath, historyJson.encodeToString(Journal(JournalStep.SET_ASIDE, emptyMap())))
            return unfinished("writing the journal")
        }
        return finishReturning(journal)
    }

    private fun finishRemoving(journal: Journal): EarlierHistoryState {
        val done = historyJson.encodeToString(Journal(JournalStep.SET_ASIDE, emptyMap()))
        return if (apply(journal) && files.write(journalPath, done)) EarlierHistoryState.SET_ASIDE else undoRemoving(journal)
    }

    /**
     * The phone may be full. The app goes on running, so the storage must not stay half changed: what is
     * saved from now on would be lost when the next start finishes the journal.
     */
    private fun undoRemoving(journal: Journal): EarlierHistoryState {
        val before = joinedWithEarlier(journal.payloads) ?: return unfinished("undoing the change")
        if (!apply(Journal(JournalStep.RETURNING, before))) return unfinished("undoing the change")
        files.delete(journalPath)
        return if (JOURNAL in files.list(folder)) unfinished("undoing the change") else notStarted("removing it")
    }

    private fun joinedWithEarlier(staying: Map<HistoryKind, String>): Map<HistoryKind, String>? {
        val earlier = files.read(earlierPath)?.let { decode<Map<HistoryKind, String>>(it) } ?: return null
        return runCatching {
            buildMap<HistoryKind, String> {
                HistoryKind.entries.forEach { kind ->
                    joinPayloads(kind, earlier[kind], staying[kind])?.let { put(kind, it) }
                }
            }
        }.getOrNull()
    }

    private fun finishReturning(journal: Journal): EarlierHistoryState {
        if (!apply(journal)) return unfinished("bringing the earlier history back")
        files.delete(journalPath)
        return if (JOURNAL in files.list(folder)) unfinished("closing the journal") else EarlierHistoryState.PHONE
    }

    /** Can be done any number of times. */
    private fun apply(journal: Journal): Boolean = journal.payloads.all { (kind, text) ->
        payloads.save(kind, text)
        payloads.load(kind) == text
    }

    private class Split(val moving: Map<HistoryKind, String>, val staying: Map<HistoryKind, String>)

    /** Null when a text in the storage can't be read: then nothing may be touched. */
    private fun splitStorage(): Split? = runCatching {
        val parts = HistoryKind.entries.mapNotNull { kind ->
            val text = payloads.load(kind)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            kind to splitPayload(kind, text)
        }
        Split(
            moving = parts.associate { (kind, part) -> kind to part.first },
            staying = parts.associate { (kind, part) -> kind to part.second },
        )
    }.getOrElse {
        log.w { "The phone's history could not be read: ${it::class.simpleName}" }
        null
    }

    private fun readJournal(): Journal? = files.read(journalPath)?.let { decode<Journal>(it) }

    private inline fun <reified T> decode(text: String): T? =
        runCatching { historyJson.decodeFromString<T>(text) }.getOrNull()

    private fun writeAndCheck(path: String, text: String): Boolean = files.write(path, text) && files.read(path) == text

    private fun notStarted(step: String): EarlierHistoryState {
        log.w { "The earlier history stays: failed at $step" }
        return EarlierHistoryState.PHONE
    }

    private fun unfinished(step: String): EarlierHistoryState {
        log.w { "The earlier history is unfinished: failed at $step" }
        return EarlierHistoryState.UNFINISHED
    }

    @Serializable
    private enum class JournalStep { REMOVING, SET_ASIDE, RETURNING }

    /** [payloads] is what belongs in the storage once this step is done. */
    @Serializable
    private data class Journal(val step: JournalStep, val payloads: Map<HistoryKind, String>)

    private companion object {
        const val EARLIER = "earlier.json"
        const val JOURNAL = "journal.json"
    }
}

/**
 * One text of the storage as two: what could go to the account, and what stays on the phone. The second
 * starts without a place in the account's list of changes and with nothing marked for sending.
 */
internal fun splitPayload(kind: HistoryKind, text: String): Pair<String, String> = when (kind) {
    HistoryKind.PROGRESS -> {
        val all = historyJson.decodeFromString<StoredWatchProgressPayload>(text)
        val (staying, moving) = all.entries.partition(WatchProgressEntry::staysOnPhone)
        historyJson.encodeToString(all.copy(entries = moving)) to
            historyJson.encodeToString(StoredWatchProgressPayload(entries = staying))
    }
    HistoryKind.WATCHED -> {
        val all = historyJson.decodeFromString<StoredWatchedPayload>(text)
        val (staying, moving) = all.items.partition(WatchedItem::staysOnPhone)
        val (seriesStaying, seriesMoving) = all.fullyWatchedSeriesKeys.partition(::seriesStaysOnPhone)
        // The lists of other trackers are not the account's; they stay as they are.
        historyJson.encodeToString(
            all.copy(items = moving, fullyWatchedSeriesKeys = seriesMoving.toSet(), providerPayloads = emptyMap()),
        ) to historyJson.encodeToString(
            StoredWatchedPayload(
                items = staying,
                fullyWatchedSeriesKeys = seriesStaying.toSet(),
                providerPayloads = all.providerPayloads,
            ),
        )
    }
    HistoryKind.LIBRARY -> {
        val all = historyJson.decodeFromString<StoredLibraryPayload>(text)
        val (staying, moving) = all.items.partition(LibraryItem::staysOnPhone)
        historyJson.encodeToString(all.copy(items = moving)) to
            historyJson.encodeToString(StoredLibraryPayload(items = staying))
    }
}

/** [earlier] with the entries of [staying] beside it; null when the phone has neither. */
internal fun joinPayloads(kind: HistoryKind, earlier: String?, staying: String?): String? {
    // The storage can't be emptied, so a text that wasn't there before is written as an empty list.
    if (earlier == null || staying == null) return earlier ?: staying
    return when (kind) {
        HistoryKind.PROGRESS -> {
            val own = historyJson.decodeFromString<StoredWatchProgressPayload>(earlier)
            val kept = historyJson.decodeFromString<StoredWatchProgressPayload>(staying)
            historyJson.encodeToString(
                own.copy(entries = (own.entries + kept.entries).distinctBy { it.resolvedProgressKey() }),
            )
        }
        HistoryKind.WATCHED -> {
            val own = historyJson.decodeFromString<StoredWatchedPayload>(earlier)
            val kept = historyJson.decodeFromString<StoredWatchedPayload>(staying)
            historyJson.encodeToString(
                own.copy(
                    items = (own.items + kept.items).distinctBy { watchedItemKey(it.type, it.id, it.season, it.episode) },
                    fullyWatchedSeriesKeys = own.fullyWatchedSeriesKeys + kept.fullyWatchedSeriesKeys,
                    providerPayloads = kept.providerPayloads,
                ),
            )
        }
        HistoryKind.LIBRARY -> {
            val own = historyJson.decodeFromString<StoredLibraryPayload>(earlier)
            val kept = historyJson.decodeFromString<StoredLibraryPayload>(staying)
            historyJson.encodeToString(own.copy(items = (own.items + kept.items).distinctBy { it.type to it.id }))
        }
    }
}

/** The key is "type:id:-1:-1", and the id can hold colons itself. */
private fun seriesStaysOnPhone(key: String): Boolean {
    val id = key.substringAfter(':').substringBeforeLast(':').substringBeforeLast(':')
    return WatchedItem(id = id, type = key.substringBefore(':'), name = "", markedAtEpochMs = 0L).staysOnPhone()
}
