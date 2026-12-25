package com.ujsbox.app.ui

import android.net.Uri
import android.webkit.CookieManager
import com.ujsbox.schoolauth.CampusSessionClient
import com.ujsbox.schoolauth.SyncedWebCookie
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

internal fun sanitizeLandingUrl(
    currentUrl: String,
    fallbackLoginUrl: String,
    campusSessionClient: CampusSessionClient,
): String = if (runCatching { campusSessionClient.resolveTargetUrl(currentUrl) }.isSuccess) {
    currentUrl
} else {
    fallbackLoginUrl
}

internal fun captureNativeCampusCookies(
    cookieManager: CookieManager,
    viaWebVpn: Boolean,
    loginUrl: String,
    currentUrl: String,
): List<SyncedWebCookie> {
    val result = linkedMapOf<Triple<String, String, String>, SyncedWebCookie>()

    fun collectFromUrl(
        targetUrl: String,
        domain: String,
        path: String,
        secure: Boolean,
        httpOnly: Boolean,
        skipExistingRootNames: Set<String> = emptySet(),
    ) {
        val raw = runCatching { cookieManager.getCookie(targetUrl) }.getOrNull().orEmpty()
        if (raw.isBlank()) return
        for (pair in raw.split(';')) {
            val eqIdx = pair.indexOf('=')
            if (eqIdx <= 0) continue
            val name = pair.substring(0, eqIdx).trim()
            val value = pair.substring(eqIdx + 1).trim()
            if (name.isEmpty() || value.isEmpty()) continue
            if (name in skipExistingRootNames && !name.equals("CASTGC", ignoreCase = true)) continue
            result[Triple(domain, path, name)] = SyncedWebCookie(
                name = name,
                value = value,
                domain = domain,
                path = path,
                secure = secure,
                httpOnly = httpOnly,
            )
        }
    }

    if (viaWebVpn) {
        collectFromUrl("https://webvpn.ujs.edu.cn/", "webvpn.ujs.edu.cn", "/", secure = true, httpOnly = true)
        collectFromUrl("https://webvpn.ujs.edu.cn/login", "webvpn.ujs.edu.cn", "/", secure = true, httpOnly = true)
        if (loginUrl.startsWith("https://webvpn.ujs.edu.cn/", ignoreCase = true)) {
            collectFromUrl(loginUrl, "webvpn.ujs.edu.cn", "/", secure = true, httpOnly = true)
        }
        val parsed = runCatching { Uri.parse(currentUrl) }.getOrNull()
        if (parsed?.host.equals("webvpn.ujs.edu.cn", ignoreCase = true)) {
            collectFromUrl(currentUrl, "webvpn.ujs.edu.cn", "/", secure = true, httpOnly = true)
        }
    } else {
        collectFromUrl("https://pass.ujs.edu.cn/", "pass.ujs.edu.cn", "/", secure = true, httpOnly = true)
        val rootNames = result.keys.filter { it.first == "pass.ujs.edu.cn" && it.second == "/" }.map { it.third }.toSet()
        collectFromUrl(
            targetUrl = "https://pass.ujs.edu.cn/cas/",
            domain = "pass.ujs.edu.cn",
            path = "/cas",
            secure = true,
            httpOnly = true,
            skipExistingRootNames = rootNames,
        )
        collectFromUrl(
            targetUrl = "https://pass.ujs.edu.cn/cas/login",
            domain = "pass.ujs.edu.cn",
            path = "/cas",
            secure = true,
            httpOnly = true,
            skipExistingRootNames = rootNames,
        )
        collectFromUrl(
            targetUrl = "http://ehall.ujs.edu.cn/",
            domain = "ehall.ujs.edu.cn",
            path = "/",
            secure = false,
            httpOnly = false,
        )
        val parsed = runCatching { Uri.parse(currentUrl) }.getOrNull()
        val host = parsed?.host?.lowercase().orEmpty()
        if ((host == "ujs.edu.cn" || host.endsWith(".ujs.edu.cn")) && host != "pass.ujs.edu.cn") {
            val isHttps = parsed?.scheme.equals("https", ignoreCase = true)
            collectFromUrl(currentUrl, host, "/", secure = isHttps, httpOnly = false)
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
