package com.nuvio.app.features.accountcopy

import com.nuvio.app.core.sync.HOME_CATALOG_SHARED_SYNC_PLATFORM
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.ManagedAddon
import com.nuvio.app.features.collection.Collection
import com.nuvio.app.features.collection.CollectionRepository
import com.nuvio.app.features.collection.SupabaseCollectionBlob
import com.nuvio.app.features.home.HomeCatalogSettingsRepository
import com.nuvio.app.features.home.StoredHomeCatalogPreference
import com.nuvio.app.features.home.SyncCatalogItem
import com.nuvio.app.features.home.SyncHomeCatalogPayload
import com.nuvio.app.features.home.isPhoneRowKey
import com.nuvio.app.features.home.preferenceKey
import com.nuvio.app.features.home.visibleCollectionsWithUniqueIds
import com.nuvio.app.features.profiles.NuvioProfile
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put

private val copyJson = Json { ignoreUnknownKeys = true }

/** The account's collections, and as it wrote them: fields this app doesn't know are kept. */
internal class AccountCollections(val collections: List<Collection>, val json: JsonElement)

/** Null: the account doesn't say, so the phone keeps its own choice. */
internal class AccountHomeRows(
    val items: List<SyncCatalogItem>,
    val showCatalogType: Boolean?,
    val hideUnreleasedContent: Boolean?,
)

@Serializable
private data class HomeRowsBlob(@SerialName("settings_json") val settingsJson: JsonObject? = null)

internal suspend fun readAccountCollections(client: SupabaseClient, profile: NuvioProfile): AccountCollections {
    val params = buildJsonObject { put("p_profile_id", profile.profileIndex) }
    val saved = client.postgrest.rpc("sync_pull_collections", params).decodeList<SupabaseCollectionBlob>().firstOrNull()
    return decodeAccountCollections(saved?.collectionsJson ?: JsonNull)
}

internal suspend fun readAccountHomeRows(client: SupabaseClient, profile: NuvioProfile): AccountHomeRows {
    val params = buildJsonObject {
        put("p_profile_id", profile.profileIndex)
        put("p_platform", HOME_CATALOG_SHARED_SYNC_PLATFORM)
    }
    val saved = client.postgrest.rpc("sync_pull_home_catalog_settings", params).decodeList<HomeRowsBlob>().firstOrNull()
    return decodeAccountHomeRows(saved?.settingsJson ?: JsonObject(emptyMap()))
}

internal fun decodeAccountCollections(json: JsonElement): AccountCollections =
    if (json == JsonNull) {
        AccountCollections(emptyList(), JsonArray(emptyList()))
    } else {
        AccountCollections(copyJson.decodeFromJsonElement<List<Collection>>(json), json)
    }

internal fun decodeAccountHomeRows(json: JsonObject): AccountHomeRows {
    val payload = copyJson.decodeFromJsonElement<SyncHomeCatalogPayload>(json)
    return AccountHomeRows(
        items = payload.items.filterNot { isPhoneRowKey(it.preferenceKey()) },
        showCatalogType = payload.showCatalogType.takeIf { "show_catalog_type" in json },
        hideUnreleasedContent = payload.hideUnreleasedContent.takeIf { "hide_unreleased_content" in json },
    )
}

/** Replaces the collections of [profileId]. False: nothing was changed. */
internal fun applyAccountCollections(profileId: Int, account: AccountCollections): Boolean =
    account.collections.isNotEmpty() &&
        CollectionRepository.applyCopiedCollections(profileId, account.collections, account.json)

internal class MergedHomeRows(
    val rows: List<StoredHomeCatalogPreference>,
    val copied: Int,
    /** Copied and on, but their add-on isn't loaded or is off. */
    val hidden: Int,
)

/**
 * The account's rows in its order, then the phone's other rows. Live TV, Sports, On Demand and media
 * server rows are the phone's own: each stays as it is, with as many shown rows above it as before.
 * They come from the saved rows, so they stay also while Live TV hasn't handed its rows to Home yet.
 */
internal fun mergeAccountHomeRows(
    phone: List<StoredHomeCatalogPreference>,
    account: List<SyncCatalogItem>,
    addons: List<ManagedAddon>,
    collections: List<Collection>,
): MergedHomeRows {
    val here = phone.associateBy { it.key }
    val (own, replaceable) = phone.sortedBy { it.order }.partition { isPhoneRowKey(it.key) }
    val visibleCollections = visibleCollectionsWithUniqueIds(collections)
    val collectionKeys = visibleCollections.mapTo(mutableSetOf()) { "collection_${it.id}" }
    val pinnedKeys = visibleCollections.filter { it.pinToTop }.mapTo(mutableSetOf()) { "collection_${it.id}" }
    val addonIds = addons.mapNotNull { it.manifest?.id }
    val activeIds = addons.filter { it.isActive }.mapNotNull { it.manifest?.id }
    // The account names the add-on by its id, which is only known once its manifest was read. An add-on
    // that is off or not yet agreed to has none: any row may be its own, so all keep their place, hidden.
    val someUnknown = addons.any { it.manifest == null }

    fun isCollection(key: String) = key.startsWith("collection_")
    fun ofAddon(key: String, ids: List<String>) = ids.any { key.startsWith("$it:") }
    fun isShown(row: StoredHomeCatalogPreference) =
        row.enabled && if (isCollection(row.key)) row.key in collectionKeys else ofAddon(row.key, activeIds)

    val copied = account.sortedBy { it.order }
        .map { item ->
            val key = item.preferenceKey()
            StoredHomeCatalogPreference(
                key = key,
                customTitle = item.customTitle,
                enabled = item.enabled,
                // The account has no choice for the big picture: a chosen one stays, else the first rows get it.
                heroSourceEnabled = here[key]?.heroSourceEnabled ?: replaceable.isEmpty(),
            )
        }
        .distinctBy { it.key }
        .filter { row ->
            !isPhoneRowKey(row.key) &&
                if (isCollection(row.key)) row.key in collectionKeys else someUnknown || ofAddon(row.key, addonIds)
        }
    val copiedKeys = copied.mapTo(mutableSetOf()) { it.key }
    // Home always keeps pinned collections on top.
    val (pinned, others) = (copied + replaceable.filter { it.key !in copiedKeys }).partition { it.key in pinnedKeys }

    val waiting = ArrayDeque(own.map { row -> row to replaceable.count { it.order < row.order && isShown(it) } })
    val rows = pinned.toMutableList()
    var shownAbove = pinned.count(::isShown)
    others.forEach { row ->
        while (waiting.isNotEmpty() && waiting.first().second <= shownAbove) rows += waiting.removeFirst().first
        rows += row
        if (isShown(row)) shownAbove++
    }
    waiting.forEach { rows += it.first }
    return MergedHomeRows(
        rows = rows,
        copied = copied.size,
        hidden = copied.count { it.enabled && !isCollection(it.key) && !isShown(it) },
    )
}

/**
 * Puts the account's row order, names and on/off into [profileId]. Null: it failed. None copied: no row
 * of the account fits this phone. Nothing was changed in both cases.
 */
internal fun applyAccountHomeRows(profileId: Int, account: AccountHomeRows): MergedHomeRows? {
    if (account.items.isEmpty()) return null
    AddonRepository.initialize()
    CollectionRepository.initialize()
    var merged: MergedHomeRows? = null
    val applied = HomeCatalogSettingsRepository.applyCopiedRows(
        profileId = profileId,
        copiedShowCatalogType = account.showCatalogType,
        copiedHideUnreleasedContent = account.hideUnreleasedContent,
    ) { phone ->
        mergeAccountHomeRows(
            phone = phone,
            account = account.items,
            addons = AddonRepository.uiState.value.addons,
            collections = CollectionRepository.collections.value,
        ).also { merged = it }.takeIf { it.copied > 0 }?.rows
    }
    return if (applied || merged?.copied == 0) merged else null
}
