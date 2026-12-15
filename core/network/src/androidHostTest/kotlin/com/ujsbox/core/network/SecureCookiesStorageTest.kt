package com.ujsbox.core.network

import com.ujsbox.core.storage.*
import io.ktor.http.*
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class SecureCookiesStorageTest {
    @Test fun optedInSessionRenewalSurvivesReopenUntilTtlDeletionOrClear() = runBlocking {
        val store = InMemorySecureStorage()
        var now = 10_000L
        fun jar() = SecureCookiesStorage(store, StorageNamespace.SCHOOL_AUTH,
            clockMillis = { now }, persistSessionCookiesTtlMillis = 5_000L)
        val url = Url("https://pass.ujs.edu.cn/cas/login")
        val session = Cookie("auth", "fixture", secure = true)
        jar().importCookie(url, session.copy(maxAge = 100))
        jar().addCookie(url, session)
        now += 4_999L
        assertEquals(StoredCookieTiming(10_000, 1), jar().timingFor(url, "auth"))
        assertEquals("auth", jar().get(url).single().name)
        now++
        assertTrue(jar().get(url).isEmpty())
        jar().addCookie(url, session)
        jar().addCookie(url, session.copy(maxAge = 0))
        assertTrue(jar().get(url).isEmpty())
        jar().addCookie(url, session)
        jar().clear()
        assertTrue(jar().get(url).isEmpty())
    }

    @Test fun cookieTimingIsReadOnlyAndDistinguishesImportsFromServerWrites() = runBlocking {
        val store = InMemorySecureStorage()
        var now = 1_000L
        val ns = StorageNamespace.SCHOOL_AUTH
        fun jar() = SecureCookiesStorage(store, ns, clockMillis = { now })
        val origin = Url("https://pass.ujs.edu.cn/cas/login")
        val cookie = Cookie("auth", "fixture", maxAge = 120, path = "/cas", secure = true)
        val first = jar()
        first.importCookie(origin, cookie)
        // Like pre-diagnostics data, imported entries have no observed server timestamp.
        assertFalse(store.read(ns, "http_cookies")!!.contains("serverUpdatedAtMillis"))
        val reopened = jar()
        assertEquals(StoredCookieTiming(0, 120_000), reopened.timingFor(origin, "auth"))
        now += 30_000
        reopened.addCookie(origin, cookie.copy(path = "/"))
        val updatedAt = now
        now += 60_000
        val renewed = jar()
        assertEquals(StoredCookieTiming(updatedAt, 60_000), renewed.timingFor(origin, "auth"))
        assertEquals(StoredCookieTiming(updatedAt, 60_000), renewed.timingFor(Url("https://pass.ujs.edu.cn/"), "auth"))
        assertNull(renewed.timingFor(Url("http://pass.ujs.edu.cn/cas/login"), "auth"))
        assertNull(renewed.timingFor(Url("https://ehall.ujs.edu.cn/cas/login"), "auth"))
        val before = store.read(ns, "http_cookies")
        now += 60_000
        assertEquals(StoredCookieTiming(updatedAt, 0), renewed.timingFor(origin, "auth"))
        assertEquals(before, store.read(ns, "http_cookies"))
        assertTrue(renewed.get(origin).isEmpty())
        assertNull(renewed.timingFor(origin, "auth"))
        renewed.addCookie(origin, cookie.copy(maxAge = null))
        assertEquals(StoredCookieTiming(now, null), renewed.timingFor(origin, "auth"))
        assertNull(renewed.timingFor(Url("https://pass.ujs.edu.cn/"), "auth"))
        renewed.clear()
        assertNull(renewed.timingFor(origin, "auth"))
    }
    @Test fun persistenceExpiryAndClearAreScoped() = runBlocking {
        val store = InMemorySecureStorage()
        var now = 1000L
        val url = Url("https://pass.ujs.edu.cn/cas/login")
        fun jar(ns: StorageNamespace) = SecureCookiesStorage(store, ns, clockMillis = { now })
        val first = jar(StorageNamespace.SCHOOL_AUTH)
        val other = jar(StorageNamespace.BUS)
        first.addCookie(url, Cookie("s", "session"))
        first.addCookie(url, Cookie("p", "persistent", maxAge = 10, secure = true))
        other.addCookie(url, Cookie("p", "bus", maxAge = 100))
        val reopened = jar(StorageNamespace.SCHOOL_AUTH)
        assertEquals(listOf("persistent"), reopened.get(url).map { it.value })
        assertTrue(reopened.get(Url("https://sub.pass.ujs.edu.cn/cas/login")).isEmpty())
        assertTrue(reopened.get(Url("https://pass.ujs.edu.cn/cascade")).isEmpty())
        assertTrue(reopened.get(Url("http://pass.ujs.edu.cn/cas/login")).isEmpty())
        now += 10_000
        assertTrue(reopened.get(url).isEmpty())
        store.write(StorageNamespace.SCHOOL_AUTH, "account", "fixture")
        reopened.clear()
        assertEquals("fixture", store.read(StorageNamespace.SCHOOL_AUTH, "account"))
        assertEquals("bus", jar(StorageNamespace.BUS).get(url).single().value)
    }
    @Test fun domainValidationAndMaxAgeDeletion() = runBlocking {
        val jar = SecureCookiesStorage(InMemorySecureStorage(), StorageNamespace.SCHOOL_AUTH, sharedCookieDomains = setOf("ujs.edu.cn"))
        val origin = Url("https://pass.ujs.edu.cn/cas/login")
        jar.addCookie(origin, Cookie("ignored", "x", domain = "edu.cn"))
        jar.addCookie(origin, Cookie("shared", "x", domain = ".ujs.edu.cn", path = "/"))
        assertEquals(listOf("shared"), jar.get(Url("https://portal.ujs.edu.cn/")).map { it.name })
        jar.addCookie(origin, Cookie("shared", "", domain = ".ujs.edu.cn", path = "/", maxAge = 0))
        assertTrue(jar.get(origin).isEmpty())
    }
}
