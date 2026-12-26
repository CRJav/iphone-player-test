package com.nuvio.app.features.party.net

import io.ktor.http.URLProtocol
import io.ktor.http.Url

/** The one server Watch Party may talk to, from this build's settings. */
internal class PartyServer(val host: String, val key: String) {
    val url: String get() = "https://$host"
    val socketUrl: String get() = "wss://$host/realtime/v1?nuvio_realtime=1"

    companion object {
        /** Null in a build without a server: Watch Party is unavailable then, and nothing is ever sent. */
        val current: PartyServer? = parse(PartyServerConfig.URL, PartyServerConfig.KEY)

        /** Only a bare https address counts: no login, port, path or query. */
        fun parse(address: String, key: String): PartyServer? {
            val trimmed = address.trim().trimEnd('/')
            if (key.isBlank() || !trimmed.startsWith("https://", ignoreCase = true)) return null
            val host = trimmed.substring("https://".length).lowercase()
            if (!HOST.matches(host)) return null
            return PartyServer(host, key.trim())
        }
    }
}

/**
 * Everything the party client may send: password sign-in, token refresh, the own user, signing out on
 * this phone, the watch_party_ functions and the live connection. The address must match to the letter,
 * so another spelling of an allowed path is refused too.
 */
internal fun partyRequestAllowed(serverHost: String, method: String, url: Url): Boolean {
    if (serverHost.isBlank() || url.host != serverHost || url.port != HTTPS_PORT) return false
    if (url.user != null || url.password != null) return false
    val path = url.encodedPath
    if (url.protocol == URLProtocol.WSS) return method == "GET" && path == "/realtime/v1/websocket"
    if (url.protocol != URLProtocol.HTTPS) return false
    return when (path) {
        "/auth/v1/token" -> method == "POST" &&
            url.parameters.getAll("grant_type")?.singleOrNull() in setOf("password", "refresh_token")
        "/auth/v1/user" -> method == "GET"
        // Only this phone's session: another scope would sign the account out on the TVs.
        "/auth/v1/logout" -> method == "POST" && url.parameters.getAll("scope")?.singleOrNull() == "local"
        else -> method == "POST" && PARTY_FUNCTION.matches(path)
    }
}

/** On the live connection only party rooms, plus the connection's own heartbeat. */
internal fun partyTopicAllowed(topic: String): Boolean = topic == "phoenix" || PARTY_TOPIC.matches(topic)

private const val HTTPS_PORT = 443
private val HOST = Regex("[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+")
private val PARTY_FUNCTION = Regex("/rest/v1/rpc/watch_party_[a-z_]+")
private val PARTY_TOPIC = Regex("realtime:watch-party:[A-Za-z0-9_-]+")
