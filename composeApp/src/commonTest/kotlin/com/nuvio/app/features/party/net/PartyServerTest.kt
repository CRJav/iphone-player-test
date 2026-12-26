package com.nuvio.app.features.party.net

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PartyServerTest {
    private val host = "party.example.invalid"

    private fun allowed(method: String, rest: String) = partyRequestAllowed(host, method, Url("https://$host$rest"))

    private fun allowedUrl(method: String, url: String) = partyRequestAllowed(host, method, Url(url))

    @Test
    fun aBuildWithoutAServerHasNoWatchParty() {
        assertNull(PartyServer.parse("", ""))
        assertNull(PartyServer.parse("   ", "key"))
        assertNull(PartyServer.parse("https://$host", " "))
    }

    @Test
    fun onlyABareHttpsAddressCounts() {
        assertEquals(host, assertNotNull(PartyServer.parse(" https://PARTY.example.invalid/ ", "key")).host)
        listOf(
            "http://$host", host, "https://", "https://$host:8443", "https://$host/other",
            "https://$host?x=1", "https://name@$host", "https://localhost", "https://.invalid",
        ).forEach { assertNull(PartyServer.parse(it, "key"), it) }
    }

    @Test
    fun signInRefreshOwnUserAndLocalSignOutPass() {
        assertTrue(allowed("POST", "/auth/v1/token?grant_type=password"))
        assertTrue(allowed("POST", "/auth/v1/token?grant_type=refresh_token"))
        assertTrue(allowed("GET", "/auth/v1/user"))
        assertTrue(allowed("POST", "/auth/v1/logout?scope=local"))
    }

    @Test
    fun partyFunctionsAndTheLiveConnectionPass() {
        assertTrue(allowed("POST", "/rest/v1/rpc/watch_party_create"))
        assertTrue(allowed("POST", "/rest/v1/rpc/watch_party_set_host_only"))
        assertTrue(allowedUrl("GET", "wss://$host/realtime/v1/websocket?apikey=k&vsn=1.0.0"))
    }

    @Test
    fun otherAccountActionsAreRefused() {
        listOf("/auth/v1/signup", "/auth/v1/recover", "/auth/v1/admin/users", "/auth/v1/token", "/auth/v1/logout").forEach {
            assertFalse(allowed("POST", it), it)
        }
        assertFalse(allowed("POST", "/auth/v1/token?grant_type=id_token"))
        assertFalse(allowed("POST", "/auth/v1/token?grant_type=password&grant_type=id_token"))
        assertFalse(allowed("POST", "/auth/v1/logout?scope=global"))
        assertFalse(allowed("PUT", "/auth/v1/user"))
        assertFalse(allowed("DELETE", "/auth/v1/user"))
        assertFalse(allowed("POST", "/functions/v1/delete-account"))
    }

    @Test
    fun tablesOtherFunctionsStorageAndOtherRealtimePathsAreRefused() {
        assertFalse(allowed("GET", "/rest/v1/profiles"))
        assertFalse(allowed("POST", "/rest/v1/addons"))
        assertFalse(allowed("POST", "/rest/v1/rpc/sync_pull_library"))
        assertFalse(allowed("POST", "/rest/v1/rpc/my_watch_party_create"))
        assertFalse(allowed("GET", "/rest/v1/rpc/watch_party_create"))
        assertFalse(allowed("GET", "/storage/v1/object/public/avatars/a.png"))
        assertFalse(allowed("POST", "/functions/v1/anything"))
        assertFalse(allowed("POST", "/realtime/v1/api/broadcast"))
        assertFalse(allowed("GET", "/realtime/v1/websocket"))
        assertFalse(allowedUrl("GET", "wss://$host/other"))
        assertFalse(allowed("GET", "/"))
    }

    @Test
    fun otherHostsPortsAndSchemesAreRefused() {
        val path = "/rest/v1/rpc/watch_party_create"
        listOf(
            "https://other.example.invalid$path", "https://$host.evil.invalid$path", "https://a.$host$path",
            "http://$host$path", "https://$host:8443$path", "https://name@$host$path", "https://$host@evil.invalid$path",
        ).forEach { assertFalse(allowedUrl("POST", it), it) }
        assertFalse(allowedUrl("GET", "ws://$host/realtime/v1/websocket"))
        assertFalse(allowedUrl("GET", "wss://evil.invalid/realtime/v1/websocket"))
        assertFalse(partyRequestAllowed("", "POST", Url("https://$host$path")))
    }

    @Test
    fun otherSpellingsOfAPathAreRefused() {
        listOf(
            "/rest/v1/rpc/watch_party_create/../sync_pull_library", "/rest/v1/rpc/../profiles",
            "/rest/v1/rpc/watch_party_%2e%2e%2fsync", "/rest/v1/rpc%2Fwatch_party_create",
            "/rest/v1/rpc//watch_party_create", "//rest/v1/rpc/watch_party_create",
            "/REST/v1/rpc/watch_party_create", "/rest/v1/rpc/WATCH_PARTY_CREATE",
            "/rest/v1/rpc/watch_party_create/", "/rest/v1/rpc/watch_party_",
            "/auth/v1/../v1/token?grant_type=password",
        ).forEach { assertFalse(allowed("POST", it), it) }
    }

    @Test
    fun onlyPartyRoomsOnTheLiveConnection() {
        assertTrue(partyTopicAllowed("phoenix"))
        assertTrue(partyTopicAllowed("realtime:watch-party:0f8b2c1e-1111-2222-3333-444455556666"))
        listOf("realtime:sync:1", "realtime:watch-party:", "realtime:watch-party:a:b", "watch-party:a", "").forEach {
            assertFalse(partyTopicAllowed(it), it)
        }
    }

    @Test
    fun aRedirectToAnotherHostNeverReachesTheNetwork() = runTest {
        val asked = mutableListOf<String>()
        // Redirects stay on here, to show that the filter also sees the second request.
        val client = HttpClient(
            MockEngine { request ->
                asked += request.url.host
                respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://evil.example.invalid/auth/v1/user"))
            },
        ) { installPartyAllowlist(host) }
        assertFailsWith<PartyRequestRefused> { client.get("https://$host/auth/v1/user") }
        assertEquals(listOf(host), asked)
        client.close()
    }

    @Test
    fun aRefusedRequestNeverReachesTheNetwork() = runTest {
        var asked = 0
        val client = HttpClient(
            MockEngine {
                asked++
                respond("")
            },
        ) { installPartyAllowlist(host) }
        assertFailsWith<PartyRequestRefused> { client.get("https://$host/rest/v1/profiles") }
        assertEquals(0, asked)
        client.close()
    }
}
