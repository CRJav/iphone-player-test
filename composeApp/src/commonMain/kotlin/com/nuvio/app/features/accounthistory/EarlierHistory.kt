package com.nuvio.app.features.accounthistory

import co.touchlab.kermit.Logger
import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.library.LibraryStorage
import com.nuvio.app.features.library.StoredLibraryPayload
import com.nuvio.app.features.watched.StoredWatchedPayload
import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watched.WatchedStorage
import com.nuvio.app.features.watched.normalizeWatchedMarkedAtEpochMs
import com.nuvio.app.features.watched.watchedItemKey
import com.nuvio.app.features.watchprogress.StoredWatchProgressPayload
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.features.watchprogress.WatchProgressStorage
import com.nuvio.app.features.watchprogress.resolvedProgressKey
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * The three texts in which one phone profile keeps its history, and a mark beside them in the same storage.
 * [load] gives what was saved last, also when it isn't on the disk yet and a kill would still lose it.
 */
internal interface HistoryPayloads {
    fun load(kind: HistoryKind): String?
    fun save(kind: HistoryKind, payload: String)
    fun loadMark(): String?
    fun saveMark(mark: String)
    fun removeMark()

    /** True when everything saved so far survives the end of the app. */
    fun flush(): Boolean
}

/** The mark of each phone profile. In the storage that holds the histories, so that [flush] covers both. */
internal interface HistoryMarks {
    fun load(phoneProfileId: Int): String?
    fun save(phoneProfileId: Int, mark: String)
    fun remove(phoneProfileId: Int)
    fun flush(): Boolean
}

internal expect fun historyMarks(): HistoryMarks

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

    override fun loadMark(): String? = historyMarks().load(phoneProfileId)

    override fun saveMark(mark: String) = historyMarks().save(phoneProfileId, mark)

    override fun removeMark() = historyMarks().remove(phoneProfileId)

    override fun flush(): Boolean = historyMarks().flush()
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
 * The file "earlier" holds what was set aside. The [Mark] says where the change stands, and it is in the same
 * storage as the history itself. That storage reads back at once but reaches the disk later, so every step
 * is flushed before the next begins: a mark that is found after a kill proves the steps before it.
 *
 * Setting aside, and what a kill after each step leaves:
 * 1. The file is written and read back. Mark still PHONE: the old state, the file is only a copy.
 * 2. Mark REMOVING. Nothing is removed yet, or some of the three texts: [recover] removes the rest.
 * 3. The three texts without what is in the file: as 2.
 * 4. Mark SET_ASIDE: the new state.
 *
 * Bringing back:
 * 1. Mark RETURNING. The storage and the file together hold everything: [recover] joins them, and joining what
 *    is joined already changes nothing.
 * 2. The three texts, joined with the file: as 1.
 * 3. Mark PHONE: the new state. The file stays until the next time, as a second copy.
 *
 * When a kill loses the mark itself, the step before it is found and done again. The file is only ever written
 * over with the mark at PHONE, which means that what it held is back in the storage, on the disk.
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
    private val earlierPath = "$EARLIER_FOLDER/$phoneProfileId/earlier.json"

    /** Only looks, and moves nothing. False also with a mark that can't be read. */
    fun isInPlace(): Boolean = payloads.loadMark().let { it == null || it == Mark.PHONE.name }

    /** Finishes what a crash cut off. For every start of the app, before the repositories load. */
    fun recover(): EarlierHistoryState = when (payloads.loadMark()) {
        null, Mark.PHONE.name -> EarlierHistoryState.PHONE
        Mark.REMOVING.name -> remove()
        Mark.SET_ASIDE.name -> EarlierHistoryState.SET_ASIDE
        Mark.RETURNING.name -> putBack()
        // Must not look like none: the history could still be in the file.
        else -> unfinished("reading the mark")
    }

    /**
     * Moves everything that could go to the account out of the storage. What never goes there stays.
     * Anything but [EarlierHistoryState.SET_ASIDE] means: leave the sync off. Where the history is in the file
     * already, that one stays as it is and counts.
     */
    fun setAside(): EarlierHistoryState {
        val before = recover()
        if (before != EarlierHistoryState.PHONE) return before
        val split = splitStorage() ?: return EarlierHistoryState.PHONE
        // The storage drops a text that is too large without a word. Nothing is moved that might not fit back in.
        if (HistoryKind.entries.any { kind -> split.largestSizeOf(kind) > MAX_STORED_BYTES }) return notStarted("the size of the history")
        if (!writeAndCheck(earlierPath, storedJson.encodeToString(split.moving))) return notStarted("saving the earlier history")
        return remove()
    }

    /**
     * Puts the phone's own history back. The account's entries go; what the phone keeps to itself, such
     * as On Demand, comes along as it is now. After a failure it can be asked again.
     */
    fun bringBack(): EarlierHistoryState {
        val before = recover()
        return if (before == EarlierHistoryState.SET_ASIDE) putBack() else before
    }

    /** Can be done any number of times. */
    private fun remove(): EarlierHistoryState {
        // Without the file nothing more may go.
        if (readEarlier() == null) return unfinished("reading the earlier history")
        val staying = splitStorage()?.staying
        if (staying != null && save(Mark.REMOVING) && save(staying) && save(Mark.SET_ASIDE)) return EarlierHistoryState.SET_ASIDE
        // The app goes on running, so the storage must not stay half changed.
        return if (putBack() == EarlierHistoryState.PHONE) notStarted("removing it") else unfinished("undoing the change")
    }

    /** Can be done any number of times. */
    private fun putBack(): EarlierHistoryState {
        val staying = splitStorage()?.staying ?: return unfinished("reading the storage")
        val together = joinedWithEarlier(staying) ?: return unfinished("reading the earlier history")
        // Before the first mark too, so that the account's entries and the file stay as they are.
        if (together.values.any { storedBytes(it) > MAX_RETURNED_BYTES }) return unfinished("the size of the history")
        val isBack = save(Mark.RETURNING) && save(together) && save(Mark.PHONE)
        return if (isBack) EarlierHistoryState.PHONE else unfinished("bringing the earlier history back")
    }

    private fun joinedWithEarlier(staying: Map<HistoryKind, String>): Map<HistoryKind, String>? {
        val earlier = readEarlier() ?: return null
        return runCatching {
            buildMap<HistoryKind, String> {
                HistoryKind.entries.forEach { kind ->
                    joinPayloads(kind, earlier[kind], staying[kind])?.let { put(kind, it) }
                }
            }
        }.getOrNull()
    }

    private fun save(mark: Mark): Boolean {
        payloads.saveMark(mark.name)
        return payloads.loadMark() == mark.name && payloads.flush()
    }

    private fun save(texts: Map<HistoryKind, String>): Boolean = texts.all { (kind, text) ->
        payloads.save(kind, text)
        payloads.load(kind) == text
    } && payloads.flush()

    private class Split(val moving: Map<HistoryKind, String>, val staying: Map<HistoryKind, String>) {
        /** Two bytes for every character: one entry added later that isn't plain ASCII makes the whole text count so. */
        fun largestSizeOf(kind: HistoryKind): Long = 2L * (moving[kind].orEmpty().length + staying[kind].orEmpty().length)
    }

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

    private fun readEarlier(): Map<HistoryKind, String>? = files.read(earlierPath)?.let { text ->
        runCatching { storedJson.decodeFromString<Map<HistoryKind, String>>(text) }.getOrNull()
    }

    private fun writeAndCheck(path: String, text: String): Boolean = files.write(path, text) && files.read(path) == text

    private fun notStarted(step: String): EarlierHistoryState {
        log.w { "The earlier history stays: failed at $step" }
        return EarlierHistoryState.PHONE
    }

    private fun unfinished(step: String): EarlierHistoryState {
        log.w { "The earlier history is unfinished: failed at $step" }
        return EarlierHistoryState.UNFINISHED
    }

    /** Kept by its name. */
    private enum class Mark { REMOVING, SET_ASIDE, RETURNING, PHONE }

    private companion object {
        /** iOS takes no value of 4 MiB or more; the rest is room for what the phone adds before it all comes back. */
        const val MAX_STORED_BYTES = 4L * 1024 * 1024 - 256 * 1024

        /** That room may be used on the way back. */
        const val MAX_RETURNED_BYTES = 4L * 1024 * 1024 - 16 * 1024
    }
}

/**
 * The form in which the texts go back into the storage: fields that have their usual value are left out, as
 * the watched marks' own form does, and the other two leave them in. So no text gets longer by this.
 */
private val storedJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = false
}

/** What [text] takes up in the storage of iOS: two bytes for each character as soon as one is not plain ASCII. */
internal fun storedBytes(text: String): Long = if (text.all { it.code < 128 }) text.length.toLong() else text.length * 2L

/**
 * One text of the storage as two: what could go to the account, and what stays on the phone. The second
 * starts without a place in the account's list of changes and with nothing marked for sending.
 */
internal fun splitPayload(kind: HistoryKind, text: String): Pair<String, String> = when (kind) {
    HistoryKind.PROGRESS -> {
        val all = storedJson.decodeFromString<StoredWatchProgressPayload>(text)
        val (staying, moving) = all.entries.partition(WatchProgressEntry::staysOnPhone)
        storedJson.encodeToString(all.copy(entries = moving)) to
            storedJson.encodeToString(StoredWatchProgressPayload(entries = staying))
    }
    HistoryKind.WATCHED -> {
        val all = storedJson.decodeFromString<StoredWatchedPayload>(text)
        val (staying, moving) = all.items.partition(WatchedItem::staysOnPhone)
        val (seriesStaying, seriesMoving) = all.fullyWatchedSeriesKeys.partition(::seriesStaysOnPhone)
        // The lists of other trackers are not the account's; they stay as they are.
        storedJson.encodeToString(
            all.copy(items = moving, fullyWatchedSeriesKeys = seriesMoving.toSet(), providerPayloads = emptyMap()),
        ) to storedJson.encodeToString(
            StoredWatchedPayload(
                items = staying,
                fullyWatchedSeriesKeys = seriesStaying.toSet(),
                providerPayloads = all.providerPayloads,
            ),
        )
    }
    HistoryKind.LIBRARY -> {
        val all = storedJson.decodeFromString<StoredLibraryPayload>(text)
        val (staying, moving) = all.items.partition(LibraryItem::staysOnPhone)
        storedJson.encodeToString(all.copy(items = moving)) to
            storedJson.encodeToString(StoredLibraryPayload(items = staying))
    }
}

/** [earlier] with the entries of [staying] beside it, of two with one key the newer; null when the phone has neither. */
internal fun joinPayloads(kind: HistoryKind, earlier: String?, staying: String?): String? {
    // The storage can't be emptied, so a text that wasn't there before is written as an empty list.
    if (earlier == null || staying == null) return earlier ?: staying
    return when (kind) {
        HistoryKind.PROGRESS -> {
            val own = storedJson.decodeFromString<StoredWatchProgressPayload>(earlier)
            val kept = storedJson.decodeFromString<StoredWatchProgressPayload>(staying)
            storedJson.encodeToString(
                own.copy(entries = newest(own.entries + kept.entries, { it.resolvedProgressKey() }, { it.lastUpdatedEpochMs })),
            )
        }
        HistoryKind.WATCHED -> {
            val own = storedJson.decodeFromString<StoredWatchedPayload>(earlier)
            val kept = storedJson.decodeFromString<StoredWatchedPayload>(staying)
            storedJson.encodeToString(
                own.copy(
                    items = newest(
                        own.items + kept.items,
                        key = { watchedItemKey(it.type, it.id, it.season, it.episode) },
                        timeMs = { normalizeWatchedMarkedAtEpochMs(it.markedAtEpochMs) },
                    ),
                    fullyWatchedSeriesKeys = own.fullyWatchedSeriesKeys + kept.fullyWatchedSeriesKeys,
                    providerPayloads = kept.providerPayloads,
                ),
            )
        }
        HistoryKind.LIBRARY -> {
            val own = storedJson.decodeFromString<StoredLibraryPayload>(earlier)
            val kept = storedJson.decodeFromString<StoredLibraryPayload>(staying)
            storedJson.encodeToString(own.copy(items = newest(own.items + kept.items, { it.type to it.id }, { it.savedAtEpochMs })))
        }
    }
}

/** Of each key the newest, the first of equally old ones, in the place where the key comes first. */
private fun <T> newest(entries: List<T>, key: (T) -> Any, timeMs: (T) -> Long): List<T> {
    val byKey = linkedMapOf<Any, T>()
    entries.forEach { entry ->
        val before = byKey[key(entry)]
        if (before == null || timeMs(entry) > timeMs(before)) byKey[key(entry)] = entry
    }
    return byKey.values.toList()
}

/** The key is "type:id:-1:-1", and the id can hold colons itself. */
private fun seriesStaysOnPhone(key: String): Boolean {
    val id = key.substringAfter(':').substringBeforeLast(':').substringBeforeLast(':')
    return WatchedItem(id = id, type = key.substringBefore(':'), name = "", markedAtEpochMs = 0L).staysOnPhone()
}
