package com.nuvio.app.features.accounthistory

import com.nuvio.app.features.accountcopy.accountCopyRequestAllowed
import com.nuvio.app.features.party.net.partyRequestAllowed
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.post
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

class AccountHistoryRequestTest {
    private val host = "account.example.invalid"
    private val reads = listOf(
        "sync_pull_profiles", "sync_pull_profile_locks", "verify_profile_pin",
        "sync_get_watch_progress_delta_cursor", "sync_pull_watch_progress", "sync_pull_watch_progress_delta",
        "sync_get_watched_items_delta_cursor", "sync_pull_watched_items", "sync_pull_watched_items_delta",
        "sync_get_library_delta_cursor", "sync_pull_library", "sync_pull_library_delta",
    )
    private val writes = listOf(
        "sync_push_watch_progress", "sync_delete_watch_progress", "sync_push_watched_items",
        "sync_delete_watched_items", "sync_push_library_items", "sync_delete_library_items",
    )

    /** Every other function named anywhere in the app. */
    private val others = listOf(
        "clear_profile_pin", "clear_profile_pin_with_account_password", "get_avatar_catalog",
        "get_member_profile_avatar_catalog", "get_member_profile_background_catalog", "get_my_member_access",
        "get_my_membership_overview", "get_sync_code", "get_sync_overview", "get_sync_owner",
        "poll_tv_login_session", "register_current_device", "set_profile_pin", "start_device_login_session",
        "sync_copy_profile_setup", "sync_delete_profile_data", "sync_pull_calendar_series", "sync_pull_collections",
        "sync_pull_home_catalog_settings", "sync_pull_media_servers", "sync_pull_profile_settings_blob",
        "sync_pull_provider_credentials", "sync_push_addons", "sync_push_calendar_series", "sync_push_collections",
        "sync_push_home_catalog_settings", "sync_push_media_servers", "sync_push_plugins",
        "sync_push_profile_settings_blob", "sync_push_profiles", "sync_push_provider_credentials",
        "watch_party_clock", "watch_party_create", "watch_party_enabled", "watch_party_end", "watch_party_heartbeat",
        "watch_party_join", "watch_party_leave", "watch_party_list_messages", "watch_party_preview",
        "watch_party_remove_member", "watch_party_send_message", "watch_party_set_host_only", "watch_party_update",
    )

    private fun path(function: String) = "/rest/v1/rpc/$function"

    private fun allowed(method: String, rest: String) = allowedUrl(method, "https://$host$rest")

    private fun allowedUrl(method: String, url: String) = accountHistoryRequestAllowed(host, method, Url(url))

    @Test
    fun exactlyTheNamedReadsAndTheSixWritesPass() {
        (reads + writes).forEach { assertTrue(allowed("POST", path(it)), it) }
        assertEquals(reads.toSet(), AccountRead.entries.map { it.function }.toSet())
        assertEquals(writes.toSet(), AccountWrite.entries.map { it.function }.toSet())
    }

    @Test
    fun everyOtherFunctionOfTheAppIsRefused() {
        others.forEach { assertFalse(allowed("POST", path(it)), it) }
    }

    @Test
    fun everyOtherNameThatSoundsLikeAWriteIsRefused() {
        val things = listOf(
            "watch_progress", "watched_items", "library_items", "library", "profiles", "profile_data", "addons",
            "collections", "home_catalog_settings", "account", "device", "current_device", "profile_pin",
        )
        val names = listOf("push", "delete", "set", "register").flatMap { verb ->
            things.flatMap { listOf("sync_${verb}_$it", "${verb}_$it", "sync_$it$verb", "sync_${it}_$verb") }
        }
        names.filterNot { it in writes }.forEach { assertFalse(allowed("POST", path(it)), it) }
        val verbs = listOf("push", "delete", "set", "register")
        val soundingLikeOne = AccountRead.entries.filter { read -> verbs.any { it in read.function } }
        assertTrue(soundingLikeOne.isEmpty(), soundingLikeOne.toString())
    }

    @Test
    fun otherMethodsAndQueriesAreRefused() {
        (reads + writes).forEach { name ->
            listOf("GET", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS", "post").forEach {
                assertFalse(allowed(it, path(name)), "$it $name")
            }
            assertFalse(allowed("POST", path(name) + "?select=a"), name)
        }
    }

    @Test
    fun otherSpellingsAndOtherAddressesAreRefused() {
        listOf(
            "/rest/v1/rpc/sync_push_watch_progress/", "/rest/v1/rpc//sync_push_watch_progress",
            "//rest/v1/rpc/sync_push_watch_progress", "/rest/v1/rpc/SYNC_PUSH_WATCH_PROGRESS",
            "/REST/v1/rpc/sync_push_watch_progress", "/rest/v1/rpc%2Fsync_push_watch_progress",
            "/rest/v1/rpc/sync%5Fpush_watch_progress", "/rest/v1/rpc/x/../sync_push_watch_progress",
            "/rest/v1/watch_progress", "/rest/v1/library_items", "/auth/v1/token", "/auth/v1/logout",
            "/auth/v1/user", "/functions/v1/anything", "/realtime/v1/websocket", "/",
        ).forEach { assertFalse(allowed("POST", it), it) }
    }

    @Test
    fun otherHostsPortsAndSchemesAreRefused() {
        val path = path(writes.first())
        listOf(
            "https://other.example.invalid$path", "https://$host.evil.invalid$path", "https://a.$host$path",
            "http://$host$path", "https://$host:8443$path", "https://name@$host$path", "https://$host@evil.invalid$path",
            "wss://$host$path",
        ).forEach { assertFalse(allowedUrl("POST", it), it) }
        assertFalse(accountHistoryRequestAllowed("", "POST", Url("https://$host$path")))
    }

    @Test
    fun theOtherTwoListsStillRefuseTheSixWrites() {
        writes.forEach {
            val url = Url("https://$host${path(it)}")
            assertFalse(partyRequestAllowed(host, "POST", url), it)
            assertFalse(accountCopyRequestAllowed(host, "POST", url), it)
        }
    }

    @Test
    fun aWriteNeedsTheGateAtTheLastStep() = runTest {
        val asked = mutableListOf<String>()
        var ready = false
        val client = HttpClient(MockEngine { request -> asked += request.url.encodedPath; respond("[]") }) {
            installAccountHistoryAllowlist(host) { ready }
        }
        val write = "https://$host${path(writes.first())}"
        assertFailsWith<AccountHistoryRequestRefused> { client.post(write) }
        client.post("https://$host${path(reads.first())}")
        ready = true
        client.post(write)
        assertEquals(listOf(path(reads.first()), path(writes.first())), asked)
        client.close()
    }

    @Test
    fun aRedirectToAnotherAddressNeverReachesTheNetwork() = runTest {
        val asked = mutableListOf<String>()
        val client = HttpClient(
            MockEngine { request ->
                asked += request.url.host
                respond("", HttpStatusCode.TemporaryRedirect, headersOf(HttpHeaders.Location, "https://evil.example.invalid/"))
            },
        ) {
            followRedirects = false
            installAccountHistoryAllowlist(host) { true }
        }
        client.post("https://$host${path(reads.first())}")
        assertEquals(listOf(host), asked)
        client.close()
    }
}
