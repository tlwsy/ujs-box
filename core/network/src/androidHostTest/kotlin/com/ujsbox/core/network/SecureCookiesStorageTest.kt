package com.ujsbox.core.network

import com.ujsbox.core.storage.*
import io.ktor.http.*
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class SecureCookiesStorageTest {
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
