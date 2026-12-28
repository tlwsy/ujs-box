package com.ujsbox.core.network

import com.ujsbox.core.storage.*
import io.ktor.client.plugins.cookies.CookiesStorage
import io.ktor.http.*
import io.ktor.util.date.GMTDate
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** No cookie contents or origin identifiers cross the diagnostics boundary. */
data class StoredCookieTiming(val serverUpdatedAtMillis: Long, val remainingMillis: Long?)

class SecureCookiesStorage(
    private val secureStorage: SecureStorage?, val storageNamespace: StorageNamespace,
    private val key: String = "http_cookies", private val clockMillis: () -> Long = { GMTDate().timestamp },
    private val sharedCookieDomains: Set<String> = emptySet(),
    private val persistSessionCookiesTtlMillis: Long? = null,
) : CookiesStorage {
    init {
        // Only isolated feature jars may opt out of persistence. The authentication jar must
        // always have system-backed storage in production.
        require(secureStorage != null || storageNamespace in setOf(StorageNamespace.VOLUNTEER, StorageNamespace.MAIL,
            StorageNamespace.CARD, StorageNamespace.ACADEMIC, StorageNamespace.PORTAL))
    }
    @Serializable private data class Entry(val name: String, val value: String, val encoding: String,
        val domain: String, val hostOnly: Boolean, val path: String, val secure: Boolean,
        val httpOnly: Boolean, val expires: Long?, val serverUpdatedAtMillis: Long = 0L) {
        fun cookie() = Cookie(name, value, CookieEncoding.valueOf(encoding), domain = domain, path = path,
            secure = secure, httpOnly = httpOnly, expires = expires?.let { GMTDate(it) })
    }
    private val mutex = Mutex()
    private val revision = MutableStateFlow(0L)
    val changes = revision.asStateFlow()
    private var entries: List<Entry>? = null
    private suspend fun committed(): List<Entry> = (entries ?: secureStorage?.read(storageNamespace, key)?.let {
        Json.decodeFromString<List<Entry>>(it)
    }.orEmpty()).also { entries = it }
    // Ktor runs its cookie hooks before the caller can inspect status or the next redirect.
    // Only this request chain sees tentative updates. Other readers keep the last committed jar.
    private class Pending(val owner: SecureCookiesStorage, val version: Long, var entries: List<Entry>) :
        AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<Pending>
    }
    private suspend fun pending() = currentCoroutineContext()[Pending]?.takeIf { it.owner === this }
    private suspend fun current() = pending()?.entries ?: committed()

    @OptIn(kotlin.experimental.ExperimentalObjCRefinement::class)
    @kotlin.native.HiddenFromObjC
    suspend fun <T> withCookieTransaction(commitIf: (T) -> Boolean, block: suspend () -> T): T {
        check(pending() == null)
        val changes = mutex.withLock { Pending(this, revision.value, committed()) }
        val result = withContext(changes) { block() }
        mutex.withLock {
            currentCoroutineContext().ensureActive()
            // Never overwrite a simultaneous clear or renewal, even on a rejected check.
            check(changes.version == revision.value) { "Cookie store changed during verification" }
            if (commitIf(result) && changes.entries != committed()) replace(changes.entries)
        }
        return result
    }
    private suspend fun replace(next: List<Entry>) {
        pending()?.let { it.entries = next; return }
        currentCoroutineContext().ensureActive()
        // A cancellation after DataStore/Keychain commits must not leave an older jar in memory.
        // Only the local commit is protected. The request and its tentative cookies remain cancellable.
        withContext(NonCancellable) {
            if (secureStorage != null) {
                val persistent = next.filter { it.expires != null }
                if (persistent.isEmpty()) secureStorage.delete(storageNamespace, key)
                else secureStorage.write(storageNamespace, key, Json.encodeToString(persistent))
            }
            entries = next
            revision.value++
        }
    }
    private suspend fun active(): List<Entry> {
        val all = current()
        val now = clockMillis()
        val live = all.filter { it.expires == null || it.expires > now }
        if (live.size != all.size) replace(live)
        return live
    }
    private fun matching(requestUrl: Url, entries: List<Entry>): List<Entry> {
        val host = requestUrl.host.lowercase()
        val path = requestUrl.encodedPath.ifEmpty { "/" }
        return entries.filter {
            (host == it.domain || (!it.hostOnly && host.endsWith(".${it.domain}"))) &&
                (!it.secure || requestUrl.protocol == URLProtocol.HTTPS) &&
                (path == it.path || path.startsWith(if (it.path.endsWith('/')) it.path else it.path + "/"))
        }.sortedByDescending { it.path.length }
    }
    override suspend fun get(requestUrl: Url): List<Cookie> = mutex.withLock {
        matching(requestUrl, active()).map { it.cookie() }
    }
    // A browser snapshot can have a different path from a later server renewal. Retire only
    // matching imports, never unrelated paths or server cookies, and keep the new expiry intact.
    @OptIn(kotlin.experimental.ExperimentalObjCRefinement::class)
    @kotlin.native.HiddenFromObjC
    suspend fun discardSupersededImports(requestUrl: Url, name: String) = mutex.withLock {
        val all = active()
        val host = requestUrl.host.lowercase()
        val matches = matching(requestUrl, all).filter { it.name == name }
        val hasServerCookie = matches.any {
            it.serverUpdatedAtMillis > 0L && it.domain == host && it.secure && it.value.isNotBlank()
        }
        if (!hasServerCookie) return@withLock
        val stale = matches.filter { it.serverUpdatedAtMillis == 0L }
        if (stale.isNotEmpty()) replace(all - stale.toSet())
    }
    // Unlike get(), a diagnostic read must not prune or rewrite the jar.
    suspend fun timingFor(requestUrl: Url, name: String): StoredCookieTiming? = mutex.withLock {
        val now = clockMillis()
        val matches = matching(requestUrl, current()).filter { it.name.equals(name, true) && it.value.isNotBlank() }
        // A web import can duplicate a root cookie at a more specific path. Report the latest
        // live server observation without changing the actual request's path ordering.
        val live = matches.filter { it.expires == null || it.expires > now }
        val entry = live.ifEmpty { matches }.maxByOrNull { it.serverUpdatedAtMillis } ?: return@withLock null
        StoredCookieTiming(entry.serverUpdatedAtMillis, entry.expires?.let { (it - now).coerceAtLeast(0L) })
    }
    override suspend fun addCookie(requestUrl: Url, cookie: Cookie) = store(requestUrl, cookie, fromServer = true)
    suspend fun importCookie(requestUrl: Url, cookie: Cookie) = store(requestUrl, cookie, fromServer = false)
    private suspend fun store(requestUrl: Url, cookie: Cookie, fromServer: Boolean) = mutex.withLock {
        val host = requestUrl.host.lowercase()
        val domain = cookie.domain?.removePrefix(".")?.lowercase() ?: host
        // The owning module explicitly approves domain-wide cookies. Reject public-suffix expansion.
        if (domain != host && !(domain in sharedCookieDomains && host.endsWith(".$domain"))) return@withLock
        if (cookie.secure && requestUrl.protocol != URLProtocol.HTTPS) return@withLock
        val path = cookie.path?.takeIf { it.startsWith('/') } ?: requestUrl.encodedPath.substringBeforeLast('/', "").ifEmpty { "/" }
        val rest = active().filterNot { it.name == cookie.name && it.domain == domain && it.path == path }
        val now = clockMillis()
        val explicitExpires = cookie.maxAge?.let { now + it.toLong() * 1000L } ?: cookie.expires?.timestamp
        val expires = explicitExpires ?: persistSessionCookiesTtlMillis?.takeIf { it > 0L }?.let { now + it }
        replace(if (expires != null && expires <= now) rest else rest + Entry(cookie.name, cookie.value,
            cookie.encoding.name, domain, cookie.domain == null, path, cookie.secure, cookie.httpOnly, expires,
            serverUpdatedAtMillis = if (fromServer) now else 0L))
    }
    suspend fun clear() = mutex.withLock {
        replace(emptyList())
    }
    override fun close() = Unit
}
