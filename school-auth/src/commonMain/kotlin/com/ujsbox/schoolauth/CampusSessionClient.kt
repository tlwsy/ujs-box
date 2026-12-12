package com.ujsbox.schoolauth

import com.ujsbox.core.common.DomainError
import com.ujsbox.core.network.SecureCookiesStorage
import com.ujsbox.core.storage.StorageNamespace
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.encodeCookieValue
import kotlinx.coroutines.flow.StateFlow

data class SyncedWebCookie(val name: String, val value: String, val domain: String, val path: String,
    val secure: Boolean, val httpOnly: Boolean) {
    override fun toString() = "SyncedWebCookie([REDACTED])"
}

interface CampusSessionClient {
    val sessionState: StateFlow<CampusAuthSessionState>
    val networkMode: StateFlow<CampusNetworkMode>
    val cacheScope: StateFlow<String?>
    /** Recheck the current login with CAS. The caller decides which read-only operation can be retried. */
    @Throws(Exception::class)
    suspend fun revalidateSession(expectedScope: String, expectedMode: CampusNetworkMode, ignoreVpnConflict: Boolean)
    @Throws(Exception::class)
    suspend fun get(campusUrl: String, ignoreVpnConflict: Boolean = false): CampusResponse
    @Throws(Exception::class)
    suspend fun postForm(campusUrl: String, formParams: Map<String, String>, ignoreVpnConflict: Boolean = false): CampusResponse
    @Throws(IllegalArgumentException::class)
    fun resolveTargetUrl(campusUrl: String): String
    @Throws(Exception::class)
    suspend fun exportCookiesForUrl(targetUrl: String): List<SyncedWebCookie>
}

// Check the literal authority as well as the parsed URL. Native WebViews and Ktor must agree.
private val campusAddress = Regex("""https://(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+ujs\.edu\.cn(?::443)?(?:[/?#].*)?""", RegexOption.IGNORE_CASE)
private val ehallHttpAddress = Regex("""http://ehall\.ujs\.edu\.cn(?::80)?(?:[/?#].*)?""", RegexOption.IGNORE_CASE)
private val jwxtHttpAddress = Regex("""http://jwxt\.ujs\.edu\.cn(?::80)?(?:[/?#].*)?""", RegexOption.IGNORE_CASE)
internal fun allowedCampusAddress(value: String) = (campusAddress.matches(value) || ehallHttpAddress.matches(value) || jwxtHttpAddress.matches(value)) &&
    value.none { it == '\\' || it.isWhitespace() || it.isISOControl() }
internal fun validateCampusTarget(value: String, rewriter: WrdWebVpnUrlRewriter): Url {
    require(allowedCampusAddress(value)) { "Invalid campus address" }
    val target = Url(value)
    if (target.host.equals("webvpn.ujs.edu.cn", true)) {
        val upstream = rewriter.restore(value)
        require(upstream != null && allowedCampusAddress(upstream) && !Url(upstream).host.equals(target.host, true)) { "Invalid campus gateway target" }
        // A gateway path must keep its encoded upstream after browser path normalization.
        require(target.encodedPath.split('/').none { it.replace("%2e", ".", true) in setOf(".", "..") }) { "Invalid gateway path" }
    }
    return target
}

class DefaultCampusSessionClient(private val http: CampusHttpExecutor, private val cookies: SecureCookiesStorage,
    private val repository: CampusAuthRepository, private val urlRewriter: WrdWebVpnUrlRewriter) : CampusSessionClient {
    init { require(cookies.storageNamespace == StorageNamespace.SCHOOL_AUTH && http.usesCookieJar(cookies)) }
    override val sessionState = repository.state
    override val networkMode = repository.networkMode
    override val cacheScope get() = repository.cacheScope

    override suspend fun revalidateSession(expectedScope: String, expectedMode: CampusNetworkMode, ignoreVpnConflict: Boolean) =
        withVpnErrors { repository.revalidateSession(expectedScope, expectedMode, ignoreVpnConflict) }

    override suspend fun get(campusUrl: String, ignoreVpnConflict: Boolean) = request(campusUrl, null, ignoreVpnConflict)
    override suspend fun postForm(campusUrl: String, formParams: Map<String, String>, ignoreVpnConflict: Boolean) =
        request(campusUrl, formParams, ignoreVpnConflict)

    private suspend fun request(url: String, form: Map<String, String>?, ignore: Boolean): CampusResponse {
        validateCampusTarget(url, urlRewriter)
        return withVpnErrors { http.sessionRequest(url, form, repository.sessionRoute, ignore) }
    }

    private suspend fun <T> withVpnErrors(block: suspend () -> T): T = try {
        block()
    } catch (e: VpnConflictException) {
        throw CampusFailure(DomainError.VpnConflict("无法连接校内服务，请检查 VPN 或代理", e.canIgnore))
    }

    override fun resolveTargetUrl(campusUrl: String): String {
        validateCampusTarget(campusUrl, urlRewriter)
        val target = if (repository.sessionRoute == CampusNetworkMode.WEBVPN) urlRewriter.rewrite(campusUrl) else campusUrl
        validateCampusTarget(target, urlRewriter)
        return target
    }

    override suspend fun exportCookiesForUrl(targetUrl: String): List<SyncedWebCookie> {
        // Root is an export-only origin. It is never a routable upstream target.
        val target = if (targetUrl == "https://webvpn.ujs.edu.cn/") Url(targetUrl) else validateCampusTarget(targetUrl, urlRewriter)
        // Match the actual browser request including its path. Never transplant upstream cookies to the gateway.
        return cookies.get(target).filter { target.protocol == URLProtocol.HTTPS || !it.secure }.map { cookie ->
            val value = encodeCookieValue(cookie.value, cookie.encoding)
            val path = cookie.path ?: "/"
            require(cookie.name.matches(Regex("""[!#$%&'*+.^_`|~0-9a-zA-Z-]+""")) &&
                listOf(value, path).none { part -> part.any { it.isISOControl() || it == ';' } }) { "Invalid cookie metadata" }
            SyncedWebCookie(cookie.name, value, target.host, path, cookie.secure, cookie.httpOnly)
        }
    }
}
