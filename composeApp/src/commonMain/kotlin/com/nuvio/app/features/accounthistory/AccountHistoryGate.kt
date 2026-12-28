package com.nuvio.app.features.accounthistory

import co.touchlab.kermit.Logger
import com.nuvio.app.features.profiles.NuvioProfile
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.concurrent.Volatile

internal enum class ReadOnlyReason {
    /** The account refused the session. */
    SIGN_IN_AGAIN,

    /** Something wasn't read completely, or all of it came back empty although the last copy had entries. */
    NOT_READ,

    /** More progress than one answer is sure to hold. */
    TOO_MANY,

    /** The copy of the answers could not be saved on this phone. */
    COPY_NOT_SAVED,

    /** The account refused a write. Stays until the app starts again or the sync is turned off and on. */
    WRITE_REFUSED,

    /** A write got no answer, so nobody knows whether it was done. */
    WRITE_UNANSWERED,
}

internal sealed interface HistoryGateState {
    /** [chooseProfileAgain]: the account profile is gone, or another one has its place. */
    data class Off(val chooseProfileAgain: Boolean = false) : HistoryGateState
    data object Reading : HistoryGateState
    data class ReadOnly(val reason: ReadOnlyReason) : HistoryGateState
    data object Ready : HistoryGateState
}

/**
 * Proof that one account profile was read completely and copied in this run of the app. Every write asks
 * for it. Only the gate below makes one, at the end of its own read.
 */
internal sealed interface ReadyHistory {
    val link: AccountProfileLink

    /** False from the moment anything resets the gate. */
    val isReady: Boolean
}

internal class HistorySendResult(val sent: Int, val dropped: Int, val waiting: Int)

/**
 * The gate between one phone profile and its account profile. Nothing is written before the account
 * profile was read to the end without an error and the raw answers are in a file. Any error, a refused
 * write and [reset] close it again.
 */
internal class AccountHistoryGate(
    private val copies: AccountHistoryCopies,
    private val nowMs: () -> Long,
) {
    private val log = Logger.withTag("AccountHistory")

    /** One read or one round of writes at a time. */
    private val work = Mutex()
    private val lock = SynchronizedObject()
    private var turn = 0L
    private var writesRefused = false

    @Volatile
    private var current: AccountCopy? = null

    private val _state = MutableStateFlow<HistoryGateState>(HistoryGateState.Off())
    val state: StateFlow<HistoryGateState> = _state.asStateFlow()

    /** The account's entries as last read, each once; null before a complete read. */
    fun rows(kind: HistoryKind): List<HistoryRow>? = current?.rows?.values?.filter { it.key.kind == kind }

    /** True without a complete read, and when the last one is older than [COMPLETE_FOR_MS]: the app can stay in memory for days. */
    fun needsCompleteRead(): Boolean = current?.let { nowMs() - it.completeAtMs !in 0..COMPLETE_FOR_MS } ?: true

    /** For the switch, a sign-out, a lost session, another account and another profile. Works at once. */
    fun reset() = synchronized(lock) {
        turn += 1
        current = null
        writesRefused = false
        _state.value = HistoryGateState.Off()
    }

    /** Reads everything of the account profile of [link] and opens the gate when all of it went well. */
    suspend fun read(server: AccountHistoryServer, link: AccountProfileLink): HistoryGateState = work.withLock {
        val mine = synchronized(lock) {
            turn += 1
            current = null
            _state.value = HistoryGateState.Reading
            turn
        }
        var copy: AccountCopy? = null
        var end: HistoryGateState = HistoryGateState.ReadOnly(ReadOnlyReason.NOT_READ)
        try {
            val answers = mutableMapOf<HistoryKind, List<String>>()
            val read = readEverything(server, link, answers)
            val saved = copies.save(link, read.readAtMs, copyText(link, read, answers))
            copy = read
            end = if (saved) HistoryGateState.Ready else HistoryGateState.ReadOnly(ReadOnlyReason.COPY_NOT_SAVED)
        } catch (error: ReadStopped) {
            end = error.state
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            end = HistoryGateState.ReadOnly(reasonOf(error))
            logFailure("reading the account", error)
        } finally {
            synchronized(lock) {
                if (mine == turn) {
                    current = copy
                    _state.value = if (end == HistoryGateState.Ready && writesRefused) {
                        HistoryGateState.ReadOnly(ReadOnlyReason.WRITE_REFUSED)
                    } else {
                        end
                    }
                }
            }
        }
        log.i { "Account history read: ${stepName(_state.value)}" }
        _state.value
    }

    /** Brings an open gate's copy up to date. A failure closes the gate; only a new [read] opens it. */
    suspend fun readChanges(server: AccountHistoryServer, link: AccountProfileLink): HistoryGateState = work.withLock {
        readyCopy(server, link)?.let { update(server, it) }
        _state.value
    }

    /**
     * Sends what waits in [queue] for [link], deletes first. An entry that lost against the account is
     * dropped; one that could not be sent stays. There is no second try here: the next normal occasion
     * starts with a new [read] when this one failed.
     *
     * One bad entry must not hold up the good ones. When the account refuses a group, its entries are
     * marked to go alone, and the gate stays closed until the next start. Then each goes by itself, after
     * the groups; one that is refused again is set apart. [REFUSALS_IN_A_ROW] such refusals without an
     * accepted one in between mean that the entries are not the cause: they stay marked and the gate closes.
     */
    suspend fun send(
        server: AccountHistoryServer,
        link: AccountProfileLink,
        queue: AccountHistoryQueue,
    ): HistorySendResult = work.withLock {
        var sent = 0
        var dropped = 0
        val refusedAlone = mutableListOf<WaitingWrite>()
        while (true) {
            // Asked anew for every batch: each part may have changed during the last one.
            val copy = readyCopy(server, link) ?: break
            if (queue.count(link) == 0) break
            if (!copy.isFresh() && !update(server, copy)) break
            if (!copy.clockIsRight()) {
                log.w { "Nothing sent: the phone's clock is ahead of the server's or can't be compared" }
                break
            }
            val judged = queue.sendable(link).filterNot { it in refusedAlone }.groupBy { judge(it, copy) }
            val lost = judged[Verdict.DROP].orEmpty()
            queue.remove(link, lost)
            dropped += lost.size
            val batch = nextBatch(judged[Verdict.SEND].orEmpty())
            if (batch.isEmpty()) {
                queue.mark(link, refusedAlone, WaitingMark.SET_APART)
                break
            }
            val alone = batch.first().mark == WaitingMark.SEND_ALONE
            val end = write(server, copy, batch)
            if (end == WriteEnd.DONE) {
                queue.remove(link, batch)
                sent += batch.size
                if (alone) {
                    queue.mark(link, refusedAlone, WaitingMark.SET_APART)
                    refusedAlone.clear()
                }
            } else if (end == WriteEnd.REFUSED && alone) {
                refusedAlone += batch
                if (refusedAlone.size == REFUSALS_IN_A_ROW) {
                    queue.mark(link, refusedAlone, WaitingMark.SEND_ALONE)
                    close(copy, ReadOnlyReason.WRITE_REFUSED)
                    break
                }
            } else {
                if (end == WriteEnd.REFUSED) {
                    queue.mark(link, batch, WaitingMark.SEND_ALONE)
                    close(copy, ReadOnlyReason.WRITE_REFUSED)
                }
                break
            }
        }
        HistorySendResult(sent, dropped, queue.count(link)).also {
            if (it.sent + it.dropped + it.waiting > 0) {
                log.i { "Account history: ${it.sent} sent, ${it.dropped} dropped, ${it.waiting} waiting" }
            }
        }
    }

    /** Null unless the gate is open for exactly this account, profile and moment of turning on. */
    private fun readyCopy(server: AccountHistoryServer, link: AccountProfileLink): AccountCopy? =
        current?.takeIf { it.isReady && it.link == link && server.accountId == link.accountId }

    private suspend fun readEverything(
        server: AccountHistoryServer,
        link: AccountProfileLink,
        answers: MutableMap<HistoryKind, List<String>>,
    ): AccountCopy {
        if (server.accountId != link.accountId) throw ReadStopped(HistoryGateState.Off(chooseProfileAgain = true))
        val profiles = readAccountHistoryProfiles(server)
        if (profiles.isEmpty()) throw AccountAnswerUnreadable()
        if (!profiles.hasProfileOf(link)) throw ReadStopped(HistoryGateState.Off(chooseProfileAgain = true))

        val copy = AccountCopy(link, startedAtMs = nowMs())
        // Before the lists: what the TVs change during the read is then in the next list of changes.
        copy.cursors = HistoryKind.entries.associateWith { readCursor(server, copy, it) }
        val rows = linkedMapOf<String, HistoryRow>()
        HistoryKind.entries.forEach { kind -> answers[kind] = readAllPages(server, copy, kind, rows) }
        if (rows.isEmpty() && copies.lastHadRows(link)) {
            log.w { "The account's lists are all empty and the last copy's were not: taken for not read" }
            throw ReadStopped(HistoryGateState.ReadOnly(ReadOnlyReason.NOT_READ))
        }
        copy.rows = rows
        return copy
    }

    private fun List<NuvioProfile>.hasProfileOf(link: AccountProfileLink): Boolean =
        singleOrNull { it.profileIndex == link.profileIndex }?.id == link.profileId

    private suspend fun readCursor(server: AccountHistoryServer, copy: AccountCopy, kind: HistoryKind): Long {
        val answer = server.read(kind.cursorRead, buildJsonObject { put("p_profile_id", copy.link.profileIndex) })
        copy.compareClock(answer)
        return answer.body.trim().toLongOrNull() ?: throw AccountAnswerUnreadable()
    }

    /** Every page of [kind] into [rows]; returns the answers as they came. */
    private suspend fun readAllPages(
        server: AccountHistoryServer,
        copy: AccountCopy,
        kind: HistoryKind,
        rows: MutableMap<String, HistoryRow>,
    ): List<String> {
        val pages = mutableListOf<String>()
        while (true) {
            val answer = server.read(kind.listRead, pageParams(kind, copy.link.profileIndex, pages.size))
            copy.compareClock(answer)
            val page = historyRows(kind, answer.body)
            pages += answer.body
            val before = rows.size
            page.forEach { row ->
                val same = rows[row.key.identity]
                if (same == null || row.timeMs > same.timeMs) rows[row.key.identity] = row
            }
            if (kind == HistoryKind.PROGRESS) {
                // It has no pages, and the server may cut an answer off at this many rows without a word.
                if (page.size >= SERVER_ROW_LIMIT) throw ReadStopped(HistoryGateState.ReadOnly(ReadOnlyReason.TOO_MANY))
                return pages
            }
            if (page.size > kind.pageSize) throw AccountAnswerUnreadable()
            if (page.size < kind.pageSize) break
            // The same page again: the server doesn't turn pages, so the end would never come.
            if (rows.size == before) throw AccountAnswerUnreadable()
        }
        // A change between two pages can push an entry from one to the other, past this read.
        if (pages.size > 1 && readCursor(server, copy, kind) != copy.cursors[kind]) throw AccountAnswerUnreadable()
        return pages
    }

    /** The answers letter for letter, with what is needed to make sense of them. */
    private fun copyText(link: AccountProfileLink, copy: AccountCopy, answers: Map<HistoryKind, List<String>>): String =
        HistoryKind.entries.joinToString(
            separator = ",",
            prefix = "{\"format\":1,\"read_at\":${copy.readAtMs},\"profile_index\":${link.profileIndex},",
            postfix = "}",
        ) { kind ->
            val name = kind.name.lowercase()
            "\"${name}_cursor\":${copy.cursors[kind]},\"${name}_answers\":[${answers[kind].orEmpty().joinToString(",")}]"
        }

    /** False: the gate is closed now. */
    private suspend fun update(server: AccountHistoryServer, copy: AccountCopy): Boolean {
        try {
            val startedAt = nowMs()
            val rows = copy.rows.toMutableMap()
            val cursors = copy.cursors.toMutableMap()
            HistoryKind.entries.forEach { kind ->
                while (true) {
                    val since = cursors.getValue(kind)
                    val answer = server.read(
                        kind.changesRead,
                        buildJsonObject {
                            put("p_profile_id", copy.link.profileIndex)
                            put("p_since_event_id", since)
                            put("p_limit", kind.pageSize)
                        },
                    )
                    copy.compareClock(answer)
                    val changes = historyChanges(kind, answer.body).sortedBy { it.eventId }
                    if (changes.isEmpty()) break
                    if (changes.first().eventId <= since) throw AccountAnswerUnreadable()
                    changes.forEach { change ->
                        if (change.row == null) rows.remove(change.key.identity) else rows[change.key.identity] = change.row
                    }
                    cursors[kind] = changes.last().eventId
                    if (changes.size < kind.pageSize) break
                }
            }
            copy.rows = rows
            copy.cursors = cursors
            copy.readAtMs = startedAt
            return copy.isReady
        } catch (error: CancellationException) {
            close(copy, ReadOnlyReason.NOT_READ)
            throw error
        } catch (error: Throwable) {
            close(copy, reasonOf(error))
            logFailure("reading the changes", error)
            return false
        }
    }

    private enum class Verdict { SEND, DROP, KEEP }

    private fun judge(write: WaitingWrite, copy: AccountCopy): Verdict {
        if (!write.belongsTo(copy.link)) return Verdict.KEEP
        if (write.isFromBefore(copy.link) || write.key.staysOnPhone()) return Verdict.DROP
        // Made while the phone's clock was wrong: it would win against everything the TVs write.
        if (write.timeMs > nowMs() + CLOCK_TOLERANCE_MS) return Verdict.DROP
        // Before the look at its own key: the account can have the further place under an older one.
        if (write.isHeldBack(copy.rows.values)) return Verdict.DROP
        val accountTime = copy.rows[write.key.identity]?.timeMs ?: return Verdict.SEND
        if (write.rule == WaitingRule.ONLY_NEW) return Verdict.DROP
        val wins = when (write.action) {
            WaitingAction.PUSH -> write.timeMs > accountTime
            WaitingAction.DELETE -> write.timeMs >= accountTime
        }
        return if (wins) Verdict.SEND else Verdict.DROP
    }

    /** Groups first, one function at a time and deletes before the rest; then the marked ones, one by one. */
    private fun nextBatch(sendable: List<WaitingWrite>): List<WaitingWrite> {
        val writes = sendable.filter { it.mark == WaitingMark.NONE }.ifEmpty { return sendable.take(1) }
        val first = writes.firstOrNull { it.action == WaitingAction.DELETE } ?: writes.firstOrNull() ?: return emptyList()
        return writes.filter { it.function == first.function }.take(BATCH)
    }

    private enum class WriteEnd {
        DONE,

        /** The account doesn't take what is in it; the gate is still open. */
        REFUSED,

        /** Not done for another reason, or nobody knows; the gate is closed now. */
        STOPPED,
    }

    private suspend fun write(server: AccountHistoryServer, copy: AccountCopy, batch: List<WaitingWrite>): WriteEnd {
        val items = JsonArray(batch.map { it.value ?: it.key.toDeleteJson() })
        try {
            copy.compareClock(server.write(copy, batch.first().function, items))
        } catch (error: CancellationException) {
            close(copy, ReadOnlyReason.WRITE_UNANSWERED)
            throw error
        } catch (error: Throwable) {
            logFailure("writing", error)
            val reason = when ((error as? AccountServerError)?.status) {
                UNAUTHORIZED -> ReadOnlyReason.SIGN_IN_AGAIN
                NO_PERMISSION -> ReadOnlyReason.WRITE_REFUSED
                TIMED_OUT, TOO_MANY_REQUESTS -> ReadOnlyReason.WRITE_UNANSWERED
                in 400..499 -> return WriteEnd.REFUSED
                else -> ReadOnlyReason.WRITE_UNANSWERED
            }
            close(copy, reason)
            return WriteEnd.STOPPED
        }
        val rows = copy.rows.toMutableMap()
        batch.forEach { write ->
            if (write.value == null) {
                rows.remove(write.key.identity)
            } else {
                rows[write.key.identity] = historyRow(write.key.kind, write.value)
            }
        }
        copy.rows = rows
        return WriteEnd.DONE
    }

    /** Closes the gate unless a [reset] or a new [read] already did. */
    private fun close(copy: AccountCopy, reason: ReadOnlyReason) = synchronized(lock) {
        if (current === copy) {
            if (reason == ReadOnlyReason.WRITE_REFUSED) writesRefused = true
            _state.value = HistoryGateState.ReadOnly(reason)
        }
    }

    private fun reasonOf(error: Throwable): ReadOnlyReason =
        if ((error as? AccountServerError)?.status == UNAUTHORIZED) ReadOnlyReason.SIGN_IN_AGAIN else ReadOnlyReason.NOT_READ

    /** The kind of failure and its number only: the messages hold addresses, names and titles. */
    private fun logFailure(step: String, error: Throwable) {
        val status = (error as? AccountServerError)?.status
        log.w { "Account history failed at $step: ${error::class.simpleName} ${status ?: ""}" }
    }

    private fun stepName(state: HistoryGateState): String = when (state) {
        is HistoryGateState.Off -> "off"
        HistoryGateState.Reading -> "reading"
        is HistoryGateState.ReadOnly -> "read only, ${state.reason}"
        HistoryGateState.Ready -> "ready"
    }

    /** What the account profile holds, kept up to date by the changes read and written since. */
    private inner class AccountCopy(override val link: AccountProfileLink, startedAtMs: Long) : ReadyHistory {
        @Volatile
        var rows: Map<String, HistoryRow> = emptyMap()
        var cursors: Map<HistoryKind, Long> = emptyMap()
        var readAtMs: Long = startedAtMs

        /** Stays: a read of the changes alone doesn't look at the profile and doesn't notice a gap in them. */
        val completeAtMs: Long = startedAtMs

        /** How far the phone's clock is ahead of the server's; null while the server didn't say. */
        private var aheadMs: Long? = null

        override val isReady: Boolean get() = current === this && _state.value == HistoryGateState.Ready

        fun compareClock(answer: AccountAnswer) {
            aheadMs = answer.serverTimeMs?.let { nowMs() - it }
        }

        fun clockIsRight(): Boolean = aheadMs?.let { it <= CLOCK_TOLERANCE_MS } == true

        fun isFresh(): Boolean = nowMs() - readAtMs in 0..FRESH_MS
    }

    private class ReadStopped(val state: HistoryGateState) : Exception()

    private companion object {
        const val FRESH_MS = 2 * 60_000L
        const val COMPLETE_FOR_MS = 24 * 60 * 60_000L
        const val CLOCK_TOLERANCE_MS = 5 * 60_000L
        const val SERVER_ROW_LIMIT = 1_000
        const val BATCH = 50
        const val REFUSALS_IN_A_ROW = 3
        const val NO_PERMISSION = 403
        const val TIMED_OUT = 408
        const val TOO_MANY_REQUESTS = 429
    }
}

private val HistoryKind.cursorRead: AccountRead
    get() = when (this) {
        HistoryKind.PROGRESS -> AccountRead.PROGRESS_CURSOR
        HistoryKind.WATCHED -> AccountRead.WATCHED_CURSOR
        HistoryKind.LIBRARY -> AccountRead.LIBRARY_CURSOR
    }

private val HistoryKind.listRead: AccountRead
    get() = when (this) {
        HistoryKind.PROGRESS -> AccountRead.PROGRESS
        HistoryKind.WATCHED -> AccountRead.WATCHED
        HistoryKind.LIBRARY -> AccountRead.LIBRARY
    }

private val HistoryKind.changesRead: AccountRead
    get() = when (this) {
        HistoryKind.PROGRESS -> AccountRead.PROGRESS_CHANGES
        HistoryKind.WATCHED -> AccountRead.WATCHED_CHANGES
        HistoryKind.LIBRARY -> AccountRead.LIBRARY_CHANGES
    }

/** The TV app's own page sizes. */
private val HistoryKind.pageSize: Int
    get() = if (this == HistoryKind.LIBRARY) 500 else 900

private fun pageParams(kind: HistoryKind, profileIndex: Int, pagesRead: Int): JsonObject = buildJsonObject {
    put("p_profile_id", profileIndex)
    when (kind) {
        HistoryKind.PROGRESS -> Unit
        HistoryKind.WATCHED -> {
            put("p_page", pagesRead + 1)
            put("p_page_size", kind.pageSize)
        }
        HistoryKind.LIBRARY -> {
            put("p_limit", kind.pageSize)
            put("p_offset", pagesRead * kind.pageSize)
        }
    }
}

/** The one of the six functions that carries this change. */
internal val WaitingWrite.function: AccountWrite
    get() = when (key.kind) {
        HistoryKind.PROGRESS -> if (action == WaitingAction.PUSH) AccountWrite.PUSH_PROGRESS else AccountWrite.DELETE_PROGRESS
        HistoryKind.WATCHED -> if (action == WaitingAction.PUSH) AccountWrite.PUSH_WATCHED else AccountWrite.DELETE_WATCHED
        HistoryKind.LIBRARY -> if (action == WaitingAction.PUSH) AccountWrite.PUSH_LIBRARY else AccountWrite.DELETE_LIBRARY
    }
