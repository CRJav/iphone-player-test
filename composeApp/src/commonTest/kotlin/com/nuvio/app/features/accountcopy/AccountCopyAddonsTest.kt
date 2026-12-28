package com.nuvio.app.features.accountcopy

import com.nuvio.app.features.addons.AddonManifest
import com.nuvio.app.features.addons.AddonResource
import com.nuvio.app.features.addons.ManagedAddon
import com.nuvio.app.features.profiles.NuvioProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AccountCopyAddonsTest {
    private fun url(name: String) = "https://$name.example.invalid/manifest.json"

    private fun manifest(name: String, resource: String = "catalog") = AddonManifest(
        id = "test.$name",
        name = name,
        description = "",
        version = "1.0.0",
        resources = listOf(AddonResource(resource, listOf("movie"))),
        types = listOf("movie"),
        transportUrl = url(name),
    )

    private fun row(name: String, enabled: Boolean = true, title: String? = null) =
        AccountAddon(url(name), title, enabled)

    @Test
    fun aProfileSharingTheMainAddonsReadsThoseOfTheMainProfile() {
        assertEquals(1, addonsProfileIndex(NuvioProfile(profileIndex = 3, usesPrimaryAddons = true)))
        assertEquals(3, addonsProfileIndex(NuvioProfile(profileIndex = 3)))
        assertEquals(1, addonsProfileIndex(NuvioProfile(profileIndex = 1, usesPrimaryAddons = true)))
    }

    @Test
    fun spellingsOfOneAddressAreOneAddonInTheAccountsOrder() {
        val rows = usableAccountAddons(
            listOf(
                AccountAddon("https://b.example.invalid/", "Second", sortOrder = 2),
                AccountAddon("stremio://a.example.invalid/manifest.json", "First", sortOrder = 1),
                AccountAddon("a.example.invalid", "Again", sortOrder = 3),
                AccountAddon("  ", sortOrder = 0),
                AccountAddon("https://c.example.invalid/a b", sortOrder = 4),
            ),
        )
        assertEquals(listOf(url("a") to "First", url("b") to "Second"), rows.map { it.url to it.name })
    }

    @Test
    fun theAccountsOrderComesFirstAndThePhonesOwnStay() {
        val phone = listOf(
            ManagedAddon(url("own1"), manifest("own1")),
            ManagedAddon("https://shared.example.invalid", manifest("shared"), userSetName = "Mine", enabled = false),
            ManagedAddon(url("own2"), manifest("own2")),
        )
        val merged = mergeAccountAddons(
            phone,
            listOf(row("new", title = "Named"), row("shared", title = "Theirs")),
            mapOf(url("new") to manifest("new")),
        )
        assertEquals(
            listOf(url("new"), "https://shared.example.invalid", url("own1"), url("own2")),
            merged.addons.map { it.manifestUrl },
        )
        assertEquals("Named", merged.addons[0].userSetName)
        assertTrue(merged.addons[0].isActive)
        // The one already here keeps its own name and stays off.
        assertEquals(phone[1], merged.addons[1])
        assertEquals(1, merged.copied)
        assertEquals(1, merged.alreadyThere)
    }

    @Test
    fun twoSpellingsAlreadyOnThePhoneBothStay() {
        val phone = listOf(ManagedAddon(url("a")), ManagedAddon("stremio://a.example.invalid/manifest.json"))
        assertEquals(phone, mergeAccountAddons(phone, listOf(row("a")), emptyMap()).addons)
    }

    @Test
    fun aTrackingAddonIsUnusedUntilAsked() {
        val merged = mergeAccountAddons(
            emptyList(),
            listOf(row("tracker", title = "Tracker")),
            mapOf(url("tracker") to manifest("tracker", resource = "player")),
        )
        val addon = merged.addons.single()
        assertFalse(addon.isActive)
        assertNull(addon.manifest)
        assertTrue(addon.askFirst)
        assertEquals("Tracker", addon.userSetName)
        assertEquals(listOf("tracker"), merged.toAsk.map { it.name })
        assertEquals(0, merged.copied)
        assertTrue(merged.notLoaded.isEmpty())
    }

    @Test
    fun addonsThatCantBeJudgedYetAreAskedAboutLater() {
        val merged = mergeAccountAddons(emptyList(), listOf(row("away"), row("off", enabled = false)), emptyMap())
        assertTrue(merged.addons.all { it.askFirst && !it.isActive })
        assertEquals(listOf(true, false), merged.addons.map { it.enabled })
        assertEquals(listOf(url("away")), merged.notLoaded)
        assertEquals(2, merged.copied)
    }

    @Test
    fun anAccountAddonNeverPrintsItsAddress() {
        assertFalse("example" in row("a").toString())
        assertFalse("example" in listOf(row("a")).toString())
    }
}
