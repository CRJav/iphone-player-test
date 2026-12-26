package com.nuvio.app.features.party.net

import com.nuvio.app.features.servers.ServerStorage
import io.github.jan.supabase.auth.SessionManager
import io.github.jan.supabase.auth.user.UserSession
import kotlinx.serialization.json.Json
import kotlin.random.Random

/** Watch Party's own entries in the app's Keychain helper: the session, a device id and the name shown in a party. */
internal object PartyStore {
    const val DEFAULT_NAME = "iPhone"
    const val NAME_LENGTH = 40
    private const val KEY_SESSION = "party_session"
    private const val KEY_DEVICE = "party_device_id"
    private const val KEY_NAME = "party_name"
    private const val ID_ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789"
    private var cachedDeviceId: String? = null

    var session: String?
        get() = read(KEY_SESSION)
        set(value) = write(KEY_SESSION, value)

    /** Random and used for parties only: it says nothing about this phone or its profile. */
    fun deviceId(): String {
        cachedDeviceId?.let { return it }
        val id = read(KEY_DEVICE)?.takeIf { it.isNotBlank() }
            ?: ("party-" + (1..32).map { ID_ALPHABET[Random.nextInt(ID_ALPHABET.length)] }.joinToString(""))
                .also { write(KEY_DEVICE, it) }
        cachedDeviceId = id
        return id
    }

    /** What the viewer typed; never the profile's name. */
    var name: String
        get() = read(KEY_NAME)?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_NAME
        set(value) = write(KEY_NAME, value.trim().take(NAME_LENGTH).takeIf { it.isNotEmpty() })

    private fun read(key: String): String? = runCatching { ServerStorage.read(key) }.getOrNull()

    private fun write(key: String, value: String?) {
        runCatching { ServerStorage.write(key, value) }
    }
}

internal object PartySessionStore : SessionManager {
    // The expiry time has a default of "from now on", so defaults must be written out.
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override suspend fun saveSession(session: UserSession) {
        PartyStore.session = json.encodeToString(UserSession.serializer(), session)
    }

    override suspend fun loadSession(): UserSession? = stored()

    override suspend fun deleteSession() {
        PartyStore.session = null
    }

    fun stored(): UserSession? =
        PartyStore.session?.let { runCatching { json.decodeFromString(UserSession.serializer(), it) }.getOrNull() }
}
