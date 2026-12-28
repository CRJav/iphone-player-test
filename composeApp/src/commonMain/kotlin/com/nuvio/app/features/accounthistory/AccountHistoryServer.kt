package com.nuvio.app.features.accounthistory

import com.nuvio.app.core.sync.putSyncOriginClientId
import com.nuvio.app.features.party.net.PartyServer
import com.nuvio.app.features.profiles.NuvioProfile
import com.nuvio.app.features.profiles.PinVerifyResult
import com.nuvio.app.features.profiles.ProfileLockState
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.postgrest.postgrest
import io.ktor.http.HttpHeaders
import io.ktor.http.fromHttpToGmtDate
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.concurrent.Volatile

/** What the account answered, unchanged, and the server's clock when it said so. */
internal class AccountAnswer(val body: String, val serverTimeMs: Long?)

/** The server answered with an error. Only its number is kept: the message holds addresses and names. */
internal class AccountServerError(val status: Int) : IllegalStateException("The account answered $status")

/** The account that is signed in now, and its token. */
internal class AccountSession(val accountId: String, val accessToken: String)

/** The account's server; the tests put a made-up one in its place. */
internal interface AccountHistoryServer {
    val accountId: String

    suspend fun read(read: AccountRead, params: JsonObject): AccountAnswer

    /** Writes into the account profile of [ready] and no other. */
    suspend fun write(ready: ReadyHistory, write: AccountWrite, items: JsonArray): AccountAnswer

    /** Another account is signed in, or none: this object is not used again. */
    suspend fun close() = Unit
}

/** The parameters of a write, without the sender's id that the real server adds. */
internal fun accountWriteParams(link: AccountProfileLink, write: AccountWrite, items: JsonArray): JsonObject =
    buildJsonObject {
        put("p_profile_id", link.profileIndex)
        put(write.items, items)
    }

/**
 * Speaks for one account only: a token of another account is not used. [session] gives the token that
 * is valid now, [renewSession] has its owner renew it; this class never renews one itself.
 */
internal class SupabaseAccountHistoryServer(
    server: PartyServer,
    override val accountId: String,
    private val session: suspend () -> AccountSession,
    private val renewSession: suspend () -> Unit,
) : AccountHistoryServer {
    private val oneWrite = Mutex()

    @Volatile
    private var writing: ReadyHistory? = null

    private val client = createAccountHistoryClient(
        server = server,
        sessionToken = { token() },
        writeReady = { writing?.isReady == true },
    )

    override suspend fun read(read: AccountRead, params: JsonObject): AccountAnswer = call(read.function, params)

    override suspend fun write(ready: ReadyHistory, write: AccountWrite, items: JsonArray): AccountAnswer =
        oneWrite.withLock {
            check(ready.isReady && ready.link.accountId == accountId) { "The account history is not ready" }
            val params = buildJsonObject {
                accountWriteParams(ready.link, write, items).forEach { (name, value) -> put(name, value) }
                putSyncOriginClientId()
            }
            writing = ready
            try {
                call(write.function, params)
            } finally {
                writing = null
            }
        }

    override suspend fun close() {
        withContext(NonCancellable) { runCatching { client.close() } }
    }

    private suspend fun token(): String {
        val now = session()
        check(now.accountId == accountId) { "Another account is signed in" }
        return now.accessToken
    }

    /** A 401 means nothing was done, so after one renewal the same call is made once more, never twice. */
    private suspend fun call(function: String, params: JsonObject): AccountAnswer =
        try {
            send(function, params)
        } catch (error: AccountServerError) {
            if (error.status != UNAUTHORIZED) throw error
            renew()
            send(function, params)
        }

    private suspend fun renew() {
        try {
            renewSession()
        } catch (error: RestException) {
            // A refused renewal is a refused sign-in; a server in trouble (5xx) is not.
            throw AccountServerError(if (error.statusCode in 400..403) UNAUTHORIZED else error.statusCode)
        }
    }

    private suspend fun send(function: String, params: JsonObject): AccountAnswer {
        val result = try {
            client.postgrest.rpc(function, params)
        } catch (error: RestException) {
            throw AccountServerError(error.statusCode)
        }
        val date = result.headers[HttpHeaders.Date]
        return AccountAnswer(result.data, date?.let { runCatching { it.fromHttpToGmtDate().timestamp }.getOrNull() })
    }
}

internal const val UNAUTHORIZED = 401

private val noParams = JsonObject(emptyMap())

internal suspend fun readAccountHistoryProfiles(server: AccountHistoryServer): List<NuvioProfile> =
    historyJson.decodeFromString<List<NuvioProfile>>(server.read(AccountRead.PROFILES, noParams).body)
        .sortedBy { it.profileIndex }

internal suspend fun readAccountHistoryLocks(server: AccountHistoryServer): List<ProfileLockState> =
    historyJson.decodeFromString<List<ProfileLockState>>(server.read(AccountRead.PROFILE_LOCKS, noParams).body)

/** The PIN goes to the server once and is kept nowhere. */
internal suspend fun checkAccountProfilePin(server: AccountHistoryServer, profileIndex: Int, pin: String): PinVerifyResult {
    val params = buildJsonObject {
        put("p_profile_id", profileIndex)
        put("p_pin", pin)
    }
    return historyJson.decodeFromString<List<PinVerifyResult>>(server.read(AccountRead.PIN_CHECK, params).body).first()
}
