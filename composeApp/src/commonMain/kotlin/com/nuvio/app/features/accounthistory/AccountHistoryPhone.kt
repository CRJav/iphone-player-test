package com.nuvio.app.features.accounthistory

import co.touchlab.kermit.Logger
import com.nuvio.app.core.poster.CustomPosterUrlRepository
import com.nuvio.app.features.library.LibraryRepository
import com.nuvio.app.features.party.PartyRepository
import com.nuvio.app.features.party.net.PartyAccount
import com.nuvio.app.features.party.net.PartyServer
import com.nuvio.app.features.party.net.PartySignInNeeded
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.watched.WatchedRepository
import com.nuvio.app.features.watchprogress.WatchProgressClock
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The three repositories themselves. It keeps nothing, so making it touches none of them. */
private object RepositoriesHistory : PhoneHistory {
    /** Only the places are written with a delay; the other two save at once. */
    override fun finishWriting(phoneProfileId: Int) = WatchProgressRepository.finishWriting(phoneProfileId)

    override fun loadAgain(phoneProfileId: Int) {
        WatchedRepository.loadAgain(phoneProfileId)
        LibraryRepository.loadAgain(phoneProfileId)
        WatchProgressRepository.loadAgain(phoneProfileId)
    }

    override fun show(phoneProfileId: Int, rows: (HistoryKind) -> List<HistoryRow>?) {
        WatchedRepository.showAccountHistory(phoneProfileId) { rows(HistoryKind.WATCHED) }
        LibraryRepository.showAccountHistory(phoneProfileId) { rows(HistoryKind.LIBRARY) }
        WatchProgressRepository.showAccountHistory(phoneProfileId) { rows(HistoryKind.PROGRESS) }
    }

    override fun progressEntries(phoneProfileId: Int): List<WatchProgressEntry> =
        WatchProgressRepository.entriesOfProfile(phoneProfileId)

    override fun usesOwnSource(): Boolean = WatchProgressRepository.activeSourceState.value.providerId == null

    override fun posterPattern(): String = CustomPosterUrlRepository.pattern.value
}

/**
 * The account of [session], with one server object for as long as it is the same account. Without a
 * usable session there is no server, whatever the reason: the next occasion asks again.
 */
internal class SessionHistoryAccount(
    private val session: suspend () -> AccountSession,
    private val open: (accountId: String) -> AccountHistoryServer,
    private val endSession: suspend () -> Unit,
) : HistoryAccount {
    private val log = Logger.withTag("AccountHistory")
    private val lock = Mutex()
    private var current: AccountHistoryServer? = null

    override suspend fun server(): AccountHistoryServer? = lock.withLock {
        try {
            val accountId = session().accountId
            val before = current
            if (before?.accountId == accountId) {
                before
            } else {
                open(accountId).also {
                    current = it
                    before?.close()
                }
            }
        } catch (error: Throwable) {
            // Goes on only when this coroutine itself was cancelled.
            currentCoroutineContext().ensureActive()
            // Only the kind: the messages hold addresses.
            if (error !is PartySignInNeeded) log.w { "No session for the account history: ${error::class.simpleName}" }
            null
        }
    }

    override suspend fun signOut() {
        endSession()
        lock.withLock {
            current?.close()
            current = null
        }
    }
}

/** The session of [PartyAccount], which alone renews it. Throws when there is none. */
private suspend fun partySession(): AccountSession {
    val session = PartyAccount.client().auth.currentSessionOrNull() ?: throw PartySignInNeeded()
    val accountId = session.user?.id ?: throw PartySignInNeeded()
    return AccountSession(accountId, session.accessToken)
}

private fun openAccountServer(accountId: String): AccountHistoryServer = SupabaseAccountHistoryServer(
    server = checkNotNull(PartyServer.current) { "This build has no account server" },
    accountId = accountId,
    session = ::partySession,
    renewSession = { PartyAccount.client().auth.refreshCurrentSession() },
)

/**
 * The sync of this app. Making it asks nobody anything: the repositories and the account are named in
 * functions only, which run later. The repositories themselves can be the first to need it.
 */
internal fun createAccountHistorySync(): AccountHistorySync {
    val log = Logger.withTag("AccountHistory")
    return AccountHistorySync(
        files = accountHistoryFiles(),
        payloads = { StoredHistoryPayloads(it) },
        phone = RepositoriesHistory,
        account = SessionHistoryAccount(
            session = ::partySession,
            open = ::openAccountServer,
            // Never the button's code: that one asks, and then comes here.
            endSession = { PartyRepository.signOut() },
        ),
        activeProfile = { ProfileRepository.activeProfileId },
        // The repositories' own clock, in whole seconds. A finer one would make a tap newer than the mark after it.
        nowMs = { WatchProgressClock.nowEpochMs() },
        scope = CoroutineScope(
            SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, error ->
                log.w { "Account history failed: ${error::class.simpleName}" }
            },
        ),
    )
}
