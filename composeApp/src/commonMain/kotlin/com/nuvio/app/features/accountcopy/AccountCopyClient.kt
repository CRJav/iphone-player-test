package com.nuvio.app.features.accountcopy

import com.nuvio.app.core.build.AppVersionConfig
import com.nuvio.app.core.network.BackendRateLimitCoordinator
import com.nuvio.app.core.network.BackendRateLimitPlugin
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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Everything a copy from the account may send: four reads. The address must match to the letter, so
 * another spelling of an allowed path is refused too, and nothing here can change the account.
 */
internal fun accountCopyRequestAllowed(serverHost: String, method: String, url: Url): Boolean {
    if (serverHost.isBlank() || url.host != serverHost || url.port != HTTPS_PORT) return false
    if (url.user != null || url.password != null || url.protocol != URLProtocol.HTTPS) return false
    return when (url.encodedPath) {
        ADDONS_PATH -> method == "GET" &&
            url.encodedQuery.split('&').map { it.substringBefore('=') }.sorted() == ADDONS_QUERY
        in READ_FUNCTIONS -> method == "POST" && url.encodedQuery.isEmpty()
        else -> false
    }
}

internal class AccountCopyRequestRefused : IllegalStateException("Not a request of the account copy; it was not sent")

/** Checks every request in the last step before the network engine, as Watch Party's own list does. */
internal fun HttpClientConfig<*>.installAccountCopyAllowlist(serverHost: String) {
    install("AccountCopyAllowlist") {
        sendPipeline.intercept(HttpSendPipeline.Monitoring) {
            if (!accountCopyRequestAllowed(serverHost, context.method.value, context.url.build())) {
                throw AccountCopyRequestRefused()
            }
        }
    }
}

/**
 * Runs [block] with a client that can only read, and closes it. It has no sign-in and no live
 * connection of its own: [accessToken] gives the session to read with.
 */
internal suspend fun <T> withAccountCopyClient(
    server: PartyServer,
    accessToken: suspend () -> String,
    block: suspend (SupabaseClient) -> T,
): T {
    val client = createAccountCopyClient(server, accessToken)
    try {
        return block(client)
    } finally {
        withContext(NonCancellable) { runCatching { client.close() } }
    }
}

@OptIn(SupabaseInternal::class)
private fun createAccountCopyClient(server: PartyServer, sessionToken: suspend () -> String): SupabaseClient =
    createSupabaseClient(supabaseUrl = server.url, supabaseKey = server.key) {
        osInformation = null
        // The library's error lines hold the address, the key and the session token.
        defaultLogLevel = LogLevel.NONE
        accessToken = { sessionToken() }
        httpConfig {
            followRedirects = false
            installAccountCopyAllowlist(server.host)
            install(BackendRateLimitPlugin) { coordinator = BackendRateLimitCoordinator() }
            defaultRequest {
                headers.append(HttpHeaders.UserAgent, "JavsiosApp/${AppVersionConfig.VERSION_NAME.ifBlank { "dev" }}")
            }
        }
        install(Postgrest)
    }

private const val HTTPS_PORT = 443
private const val ADDONS_PATH = "/rest/v1/addons"
private val ADDONS_QUERY = listOf("order", "profile_id", "select")
private val READ_FUNCTIONS = setOf(
    "/rest/v1/rpc/sync_pull_profiles",
    "/rest/v1/rpc/sync_pull_collections",
    "/rest/v1/rpc/sync_pull_home_catalog_settings",
)
