package com.nuvio.app.features.accountcopy

import com.nuvio.app.features.party.net.partyRequestAllowed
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
import kotlin.test.assertTrue

class AccountCopyRequestTest {
    private val host = "account.example.invalid"
    private val addons = "/rest/v1/addons?select=url%2Cname%2Cenabled%2Csort_order&profile_id=eq.2&order=sort_order.asc.nullslast"
    private val functions = listOf("sync_pull_profiles", "sync_pull_collections", "sync_pull_home_catalog_settings")
        .map { "/rest/v1/rpc/$it" }

    private fun allowed(method: String, rest: String) = allowedUrl(method, "https://$host$rest")

    private fun allowedUrl(method: String, url: String) = accountCopyRequestAllowed(host, method, Url(url))

    @Test
    fun theFourReadsPass() {
        assertTrue(allowed("GET", addons))
        functions.forEach { assertTrue(allowed("POST", it), it) }
    }

    @Test
    fun watchPartysListStillRefusesTheFourReads() {
        assertFalse(partyRequestAllowed(host, "GET", Url("https://$host$addons")))
        functions.forEach { assertFalse(partyRequestAllowed(host, "POST", Url("https://$host$it")), it) }
    }

    @Test
    fun otherMethodsOnTheSamePathsAreRefused() {
        listOf("POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS", "get").forEach { assertFalse(allowed(it, addons), it) }
        listOf("GET", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS").forEach { method ->
            functions.forEach { assertFalse(allowed(method, it), "$method $it") }
        }
    }

    @Test
    fun writesOtherTablesAndSignInAreRefused() {
        listOf(
            "/rest/v1/rpc/sync_push_addons", "/rest/v1/rpc/sync_push_collections",
            "/rest/v1/rpc/sync_push_home_catalog_settings", "/rest/v1/rpc/sync_push_profiles",
            "/rest/v1/rpc/sync_pull_library", "/rest/v1/rpc/watch_party_create", "/rest/v1/profiles",
            "/auth/v1/token?grant_type=refresh_token", "/auth/v1/logout?scope=local", "/functions/v1/anything", "/",
        ).forEach {
            assertFalse(allowed("POST", it), it)
            assertFalse(allowed("GET", it), it)
        }
    }

    @Test
    fun otherSpellingsAreRefused() {
        listOf(
            "/rest/v1/rpc/sync_pull_profiles/", "/rest/v1/rpc//sync_pull_profiles", "//rest/v1/rpc/sync_pull_profiles",
            "/rest/v1/rpc/SYNC_PULL_PROFILES", "/REST/v1/rpc/sync_pull_profiles", "/rest/v1/rpc%2Fsync_pull_profiles",
            "/rest/v1/rpc/sync%5Fpull_profiles", "/rest/v1/rpc/x/../sync_pull_profiles",
        ).forEach { assertFalse(allowed("POST", it), it) }
        listOf("/rest/v1/addons/", "/rest/v1//addons", "/rest/v1/Addons", "/rest/v1/%61ddons").forEach {
            assertFalse(allowed("GET", addons.replace("/rest/v1/addons", it)), it)
        }
    }

    @Test
    fun onlyTheReadsOwnQueryPasses() {
        listOf("&limit=1", "&select=url", "&or=(a.eq.1)", "&PROFILE_ID=eq.1").forEach {
            assertFalse(allowed("GET", addons + it), it)
        }
        assertFalse(allowed("GET", "/rest/v1/addons"))
        assertFalse(allowed("GET", addons.replace("profile_id", "profile%5Fid")))
        assertFalse(allowed("GET", addons.replace("profile_id=eq.2", "user_id=eq.2")))
        functions.forEach { assertFalse(allowed("POST", "$it?select=a"), it) }
    }

    @Test
    fun otherHostsPortsAndSchemesAreRefused() {
        val path = functions.first()
        listOf(
            "https://other.example.invalid$path", "https://$host.evil.invalid$path", "https://a.$host$path",
            "http://$host$path", "https://$host:8443$path", "https://name@$host$path", "https://$host@evil.invalid$path",
            "wss://$host$path",
        ).forEach { assertFalse(allowedUrl("POST", it), it) }
        assertFalse(accountCopyRequestAllowed("", "POST", Url("https://$host$path")))
    }

    @Test
    fun aRedirectToAnotherAddressNeverReachesTheNetwork() = runTest {
        val asked = mutableListOf<String>()
        val client = HttpClient(
            MockEngine { request ->
                asked += request.url.host
                respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://evil.example.invalid$addons"))
            },
        ) { installAccountCopyAllowlist(host) }
        assertFailsWith<AccountCopyRequestRefused> { client.get("https://$host$addons") }
        assertEquals(listOf(host), asked)
        client.close()
    }
}
