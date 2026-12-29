package com.ujsbox.app.ui

import android.webkit.CookieManager
import com.ujsbox.schoolauth.CampusSessionClient
import com.ujsbox.schoolauth.SyncedWebCookie
import java.net.URI
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

internal const val WEBVPN_GATEWAY_ROOT_URL = "https://webvpn.ujs.edu.cn/"
internal const val WEBVPN_TICKET_COOKIE_NAME = "wengine_vpn_ticketwebvpn_ujs_edu_cn"

private val webVpnRewrittenCasPathRegex = Regex(
    """^https://webvpn\.ujs\.edu\.cn(/https/[0-9a-f]+/cas)(?:[;/].*)?$""",
    RegexOption.IGNORE_CASE,
)
private val webVpnCasDirPathRegex = Regex(
    """^/https/[0-9a-f]+/cas$""",
    RegexOption.IGNORE_CASE,
)
private val allowedStaticSubresourceDests = setOf("script", "style", "image", "font")
private val webVpnStaticAssetRegex = Regex(
    """^https://webvpn\.ujs\.edu\.cn/wengine-vpn/(?:[^\s?#]+)\.(?:js|css|png|jpe?g|gif|svg|webp|ico|woff2?|ttf|eot|otf)(?:\?[^\s#]*)?$""",
    RegexOption.IGNORE_CASE,
)
private val webVpnCookieBridgeRegex = Regex(
    """^https://webvpn\.ujs\.edu\.cn/wengine-vpn/cookie\?[^\s#]+$""",
    RegexOption.IGNORE_CASE,
)
private val campusHostParamRegex = Regex(
    """^(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+ujs\.edu\.cn$""",
    RegexOption.IGNORE_CASE,
)

internal class CampusAuthWebSubmitGate {
    var closed: Boolean = false
        private set
    var cancelled: Boolean = false
        private set
    var submitBlocked: Boolean = false
        private set

    fun blockSubmission() {
        submitBlocked = true
    }

    fun tryCloseForCancel(): Boolean {
        if (closed) return false
        closed = true
        cancelled = true
        submitBlocked = true
        return true
    }

    fun closeForCancel() {
        closed = true
        cancelled = true
        submitBlocked = true
    }

    fun tryBeginSubmit(): Boolean {
        if (closed || submitBlocked) return false
        closed = true
        submitBlocked = true
        return true
    }
}

internal fun hasUnsafeStaticGatewayPath(encodedPath: String): Boolean {
    if (encodedPath.contains("%2f", ignoreCase = true) ||
        encodedPath.contains("%5c", ignoreCase = true) ||
        encodedPath.contains('\\')
    ) {
        return true
    }
    return encodedPath.split('/').any { segment ->
        segment.replace("%2e", ".", ignoreCase = true) in setOf(".", "..")
    }
}

internal fun sanitizeLandingUrl(
    currentUrl: String,
    fallbackLoginUrl: String,
    viaWebVpn: Boolean,
    campusSessionClient: CampusSessionClient,
): String = if (campusSessionClient.isAllowedWebLoginUrl(currentUrl, viaWebVpn)) {
    currentUrl
} else {
    fallbackLoginUrl
}

private val cookieBridgeMethods = mapOf("get" to "GET", "set" to "POST")
private val allowedBridgeSchemes = setOf("http", "https")

private fun isAllowedWebVpnCookieBridge(
    url: String,
    method: String?,
    dest: String?,
): Boolean {
    if ((dest != null && dest != "empty") || !webVpnCookieBridgeRegex.matches(url)) return false
    val entries = url.substringAfter('?', "")
        .split('&')
        .mapNotNull { pair ->
            val eq = pair.indexOf('=')
            if (eq > 0) pair.substring(0, eq).lowercase() to pair.substring(eq + 1) else null
        }
    val params = entries.toMap()
    val expectedHttpMethod = cookieBridgeMethods[params["method"]?.lowercase()]
    val host = params["host"]?.lowercase().orEmpty()
    val scheme = params["scheme"]?.lowercase()
    return params.size == entries.size &&
        expectedHttpMethod != null &&
        method.equals(expectedHttpMethod, ignoreCase = true) &&
        campusHostParamRegex.matches(host) &&
        (scheme == null || scheme in allowedBridgeSchemes)
}

internal fun isAllowedWebVpnGatewaySubresource(
    url: String,
    method: String?,
    isForMainFrame: Boolean,
    secFetchDest: String?,
    viaWebVpn: Boolean,
): Boolean {
    val subresourceOnVpn = !isForMainFrame && viaWebVpn
    val encodedPath = url.substringBefore('?').removePrefix("https://webvpn.ujs.edu.cn")
    val safeUrl = url.none { it.isWhitespace() || it.isISOControl() } && !hasUnsafeStaticGatewayPath(encodedPath)
    if (!subresourceOnVpn || !safeUrl) return false
    val dest = secFetchDest?.lowercase()
    val allowedStatic = method.equals("GET", ignoreCase = true) &&
        (dest == null || dest in allowedStaticSubresourceDests) &&
        webVpnStaticAssetRegex.matches(url)
    return allowedStatic || isAllowedWebVpnCookieBridge(url, method, dest)
}

internal fun shouldBlockCampusWebLoginRequest(
    url: String,
    method: String?,
    isForMainFrame: Boolean,
    secFetchDest: String?,
    viaWebVpn: Boolean,
    campusSessionClient: CampusSessionClient,
): Boolean {
    if (campusSessionClient.isAllowedWebLoginUrl(url, viaWebVpn)) {
        return false
    }
    if (isAllowedWebVpnGatewaySubresource(
            url = url,
            method = method,
            isForMainFrame = isForMainFrame,
            secFetchDest = secFetchDest,
            viaWebVpn = viaWebVpn,
        )
    ) {
        return false
    }
    return true
}

private val webVpnGatewayLandingUrls = setOf(
    WEBVPN_GATEWAY_ROOT_URL,
    "https://webvpn.ujs.edu.cn/m/portal",
    "https://webvpn.ujs.edu.cn/m/portal/",
    "https://webvpn.ujs.edu.cn/portal",
    "https://webvpn.ujs.edu.cn/portal/",
    "https://webvpn.ujs.edu.cn/wengine-vpn-token-login",
)

internal fun shouldAutoSubmitWebLogin(
    landedUrl: String,
    viaWebVpn: Boolean,
    cookies: List<SyncedWebCookie>,
    campusSessionClient: CampusSessionClient,
): Boolean {
    if (!campusSessionClient.isAllowedWebLoginUrl(landedUrl, viaWebVpn)) return false
    return if (viaWebVpn) {
        landedUrl.substringBefore('#').substringBefore('?') in webVpnGatewayLandingUrls &&
            cookies.any {
                it.domain == "webvpn.ujs.edu.cn" &&
                    it.path == "/" &&
                    it.name == WEBVPN_TICKET_COOKIE_NAME &&
                    it.value.isNotBlank()
            }
    } else {
        !landedUrl.contains("/cas/login", ignoreCase = true) &&
            cookies.any { it.name.equals("CASTGC", ignoreCase = true) && it.value.isNotBlank() }
    }
}

internal fun extractValidatedWebVpnCasPath(
    url: String,
    campusSessionClient: CampusSessionClient,
): String? {
    if (!campusSessionClient.isAllowedWebLoginUrl(url, viaWebVpn = true)) return null
    val withoutQueryOrFragment = url.substringBefore('#').substringBefore('?')
    return webVpnRewrittenCasPathRegex.matchEntire(withoutQueryOrFragment)?.groupValues?.get(1)
}

internal fun captureNativeCampusCookies(
    cookieManager: CookieManager,
    viaWebVpn: Boolean,
    loginUrl: String,
    currentUrl: String,
    validatedWebVpnCasPaths: Set<String> = emptySet(),
): List<SyncedWebCookie> = captureNativeCampusCookiesFromReader(
    viaWebVpn = viaWebVpn,
    currentUrl = currentUrl,
    validatedWebVpnCasPaths = validatedWebVpnCasPaths,
    cookieReader = { targetUrl -> runCatching { cookieManager.getCookie(targetUrl) }.getOrNull() },
)

internal fun captureNativeCampusCookiesFromReader(
    viaWebVpn: Boolean,
    currentUrl: String,
    validatedWebVpnCasPaths: Set<String> = emptySet(),
    cookieReader: (String) -> String?,
): List<SyncedWebCookie> {
    val result = linkedMapOf<Triple<String, String, String>, SyncedWebCookie>()

    fun collectFromUrl(
        targetUrl: String,
        domain: String,
        path: String,
        secure: Boolean,
        httpOnly: Boolean,
        skipExistingNames: Set<String> = emptySet(),
        allowCastgcOverride: Boolean = false,
    ): Set<String> {
        val raw = cookieReader(targetUrl).orEmpty()
        if (raw.isBlank()) return emptySet()
        val collectedNames = linkedSetOf<String>()
        for (pair in raw.split(';')) {
            val eqIdx = pair.indexOf('=')
            if (eqIdx <= 0) continue
            val name = pair.substring(0, eqIdx).trim()
            val value = pair.substring(eqIdx + 1).trim()
            if (name.isEmpty() || value.isEmpty()) continue
            if (name in skipExistingNames && !(allowCastgcOverride && name.equals("CASTGC", ignoreCase = true))) {
                continue
            }
            result[Triple(domain, path, name)] = SyncedWebCookie(
                name = name,
                value = value,
                domain = domain,
                path = path,
                secure = secure,
                httpOnly = httpOnly,
            )
            collectedNames += name
        }
        return collectedNames
    }

    if (viaWebVpn) {
        val rootNames = collectFromUrl(
            targetUrl = WEBVPN_GATEWAY_ROOT_URL,
            domain = "webvpn.ujs.edu.cn",
            path = "/",
            secure = true,
            httpOnly = true,
        )
        for (casPath in validatedWebVpnCasPaths) {
            if (!webVpnCasDirPathRegex.matches(casPath)) continue
            val casDirNames = collectFromUrl(
                targetUrl = "https://webvpn.ujs.edu.cn$casPath/",
                domain = "webvpn.ujs.edu.cn",
                path = casPath,
                secure = true,
                httpOnly = true,
                skipExistingNames = rootNames,
                allowCastgcOverride = true,
            )
            collectFromUrl(
                targetUrl = "https://webvpn.ujs.edu.cn$casPath/login",
                domain = "webvpn.ujs.edu.cn",
                path = "$casPath/login",
                secure = true,
                httpOnly = true,
                skipExistingNames = rootNames + casDirNames,
                allowCastgcOverride = false,
            )
        }
    } else {
        val rootNames = collectFromUrl(
            targetUrl = "https://pass.ujs.edu.cn/",
            domain = "pass.ujs.edu.cn",
            path = "/",
            secure = true,
            httpOnly = true,
        )
        val casDirNames = collectFromUrl(
            targetUrl = "https://pass.ujs.edu.cn/cas/",
            domain = "pass.ujs.edu.cn",
            path = "/cas",
            secure = true,
            httpOnly = true,
            skipExistingNames = rootNames,
            allowCastgcOverride = true,
        )
        collectFromUrl(
            targetUrl = "https://pass.ujs.edu.cn/cas/login",
            domain = "pass.ujs.edu.cn",
            path = "/cas/login",
            secure = true,
            httpOnly = true,
            skipExistingNames = rootNames + casDirNames,
            allowCastgcOverride = false,
        )
        collectFromUrl(
            targetUrl = "http://ehall.ujs.edu.cn/",
            domain = "ehall.ujs.edu.cn",
            path = "/",
            secure = false,
            httpOnly = false,
        )
        val parsed = runCatching { URI(currentUrl) }.getOrNull()
        val host = parsed?.host?.lowercase().orEmpty()
        if ((host == "ujs.edu.cn" || host.endsWith(".ujs.edu.cn")) &&
            host != "pass.ujs.edu.cn" &&
            host != "webvpn.ujs.edu.cn"
        ) {
            val isHttps = parsed?.scheme.equals("https", ignoreCase = true)
            val scheme = if (isHttps) "https" else "http"
            val hostRootNames = collectFromUrl(
                targetUrl = "$scheme://$host/",
                domain = host,
                path = "/",
                secure = isHttps,
                httpOnly = false,
            )
            val specificPath = parsed?.rawPath
                ?.substringBefore(';')
                ?.takeIf { it.startsWith("/") && it != "/" }
            if (specificPath != null) {
                collectFromUrl(
                    targetUrl = "$scheme://$host$specificPath",
                    domain = host,
                    path = specificPath,
                    secure = isHttps,
                    httpOnly = false,
                    skipExistingNames = hostRootNames,
                )
            }
        }
    }

    return result.values.toList()
}

internal suspend fun removeAllWebCookiesSuspending(manager: CookieManager) {
    suspendCancellableCoroutine { continuation ->
        manager.removeAllCookies {
            if (continuation.isActive) continuation.resume(Unit)
        }
    }
}
