package com.nuvio.app.features.seerr

import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.servers.ServerStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock

/**
 * The Seerr login of the active profile, in the same storage as the media servers' logins (the Keychain on the iPhone).
 * It takes no part in the account's sync, in backups or in copying a profile.
 */
internal object SeerrRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val logins = SeerrLogins(read = ServerStorage::read, write = ServerStorage::write)
    val login: StateFlow<SeerrLogin?> = logins.login

    val titles = SeerrTitles(
        scope = scope,
        nowMs = { Clock.System.now().toEpochMilliseconds() },
        ask = ::ask,
        send = ::send,
    )

    fun ensureLoaded() {
        val profileId = ProfileRepository.activeProfileId
        if (!logins.isLoaded(profileId)) load(profileId)
    }

    fun onProfileChanged() = load(ProfileRepository.activeProfileId)

    fun removeProfile(profileId: Int) {
        if (logins.remove(profileId)) titles.clear()
    }

    /** What is stored goes with ServerRepository.clearLocalState, which empties ServerStorage; call this after it. */
    fun clearLocalState() {
        logins.reset()
        titles.clear()
    }

    /** Null when signed in. The password is only used here and is never kept. */
    suspend fun signIn(typedAddress: String, account: SeerrAccount, name: String, password: String): SeerrSignInProblem? {
        val address = normalizeSeerrAddress(typedAddress) ?: return SeerrSignInProblem.ADDRESS
        if (account == SeerrAccount.LOCAL && '@' !in name) return SeerrSignInProblem.NEEDS_EMAIL
        ensureLoaded()
        val profileId = ProfileRepository.activeProfileId
        return when (val answer = SeerrClient.signIn(address, account, name, password)) {
            is SeerrSignIn.Problem -> answer.problem
            is SeerrSignIn.Done ->
                if (logins.store(profileId, SeerrLogin(address, answer.user, answer.cookie))) {
                    titles.clear()
                    null
                } else {
                    SeerrSignInProblem.OTHER
                }
        }
    }

    /** Forgets the login first, so it is gone even when the server can't be told. */
    fun signOut() {
        val login = logins.forget()
        titles.clear()
        val cookie = login?.cookie ?: return
        scope.launch { withTimeoutOrNull(SIGN_OUT_WAIT_MS) { SeerrClient.signOut(login.address, cookie) } }
    }

    private fun load(profileId: Int) {
        logins.load(profileId)
        titles.clear()
    }

    private suspend fun ask(key: SeerrKey): SeerrReply {
        val login = logins.session(key.profileId) ?: return SeerrReply.Failed
        val cookie = login.cookie ?: return SeerrReply.Failed
        val reply = SeerrClient.title(login.address, cookie, key.tmdbId, key.isSeries)
        if (reply == SeerrReply.SignedOut) logins.refuse(key.profileId, login)
        return reply
    }

    private suspend fun send(key: SeerrKey, send: SeerrSend): SeerrSent {
        // Nothing has left the phone in these two cases; a signed-out page shows no button anyway.
        val login = logins.session(key.profileId) ?: return SeerrSent.UNKNOWN
        val cookie = login.cookie ?: return SeerrSent.UNKNOWN
        val sent = SeerrClient.request(login.address, cookie, key.tmdbId, send)
        if (sent == SeerrSent.SIGNED_OUT) logins.refuse(key.profileId, login)
        return sent
    }

    private const val SIGN_OUT_WAIT_MS = 5_000L
}
