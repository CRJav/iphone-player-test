package com.nuvio.app.features.seerr

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SeerrLoginsTest {
    private val stored = mutableMapOf<String, String>()
    private val login = SeerrLogin(address = "https" + "://seerr.test/sub", user = "someone", cookie = "connect.sid=abc")

    private fun logins() = SeerrLogins(
        read = { stored[it] },
        write = { key, value -> if (value == null) stored.remove(key) else stored[key] = value },
    )

    @Test
    fun keepsOneLoginPerProfile() {
        val logins = logins()
        logins.load(1)
        assertTrue(logins.store(1, login))
        logins.load(2)
        assertNull(logins.login.value)
        assertNull(logins.session(1))
        logins.load(1)
        assertEquals(login, logins.session(1))
        assertEquals(login, logins().apply { load(1) }.login.value)
    }

    @Test
    fun aSignInThatEndsAfterAProfileChangeIsDropped() {
        val logins = logins()
        logins.load(1)
        logins.load(2)
        assertFalse(logins.store(1, login))
        assertNull(logins.login.value)
        assertTrue(stored.isEmpty())
    }

    @Test
    fun aRefusedSessionLeavesTheAddress() {
        val logins = logins()
        logins.load(1)
        logins.store(1, login)
        logins.refuse(1, login)
        assertNull(logins.session(1))
        assertEquals(login.copy(cookie = null), logins.login.value)
        assertFalse(stored.values.any { "connect.sid" in it })
    }

    @Test
    fun aLateRefusalLeavesANewerLoginAlone() {
        val logins = logins()
        logins.load(1)
        logins.store(1, login)
        val newer = login.copy(cookie = "connect.sid=def")
        logins.store(1, newer)
        logins.refuse(1, login)
        assertEquals(newer, logins.session(1))
        logins.forget()
        logins.refuse(1, newer)
        assertNull(logins.login.value)
        assertTrue(stored.isEmpty())
    }

    @Test
    fun removingAProfileRemovesItsLogin() {
        val logins = logins()
        logins.load(1)
        logins.store(1, login)
        logins.load(2)
        assertFalse(logins.remove(1))
        assertTrue(stored.isEmpty())
        logins.store(2, login)
        assertTrue(logins.remove(2))
        assertNull(logins.login.value)
        assertTrue(stored.isEmpty())
    }

    @Test
    fun printsNothingPrivate() {
        assertEquals("SeerrLogin(session=true)", login.toString())
    }
}
