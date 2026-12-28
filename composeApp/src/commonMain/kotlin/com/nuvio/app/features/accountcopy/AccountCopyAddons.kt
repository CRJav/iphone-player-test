package com.nuvio.app.features.accountcopy

import com.nuvio.app.features.addons.AddonManifest
import com.nuvio.app.features.addons.AddonManifestParser
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.ManagedAddon
import com.nuvio.app.features.addons.fetchAddonResponseText
import com.nuvio.app.features.addons.isTrackingAddon
import com.nuvio.app.features.addons.normalizeManifestUrl
import com.nuvio.app.features.profiles.NuvioProfile
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.postgrest.rpc
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.time.Duration.Companion.seconds

/** An add-on as the account has it. Its address can hold the viewer's keys, so it never prints itself. */
@Serializable
internal data class AccountAddon(
    val url: String,
    val name: String? = null,
    val enabled: Boolean = true,
    @SerialName("sort_order") val sortOrder: Int = 0,
) {
    override fun toString(): String = "AccountAddon(<redacted>)"
}

internal suspend fun readAccountProfiles(client: SupabaseClient): List<NuvioProfile> =
    client.postgrest.rpc("sync_pull_profiles").decodeList<NuvioProfile>().sortedBy { it.profileIndex }

/** A profile that shares the main profile's add-ons has none of its own in the account. */
internal fun addonsProfileIndex(profile: NuvioProfile): Int =
    if (profile.profileIndex != 1 && profile.usesPrimaryAddons) 1 else profile.profileIndex

internal suspend fun readAccountAddons(client: SupabaseClient, profile: NuvioProfile): List<AccountAddon> =
    usableAccountAddons(
        client.postgrest
            .from("addons")
            .select(Columns.list("url", "name", "enabled", "sort_order")) {
                filter { eq("profile_id", addonsProfileIndex(profile)) }
                order("sort_order", Order.ASCENDING)
            }
            .decodeList<AccountAddon>(),
    )

/** The account's add-ons in its order, each once, with the address written the way this app writes it. */
internal fun usableAccountAddons(rows: List<AccountAddon>): List<AccountAddon> =
    rows.sortedBy { it.sortOrder }
        .filter { row -> row.url.isNotBlank() && row.url.trim().none { it.isWhitespace() || it.isISOControl() } }
        .map { it.copy(url = normalizeManifestUrl(it.url)) }
        .distinctBy { it.url }

/** The manifests of the add-ons that are new here and on in the account; one that doesn't load is left out. */
internal suspend fun loadNewManifests(account: List<AccountAddon>): Map<String, AddonManifest> {
    AddonRepository.initialize()
    val installed = AddonRepository.uiState.value.addons.mapTo(mutableSetOf()) { normalizeManifestUrl(it.manifestUrl) }
    val slots = Semaphore(MANIFESTS_AT_ONCE)
    return withContext(Dispatchers.Default) {
        coroutineScope {
            account.filter { it.enabled && it.url !in installed }
                .map { addon -> async { slots.withPermit { addon.url to loadManifest(addon.url) } } }
                .awaitAll()
        }
    }.mapNotNull { (url, manifest) -> manifest?.let { url to it } }.toMap()
}

private suspend fun loadManifest(url: String): AddonManifest? =
    try {
        withTimeoutOrNull(MANIFEST_TIMEOUT) {
            AddonManifestParser.parse(manifestUrl = url, payload = fetchAddonResponseText(url))
        }
    } catch (error: CancellationException) {
        throw error
    } catch (error: Throwable) {
        // The list shows the reason: the add-on is loaded once more after it was put there.
        null
    }

internal class MergedAddons(
    val addons: List<ManagedAddon>,
    val copied: Int,
    val alreadyThere: Int,
    /** Tracking add-ons: in the list, but unused until the viewer agreed. */
    val toAsk: List<AddonManifest>,
    /** On in the account, but the manifest didn't load. */
    val notLoaded: List<String>,
)

/** The account's order first, then what only this phone has. Nothing twice, nothing removed. */
internal fun mergeAccountAddons(
    phone: List<ManagedAddon>,
    account: List<AccountAddon>,
    manifests: Map<String, AddonManifest>,
): MergedAddons {
    val here = phone.groupBy { normalizeManifestUrl(it.manifestUrl) }
    val wanted = account.mapTo(mutableSetOf()) { it.url }
    val fresh = account.filter { it.url !in here }
    val toAsk = fresh.mapNotNull { manifests[it.url] }.filter { it.isTrackingAddon }
    return MergedAddons(
        addons = account.flatMap { here[it.url] ?: listOf(it.toManagedAddon(manifests[it.url])) } +
            phone.filter { normalizeManifestUrl(it.manifestUrl) !in wanted },
        copied = fresh.size - toAsk.size,
        alreadyThere = account.size - fresh.size,
        toAsk = toAsk,
        notLoaded = fresh.filter { it.enabled && it.url !in manifests }.map { it.url },
    )
}

private fun AccountAddon.toManagedAddon(manifest: AddonManifest?): ManagedAddon {
    val known = manifest?.takeUnless { it.isTrackingAddon }
    return ManagedAddon(
        manifestUrl = url,
        manifest = known,
        userSetName = name?.takeIf { it.isNotBlank() },
        enabled = enabled,
        askFirst = known == null,
    )
}

/** Puts the add-ons into [profileId] in one step, without a push. Null when that profile isn't in use any more. */
internal fun applyAccountAddons(
    profileId: Int,
    account: List<AccountAddon>,
    manifests: Map<String, AddonManifest>,
): MergedAddons? {
    var merged: MergedAddons? = null
    val applied = AddonRepository.applyCopiedAddons(profileId) { phone ->
        mergeAccountAddons(phone, account, manifests).also { merged = it }.addons
    }
    val result = merged
    if (!applied || result == null) return null
    result.notLoaded.forEach { AddonRepository.refreshAddon(it) }
    result.toAsk.forEach(AddonRepository::requestTrackingConsent)
    return result
}

private const val MANIFESTS_AT_ONCE = 6
private val MANIFEST_TIMEOUT = 15.seconds
