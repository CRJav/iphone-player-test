package com.nuvio.app.features.accounthistory

import co.touchlab.kermit.Logger
import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.profiles.MAX_PROFILES
import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watched.normalizeWatchedMarkedAtEpochMs
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile

/** The three repositories, as the sync needs them. The numbers are phone profiles. */
internal interface PhoneHistory {
    /** Puts into the storage what is still on its way there. */
    fun finishWriting(phoneProfileId: Int)

    /** Reads the storage again when this profile is the one in memory. */
    fun loadAgain(phoneProfileId: Int)

    /**
     * Takes the account's entries, when this profile is the one in memory. [rows] is asked inside the
     * repository's own lock, so nothing can come between the answer and its use; null: change nothing.
     */
    fun show(phoneProfileId: Int, rows: (HistoryKind) -> List<HistoryRow>?)

    /** False while a tracker is the chosen source: then nothing is deleted in the account. */
    fun usesOwnSource(): Boolean

    /** The viewer's own poster service, "" without one. Its address can hold a key. */
    fun posterPattern(): String
}

/** The account that is signed in. Nothing here may throw, except for a cancelled coroutine. */
internal interface HistoryAccount {
    /** Null without a session. The same object as long as it is the same account. */
    suspend fun server(): AccountHistoryServer?

    suspend fun signOut()
}

internal enum class HistoryOccasion {
    /** The app's start, the return to it, another phone profile, every 15 minutes. */
    NORMAL,

    /** The viewer signed in or chose to send first: reads at once, however short ago the last try was. */
    VIEWER,

    /** Something was watched or tapped. */
    EVENT,
}

/** Taken at the moment of the tap, before anything is fetched for it. */
internal class HistoryTap(val phoneProfileId: Int, val link: AccountProfileLink?, val atMs: Long)

/** One tap that would delete more than [DeletePermit.ASK_ABOVE] entries in the account. */
internal class HistoryQuestion(val tap: HistoryTap, val keys: List<HistoryKey>, val change: () -> Unit)

/** What the settings say about one phone profile. */
internal data class AccountHistoryStatus(
    val isOn: Boolean,
    /** Set when the sync turned itself off, until the viewer turns it on or off. */
    val stopped: HistoryStop?,
    /** The phone's own earlier history isn't back completely; the next start tries again. */
    val isUnfinished: Boolean,
    val gate: HistoryGateState,
    val waiting: Int,
    val refused: Int,
)

/**
 * Owns the sync: which phone profile is linked to which account profile, when the phone's own history is
 * exchanged for the account's, and when something is read or sent. Without a link it asks the account
 * nothing and moves nothing.
 *
 * Epochs: the repositories keep their lists in memory and write them back. Each exchange gives the phone
 * profile a new epoch; a save that belongs to an older one is dropped, or it would put one history into
 * the other. A repository asks for the epoch first and reads the storage after that. The first question
 * in a run also finishes what a crash cut off.
 *
 * Order of the locks, outermost first; nobody takes one while holding one further down:
 * 1. [emptying], only in [leaveForGood], until the phone is empty. [turnOn] looks whether it is taken, and never
 *    waits for it.
 * 2. [work], one exchange or occasion at a time. Only suspending functions take it, never a repository.
 * 3. The repositories' own locks (loadLock, persistLock and persistenceLock before those of the lists).
 * 4. [storageLock]. Under it only files and the storage are touched, never [phone] and never [account].
 * 5. Those inside the gate, the queue and the hidden entries. They call nothing but files.
 */
internal class AccountHistorySync(
    private val files: AccountHistoryFiles,
    private val payloads: (Int) -> HistoryPayloads,
    private val phone: PhoneHistory,
    private val account: HistoryAccount,
    private val activeProfile: () -> Int,
    private val nowMs: () -> Long,
    private val scope: CoroutineScope,
) {
    private val log = Logger.withTag("AccountHistory")
    private val emptying = Mutex()
    private val work = Mutex()
    private val storageLock = SynchronizedObject()
    private val profiles = mutableMapOf<Int, PhoneProfile>()
    private val links = AccountHistoryLinks(files)
    private val copies = AccountHistoryCopies(files)
    private val queue = AccountHistoryQueue(files)
    private val hidden = HiddenHistory(files)

    private val _question = MutableStateFlow<HistoryQuestion?>(null)
    val question: StateFlow<HistoryQuestion?> = _question.asStateFlow()

    /** The four fields before the last two belong to [storageLock]. */
    private class PhoneProfile(val earlier: EarlierHistory, val gate: AccountHistoryGate) {
        var epoch = 0L
        var stored: StoredLink? = null
        var isOn = false
        var isUnfinished = false
        val isTurningOff get() = stored?.stopped == HistoryStop.TURNING_OFF

        /** The viewer turned the sync off, and an occasion may still be running. */
        @Volatile
        var isStopping = false

        /** The last try to read, also a failed one. Belongs to [work]. */
        var lastReadMs: Long? = null
    }

    // The storage

    /** To be asked before every read of the storage. */
    fun epoch(id: Int): Long = synchronized(storageLock) { profile(id).epoch }

    /** False: [save] belongs to a history that isn't in its place any more, and was not run. */
    fun store(id: Int, epoch: Long, save: () -> Unit): Boolean = synchronized(storageLock) {
        (profile(id).epoch == epoch).also { if (it) save() }
    }

    private fun profile(id: Int): PhoneProfile = synchronized(storageLock) {
        profiles[id] ?: prepared(id).also { profiles[id] = it }
    }

    /** Once per run of the app and before the first read: the storage must fit the link. */
    private fun prepared(id: Int): PhoneProfile {
        val profile = PhoneProfile(EarlierHistory(files, payloads(id), id), AccountHistoryGate(copies, nowMs))
        val stored = links.read(id)
        profile.stored = stored
        var state = profile.earlier.recover()
        if (stored != null && stored.stopped == null) {
            // With the phone's own history still in place it stays there: only the viewer's tap sets it aside, which
            // writes over the file of the last time.
            if (state == EarlierHistoryState.SET_ASIDE) {
                profile.isOn = true
                return profile
            }
            markStopped(id, profile, HistoryStop.HISTORY_UNFINISHED)
        }
        if (state == EarlierHistoryState.SET_ASIDE) state = profile.earlier.bringBack()
        profile.isUnfinished = state != EarlierHistoryState.PHONE
        if (profile.isTurningOff) finishTurningOff(id, profile)
        return profile
    }

    /** The only way in which the history is exchanged while the app runs. */
    private fun exchange(id: Int, step: (PhoneProfile) -> Unit) {
        phone.finishWriting(id)
        synchronized(storageLock) {
            val profile = profile(id)
            profile.epoch += 1
            step(profile)
        }
        phone.loadAgain(id)
    }

    private fun bringBack(profile: PhoneProfile) {
        profile.isUnfinished = profile.earlier.bringBack() != EarlierHistoryState.PHONE
    }

    /** False: not saved, and everything is as before. */
    private fun startTurningOff(id: Int, profile: PhoneProfile): Boolean {
        val marked = profile.stored?.copy(stopped = HistoryStop.TURNING_OFF) ?: return false
        if (!links.write(id, marked)) {
            profile.stored?.let { links.write(id, it) }
            return false
        }
        profile.stored = marked
        profile.isOn = false
        return true
    }

    /**
     * Only with the phone's history back is off certain: then what waits is discarded, and the link goes last. A
     * crash before that leaves a link that says so, and the next start comes here again.
     */
    private fun finishTurningOff(id: Int, profile: PhoneProfile): Boolean {
        if (profile.isUnfinished) return false
        profile.stored?.let { queue.discard(it.link) }
        if (!links.remove(id)) return false
        profile.stored = null
        return true
    }

    /** When it can't be saved, the next start finds the reason again by itself. */
    private fun markStopped(id: Int, profile: PhoneProfile, reason: HistoryStop) {
        profile.isOn = false
        profile.stored = profile.stored?.copy(stopped = reason)?.also { links.write(id, it) }
        log.w { "Account history turned itself off: $reason" }
    }

    // On and off

    /** Null while the sync is off. */
    fun linkWhenOn(id: Int): AccountProfileLink? = synchronized(storageLock) {
        profile(id).run { if (isOn) stored?.link else null }
    }

    /** The link of a sync that turned itself off counts too: its changes still wait. */
    fun storedLink(id: Int): AccountProfileLink? = synchronized(storageLock) { profile(id).stored?.link }

    fun status(id: Int): AccountHistoryStatus = synchronized(storageLock) {
        val profile = profile(id)
        val link = profile.stored?.link
        AccountHistoryStatus(
            isOn = profile.isOn,
            stopped = profile.stored?.stopped,
            isUnfinished = profile.isUnfinished,
            gate = profile.gate.state.value,
            waiting = link?.let(queue::count) ?: 0,
            refused = link?.let(queue::refusedCount) ?: 0,
        )
    }

    /** [status], asked again every second for as long as somebody collects it. Reads no files after the first time. */
    fun statusUpdates(id: Int): Flow<AccountHistoryStatus> = flow {
        while (true) {
            emit(status(id))
            delay(STATUS_EVERY_MS)
        }
    }.distinctUntilChanged()

    /** The phone profiles whose sync is on: those that [signOut] turns off. */
    fun turnedOn(): List<Int> = links.all().keys.filter { linkWhenOn(it) != null }.sorted()

    /** Those and the ones whose sync stopped by itself, all that [leaveForGood] removes. */
    fun linked(): List<Int> = known().filter { storedLink(it) != null }

    /** The phone profiles whose own history isn't back, with a link or without one that can be read. */
    private fun notInPlace(): List<Int> = known().filterNot { id -> synchronized(storageLock) { profile(id).earlier.isInPlace() } }

    /** Every phone profile there can be, and those that only a link or a file of the earlier history still tells of. */
    private fun known(): List<Int> =
        ((1..MAX_PROFILES) + links.ids() + files.list(EARLIER_FOLDER).mapNotNull(String::toIntOrNull)).distinct().sorted()

    /** The signed-in account, for choosing one of its profiles. Null without a session. */
    suspend fun signedInServer(): AccountHistoryServer? = account.server()

    /** Linked to another phone profile: both would share one list of waiting changes. Not to be offered. */
    fun isTaken(id: Int, accountId: String, profileId: String): Boolean =
        links.all().any { (other, stored) ->
            other != id && stored.link.accountId == accountId && stored.link.profileId == profileId
        }

    /** The viewer saw the account and chose the profile. True when the sync is on afterwards. */
    suspend fun turnOn(id: Int, accountId: String, profileId: String, profileIndex: Int): Boolean = work.withLock {
        // The phone is about to be emptied, and a link made now would be left in it.
        if (emptying.isLocked) return@withLock false
        if (account.server()?.accountId != accountId) return@withLock false
        if (linkWhenOn(id) != null || isTaken(id, accountId, profileId)) return@withLock false
        // Turning off comes to its end first: the history in the file is still to come back.
        if (status(id).stopped == HistoryStop.TURNING_OFF) return@withLock false
        val new = runCatching { AccountProfileLink(accountId, profileId, profileIndex, nowMs()) }.getOrNull()
            ?: return@withLock false
        // The same account profile again: what waits since the last time is still to be sent.
        val link = storedLink(id)?.takeIf { it.fileKey == new.fileKey && queue.count(it) > 0 } ?: new
        exchange(id) { profile ->
            // The link comes last, so a crash in between ends in "off".
            val stored = StoredLink(link, stopped = null)
            if (profile.earlier.setAside() == EarlierHistoryState.SET_ASIDE && links.write(id, stored)) {
                profile.stored = stored
                profile.isOn = true
                profile.isUnfinished = false
            } else {
                profile.stored?.let { links.write(id, it) } ?: links.remove(id)
                bringBack(profile)
            }
        }
        val profile = profile(id)
        profile.gate.reset()
        profile.lastReadMs = null
        update(id, HistoryOccasion.NORMAL)
        linkWhenOn(id) != null
    }

    /**
     * The viewer's own choice: brings the phone's history back, discards what still waits, so ask before, and
     * forgets the link. False: either nothing could be saved and the sync is still on, or the history isn't
     * back; then the link stays as [HistoryStop.TURNING_OFF], nothing is read or sent, and this can be asked
     * again, as the next start does by itself.
     */
    suspend fun turnOff(id: Int): Boolean {
        val profile = profile(id)
        // Closes the gate at once; an answer that is still under way is waited for below.
        profile.isStopping = true
        profile.gate.reset()
        try {
            return work.withLock {
                if (storedLink(id) == null) return@withLock true
                var isOff = false
                exchange(id) {
                    if (startTurningOff(id, it)) {
                        bringBack(it)
                        isOff = finishTurningOff(id, it)
                    }
                }
                profile.gate.reset()
                isOff
            }
        } finally {
            profile.isStopping = false
        }
    }

    /**
     * One occasion before the viewer turns the sync off. False: something still waits, or was refused
     * just now, which the viewer doesn't know yet.
     */
    suspend fun sendFirst(id: Int): Boolean {
        val refusedBefore = status(id).refused
        occasion(id, HistoryOccasion.VIEWER)
        return status(id).run { waiting == 0 && refused <= refusedBefore }
    }

    /** The viewer chose not to send what waits. What the account refused stays, to be seen. */
    fun discardWaiting(id: Int) = discard(id, queue::discardSendable)

    /** Only what the account refused for good. */
    fun discardRefused(id: Int) = discard(id, queue::discardRefused)

    /** The occasion afterwards has the phone show the account's entries again in place of the discarded ones. */
    private fun discard(id: Int, what: (AccountProfileLink) -> Unit) {
        what(storedLink(id) ?: return)
        sendSoon(id)
    }

    /**
     * Ask before, as for [turnOff]. False: one profile is still on, and nobody was signed out. One whose history
     * isn't back yet is no obstacle: it sends nothing any more, and its way back needs no session.
     */
    suspend fun signOut(): Boolean {
        turnedOn().forEach { turnOff(it) }
        if (turnedOn().isNotEmpty()) return false
        endSession()
        return true
    }

    /**
     * Before this phone's profiles are emptied: the stopped links go too, with what waits for them. False: one
     * link is still there, or the own history of a profile isn't back, which would otherwise return into the emptied
     * phone. Then nobody was signed out. To be asked without any link too: a link can be damaged. Then the session
     * stays, as it isn't the sync's.
     *
     * [empty] is what empties the phone, or finds that it can't. It runs in here, only when nothing is in its way, so
     * that no sync is turned on before it has ended, however it ends. It must not call this again.
     */
    suspend fun leaveForGood(empty: suspend () -> Unit): Boolean = emptying.withLock {
        // One that is being turned on right now comes to its end first, and counts below.
        work.withLock { }
        val linked = linked()
        linked.forEach { turnOff(it) }
        if (linked().isNotEmpty()) return@withLock false
        // Nothing else asks for these again before the next start.
        notInPlace().forEach { id ->
            work.withLock { if (storedLink(id) == null) exchange(id) { bringBack(it) } }
        }
        if (notInPlace().isNotEmpty()) return@withLock false
        if (linked.isNotEmpty()) endSession()
        empty()
        true
    }

    /**
     * After this phone's profiles were emptied, whoever did it: removes what the sync kept beside them. Nothing while
     * one link is there or one history isn't back, which would be lost with its file. The empty storage is on the
     * disk before anything goes, and with every history in its place a kill at any point brings none back.
     *
     * The epochs go on: a repository may have asked for one already.
     */
    fun phoneEmptied() = synchronized(storageLock) {
        val ids = known()
        // Not through [profile]: finishing now would put an old history into the empty phone.
        val isClean = ids.none { id ->
            profiles[id]?.stored != null || links.read(id) != null || !EarlierHistory(files, payloads(id), id).isInPlace()
        }
        if (!isClean || !payloads(ids.first()).flush()) return@synchronized
        listOf(LINKS_FOLDER, QUEUE_FOLDER, HIDDEN_FOLDER, COPIES_FOLDER, EARLIER_FOLDER).forEach { files.delete(it) }
        ids.forEach { payloads(it).removeMark() }
        queue.forget()
        hidden.forget()
        profiles.values.forEach {
            it.isUnfinished = false
            it.gate.reset()
        }
    }

    private suspend fun endSession() {
        account.signOut()
        sessionLost()
    }

    /** The links and what waits stay, for the same account after its next sign-in. */
    fun sessionLost() = synchronized(storageLock) { profiles.values.forEach { it.gate.reset() } }

    /** Without a tap of the viewer, so nothing is lost: the link and what waits for it stay. */
    private fun stop(id: Int, reason: HistoryStop) {
        exchange(id) {
            markStopped(id, it, reason)
            bringBack(it)
        }
        profile(id).gate.reset()
    }

    // Reading and sending

    /** Reads what is new, sends what waits and shows the result. Nothing is tried twice in here. */
    suspend fun occasion(id: Int, why: HistoryOccasion) = work.withLock { update(id, why) }

    private suspend fun update(id: Int, why: HistoryOccasion) {
        val profile = profile(id)
        val link = linkWhenOn(id) ?: return
        val server = account.server() ?: return sessionLost()
        if (server.accountId != link.accountId) return stop(id, HistoryStop.OTHER_ACCOUNT)
        if (profile.isStopping) return
        val gate = profile.gate
        val before = gate.state.value
        // An open gate whose complete read is too old goes the way of a closed one. It closes for the read, and
        // stays closed when that fails, so nothing is sent on the old state.
        if (before == HistoryGateState.Ready && !gate.needsCompleteRead()) {
            if (!isRecent(profile.lastReadMs)) {
                profile.lastReadMs = nowMs()
                gate.readChanges(server, link)
            }
        } else if (why == HistoryOccasion.EVENT && !mayReadForEvent(before, profile.lastReadMs)) {
            return
        } else if (why != HistoryOccasion.NORMAL || before !is HistoryGateState.ReadOnly || !isRecent(profile.lastReadMs)) {
            // A complete read is many requests, and iOS reports a return after Control Center too. The first
            // read of a run, after turning on or after a lost session finds the gate off and doesn't wait.
            profile.lastReadMs = nowMs()
            val now = gate.read(server, link)
            if (now is HistoryGateState.Off) {
                if (now.chooseProfileAgain) stop(id, HistoryStop.PROFILE_CHANGED)
                return
            }
        }
        if (profile.isStopping) return
        gate.send(server, link, queue)
        HistoryKind.entries.forEach { kind -> gate.rows(kind)?.let { hidden.forgetOlderThan(link, it) } }
        phone.show(id) { kind -> rowsToShow(id, kind) }
    }

    /** An event is no reason to ask a server again that just failed, and none to get around a refusal. */
    private fun mayReadForEvent(state: HistoryGateState, lastReadMs: Long?): Boolean {
        val reason = (state as? HistoryGateState.ReadOnly)?.reason
        return reason != ReadOnlyReason.WRITE_REFUSED && reason != ReadOnlyReason.SIGN_IN_AGAIN && !isRecent(lastReadMs)
    }

    private fun isRecent(timeMs: Long?): Boolean = timeMs != null && nowMs() - timeMs in 0..RECENT_MS

    /** An occasion of its own: nobody waits for it, and nobody who goes away cuts it off. */
    fun occasionSoon(id: Int, why: HistoryOccasion) {
        scope.launch { occasion(id, why) }
    }

    private fun sendSoon(id: Int) = occasionSoon(id, HistoryOccasion.EVENT)

    /** Null: the sync is off or nothing was read yet, so the phone goes on showing what it has. */
    private fun rowsToShow(id: Int, kind: HistoryKind): List<HistoryRow>? {
        val link = linkWhenOn(id) ?: return null
        val rows = profile(id).gate.rows(kind) ?: return null
        return rowsWithWaiting(kind, rows, queue.waiting(link)).filterNot { hidden.isHidden(link, it) }
    }

    // Events. Each belongs to the phone profile it happened in, whichever is active now, and takes that
    // profile's link of this moment. False: the sync is off there, and the repository goes on as without it.

    /**
     * [send] is false for the places that the player saves while it plays: they wait for the next event. Without
     * [mayLower] a place far before the account's is held back: it doesn't wait either, and once the playback has
     * ended the account's place shows again.
     */
    fun played(id: Int, entry: WatchProgressEntry, mayLower: Boolean, send: Boolean): Boolean {
        val link = linkWhenOn(id) ?: return false
        val push = HistoryPush.progress(entry, mayLower) ?: return true
        val waits = queue.push(link, push, nowMs(), profile(id).gate.rows(HistoryKind.PROGRESS).orEmpty())
        if (send && waits) sendSoon(id)
        if (send && !waits) {
            // The repository puts the place in its list right after this; only then can the account's replace it.
            scope.launch {
                delay(HELD_BACK_MS)
                occasion(id, HistoryOccasion.EVENT)
            }
        }
        return true
    }

    /** [playback] is the entry whose end made the marks, null for a tap. */
    fun marked(id: Int, items: Collection<WatchedItem>, playback: WatchProgressEntry?, send: Boolean): Boolean {
        val link = linkWhenOn(id) ?: return false
        val pushes = items.mapNotNull { HistoryPush.watched(it, playback) }
        pushes.forEach { queue.push(link, it, nowMs()) }
        // Where the account has the mark already, its own one stays and has to show, also after a clean-up here.
        hidden.showAgain(link, pushes.filter { it.rule == WaitingRule.ONLY_NEW }.map { it.key.identity }.toSet())
        if (send && pushes.isNotEmpty()) sendSoon(id)
        return true
    }

    /** A title that is new in the library. */
    fun saved(id: Int, item: LibraryItem): Boolean {
        val link = linkWhenOn(id) ?: return false
        val push = HistoryPush.library(item.withoutPosterOf(phone.posterPattern())) ?: return true
        queue.push(link, push, nowMs())
        sendSoon(id)
        return true
    }

    /** Titles that the viewer took out of the library, each by a tap. */
    fun libraryRemoved(id: Int, items: Collection<LibraryItem>): Boolean {
        val link = linkWhenOn(id) ?: return false
        if (!phone.usesOwnSource()) return true
        val now = nowMs()
        // More than one tap can mean: nothing is deleted, and the titles show again.
        val permit = DeletePermit.forTap(items.map { HistoryKey.library(it.id, it.type) }, now, confirmed = false)
        if (permit != null && queue.delete(link, permit, now) > 0) sendSoon(id)
        return true
    }

    /** Places that left the phone, by a tap or by a clean-up. Never deletes anything in the account. */
    fun progressLeft(id: Int, entries: Collection<WatchProgressEntry>): Boolean {
        if (linkWhenOn(id) == null) return false
        return left(id, entries.flatMap { entry -> entry.placeKeys().map { it to entry.lastUpdatedEpochMs } })
    }

    /** As [progressLeft], for watched marks. */
    fun marksLeft(id: Int, items: Collection<WatchedItem>): Boolean =
        left(
            id,
            items.filterNot { it.staysOnPhone() }
                .map { it.historyKey() to normalizeWatchedMarkedAtEpochMs(it.markedAtEpochMs) },
        )

    /**
     * Hides them until the account has newer ones. Not after a tap, whose delete waits already, and not
     * what neither the account nor the waiting changes hold: there is nothing that could show again.
     */
    private fun left(id: Int, timesByKey: List<Pair<HistoryKey, Long>>): Boolean {
        val link = linkWhenOn(id) ?: return false
        val waiting = queue.waiting(link).associateBy { it.key.identity }
        val times = timesByKey.filter { (key, _) ->
            when (waiting[key.identity]?.action) {
                WaitingAction.DELETE -> false
                WaitingAction.PUSH -> true
                null -> isInAccount(id, key) != false
            }
        }
        hidden.hide(link, times.associate { (key, time) -> key.identity to time })
        return true
    }

    /** Null while the account wasn't read. */
    private fun isInAccount(id: Int, key: HistoryKey): Boolean? =
        profile(id).gate.rows(key.kind)?.any { it.key.identity == key.identity }

    // Taps that delete

    fun tap(): HistoryTap {
        val id = activeProfile()
        return HistoryTap(id, linkWhenOn(id), nowMs())
    }

    /**
     * Runs [change], what the tap does on the phone, and deletes [keys] in the account, together with it
     * or not at all. More than [DeletePermit.ASK_ABOVE] wait for [answer] to the [question].
     */
    fun delete(tap: HistoryTap, keys: Collection<HistoryKey>, change: () -> Unit) {
        val link = tap.link ?: return change()
        if (!isStillHere(tap)) return
        val wanted = if (phone.usesOwnSource()) keys.distinctBy { it.identity } else emptyList()
        val waiting = queue.waiting(link).mapTo(mutableSetOf()) { it.key.identity }
        val known = wanted.filter {
            !it.staysOnPhone() && (it.identity in waiting || isInAccount(tap.phoneProfileId, it) != false)
        }
        val permit = DeletePermit.forTap(known, tap.atMs, confirmed = false)
        if (permit == null) _question.value = HistoryQuestion(tap, known, change) else delete(tap, link, permit, change)
    }

    fun answer(question: HistoryQuestion, confirmed: Boolean) {
        // Only the first answer counts.
        if (!_question.compareAndSet(question, null) || !confirmed) return
        val link = question.tap.link ?: return
        if (!isStillHere(question.tap)) return
        DeletePermit.forTap(question.keys, question.tap.atMs, confirmed = true)
            ?.let { delete(question.tap, link, it, question.change) }
    }

    /** The delete waits before the entry leaves the phone, so [left] knows that it was a tap. */
    private fun delete(tap: HistoryTap, link: AccountProfileLink, permit: DeletePermit, change: () -> Unit) {
        val count = queue.delete(link, permit, nowMs())
        change()
        if (count > 0) sendSoon(tap.phoneProfileId)
    }

    /** [change] works on the active profile, so after a change of profile or link the tap means nothing. */
    private fun isStillHere(tap: HistoryTap): Boolean =
        activeProfile() == tap.phoneProfileId && linkWhenOn(tap.phoneProfileId) == tap.link

    private companion object {
        const val RECENT_MS = 2 * 60_000L
        const val STATUS_EVERY_MS = 1_000L
        const val HELD_BACK_MS = 1_000L
    }
}

/** Without a picture from the viewer's own poster service: its address stays on this phone. */
internal fun LibraryItem.withoutPosterOf(pattern: String): LibraryItem {
    val service = pattern.substringBefore('{')
    if (service.isBlank()) return this
    fun String?.orNone(): String? = this?.takeUnless { it.startsWith(service) }
    return copy(poster = poster.orNone(), rawPosterUrl = rawPosterUrl.orNone(), banner = banner.orNone())
}
