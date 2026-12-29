package com.ujsbox.schoolauth

import com.ujsbox.core.common.DomainError
import com.ujsbox.core.network.SecureCookiesStorage
import com.ujsbox.core.storage.StorageNamespace
import io.ktor.client.plugins.cookies.CookiesStorage
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.encodeCookieValue
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

data class SyncedWebCookie(val name: String, val value: String, val domain: String, val path: String,
    val secure: Boolean, val httpOnly: Boolean) {
    override fun toString() = "SyncedWebCookie([REDACTED])"
}

private val NO_OFFLINE_ACCESS: StateFlow<Boolean> = kotlinx.coroutines.flow.MutableStateFlow(false)

interface CampusSessionClient {
    val sessionState: StateFlow<CampusAuthSessionState>
    val networkMode: StateFlow<CampusNetworkMode>
    /** Collect or call first() for a hydrated scope. Until then value is a memory-only snapshot and may be null. */
    val cacheScope: StateFlow<String?>
    /** Only a previously verified local session whose restore failed for transport reasons. */
    val offlineAccess: StateFlow<Boolean> get() = NO_OFFLINE_ACCESS
    /** Recheck the current login with CAS. The caller decides which read-only operation can be retried. */
    @Throws(Exception::class)
    suspend fun revalidateSession(expectedScope: String, expectedMode: CampusNetworkMode, ignoreVpnConflict: Boolean)
    @Throws(Exception::class)
    suspend fun get(campusUrl: String, ignoreVpnConflict: Boolean = false): CampusResponse
    @Throws(Exception::class)
    suspend fun postForm(campusUrl: String, formParams: Map<String, String>, ignoreVpnConflict: Boolean = false): CampusResponse
    /** UTF-8 text fields only. Never downgrade a multipart submission to another encoding. */
    @Throws(Exception::class)
    suspend fun postMultipart(campusUrl: String, fields: Map<String, String>, ignoreVpnConflict: Boolean): CampusResponse =
        protocolFailure()
    @Throws(Exception::class)
    suspend fun uploadMailFile(url: String, name: String, bytes: ByteArray, ignore: Boolean): String = protocolFailure()
    @Throws(Exception::class)
    suspend fun downloadMailFile(url: String, ignore: Boolean): ByteArray = protocolFailure()
    @Throws(IllegalArgumentException::class)
    fun resolveTargetUrl(campusUrl: String): String
    /** Check the original WebView URL on the challenge's actual route, including AUTO fallback. */
    fun isAllowedWebLoginUrl(url: String, viaWebVpn: Boolean): Boolean = false
    /**
     * Unwrap a gateway-rewritten self-callback URL (`.../https/<enc:webvpn>/login?cas_login=true&ticket=...`)
     * back to the direct gateway callback URL.
     */
    fun unwrapWebVpnLoginCallbackUrl(url: String, viaWebVpn: Boolean): String? = null
    @Throws(Exception::class)
    suspend fun exportCookiesForUrl(targetUrl: String): List<SyncedWebCookie>
}

// Check the literal authority as well as the parsed URL. Native WebViews and Ktor must agree.
private val campusAddress = Regex("""https://(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+ujs\.edu\.cn(?::443)?(?:[/?#].*)?""", RegexOption.IGNORE_CASE)
private val ehallHttpAddress = Regex("""http://ehall\.ujs\.edu\.cn(?::80)?(?:[/?#].*)?""", RegexOption.IGNORE_CASE)
private val jwxtHttpAddress = Regex("""http://jwxt\.ujs\.edu\.cn(?::80)?(?:[/?#].*)?""", RegexOption.IGNORE_CASE)
private val brokerHttpAddress = Regex("""http://mailqzj\.ujs\.edu\.cn(?::80)?(?:[/?#].*)?""", RegexOption.IGNORE_CASE)
private val mailLanding = Regex("""http://mail\.ujs\.edu\.cn(?::80)?(/cgi-bin/[^\\\s]*)""", RegexOption.IGNORE_CASE)
internal fun secureMailLanding(value: String): String = mailLanding.matchEntire(value)?.let {
    "https://mail.ujs.edu.cn${it.groupValues[1]}"
} ?: value
internal fun allowedCampusAddress(value: String) = (campusAddress.matches(value) || ehallHttpAddress.matches(value) || jwxtHttpAddress.matches(value) || brokerHttpAddress.matches(value)) &&
    value.none { it == '\\' || it.isWhitespace() || it.isISOControl() }
internal fun validateCampusTarget(value: String, rewriter: WrdWebVpnUrlRewriter): Url {
    require(allowedCampusAddress(value)) { "Invalid campus address" }
    val target = Url(value)
    require(target.encodedPath.split('/').none { it.replace("%2e", ".", true) in setOf(".", "..") }) { "Invalid campus path" }
    if (target.host.equals("webvpn.ujs.edu.cn", true)) {
        val upstream = rewriter.restore(value)
        require(upstream != null && allowedCampusAddress(upstream) && !Url(upstream).host.equals(target.host, true)) { "Invalid campus gateway target" }
    }
    return target
}

internal const val WEBVPN_LOGIN_URL = "https://webvpn.ujs.edu.cn/login?cas_login=true"

// Match the literal gateway URL before any parser can normalize dot segments, separators or query keys.
private const val GATEWAY_LOGIN_QUERY =
    """cas_login=true(?:&ticket=[A-Za-z0-9._~-]+)?|ticket=[A-Za-z0-9._~-]+&cas_login=true"""
private const val GATEWAY_TICKET_QUERY =
    """cas_login=true&ticket=[A-Za-z0-9._~-]+|ticket=[A-Za-z0-9._~-]+&cas_login=true"""
private val gatewayLoginAddress = Regex(
    """https://webvpn\.ujs\.edu\.cn/(?:(?:#/[A-Za-z0-9/_-]*)?|login(?:\?(?:$GATEWAY_LOGIN_QUERY))?)"""
)
private val gatewayTicketCallbackAddress = Regex(
    """https://webvpn\.ujs\.edu\.cn/login\?(?:$GATEWAY_TICKET_QUERY)"""
)
private val encodedPathSeparator = Regex("""%2f|%5c""", RegexOption.IGNORE_CASE)
private val gatewayPortalLandingPaths = setOf("/", "/m/portal", "/m/portal/", "/portal", "/portal/")

private fun hasSafeGatewayPath(encodedPath: String): Boolean =
    encodedPath.split('/').none { it.replace("%2e", ".", true) in setOf(".", "..") } &&
        !encodedPathSeparator.containsMatchIn(encodedPath)

private fun isValidGatewayAuthTokenQuery(url: Url): Boolean {
    val singleKey = url.parameters.names().singleOrNull().orEmpty()
    val values = if (singleKey.isNotEmpty()) url.parameters.getAll(singleKey).orEmpty() else emptyList()
    val value = values.singleOrNull().orEmpty()
    return singleKey.equals("token", true) && value.isNotEmpty() && !value.contains("://")
}

private fun parseStrictGatewayUrl(value: String): Url? {
    val cleanText = value.none { it.isWhitespace() || it.isISOControl() || it == '\\' } &&
        !value.contains("%0a", true) &&
        !value.contains("%0d", true)
    val parsed = if (cleanText) runCatching { Url(value) }.getOrNull() else null
    val validOrigin = parsed != null &&
        parsed.protocol == URLProtocol.HTTPS &&
        parsed.host.equals("webvpn.ujs.edu.cn", true) &&
        parsed.port == 443 &&
        parsed.user == null &&
        parsed.password == null
    return parsed?.takeIf { validOrigin && hasSafeGatewayPath(it.encodedPath) }
}

private fun isAllowedGatewayAuthHandoffUrl(value: String): Boolean {
    val parsed = parseStrictGatewayUrl(value) ?: return false
    val validSpaFragment = parsed.fragment.isEmpty() || parsed.fragment.startsWith("/")
    return validSpaFragment &&
        parsed.encodedPath == "/wengine-vpn-token-login" &&
        isValidGatewayAuthTokenQuery(parsed)
}

private fun isAllowedGatewayLandingUrl(value: String): Boolean {
    val parsed = parseStrictGatewayUrl(value) ?: return false
    val validSpaFragment = parsed.fragment.isEmpty() || parsed.fragment.startsWith("/")
    return validSpaFragment &&
        parsed.encodedPath in gatewayPortalLandingPaths &&
        parsed.encodedQuery.isEmpty()
}

internal fun unwrapWebVpnLoginCallbackOrNull(
    value: String,
    viaWebVpn: Boolean,
    rewriter: WrdWebVpnUrlRewriter,
): String? = try {
    if (!viaWebVpn || !allowedCampusAddress(value)) {
        null
    } else {
        val target = Url(value)
        val restored = if (target.host.equals("webvpn.ujs.edu.cn", true) && hasSafeGatewayPath(target.encodedPath)) {
            rewriter.restore(value)
        } else {
            null
        }
        restored?.takeIf { gatewayTicketCallbackAddress.matches(it) || isAllowedGatewayAuthHandoffUrl(it) }
    }
} catch (_: Exception) {
    null
}

internal fun webLoginTargetOrNull(value: String, viaWebVpn: Boolean, rewriter: WrdWebVpnUrlRewriter): Url? = try {
    val allowedGateway = viaWebVpn && (
        gatewayLoginAddress.matches(value) ||
            isAllowedGatewayLandingUrl(value) ||
            isAllowedGatewayAuthHandoffUrl(value) ||
            unwrapWebVpnLoginCallbackOrNull(value, viaWebVpn, rewriter) != null
        )
    if (allowedGateway) {
        Url(value)
    } else {
        validateCampusTarget(value, rewriter).takeIf { target ->
            (!viaWebVpn || target.host == "webvpn.ujs.edu.cn") && !encodedPathSeparator.containsMatchIn(target.encodedPath)
        }
    }
} catch (_: Exception) {
    // URL parsing failures must never cross the non-throwing Swift boundary.
    null
}

class DefaultCampusSessionClient(private val http: CampusHttpExecutor, private val cookies: CookiesStorage,
    private val repository: CampusAuthRepository, private val urlRewriter: WrdWebVpnUrlRewriter) : CampusSessionClient {
    init {
        require(http.usesCookieJar(cookies))
        require(cookies is CampusFeatureCookies || (cookies is SecureCookiesStorage && cookies.storageNamespace == StorageNamespace.SCHOOL_AUTH))
    }
    override val sessionState = repository.state
    override val networkMode = repository.networkMode
    // Academic offline data is keyed by the retained timetable profile. Its HTTP lease
    // still belongs to the current private login generation, just like other features.
    override val cacheScope get() = if (cookies is CampusFeatureCookies &&
        cookies.namespace != StorageNamespace.ACADEMIC && cookies.namespace != StorageNamespace.PORTAL)
        repository.privateCacheScope else repository.cacheScope
    override val offlineAccess get() = (repository as? DefaultCampusAuthRepository)?.offlineAccess ?: NO_OFFLINE_ACCESS

    override suspend fun revalidateSession(expectedScope: String, expectedMode: CampusNetworkMode, ignoreVpnConflict: Boolean) =
        withVpnErrors {
            val profile = repository.cacheScope.first()
            if (profile == null || cacheScope.value != expectedScope) throw CampusFailure(DomainError.AuthExpired("校园账号已变更"))
            repository.revalidateSession(profile, expectedMode, ignoreVpnConflict)
            if (cacheScope.value != expectedScope) throw CampusFailure(DomainError.AuthExpired("校园账号已变更"))
            if (cookies is CampusFeatureCookies) cookies.invalidate()
        }

    override suspend fun get(campusUrl: String, ignoreVpnConflict: Boolean) = request(campusUrl, null, ignoreVpnConflict)
    override suspend fun postForm(campusUrl: String, formParams: Map<String, String>, ignoreVpnConflict: Boolean) =
        request(campusUrl, formParams, ignoreVpnConflict)

    override suspend fun postMultipart(campusUrl: String, fields: Map<String, String>, ignoreVpnConflict: Boolean) =
        request(campusUrl, fields, ignoreVpnConflict, multipart = true)

    override suspend fun uploadMailFile(url: String, name: String, bytes: ByteArray, ignore: Boolean): String =
        transfer(url, name, bytes, ignore).decodeToString()

    override suspend fun downloadMailFile(url: String, ignore: Boolean): ByteArray =
        transfer(url, null, null, ignore)

    private suspend fun transfer(url: String, name: String?, bytes: ByteArray?, ignore: Boolean) = withVpnErrors {
        if (cookies !is CampusFeatureCookies) protocolFailure()
        cookies.lease { http.mailTransfer(url, name, bytes, repository.sessionRoute, ignore) }
    }

    private suspend fun request(url: String, form: Map<String, String>?, ignore: Boolean, multipart: Boolean = false): CampusResponse {
        validateCampusTarget(url, urlRewriter)
        return withVpnErrors {
            if (cookies is CampusFeatureCookies) cookies.lease { http.sessionRequest(url, form, repository.sessionRoute, ignore, multipart) }
            else if (multipart) protocolFailure()
            else http.sessionRequest(url, form, repository.sessionRoute, ignore)
        }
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

    override fun isAllowedWebLoginUrl(url: String, viaWebVpn: Boolean): Boolean =
        webLoginTargetOrNull(url, viaWebVpn, urlRewriter) != null

    override fun unwrapWebVpnLoginCallbackUrl(url: String, viaWebVpn: Boolean): String? =
        unwrapWebVpnLoginCallbackOrNull(url, viaWebVpn, urlRewriter)

    override suspend fun exportCookiesForUrl(targetUrl: String): List<SyncedWebCookie> {
        // Root is an export-only origin. It is never a routable upstream target.
        val target = if (targetUrl == "https://webvpn.ujs.edu.cn/") Url(targetUrl) else validateCampusTarget(targetUrl, urlRewriter)
        // Match the actual browser request including its path. Never transplant upstream cookies to the gateway.
        val matched = if (cookies is CampusFeatureCookies) cookies.lease { cookies.get(target) } else cookies.get(target)
        return matched.filter { target.protocol == URLProtocol.HTTPS || !it.secure }.map { cookie ->
            val value = encodeCookieValue(cookie.value, cookie.encoding)
            val path = cookie.path ?: "/"
            require(cookie.name.matches(Regex("""[!#$%&'*+.^_`|~0-9a-zA-Z-]+""")) &&
                listOf(value, path).none { part -> part.any { it.isISOControl() || it == ';' } }) { "Invalid cookie metadata" }
            SyncedWebCookie(cookie.name, value, target.host, path, cookie.secure, cookie.httpOnly)
        }
    }
}
