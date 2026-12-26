package com.nuvio.app.features.party.net

import com.nuvio.app.core.build.AppVersionConfig
import com.nuvio.app.core.network.BackendRateLimitCoordinator
import com.nuvio.app.core.network.BackendRateLimitPlugin
import com.nuvio.app.core.network.RealtimeSocketFactory
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.annotations.SupabaseInternal
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.MemoryCodeVerifierCache
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.logging.LogLevel
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.realtime.RealtimeMessage
import io.github.jan.supabase.realtime.websocket.KtorRealtimeWebsocketFactory
import io.github.jan.supabase.realtime.websocket.RealtimeWebsocket
import io.github.jan.supabase.supabaseJson
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.request.HttpSendPipeline
import io.ktor.http.HttpHeaders
import io.ktor.serialization.kotlinx.KotlinxWebsocketSerializationConverter
import kotlin.time.Duration.Companion.seconds

internal class PartyRequestRefused : IllegalStateException("Not a Watch Party request; it was not sent")

/**
 * Checks every request in the last step before the network engine. Redirects, repeats and the live
 * connection's opening request pass here one by one, so none of them gets around it.
 */
internal fun HttpClientConfig<*>.installPartyAllowlist(serverHost: String) {
    install("PartyAllowlist") {
        sendPipeline.intercept(HttpSendPipeline.Monitoring) {
            if (!partyRequestAllowed(serverHost, context.method.value, context.url.build())) throw PartyRequestRefused()
        }
    }
}

/** The party's own client. It shares nothing with the app's normal account client. */
@OptIn(SupabaseInternal::class)
internal fun createPartyClient(server: PartyServer): SupabaseClient {
    lateinit var client: SupabaseClient
    client = createSupabaseClient(supabaseUrl = server.url, supabaseKey = server.key) {
        // The phone's system version is nobody's business there.
        osInformation = null
        // The library's error lines hold the address, the key, the session token and chat messages.
        defaultLogLevel = LogLevel.NONE
        httpConfig {
            followRedirects = false
            installPartyAllowlist(server.host)
            install(BackendRateLimitPlugin) { coordinator = BackendRateLimitCoordinator() }
            defaultRequest {
                headers.append(HttpHeaders.UserAgent, "JavsiosApp/${AppVersionConfig.VERSION_NAME.ifBlank { "dev" }}")
            }
            install(WebSockets) {
                contentConverter = KotlinxWebsocketSerializationConverter(supabaseJson)
            }
        }
        install(Auth) {
            sessionManager = PartySessionStore
            codeVerifierCache = MemoryCodeVerifierCache()
        }
        install(Postgrest)
        install(Realtime) {
            customUrl = server.socketUrl
            reconnectDelay = 3.seconds
            websocketFactory = RealtimeSocketFactory { url ->
                PartySocket(KtorRealtimeWebsocketFactory(client.httpClient.httpClient).create(url))
            }
        }
    }
    return client
}

@OptIn(SupabaseInternal::class)
internal class PartySocket(private val socket: RealtimeWebsocket) : RealtimeWebsocket by socket {
    override suspend fun send(message: RealtimeMessage) {
        if (!partyTopicAllowed(message.topic)) throw PartyRequestRefused()
        socket.send(message)
    }
}
