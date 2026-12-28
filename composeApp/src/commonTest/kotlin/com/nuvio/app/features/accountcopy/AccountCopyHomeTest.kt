package com.nuvio.app.features.accountcopy

import com.nuvio.app.features.addons.AddonManifest
import com.nuvio.app.features.addons.ManagedAddon
import com.nuvio.app.features.collection.Collection
import com.nuvio.app.features.collection.CollectionFolder
import com.nuvio.app.features.home.StoredHomeCatalogPreference
import com.nuvio.app.features.home.SyncCatalogItem
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AccountCopyHomeTest {
    private fun addon(id: String, loaded: Boolean = true, enabled: Boolean = true) = ManagedAddon(
        manifestUrl = "https://$id.example.invalid/manifest.json",
        manifest = if (!loaded) null else AddonManifest(
            id = id,
            name = id,
            description = "",
            version = "1.0.0",
            resources = emptyList(),
            types = listOf("movie"),
            transportUrl = "https://$id.example.invalid/manifest.json",
        ),
        enabled = enabled,
    )

    private fun item(addon: String, catalog: String, order: Int, enabled: Boolean = true, title: String = "") =
        SyncCatalogItem(addonId = addon, type = "movie", catalogId = catalog, enabled = enabled, order = order, customTitle = title)

    private fun collectionItem(id: String, order: Int) =
        SyncCatalogItem("", "", "", order = order, isCollection = true, collectionId = id)

    private fun collection(id: String, pinned: Boolean = false) =
        Collection(id = id, title = id, pinToTop = pinned, folders = listOf(CollectionFolder(id = "f", title = "F")))

    /** The phone's rows in this order; a "-" in front means off. */
    private fun phone(vararg keys: String, hero: Set<String> = emptySet()) = keys.mapIndexed { index, key ->
        val plain = key.removePrefix("-")
        StoredHomeCatalogPreference(plain, enabled = plain == key, heroSourceEnabled = plain in hero, order = index)
    }

    private fun merge(
        phone: List<StoredHomeCatalogPreference>,
        account: List<SyncCatalogItem>,
        addons: List<ManagedAddon> = listOf(addon("a"), addon("b")),
        collections: List<Collection> = emptyList(),
    ) = mergeAccountHomeRows(phone, account, addons, collections)

    private fun MergedHomeRows.keys() = rows.map { it.key }

    @Test
    fun theAccountsOrderNamesAndChoicesComeFirstAndThePhonesOtherRowsFollow() {
        val merged = merge(
            phone("a:movie:1", "b:movie:own", "a:movie:2"),
            listOf(item("a", "2", 5, title = "Named"), item("a", "1", 9, enabled = false), item("b", "new", 7)),
        )
        assertEquals(listOf("a:movie:2", "b:movie:new", "a:movie:1", "b:movie:own"), merged.keys())
        assertEquals("Named", merged.rows[0].customTitle)
        assertFalse(merged.rows[2].enabled)
        assertEquals(3, merged.copied)
        assertEquals(0, merged.hidden)
    }

    @Test
    fun liveAndServerRowsStayAsTheyAreWithAsManyShownRowsAbove() {
        val phone = phone("livetv_top", "a:movie:1", "-a:movie:2", "-livetv_mid", "a:movie:3", "server:x:resume")
            .map { if (it.key == "livetv_mid") it.copy(customTitle = "Mine") else it }
        val merged = merge(phone, listOf(item("b", "1", 0), item("b", "2", 1), item("b", "3", 2)))
        assertEquals(
            listOf(
                "livetv_top", "b:movie:1", "livetv_mid", "b:movie:2", "server:x:resume", "b:movie:3",
                "a:movie:1", "a:movie:2", "a:movie:3",
            ),
            merged.keys(),
        )
        val before = phone.associateBy { it.key }
        merged.rows.filter { it.key.startsWith("livetv_") || it.key.startsWith("server:") }
            .forEach { assertEquals(before[it.key], it) }
    }

    @Test
    fun aLiveRowGoesToTheEndWhenTheAccountTurnsTheRowsAboveItOff() {
        val account = listOf(item("a", "1", 0, enabled = false), item("a", "2", 1, enabled = false))
        assertEquals(
            listOf("a:movie:1", "a:movie:2", "livetv_x"),
            merge(phone("a:movie:1", "a:movie:2", "livetv_x"), account).keys(),
        )
    }

    @Test
    fun theAccountsOwnLiveAndServerRowsAreIgnored() {
        val account = listOf(
            SyncCatalogItem("", "", "", order = 0, enabled = false, key = "livetv_x"),
            SyncCatalogItem("", "", "", order = 1, key = "server:y:z"),
            item("a", "1", 2),
        )
        val merged = merge(phone("livetv_x"), account, listOf(addon("a"), addon("b", loaded = false)))
        assertEquals(listOf("livetv_x", "a:movie:1"), merged.keys())
        assertTrue(merged.rows[0].enabled)
        assertEquals(1, merged.copied)
    }

    @Test
    fun rowsOfAMissingAddonAreLeftOutButKeptWhileAnAddonIsUnread() {
        val account = listOf(item("a", "1", 0), item("gone", "1", 1), item("gone", "2", 2, enabled = false))
        val known = merge(emptyList(), account)
        assertEquals(listOf("a:movie:1"), known.keys())
        assertEquals(0, known.hidden)
        val unread = merge(emptyList(), account, listOf(addon("a"), addon("b", loaded = false)))
        assertEquals(listOf("a:movie:1", "gone:movie:1", "gone:movie:2"), unread.keys())
        assertEquals(1, unread.hidden)
    }

    @Test
    fun aRowFitsByItsAddonNotByARowSavedOnThePhone() {
        val fresh = merge(phone("b:movie:own"), listOf(item("a", "1", 0)))
        assertEquals(1, fresh.copied)
        val none = merge(phone("b:movie:own", "livetv_x"), listOf(item("gone", "1", 0), collectionItem("gone", 1)))
        assertEquals(0, none.copied)
        assertEquals(listOf("b:movie:own", "livetv_x"), none.keys())
    }

    @Test
    fun rowsOfAnAddonThatIsOffAreKeptAndCountedAsNotShown() {
        val merged = merge(emptyList(), listOf(item("a", "1", 0)), listOf(addon("a", enabled = false)))
        assertEquals(listOf("a:movie:1"), merged.keys())
        assertEquals(1, merged.hidden)
    }

    @Test
    fun anAddonIdThatStartsLikeAnotherIsNotTakenForIt() {
        assertTrue(merge(emptyList(), listOf(item("a.more", "1", 0))).rows.isEmpty())
        assertEquals(listOf("x:y:movie:1"), merge(emptyList(), listOf(item("x:y", "1", 0)), listOf(addon("x:y"))).keys())
    }

    @Test
    fun collectionRowsNeedTheirCollectionAndPinnedOnesComeFirst() {
        val account = listOf(item("a", "1", 0), collectionItem("here", 1), collectionItem("gone", 2), collectionItem("top", 3))
        val merged = merge(phone("livetv_x"), account, collections = listOf(collection("here"), collection("top", pinned = true)))
        assertEquals(listOf("collection_top", "livetv_x", "a:movie:1", "collection_here"), merged.keys())
        assertEquals(0, merged.hidden)
    }

    @Test
    fun aChosenBigPictureKeepsItsRow() {
        val account = listOf(item("a", "1", 0), item("b", "1", 1))
        val chosen = merge(phone("b:movie:1", "b:movie:2", hero = setOf("b:movie:1")), account)
        assertEquals(listOf("b:movie:1"), chosen.rows.filter { it.heroSourceEnabled }.map { it.key })
        assertTrue(merge(phone("livetv_x"), account).rows.filter { it.key != "livetv_x" }.all { it.heroSourceEnabled })
    }

    @Test
    fun aRowTwiceInTheAccountIsCopiedOnce() {
        val merged = merge(emptyList(), listOf(item("a", "1", 3, title = "Later"), item("a", "1", 1, title = "First")))
        assertEquals(listOf("First"), merged.rows.map { it.customTitle })
    }

    @Test
    fun whatTheAccountDoesntSayIsNotDecided() {
        val decoded = decodeAccountHomeRows(
            Json.parseToJsonElement(
                """{"hide_unreleased_content":true,"new_field":1,"items":[
                    {"addon_id":"a","type":"movie","catalog_id":"1"},
                    {"addon_id":"","type":"","catalog_id":"","key":"livetv_x"}]}""",
            ).jsonObject,
        )
        assertEquals(listOf("a"), decoded.items.map { it.addonId })
        assertNull(decoded.showCatalogType)
        assertEquals(true, decoded.hideUnreleasedContent)
        assertTrue(decodeAccountHomeRows(Json.parseToJsonElement("{}").jsonObject).items.isEmpty())
    }

    @Test
    fun noCollectionsIsEmptyAndUnreadableOnesFail() {
        assertTrue(decodeAccountCollections(JsonNull).collections.isEmpty())
        val saved = Json.parseToJsonElement("""[{"id":"c","title":"C","unknown":1}]""")
        assertEquals(listOf("c"), decodeAccountCollections(saved).collections.map { it.id })
        assertEquals(saved, decodeAccountCollections(saved).json)
        assertFailsWith<SerializationException> { decodeAccountCollections(Json.parseToJsonElement("""[{"title":"C"}]""")) }
    }

    @Test
    fun nothingInTheAccountChangesNothing() {
        assertNull(applyAccountHomeRows(1, AccountHomeRows(emptyList(), showCatalogType = false, hideUnreleasedContent = true)))
        assertFalse(applyAccountCollections(1, decodeAccountCollections(JsonNull)))
    }
}
