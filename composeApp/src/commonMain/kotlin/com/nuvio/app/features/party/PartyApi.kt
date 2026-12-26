package com.nuvio.app.features.party

import com.nuvio.app.features.party.net.PartyAccount
import io.github.jan.supabase.postgrest.exception.PostgrestRestException
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

internal data class PartyIdentity(
    val deviceId: String,
    val displayName: String,
)

/** The server lacks a function no party can do without, or keeps it closed. */
internal class PartyFunctionMissing : IllegalStateException("Watch Party function missing")

internal object PartyApi {
    val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }

    suspend fun create(identity: PartyIdentity, media: PartyMedia, playback: PartyPlayback?): PartySnapshot =
        call("watch_party_create", buildJsonObject {
            putIdentity(identity)
            put("p_media", json.encodeToJsonElement(media.forServer()))
            put("p_playback", playback?.let { json.encodeToJsonElement(it) } ?: JsonNull)
        })

    suspend fun join(code: String, identity: PartyIdentity): PartySnapshot =
        call("watch_party_join", buildJsonObject {
            put("p_code", code)
            putIdentity(identity)
        })

    suspend fun preview(code: String): PartyPreview {
        val body = rpc("watch_party_preview", buildJsonObject { put("p_code", code) })
        return json.decodeFromString(PartyPreview.serializer(), body)
    }

    suspend fun heartbeat(partyId: String, deviceId: String): PartySnapshot =
        call("watch_party_heartbeat", buildJsonObject {
            put("p_party_id", partyId)
            put("p_device_id", deviceId)
        })

    suspend fun update(partyId: String, deviceId: String, media: PartyMedia?, playback: PartyPlayback?): PartySnapshot =
        call("watch_party_update", buildJsonObject {
            put("p_party_id", partyId)
            put("p_device_id", deviceId)
            media?.let { put("p_media", json.encodeToJsonElement(it.forServer())) }
            playback?.let { put("p_playback", json.encodeToJsonElement(it)) }
        })

    suspend fun leave(partyId: String, deviceId: String): PartySnapshot =
        call("watch_party_leave", buildJsonObject {
            put("p_party_id", partyId)
            put("p_device_id", deviceId)
        })

    suspend fun end(partyId: String, deviceId: String): PartySnapshot =
        call("watch_party_end", buildJsonObject {
            put("p_party_id", partyId)
            put("p_device_id", deviceId)
        })

    suspend fun setHostOnly(partyId: String, deviceId: String, hostOnly: Boolean): PartySnapshot =
        call("watch_party_set_host_only", buildJsonObject {
            put("p_party_id", partyId)
            put("p_device_id", deviceId)
            put("p_host_only", hostOnly)
        })

    suspend fun removeMember(partyId: String, deviceId: String, memberId: String): PartySnapshot =
        call("watch_party_remove_member", buildJsonObject {
            put("p_party_id", partyId)
            put("p_device_id", deviceId)
            put("p_member_id", memberId)
        })

    suspend fun sendMessage(partyId: String, deviceId: String, body: String, clientId: String): PartyChatSendResult {
        val params = buildJsonObject {
            put("p_party_id", partyId)
            put("p_device_id", deviceId)
            put("p_body", body)
            put("p_client_id", clientId)
        }
        val response = rpc("watch_party_send_message", params)
        return json.decodeFromString(PartyChatSendResult.serializer(), response)
    }

    suspend fun listMessages(partyId: String, deviceId: String, after: Long?): PartyChatHistory {
        val params = buildJsonObject {
            put("p_party_id", partyId)
            put("p_device_id", deviceId)
            after?.let { put("p_after", it) }
        }
        val response = rpc("watch_party_list_messages", params)
        return json.decodeFromString(PartyChatHistory.serializer(), response)
    }

    suspend fun clock(): Long =
        rpc("watch_party_clock").trim().toLong()

    suspend fun enabled(): Boolean =
        rpc("watch_party_enabled").trim().toBooleanStrict()

    private suspend fun call(function: String, params: JsonObject): PartySnapshot =
        json.decodeFromString(PartySnapshot.serializer(), rpc(function, params))

    /** The only way out: the party's own client, which has a session or throws before anything is sent. */
    private suspend fun rpc(function: String, params: JsonObject = JsonObject(emptyMap())): String =
        try {
            PartyAccount.client().postgrest.rpc(function, params).data
        } catch (error: PostgrestRestException) {
            if (error.code in OUT_OF_USE && function in NEEDED_FUNCTIONS) throw PartyFunctionMissing()
            throw error
        }

    private fun JsonObjectBuilder.putIdentity(identity: PartyIdentity) {
        put("p_device_id", identity.deviceId)
        put("p_display_name", identity.displayName)
        // Parts of the function; this app has no picture or colour to send.
        put("p_avatar_url", JsonNull)
        put("p_avatar_color", JsonNull)
    }

    /** No such function, and a function this account may not call. */
    private val OUT_OF_USE = setOf("PGRST202", "42501")
    private val NEEDED_FUNCTIONS = setOf(
        "watch_party_create",
        "watch_party_join",
        "watch_party_preview",
        "watch_party_heartbeat",
        "watch_party_update",
        "watch_party_enabled",
    )
}
