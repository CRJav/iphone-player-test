package com.nuvio.app.features.addons

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A copied add-on whose manifest came late, over restarts, until the viewer said yes or no. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AddonAskFirstTest {
    private val profileId get() = ProfileRepository.activeProfileId

    /** The saved addresses and marks as they were before every save: what a closed app would find. */
    private val saved = mutableListOf<Pair<List<String>, Set<String>>>()

    @BeforeTest
    fun start() {
        val context = RuntimeEnvironment.getApplication()
        val stored = context.getSharedPreferences("nuvio_addons", Context.MODE_PRIVATE)
        stored.edit().clear().commit()
        AddonStorage.initialize(object : ContextWrapper(context) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                object : SharedPreferences by stored {
                    override fun edit(): SharedPreferences.Editor {
                        saved += AddonStorage.loadInstalledAddonUrls(profileId) to AddonStorage.loadAskFirstUrls(profileId)
                        return stored.edit()
                    }
                }
        })
        AddonRepository.clearLocalState()
    }

    @AfterTest
    fun clear() = AddonRepository.clearLocalState()

    private fun restart() {
        AddonRepository.clearLocalState()
        AddonRepository.initialize()
    }

    private fun copy(url: String) {
        assertTrue(AddonRepository.applyCopiedAddons(profileId) { it + ManagedAddon(url, askFirst = true) })
    }

    private fun assertNeverSavedWithoutMark(url: String) =
        saved.forEach { (urls, marks) -> assertTrue(url !in urls || url in marks) }

    /** The server holds its answer back until [MockWebServer.enqueue], so the manifest comes late. */
    private suspend fun askedAfterRestart(server: MockWebServer, url: String): AddonManifest {
        restart()
        val waiting = AddonRepository.uiState.value.addons.single()
        assertTrue(waiting.askFirst)
        assertNull(waiting.manifest)
        assertNull(AddonRepository.pendingTrackingConsent.value)

        server.enqueue(MockResponse().setBody(TRACKER))
        val manifest = withTimeout(5_000) { AddonRepository.pendingTrackingConsent.first { it != null } }
        assertNull(AddonRepository.uiState.value.addons.single().manifest)
        assertEquals(setOf(url), AddonStorage.loadAskFirstUrls(profileId))
        return assertNotNull(manifest)
    }

    @Test
    fun aYesKeepsTheAddonAndIsNotAskedAgain(): Unit = runBlocking {
        MockWebServer().use { server ->
            val url = server.url("/manifest.json").toString()
            copy(url)
            val manifest = askedAfterRestart(server, url)
            assertNeverSavedWithoutMark(url)

            AddonRepository.installWithTrackingConsent(manifest)
            assertEquals(listOf(url), AddonStorage.loadInstalledAddonUrls(profileId))
            assertTrue(AddonStorage.loadAskFirstUrls(profileId).isEmpty())

            restart()
            server.enqueue(MockResponse().setBody(TRACKER))
            withTimeout(5_000) { AddonRepository.uiState.first { it.addons.single().manifest != null } }
            assertNull(AddonRepository.pendingTrackingConsent.value)
        }
    }

    @Test
    fun aNoTakesTheAddonAndItsMarkAway(): Unit = runBlocking {
        MockWebServer().use { server ->
            val url = server.url("/manifest.json").toString()
            copy(url)
            askedAfterRestart(server, url)

            AddonRepository.dismissTrackingConsent()
            assertNeverSavedWithoutMark(url)
            assertTrue(AddonStorage.loadInstalledAddonUrls(profileId).isEmpty())
            assertTrue(AddonStorage.loadAskFirstUrls(profileId).isEmpty())

            restart()
            assertTrue(AddonRepository.uiState.value.addons.isEmpty())
        }
    }

    private companion object {
        const val TRACKER = """{"id":"test.tracker","name":"Tracker","description":"","version":"1",
            "resources":["player"],"types":["movie"],"catalogs":[]}"""
    }
}
