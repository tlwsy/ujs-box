package com.ujsbox.app.ui

import android.webkit.CookieManager
import android.webkit.WebView
import com.ujsbox.schoolauth.CampusSessionClient
import com.ujsbox.schoolauth.SyncedWebCookie
import java.net.URI
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

internal const val PORTAL_PROFILE_PREFIX = "ujs_portal_"
private const val PORTAL_SEED_TIMEOUT_MS = 10_000L
internal val portalCleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

internal sealed interface PortalWebSessionAcquisition {
    data class Ready(val handle: PortalWebSessionHandle) : PortalWebSessionAcquisition
    data object Failed : PortalWebSessionAcquisition
}

internal class PortalWebIsolationEngine(
    gateway: CampusAuthProfileStoreGateway = AndroidXCampusAuthProfileStoreGateway,
) {
    private val profiles = CampusWebProfilePool(PORTAL_PROFILE_PREFIX, gateway)

    fun sweepStaleProfiles(): Int = profiles.sweepStaleProfiles()

    suspend fun wipeOwnedProfiles(): Boolean = profiles.wipeOwnedProfiles()

    fun acquireSession(): PortalWebSessionAcquisition {
        val session = profiles.acquire() ?: return PortalWebSessionAcquisition.Failed
        return PortalWebSessionAcquisition.Ready(PortalWebSessionHandle(session))
    }
}

internal val AndroidXPortalWebIsolationEngine = PortalWebIsolationEngine()

/** Main-thread only. Prepare before attaching a fresh view. No cookie read API is exposed. */
internal class PortalWebSessionHandle(private val session: CampusWebSession) {
    val isIsolatedProfile: Boolean get() = session.isIsolatedProfile

    fun attach(webView: WebView): Boolean = session.attach(webView)

    suspend fun seedCookies(cookies: List<SyncedWebCookie>, fallbackUrl: String): Boolean =
        session.prepare { runtime ->
            val manager = runtime.cookieManager
            withTimeoutOrNull(PORTAL_SEED_TIMEOUT_MS) {
                for (cookie in cookies) {
                    val url = portalCookieOriginUrl(cookie, fallbackUrl)
                    val header = formatPortalHostOnlyCookieHeader(cookie)
                    if (!manager.setPortalCookie(url, header) || session.closed) return@withTimeoutOrNull false
                }
                manager.flush()
                true
            } == true
        }

    /** True means the wipe succeeded. WebKit can defer profile deletion to cold start. */
    suspend fun cleanup(): Boolean = session.cleanup()
}

private suspend fun CookieManager.setPortalCookie(url: String, header: String): Boolean =
    withTimeoutOrNull(CAMPUS_COOKIE_TIMEOUT_MS) {
        suspendCancellableCoroutine { continuation ->
            setCookie(url, header) { accepted ->
                if (continuation.isActive) continuation.resume(accepted == true)
            }
        }
    } == true

private val portalCookieName = Regex("""[!#$%&'*+.^_`|~0-9a-zA-Z-]+""")
private val portalCookieHost = Regex("""(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+ujs\.edu\.cn""")
private val portalAllowedStaticSubresourceDests = setOf("script", "style", "image", "font")
private val portalWebVpnStaticAssetRegex = Regex(
    """^https://webvpn\.ujs\.edu\.cn/wengine-vpn/(?:[^\s?#]*)(?:\?[^\s#]*)?$""",
    RegexOption.IGNORE_CASE,
)

internal fun isAllowedPortalUrl(
    url: String,
    viaWebVpn: Boolean,
    campusSessionClient: CampusSessionClient,
): Boolean {
    if (url.isEmpty() || url.any { it.isWhitespace() || it.isISOControl() }) return false
    if (runCatching { campusSessionClient.resolveTargetUrl(url) }.isFailure) return false
    val host = runCatching { URI(url).host?.lowercase().orEmpty() }.getOrDefault("")
    return if (viaWebVpn) {
        host == "webvpn.ujs.edu.cn"
    } else {
        host.isNotEmpty() && host != "webvpn.ujs.edu.cn"
    }
}

internal fun shouldBlockPortalWebRequest(
    url: String,
    method: String?,
    isForMainFrame: Boolean,
    secFetchDest: String?,
    viaWebVpn: Boolean,
    campusSessionClient: CampusSessionClient,
): Boolean {
    if (url == "about:blank") return false
    if (isAllowedPortalUrl(url, viaWebVpn, campusSessionClient)) return false
    if (!isForMainFrame &&
        viaWebVpn &&
        method.equals("GET", ignoreCase = true) &&
        secFetchDest?.lowercase() in portalAllowedStaticSubresourceDests &&
        portalWebVpnStaticAssetRegex.matches(url) &&
        url.none { it.isWhitespace() || it.isISOControl() }
    ) {
        val encodedPath = url.substringBefore('?').removePrefix("https://webvpn.ujs.edu.cn")
        if (!hasUnsafeStaticGatewayPath(encodedPath)) {
            return false
        }
    }
    return true
}

private fun portalCookiePath(cookie: SyncedWebCookie): String {
    val path = cookie.path.ifBlank { "/" }
    require(path.none { it.isISOControl() || it == ';' || it == '\\' })
    return if (path.startsWith('/')) path else "/$path"
}

internal fun portalCookieOriginUrl(cookie: SyncedWebCookie, fallbackUrl: String): String {
    val host = cookie.domain.trim().removePrefix(".").lowercase()
    if (host.isEmpty()) {
        val fallback = URI.create(fallbackUrl)
        require(fallback.rawUserInfo == null && portalCookieHost.matches(fallback.host.orEmpty().lowercase()))
        require(fallback.scheme == "https" || (!cookie.secure && fallback.scheme == "http"))
        return fallbackUrl
    }
    require(portalCookieHost.matches(host))
    val scheme = if (cookie.secure) "https" else "http"
    return "$scheme://$host${portalCookiePath(cookie)}"
}

internal fun formatPortalHostOnlyCookieHeader(cookie: SyncedWebCookie): String = buildString {
    require(portalCookieName.matches(cookie.name))
    require(cookie.value.none { it.isISOControl() || it == ';' })
    append(cookie.name)
    append('=')
    append(cookie.value)
    append("; Path=")
    append(portalCookiePath(cookie))
    if (cookie.secure) append("; Secure")
    if (cookie.httpOnly) append("; HttpOnly")
}
