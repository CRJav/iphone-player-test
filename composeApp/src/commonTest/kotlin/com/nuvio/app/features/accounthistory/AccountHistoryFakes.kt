package com.nuvio.app.features.accounthistory

import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/** The moment the sync was turned on in these tests; the made-up account's entries are older. */
internal const val TURNED_ON = 1_800_000_000_000L

internal val testLink = AccountProfileLink("account-one", "profile-two", 2, TURNED_ON)

internal fun progressRow(id: String, time: Long): String =
    """{"content_id":"$id","content_type":"movie","video_id":"$id","season":null,"episode":null,""" +
        """"position":5000,"duration":90000,"last_watched":$time,"progress_key":"$id"}"""

internal fun watchedRow(id: String, time: Long, episode: Int? = null): String =
    """{"content_id":"$id","content_type":"${if (episode == null) "movie" else "series"}","title":"Made up",""" +
        """"season":${if (episode == null) null else 1},"episode":$episode,"watched_at":$time}"""

internal fun libraryRow(id: String, time: Long): String =
    """{"content_id":"$id","content_type":"movie","name":"Made up","added_at":$time}"""

/** [row] as a line in the account's list of changes. */
internal fun change(eventId: Long, operation: String, row: String): String =
    """{"event_id":$eventId,"operation":"$operation",${row.drop(1)}"""

internal fun movie(id: String, time: Long, title: String = "Made up") = WatchProgressEntry(
    contentType = "movie",
    parentMetaId = id,
    parentMetaType = "movie",
    videoId = id,
    title = title,
    lastPositionMs = 5_000L,
    durationMs = 90_000L,
    lastUpdatedEpochMs = time,
)

internal fun mark(id: String, time: Long, episode: Int? = null) = WatchedItem(
    id = id,
    type = if (episode == null) "movie" else "series",
    name = "Made up",
    season = if (episode == null) null else 1,
    episode = episode,
    markedAtEpochMs = time,
)

/** A made-up account: it answers from its lists, takes writes into them and remembers what was asked and written. */
internal class FakeAccountServer(private val now: () -> Long) : AccountHistoryServer {
    class Write(val function: AccountWrite, val profileIndex: Int, val items: JsonArray)

    override var accountId = testLink.accountId
    var profiles = """[{"id":"profile-one","profile_index":1},{"id":"profile-two","profile_index":2}]"""
    val rows = HistoryKind.entries.associateWith { mutableListOf<String>() }
    val changes = HistoryKind.entries.associateWith { mutableListOf<String>() }

    /** Takes the place of the normal answer; it may throw. */
    val instead = mutableMapOf<AccountRead, (JsonObject) -> String>()
    var writeError: Throwable? = null

    /** The write is done, and then this comes instead of the answer. */
    var lostAnswer: Throwable? = null

    /** Ids of entries that the account refuses with a 400, together with everything sent beside them. */
    val badIds = mutableSetOf<String>()
    var beforeRead: (AccountRead) -> Unit = {}

    /** How far the server's clock is behind the phone's; null: it doesn't tell the time. */
    var phoneAheadMs: Long? = 0L

    val reads = mutableListOf<AccountRead>()
    val writes = mutableListOf<Write>()
    var writeTries = 0

    override suspend fun read(read: AccountRead, params: JsonObject): AccountAnswer {
        beforeRead(read)
        reads += read
        val body = instead[read]?.invoke(params) ?: answer(read, params)
        return AccountAnswer(body, serverTime())
    }

    override suspend fun write(ready: ReadyHistory, write: AccountWrite, items: JsonArray): AccountAnswer {
        check(ready.isReady) { "A write without a complete read" }
        writeTries += 1
        writeError?.let { throw it }
        if (badIds.any { id -> items.any { id in it.toString() } }) throw AccountServerError(400)
        writes += Write(write, ready.link.profileIndex, items)
        items.forEach { take(write, it) }
        lostAnswer?.let { throw it }
        return AccountAnswer("", serverTime())
    }

    private fun take(write: AccountWrite, item: JsonElement) {
        val (kind, isPush) = when (write) {
            AccountWrite.PUSH_PROGRESS -> HistoryKind.PROGRESS to true
            AccountWrite.DELETE_PROGRESS -> HistoryKind.PROGRESS to false
            AccountWrite.PUSH_WATCHED -> HistoryKind.WATCHED to true
            AccountWrite.DELETE_WATCHED -> HistoryKind.WATCHED to false
            AccountWrite.PUSH_LIBRARY -> HistoryKind.LIBRARY to true
            AccountWrite.DELETE_LIBRARY -> HistoryKind.LIBRARY to false
        }
        val key = if (isPush) historyRow(kind, item.jsonObject).key else deletedKey(kind, item)
        val list = rows.getValue(kind)
        list.removeAll { row -> historyRows(kind, "[$row]").single().key.identity == key.identity }
        if (isPush) list += item.toString()
    }

    private fun deletedKey(kind: HistoryKind, item: JsonElement): HistoryKey {
        fun text(name: String) = item.jsonObject.getValue(name).jsonPrimitive.content
        return when (kind) {
            HistoryKind.PROGRESS -> HistoryKey.progress(item.jsonPrimitive.content)
            HistoryKind.WATCHED ->
                HistoryKey.watched(text("content_id"), item.jsonObject["season"]?.jsonPrimitive?.int, item.jsonObject["episode"]?.jsonPrimitive?.int)
            HistoryKind.LIBRARY -> HistoryKey.library(text("content_id"), text("content_type"))
        }
    }

    private fun serverTime(): Long? = phoneAheadMs?.let { now() - it }

    private fun answer(read: AccountRead, params: JsonObject): String = when (read) {
        AccountRead.PROFILES -> profiles
        AccountRead.PROFILE_LOCKS, AccountRead.PIN_CHECK -> "[]"
        AccountRead.PROGRESS_CURSOR, AccountRead.WATCHED_CURSOR, AccountRead.LIBRARY_CURSOR -> "10"
        AccountRead.PROGRESS -> list(rows.getValue(HistoryKind.PROGRESS))
        AccountRead.WATCHED -> {
            val size = params.getValue("p_page_size").jsonPrimitive.int
            val page = params.getValue("p_page").jsonPrimitive.int
            list(rows.getValue(HistoryKind.WATCHED).drop((page - 1) * size).take(size))
        }
        AccountRead.LIBRARY -> {
            val limit = params.getValue("p_limit").jsonPrimitive.int
            val offset = params.getValue("p_offset").jsonPrimitive.int
            list(rows.getValue(HistoryKind.LIBRARY).drop(offset).take(limit))
        }
        AccountRead.PROGRESS_CHANGES -> newChanges(HistoryKind.PROGRESS, params)
        AccountRead.WATCHED_CHANGES -> newChanges(HistoryKind.WATCHED, params)
        AccountRead.LIBRARY_CHANGES -> newChanges(HistoryKind.LIBRARY, params)
    }

    /** The changes are numbered from 11, in order. */
    private fun newChanges(kind: HistoryKind, params: JsonObject): String =
        list(changes.getValue(kind).drop((params.getValue("p_since_event_id").jsonPrimitive.long - 10L).toInt()))

    private fun list(items: List<String>): String = items.joinToString(",", "[", "]")
}

/** Files in memory. */
internal class FakeFiles : AccountHistoryFiles {
    val texts = linkedMapOf<String, String>()
    var writable = true

    /** What is read back differs from what was written. */
    var damages = false

    /** Called around every step that a crash could fall beside. */
    var step: (() -> Unit) -> Unit = { it() }

    override fun list(folder: String): List<String> =
        texts.keys.filter { it.startsWith("$folder/") }.map { it.removePrefix("$folder/").substringBefore('/') }.distinct()

    override fun read(path: String): String? = texts[path]

    override fun write(path: String, text: String): Boolean {
        if (!writable) return false
        step { texts[path] = if (damages) text.dropLast(1) else text }
        return true
    }

    override fun delete(path: String): Boolean {
        step { texts.keys.removeAll { it == path || it.startsWith("$path/") } }
        return true
    }

    override fun fullPath(path: String): String = "/made-up/$path"
}

/** One phone, one made-up account and the parts between them. */
internal class HistoryFixture {
    var now = TURNED_ON + 60_000L
    val server = FakeAccountServer { now }
    val files = FakeFiles()
    val copies = AccountHistoryCopies(files)
    val gate = AccountHistoryGate(copies) { now }
    val queue = AccountHistoryQueue(files)

    fun pushMovie(id: String, time: Long = now, link: AccountProfileLink = testLink): Boolean =
        queue.push(link, checkNotNull(HistoryPush.progress(movie(id, time))), now)

    fun deleteMovie(id: String, tappedAt: Long = now): Int =
        queue.delete(testLink, checkNotNull(DeletePermit.forTap(listOf(HistoryKey.progress(id)), tappedAt, false)), now)

    suspend fun read(): HistoryGateState = gate.read(server, testLink)

    suspend fun send(): HistorySendResult = gate.send(server, testLink, queue)
}
