package com.nuvio.app.features.accounthistory

import com.nuvio.app.core.build.AppVersionConfig
import com.nuvio.app.features.party.net.PartyServer
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.annotations.SupabaseInternal
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.logging.LogLevel
import io.github.jan.supabase.postgrest.Postgrest
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.HttpSendPipeline
import io.ktor.http.HttpHeaders
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import kotlinx.serialization.Serializable

/** The three kinds of history shared with the account. */
@Serializable
internal enum class HistoryKind { PROGRESS, WATCHED, LIBRARY }

/** Everything the history sync may read. */
internal enum class AccountRead(val function: String) {
    PROFILES("sync_pull_profiles"),
    PROFILE_LOCKS("sync_pull_profile_locks"),
    PIN_CHECK("verify_profile_pin"),
    PROGRESS_CURSOR("sync_get_watch_progress_delta_cursor"),
    PROGRESS("sync_pull_watch_progress"),
    PROGRESS_CHANGES("sync_pull_watch_progress_delta"),
    WATCHED_CURSOR("sync_get_watched_items_delta_cursor"),
    WATCHED("sync_pull_watched_items"),
    WATCHED_CHANGES("sync_pull_watched_items_delta"),
    LIBRARY_CURSOR("sync_get_library_delta_cursor"),
    LIBRARY("sync_pull_library"),
    LIBRARY_CHANGES("sync_pull_library_delta"),
}

/**
 * The only six functions of this app that can change the account's history. They are named here and
 * nowhere else in this package; [items] is the parameter that holds the rows or the keys.
 */
internal enum class AccountWrite(val function: String, val items: String) {
    PUSH_PROGRESS("sync_push_watch_progress", "p_entries"),
    DELETE_PROGRESS("sync_delete_watch_progress", "p_keys"),
    PUSH_WATCHED("sync_push_watched_items", "p_items"),
    DELETE_WATCHED("sync_delete_watched_items", "p_keys"),
    PUSH_LIBRARY("sync_push_library_items", "p_items"),
    DELETE_LIBRARY("sync_delete_library_items", "p_keys"),
}

private const val HTTPS_PORT = 443
private const val FUNCTIONS = "/rest/v1/rpc/"
private val READ_PATHS = AccountRead.entries.mapTo(mutableSetOf()) { FUNCTIONS + it.function }
private val WRITE_PATHS = AccountWrite.entries.mapTo(mutableSetOf()) { FUNCTIONS + it.function }

/** The address must match to the letter, so another spelling of an allowed path is refused too. */
internal fun accountHistoryRequestAllowed(serverHost: String, method: String, url: Url): Boolean {
    if (serverHost.isBlank() || url.host != serverHost || url.port != HTTPS_PORT) return false
    if (url.user != null || url.password != null || url.protocol != URLProtocol.HTTPS) return false
    if (method != "POST" || url.encodedQuery.isNotEmpty()) return false
    return url.encodedPath in READ_PATHS || url.encodedPath in WRITE_PATHS
}

internal class AccountHistoryRequestRefused :
    IllegalStateException("Not a request of the history sync; it was not sent")

/**
 * Checks every request in the last step before the network engine. A write also needs [writeReady] at
 * that moment: getting the token can take a while, and the sync may have been turned off meanwhile.
 */
internal fun HttpClientConfig<*>.installAccountHistoryAllowlist(serverHost: String, writeReady: () -> Boolean) {
    install("AccountHistoryAllowlist") {
        sendPipeline.intercept(HttpSendPipeline.Monitoring) {
            val url = context.url.build()
            if (!accountHistoryRequestAllowed(serverHost, context.method.value, url)) throw AccountHistoryRequestRefused()
            if (url.encodedPath in WRITE_PATHS && !writeReady()) throw AccountHistoryRequestRefused()
        }
    }
}

/**
 * The history's own client: no sign-in, no renewal and no live connection. The app's rate-limit plugin
 * is left out on purpose, it could hold a request back; here every error stops the sync anyway.
 */
@OptIn(SupabaseInternal::class)
internal fun createAccountHistoryClient(
    server: PartyServer,
    sessionToken: suspend () -> String,
    writeReady: () -> Boolean,
): SupabaseClient =
    createSupabaseClient(supabaseUrl = server.url, supabaseKey = server.key) {
        osInformation = null
        // The library's error lines hold the address, the key and the session token.
        defaultLogLevel = LogLevel.NONE
        accessToken = { sessionToken() }
        httpConfig {
            followRedirects = false
            installAccountHistoryAllowlist(server.host, writeReady)
            defaultRequest {
                headers.append(HttpHeaders.UserAgent, "JavsiosApp/${AppVersionConfig.VERSION_NAME.ifBlank { "dev" }}")
            }
        }
        install(Postgrest)
    }
