package com.ujsbox.core.network

import com.ujsbox.core.storage.*
import io.ktor.client.plugins.cookies.CookiesStorage
import io.ktor.http.*
import io.ktor.util.date.GMTDate
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

class SecureCookiesStorage(
    private val secureStorage: SecureStorage, private val storageNamespace: StorageNamespace,
    private val key: String = "http_cookies", private val clockMillis: () -> Long = { GMTDate().timestamp },
    private val sharedCookieDomains: Set<String> = emptySet()
) : CookiesStorage {
    @Serializable private data class Entry(val name: String, val value: String, val encoding: String,
        val domain: String, val hostOnly: Boolean, val path: String, val secure: Boolean,
        val httpOnly: Boolean, val expires: Long?) {
        fun cookie() = Cookie(name, value, CookieEncoding.valueOf(encoding), domain = domain, path = path,
            secure = secure, httpOnly = httpOnly, expires = expires?.let { GMTDate(it) })
    }
    private val mutex = Mutex()
    private var entries: List<Entry>? = null
    private fun current(): List<Entry> = (entries ?: secureStorage.read(storageNamespace, key)?.let {
        Json.decodeFromString<List<Entry>>(it)
    }.orEmpty()).also { entries = it }
    private fun replace(next: List<Entry>) {
        val persistent = next.filter { it.expires != null }
        if (persistent.isEmpty()) secureStorage.delete(storageNamespace, key)
        else secureStorage.write(storageNamespace, key, Json.encodeToString(persistent))
        entries = next
    }
    private fun active(): List<Entry> {
        val all = current()
        val live = all.filter { it.expires == null || it.expires > clockMillis() }
        if (live.size != all.size) replace(live)
        return live
    }
    override suspend fun get(requestUrl: Url): List<Cookie> = mutex.withLock {
        val host = requestUrl.host.lowercase()
        val path = requestUrl.encodedPath.ifEmpty { "/" }
        active().filter {
            (host == it.domain || (!it.hostOnly && host.endsWith(".${it.domain}"))) &&
                (!it.secure || requestUrl.protocol == URLProtocol.HTTPS) &&
                (path == it.path || path.startsWith(if (it.path.endsWith('/')) it.path else it.path + "/"))
        }.sortedByDescending { it.path.length }.map { it.cookie() }
    }
    override suspend fun addCookie(requestUrl: Url, cookie: Cookie) = mutex.withLock {
        val host = requestUrl.host.lowercase()
        val domain = cookie.domain?.removePrefix(".")?.lowercase() ?: host
        // The owning module explicitly approves domain-wide cookies. Reject public-suffix expansion.
        if (domain != host && !(domain in sharedCookieDomains && host.endsWith(".$domain"))) return@withLock
        if (cookie.secure && requestUrl.protocol != URLProtocol.HTTPS) return@withLock
        val path = cookie.path?.takeIf { it.startsWith('/') } ?: requestUrl.encodedPath.substringBeforeLast('/', "").ifEmpty { "/" }
        val rest = active().filterNot { it.name == cookie.name && it.domain == domain && it.path == path }
        val expires = cookie.maxAge?.let { clockMillis() + it.toLong() * 1000L } ?: cookie.expires?.timestamp
        replace(if (expires != null && expires <= clockMillis()) rest else rest + Entry(cookie.name, cookie.value,
            cookie.encoding.name, domain, cookie.domain == null, path, cookie.secure, cookie.httpOnly, expires))
    }
    suspend fun clear() = mutex.withLock { entries = emptyList(); secureStorage.delete(storageNamespace, key) }
    override fun close() = Unit
}
