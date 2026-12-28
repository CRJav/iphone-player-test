package com.nuvio.app.features.seerr

import co.touchlab.kermit.Logger
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One profile's sign-in. [cookie] is null once Seerr has refused the session; the address stays, to sign in again. */
@Serializable
internal data class SeerrLogin(val address: String, val user: String, val cookie: String? = null) {
    override fun toString(): String = "SeerrLogin(session=${cookie != null})"
}

/** The sign-in of the loaded profile, kept through [read] and [write]. The password is never part of it. */
internal class SeerrLogins(
    private val read: (key: String) -> String?,
    private val write: (key: String, value: String?) -> Unit,
) {
    private val log = Logger.withTag("Seerr")
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = SynchronizedObject()
    private var profileId: Int? = null
    private val _login = MutableStateFlow<SeerrLogin?>(null)
    val login: StateFlow<SeerrLogin?> = _login.asStateFlow()

    fun isLoaded(profile: Int): Boolean = synchronized(lock) { profileId == profile }

    fun load(profile: Int) = synchronized(lock) {
        profileId = profile
        _login.value = runCatching { read(key(profile))?.let { json.decodeFromString(SeerrLogin.serializer(), it) } }.getOrNull()
    }

    /** The login to ask with, only while [profile] is the loaded one and its session stands. */
    fun session(profile: Int): SeerrLogin? = synchronized(lock) {
        _login.value.takeIf { profileId == profile && it?.cookie != null }
    }

    /** False when [profile] is no longer the loaded one: a sign-in that ends after a profile change is dropped. */
    fun store(profile: Int, login: SeerrLogin): Boolean = synchronized(lock) {
        if (profileId != profile) return@synchronized false
        save(profile, login)
        true
    }

    /** Seerr refused the session of [used]. A login made or removed in the meantime is left as it is. */
    fun refuse(profile: Int, used: SeerrLogin) = synchronized(lock) {
        if (profileId == profile && _login.value == used) save(profile, used.copy(cookie = null))
    }

    /** Forgets the loaded profile's login, and gives it back for the sign-out at the server. */
    fun forget(): SeerrLogin? = synchronized(lock) {
        val login = _login.value
        profileId?.let { save(it, null) }
        login
    }

    /** True when it was the loaded profile. */
    fun remove(profile: Int): Boolean = synchronized(lock) {
        if (profileId == profile) {
            save(profile, null)
            true
        } else {
            persist(profile, null)
            false
        }
    }

    /** Forgets what is in memory; the next [load] reads again. */
    fun reset() = synchronized(lock) {
        profileId = null
        _login.value = null
    }

    private fun save(profile: Int, login: SeerrLogin?) {
        persist(profile, login)
        _login.value = login
    }

    private fun persist(profile: Int, login: SeerrLogin?) {
        runCatching { write(key(profile), login?.let { json.encodeToString(SeerrLogin.serializer(), it) }) }
            .onFailure { log.w { "Unable to save the login: ${it::class.simpleName}" } }
    }

    private fun key(profile: Int) = "profile.$profile.seerr"
}
