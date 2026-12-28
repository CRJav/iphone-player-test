package com.nuvio.app.features.accounthistory

import co.touchlab.kermit.Logger
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonObject

@Serializable
internal enum class WaitingAction { PUSH, DELETE }

/** What the account's refusals mean for one waiting change. A newer change of the entry starts at [NONE]. */
@Serializable
internal enum class WaitingMark {
    NONE,

    /** It was in a group that the account refused, so from now on it goes by itself. */
    SEND_ALONE,

    /** Refused by itself too. Kept for the viewer to see and discard, never sent again. */
    SET_APART,
}

/** What decides about a change when it is sent, against the account's rows as just read. */
@Serializable
internal enum class WaitingRule {
    /** The newest wins. The only one for a delete. */
    NEWEST,

    /** Only what the account doesn't have in any form: its own entry keeps its time and its fields. */
    ONLY_NEW,

    /**
     * The newest wins, but a place far before the known one is dropped: the film can have begun at 0:00
     * without the viewer's doing. See [lowersPlace].
     */
    NOT_LOWER,
}

/**
 * One change on its way to the account. The account profile is the one of the event, not the one chosen
 * later. [timeMs] is the entry's own time, or that of the tap for a delete. No field has a default, so a
 * damaged file can't turn a push into a delete.
 */
@Serializable
internal data class WaitingWrite(
    val action: WaitingAction,
    val key: HistoryKey,
    val value: JsonObject?,
    val accountId: String,
    val profileId: String,
    val profileIndex: Int,
    val timeMs: Long,
    val eventAtMs: Long,
    val mark: WaitingMark,
    val rule: WaitingRule,
) {
    init {
        require((action == WaitingAction.PUSH) == (value != null)) { "A push has a value and a delete has none" }
    }

    fun belongsTo(link: AccountProfileLink): Boolean =
        accountId == link.accountId && profileId == link.profileId && profileIndex == link.profileIndex

    override fun toString(): String = "WaitingWrite($action)"
}

/**
 * The changes that wait, in one file per account profile. After a lost session the file simply stays; it
 * is found again only with the same account and profile.
 */
internal class AccountHistoryQueue(private val files: AccountHistoryFiles) {
    private val log = Logger.withTag("AccountHistory")
    private val lock = SynchronizedObject()
    private val loaded = mutableMapOf<String, List<WaitingWrite>>()

    /**
     * False: from before the sync was turned on, older than what waits already, or a place that is held back.
     * [rows] are the account's as far as they are known; the gate asks again with those it has read.
     */
    fun push(link: AccountProfileLink, push: HistoryPush, nowMs: Long, rows: Collection<HistoryRow> = emptyList()): Boolean =
        add(link, WaitingAction.PUSH, push.key, push.value, push.timeMs, nowMs, push.rule, rows)

    /** The number of keys that wait now because of [permit]. */
    fun delete(link: AccountProfileLink, permit: DeletePermit, nowMs: Long): Int =
        permit.keys.count { add(link, WaitingAction.DELETE, it, null, permit.tappedAtMs, nowMs, WaitingRule.NEWEST) }

    /** Everything in the file, also what the account refused for good. */
    fun waiting(link: AccountProfileLink): List<WaitingWrite> = synchronized(lock) { load(link) }

    /** What can still be sent. */
    fun sendable(link: AccountProfileLink): List<WaitingWrite> =
        waiting(link).filterNot { it.mark == WaitingMark.SET_APART }

    fun count(link: AccountProfileLink): Int = sendable(link).size

    fun refusedCount(link: AccountProfileLink): Int = waiting(link).count { it.mark == WaitingMark.SET_APART }

    /** The viewer chose not to send them. */
    fun discard(link: AccountProfileLink) = synchronized(lock) { store(link, emptyList()) }

    /** Only those that could still be sent. */
    fun discardSendable(link: AccountProfileLink) = synchronized(lock) {
        store(link, load(link).filter { it.mark == WaitingMark.SET_APART })
    }

    /** Only those the account refused for good. */
    fun discardRefused(link: AccountProfileLink) = synchronized(lock) { store(link, sendable(link)) }

    /**
     * Marks exactly these and moves them behind the others, so that the same few can't stand in front
     * of the rest at every start. A newer change of the same entry stays as it is.
     */
    fun mark(link: AccountProfileLink, writes: Collection<WaitingWrite>, mark: WaitingMark) = synchronized(lock) {
        val (marked, others) = load(link).partition { it in writes }
        if (marked.isNotEmpty()) store(link, others + marked.map { it.copy(mark = mark) })
    }

    /** Takes out exactly these; a newer change of the same entry stays. */
    fun remove(link: AccountProfileLink, done: Collection<WaitingWrite>) = synchronized(lock) {
        if (done.isNotEmpty()) store(link, load(link).filterNot { it in done })
    }

    /** After the files were deleted. */
    fun forget() = synchronized(lock) { loaded.clear() }

    private fun add(
        link: AccountProfileLink,
        action: WaitingAction,
        key: HistoryKey,
        value: JsonObject?,
        timeMs: Long,
        nowMs: Long,
        rule: WaitingRule,
        rows: Collection<HistoryRow> = emptyList(),
    ): Boolean = synchronized(lock) {
        val write = WaitingWrite(
            action, key, value, link.accountId, link.profileId, link.profileIndex, timeMs, nowMs, WaitingMark.NONE,
            rule,
        )
        val before = load(link)
        val same = before.firstOrNull { it.key.identity == key.identity }
        val kept = write.after(same, rows)
        if (kept == null || write.isFromBefore(link) || (same != null && same.timeMs > timeMs)) {
            false
        } else {
            store(link, before.filterNot { it.key.identity == key.identity } + kept)
            true
        }
    }

    private fun path(link: AccountProfileLink) = "$QUEUE_FOLDER/${link.fileKey}.json"

    private fun load(link: AccountProfileLink): List<WaitingWrite> = loaded.getOrPut(link.fileKey) {
        val text = files.read(path(link)) ?: return@getOrPut emptyList()
        runCatching { historyJson.decodeFromString<List<WaitingWrite>>(text) }.getOrElse {
            // Not used and not lost either.
            files.write(path(link) + ".damaged", text)
            log.w { "The waiting changes could not be read: ${it::class.simpleName}" }
            emptyList()
        }
    }

    /** Kept in memory too, so a full phone loses them only when the app ends. */
    private fun store(link: AccountProfileLink, writes: List<WaitingWrite>) {
        loaded[link.fileKey] = writes
        if (!files.write(path(link), historyJson.encodeToString(writes))) {
            log.w { "The waiting changes could not be saved: ${writes.size}" }
        }
    }
}

/** As it waits in the place of [before]; null: it is a place that is held back, and [before] stays. */
private fun WaitingWrite.after(before: WaitingWrite?, rows: Collection<HistoryRow>): WaitingWrite? {
    if (rule != WaitingRule.NOT_LOWER || value == null) return this
    val waiting = before?.takeIf { it.mark != WaitingMark.SET_APART }
    // The viewer removed the place, so any new one is right.
    if (waiting?.action == WaitingAction.DELETE) return copy(rule = WaitingRule.NEWEST)
    val place = waiting?.value?.let { historyRow(HistoryKind.PROGRESS, it) }
    // A place that waits and was released stands for the account's, and what follows it is released with it.
    val isReleased = place != null && waiting?.rule == WaitingRule.NEWEST
    val known = if (isReleased) listOfNotNull(place) else rows + listOfNotNull(place)
    return when {
        lowersPlace(value, known) -> null
        isReleased -> copy(rule = WaitingRule.NEWEST)
        else -> this
    }
}

/** Nothing the phone did before the sync was turned on goes up, whoever asks. */
internal fun WaitingWrite.isFromBefore(link: AccountProfileLink): Boolean =
    timeMs < link.turnedOnAtMs || eventAtMs < link.turnedOnAtMs
