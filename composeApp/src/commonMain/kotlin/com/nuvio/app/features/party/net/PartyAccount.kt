package com.nuvio.app.features.party.net

import co.touchlab.kermit.Logger
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.SignOutScope
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.auth.status.SessionStatus
import io.github.jan.supabase.exceptions.RestException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

/** EXPIRED: there was a session and the server no longer takes it. Only the party panel says so; nothing is wiped. */
internal enum class PartySignIn { SIGNED_OUT, SIGNED_IN, EXPIRED }

internal enum class PartySignInResult { OK, REFUSED, UNREACHABLE }

internal class PartySignInNeeded : IllegalStateException("No Watch Party session")

/**
 * The account session of Watch Party, beside the phone's own local identity. The app's normal sign-in
 * and its sync never see it. The client exists only after a sign-in, or once a party call needs a
 * stored session: without a session nothing is sent, also not at start-up.
 */
internal object PartyAccount {
    private val log = Logger.withTag("PartyAccount")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()

    @Volatile
    private var client: SupabaseClient? = null
    private var watcher: Job? = null

    private val stored = if (PartyServer.current != null) PartySessionStore.stored() else null

    private val _state = MutableStateFlow(if (stored != null) PartySignIn.SIGNED_IN else PartySignIn.SIGNED_OUT)
    val state: StateFlow<PartySignIn> = _state.asStateFlow()

    private val _email = MutableStateFlow(stored?.user?.email)
    val email: StateFlow<String?> = _email.asStateFlow()

    val isSignedIn: Boolean
        get() = _state.value == PartySignIn.SIGNED_IN

    /** Whether this run of the app has already used the session. */
    val isOpen: Boolean
        get() = client != null && isSignedIn

    /** The password goes to the server once and is kept nowhere. */
    suspend fun signIn(email: String, password: String): PartySignInResult = mutex.withLock {
        val auth = open()?.auth ?: return@withLock PartySignInResult.UNREACHABLE
        try {
            // With an expired session the library renews that one first; refused, it never sends the password.
            val expiresAtMs = auth.currentSessionOrNull()?.expiresAt?.toEpochMilliseconds()
            if (expiresAtMs != null && expiresAtMs <= Clock.System.now().toEpochMilliseconds()) auth.clearSession()
            auth.signInWith(Email) {
                this.email = email.trim()
                this.password = password
            }
            _email.value = auth.currentSessionOrNull()?.user?.email ?: email.trim()
            _state.value = PartySignIn.SIGNED_IN
            PartySignInResult.OK
        } catch (error: CancellationException) {
            throw error
        } catch (error: RestException) {
            log.w { "Party sign-in answered ${error.statusCode}" }
            if (error.statusCode in 400..403 || error.statusCode == 422) PartySignInResult.REFUSED else PartySignInResult.UNREACHABLE
        } catch (error: Throwable) {
            log.w { "Party sign-in failed: ${error::class.simpleName}" }
            PartySignInResult.UNREACHABLE
        }
    }

    /** Signs out this phone's party session only; the account's other devices stay signed in. */
    suspend fun signOut() = mutex.withLock {
        watcher?.cancel()
        watcher = null
        val current = client
        client = null
        if (current != null) {
            withTimeoutOrNull(WAIT) { runCatching { current.auth.signOut(SignOutScope.LOCAL) } }
            runCatching { current.close() }
        }
        PartySessionStore.deleteSession()
        _email.value = null
        _state.value = PartySignIn.SIGNED_OUT
    }

    /** The client with a session that can be used now; throws when there is none, before anything is sent. */
    suspend fun client(): SupabaseClient {
        val current = mutex.withLock { if (isSignedIn) open() else null } ?: throw PartySignInNeeded()
        withTimeoutOrNull(WAIT) { current.auth.awaitInitialization() }
        if (current.auth.currentSessionOrNull() == null) throw PartySignInNeeded()
        return current
    }

    private fun open(): SupabaseClient? {
        client?.let { return it }
        val server = PartyServer.current ?: return null
        val created = createPartyClient(server)
        client = created
        watcher = scope.launch {
            created.auth.sessionStatus.collect { status ->
                when (status) {
                    is SessionStatus.Authenticated -> {
                        status.session.user?.email?.let { _email.value = it }
                        _state.value = PartySignIn.SIGNED_IN
                    }
                    is SessionStatus.NotAuthenticated -> if (isSignedIn) _state.value = PartySignIn.EXPIRED
                    // Not reached yet, or no network: the session may still be good.
                    else -> Unit
                }
            }
        }
        return created
    }

    private val WAIT = 10.seconds
}
