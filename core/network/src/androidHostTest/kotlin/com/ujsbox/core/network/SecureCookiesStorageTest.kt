package com.ujsbox.core.network

import com.ujsbox.core.storage.*
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlin.test.*

class SecureCookiesStorageTest {
    @Test fun wireExpiryOverridesFallbackAndMaxAgeWinsOverAnOldExpiresDate() = runBlocking {
        val storage = InMemorySecureStorage()
        var now = 1_000L
        val url = Url("https://pass.ujs.edu.cn/cas/login")
        fun jar() = SecureCookiesStorage(storage, StorageNamespace.SCHOOL_AUTH, clockMillis = { now },
            persistSessionCookiesTtlMillis = 604_800_000L)
        val old = "Thu, 01 Jan 1970 00:00:00 GMT"
        jar().addCookie(url, parseServerSetCookieHeader("grant=fixture; Secure; Max-Age=45; Expires=$old"))
        jar().addCookie(url, parseServerSetCookieHeader("other=fixture; Secure; Expires=Thu, 01 Jan 1970 00:01:00 GMT"))
        assertEquals(45_000L, jar().timingFor(url, "grant")?.remainingMillis)
        assertEquals(59_000L, jar().timingFor(url, "other")?.remainingMillis)
        now += 45_000L
        assertEquals("other", jar().get(url).single().name)
        jar().addCookie(url, parseServerSetCookieHeader("other=; Secure; Expires=$old"))
        assertTrue(jar().get(url).isEmpty())
    }

    @Test fun cancellationDuringCommitKeepsMemoryAndPersistedCookiesInSync() = runBlocking {
        val store = InMemorySecureStorage()
        val committed = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val delayed = object : SecureStorage by store {
            override suspend fun write(namespace: StorageNamespace, key: String, value: String) {
                store.write(namespace, key, value)
                committed.complete(Unit)
                finish.await()
            }
        }
        val ns = StorageNamespace.SCHOOL_AUTH
        val jar = SecureCookiesStorage(delayed, ns)
        val url = Url("https://pass.ujs.edu.cn/cas/login")
        val writing = launch { jar.addCookie(url, Cookie("grant", "fixture", maxAge = 60)) }
        try {
            withTimeout(5_000) { committed.await() }
            writing.cancel()
        } finally {
            finish.complete(Unit)
        }
        writing.join()
        assertTrue(writing.isCancelled)
        assertEquals("fixture", SecureCookiesStorage(store, ns).get(url).single().value)
        assertEquals("fixture", jar.get(url).single().value)
    }

    @Test fun staleVerificationCannotUndoAnIndependentClear() = runBlocking {
        val storage = InMemorySecureStorage()
        val jar = SecureCookiesStorage(storage, StorageNamespace.SCHOOL_AUTH)
        val url = Url("https://pass.ujs.edu.cn/cas/login")
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val verification = async {
            assertFailsWith<IllegalStateException> {
                jar.withCookieTransaction(commitIf = { true }) {
                    jar.addCookie(url, Cookie("grant", "fixture", maxAge = 60))
                    started.complete(Unit)
                    finish.await()
                }
            }
        }
        started.await()
        jar.clear()
        finish.complete(Unit)
        verification.await()
        assertTrue(jar.get(url).isEmpty())
        assertNull(storage.read(StorageNamespace.SCHOOL_AUTH, "http_cookies"))
    }

    @Test fun renewalRetiresOnlyMatchingBrowserImportsAndNeverResurrectsThem() = runBlocking {
        val storage = InMemorySecureStorage()
        var now = 1_000L
        fun jar() = SecureCookiesStorage(storage, StorageNamespace.SCHOOL_AUTH, clockMillis = { now })
        val jar = jar()
        val login = Url("https://pass.ujs.edu.cn/cas/login")
        val imported = Cookie("grant", "old", path = "/cas/", secure = true, maxAge = 600)
        jar.importCookie(login, imported)
        jar.importCookie(login, imported.copy(path = "/other"))
        jar.importCookie(login, imported.copy(name = "other"))
        val renewal = imported.copy(value = "new", path = "/cas", maxAge = 10)
        jar.discardSupersededImports(login, "grant")
        assertEquals("old", jar.get(login).single { it.name == "grant" }.value)
        jar.addCookie(login, renewal)
        jar.discardSupersededImports(login, "grant")
        assertEquals("new", jar().get(login).single { it.name == "grant" }.value)
        now += 10_000
        assertEquals(listOf("other"), jar().get(login).map { it.name })
        assertEquals("old", jar().get(Url("https://pass.ujs.edu.cn/other")).single().value)
    }

    @Test fun cleanupRequiresALiveSecureServerCookieOnTheExactHostAndPathScope() = runBlocking {
        val login = Url("https://PASS.UJS.EDU.CN/cas/login")
        val server = Cookie("grant", "server", path = "/cas", secure = true, maxAge = 10)
        for (candidate in listOf(server.copy(secure = false), server.copy(domain = ".ujs.edu.cn"),
            server.copy(path = "/elsewhere"), server.copy(value = ""), server.copy(maxAge = 1))) {
            var now = 1_000L
            val jar = SecureCookiesStorage(InMemorySecureStorage(), StorageNamespace.SCHOOL_AUTH,
                clockMillis = { now }, sharedCookieDomains = setOf("ujs.edu.cn"))
            jar.importCookie(login, server.copy(value = "imported", path = "/cas/"))
            jar.addCookie(login, candidate)
            now += 1_000
            jar.discardSupersededImports(login, "grant")
            assertTrue(jar.get(login).any { it.value == "imported" })
            jar.addCookie(login, server)
            jar.discardSupersededImports(login, "grant")
            assertFalse(jar.get(login).any { it.value == "imported" })
        }
    }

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
