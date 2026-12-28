package com.nuvio.app.features.accounthistory

import co.touchlab.kermit.Logger
import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.library.sync.LibrarySyncItem
import com.nuvio.app.features.library.sync.toLibraryItem
import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watched.normalizeWatchedMarkedAtEpochMs
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.features.watchprogress.isWatchProgressComplete
import com.nuvio.app.features.watchprogress.newestByProgressKey
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.longOrNull

/**
 * Entries that a clean-up took off this phone without a tap. The account keeps them; they stay hidden
 * here until the account's entry is newer than the one that was hidden.
 */
internal class HiddenHistory(private val files: AccountHistoryFiles) {
    private val log = Logger.withTag("AccountHistory")
    private val lock = SynchronizedObject()
    private val loaded = mutableMapOf<String, Map<String, Long>>()

    fun hide(link: AccountProfileLink, timesByIdentity: Map<String, Long>) = synchronized(lock) {
        if (timesByIdentity.isNotEmpty()) store(link, load(link) + timesByIdentity)
    }

    fun isHidden(link: AccountProfileLink, row: HistoryRow): Boolean = synchronized(lock) {
        load(link)[row.key.identity]?.let { row.timeMs <= it } == true
    }

    /** Takes out what the account has a newer entry of. */
    fun forgetOlderThan(link: AccountProfileLink, rows: Collection<HistoryRow>) = synchronized(lock) {
        val hidden = load(link)
        val back = rows.filter { row -> hidden[row.key.identity]?.let { row.timeMs > it } == true }
        if (back.isNotEmpty()) store(link, hidden - back.map { it.key.identity }.toSet())
    }

    /** The viewer set them again: they show, whatever the account's time says. */
    fun showAgain(link: AccountProfileLink, identities: Set<String>) = synchronized(lock) {
        val hidden = load(link)
        if (identities.any(hidden::containsKey)) store(link, hidden - identities)
    }

    /** After the files were deleted. */
    fun forget() = synchronized(lock) { loaded.clear() }

    private fun path(link: AccountProfileLink) = "$HIDDEN_FOLDER/${link.fileKey}.json"

    private fun load(link: AccountProfileLink): Map<String, Long> = loaded.getOrPut(link.fileKey) {
        // Unreadable: the entries show again, which harms nothing.
        files.read(path(link))
            ?.let { runCatching { historyJson.decodeFromString<Map<String, Long>>(it) }.getOrNull() }
            .orEmpty()
    }

    private fun store(link: AccountProfileLink, hidden: Map<String, Long>) {
        loaded[link.fileKey] = hidden
        if (!files.write(path(link), historyJson.encodeToString(hidden))) log.w { "The hidden entries could not be saved" }
    }
}

private const val LOWER_BY_MS = 5 * 60_000L

/** Whether the place in [value] is more than five minutes before the newest one that [rows] have of the same film or episode. */
internal fun lowersPlace(value: JsonObject, rows: Collection<HistoryRow>): Boolean {
    val place = historyRow(HistoryKind.PROGRESS, value)
    val known = rows.filter { row ->
        // An older row of the account may have a key of its own.
        row.key.identity == place.key.identity || row.key.kind == HistoryKind.PROGRESS &&
            row.contentId == place.contentId && row.season == place.season && row.episode == place.episode
    }.maxByOrNull { it.timeMs } ?: return false
    return known.json.long("position") - value.long("position") > LOWER_BY_MS
}

internal fun WaitingWrite.isHeldBack(rows: Collection<HistoryRow>): Boolean =
    rule == WaitingRule.NOT_LOWER && value != null && lowersPlace(value, rows)

/** The account's entries as the phone shows them: [rows] with the [waiting] changes already in place. */
internal fun rowsWithWaiting(
    kind: HistoryKind,
    rows: Collection<HistoryRow>,
    waiting: Collection<WaitingWrite>,
): List<HistoryRow> {
    val shown = rows.filter { it.key.kind == kind }.associateByTo(linkedMapOf()) { it.key.identity }
    waiting.filter { it.key.kind == kind }.forEach { write ->
        val account = shown[write.key.identity]
        // The newest wins here as it does in the account.
        if (account != null && account.timeMs > write.timeMs) return@forEach
        if (write.isHeldBack(shown.values)) return@forEach
        if (write.value == null) shown.remove(write.key.identity) else shown[write.key.identity] = historyRow(kind, write.value)
    }
    return shown.values.filterNot { it.key.staysOnPhone() }
}

/**
 * What stays on the phone, and the account's [rows] instead of the rest. The phone's own entry goes on
 * being used where it is the same one, by its key or id and never by its title: it knows the title, the
 * pictures and the source.
 */
internal fun progressToShow(phone: Collection<WatchProgressEntry>, rows: Collection<HistoryRow>): List<WatchProgressEntry> {
    val (staying, own) = phone.partition(WatchProgressEntry::staysOnPhone)
    val ownByKey = own.newestByProgressKey()
    return staying + rows.map { row ->
        val same = ownByKey[row.key.id] ?: own.firstOrNull {
            it.parentMetaId == row.contentId && it.seasonNumber == row.season && it.episodeNumber == row.episode
        }
        row.toProgressEntry(same)
    }.filterNot(WatchProgressEntry::staysOnPhone)
}

private fun HistoryRow.toProgressEntry(own: WatchProgressEntry?): WatchProgressEntry {
    val position = json.long("position")
    val duration = json.long("duration")
    if (own != null && own.lastUpdatedEpochMs == timeMs && own.lastPositionMs == position) return own.copy(progressKey = key.id)
    val type = json.textOrNull("content_type").orEmpty()
    val videoId = json.textOrNull("video_id")
        ?: if (season != null && episode != null) "$contentId:$season:$episode" else contentId
    // Played elsewhere since: the source it had here may be another one now.
    val sameVideo = own?.takeIf { it.videoId == videoId }
    return WatchProgressEntry(
        contentType = type,
        parentMetaId = contentId,
        parentMetaType = own?.parentMetaType ?: type,
        videoId = videoId,
        // The account keeps no titles for places; the id stands in until the title's details are loaded.
        title = own?.title?.takeIf { it.isNotBlank() } ?: contentId,
        logo = own?.logo,
        poster = own?.poster,
        background = own?.background,
        seasonNumber = season,
        episodeNumber = episode,
        episodeTitle = own?.episodeTitle,
        episodeThumbnail = own?.episodeThumbnail,
        lastPositionMs = position,
        durationMs = duration,
        lastUpdatedEpochMs = timeMs,
        providerName = sameVideo?.providerName,
        providerAddonId = sameVideo?.providerAddonId,
        lastStreamTitle = sameVideo?.lastStreamTitle,
        lastStreamSubtitle = sameVideo?.lastStreamSubtitle,
        pauseDescription = own?.pauseDescription,
        lastSourceUrl = sameVideo?.lastSourceUrl,
        isCompleted = isWatchProgressComplete(position, duration, false),
        progressKey = key.id,
    )
}

internal fun watchedToShow(phone: Collection<WatchedItem>, rows: Collection<HistoryRow>): List<WatchedItem> {
    val (staying, own) = phone.partition(WatchedItem::staysOnPhone)
    val ownByIdentity = own.associateBy { it.historyKey().identity }
    return staying + rows.map { row ->
        val same = ownByIdentity[row.key.identity]
        if (same != null && normalizeWatchedMarkedAtEpochMs(same.markedAtEpochMs) == row.timeMs) {
            same
        } else {
            WatchedItem(
                id = row.contentId,
                type = row.json.textOrNull("content_type").orEmpty(),
                name = row.json.textOrNull("title") ?: same?.name.orEmpty(),
                poster = same?.poster,
                releaseInfo = same?.releaseInfo,
                season = row.season,
                episode = row.episode,
                videoId = same?.videoId,
                markedAtEpochMs = row.timeMs,
            )
        }
    }.filterNot(WatchedItem::staysOnPhone)
}

internal fun libraryToShow(phone: Collection<LibraryItem>, rows: Collection<HistoryRow>): List<LibraryItem> {
    val (staying, own) = phone.partition(LibraryItem::staysOnPhone)
    val ownByIdentity = own.associateBy { HistoryKey.library(it.id, it.type).identity }
    return staying + rows.mapNotNull { row ->
        val same = ownByIdentity[row.key.identity]
        if (same != null && same.savedAtEpochMs == row.timeMs) return@mapNotNull same
        // A field of another kind than expected: this one title isn't shown, the account keeps it.
        val item = runCatching {
            // An empty field is the same as none; without this it would count as one of another kind.
            val fields = JsonObject(row.json.filterValues { it != JsonNull })
            historyJson.decodeFromJsonElement<LibrarySyncItem>(fields).toLibraryItem()
        }.getOrNull() ?: return@mapNotNull null
        // The TV app doesn't send a list status; the one given on this phone stays.
        if (item.status != null || same == null) item else item.copy(status = same.status, statusUpdatedAt = same.statusUpdatedAt)
    }
}

internal fun WatchedItem.historyKey(): HistoryKey = HistoryKey.watched(id, season, episode)

private fun JsonObject.long(name: String): Long = (this[name] as? JsonPrimitive)?.longOrNull ?: 0L

private fun JsonObject.textOrNull(name: String): String? =
    (this[name] as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotBlank() }?.content
