package com.ujsbox.feature.parcel

enum class ParcelNavigationDecision { ALLOW_CONTENT, ALLOW_AUTH_OR_CHALLENGE, BLOCK_EXTERNAL }

enum class ParcelBlockedKind { EXTERNAL_APP_SCHEME, NON_HTTPS_WEB, DISALLOWED_HOST, INVALID_URL }

data class ParcelBlockedSummary(
    val kind: ParcelBlockedKind,
    val label: String,
)

object ParcelWebPolicy {
    const val TAOBAO_IDENTITY_URL = "https://pages-fast.m.taobao.com/wow/z/uniapp/1011717/last-mile-fe/end-collect-platform/identity-code"
    const val TAOBAO_LOGIN_URL = "https://login.m.taobao.com/login.htm?hideCallApp=1&redirectURL=https%3A%2F%2Fpages-fast.m.taobao.com%2Fwow%2Fz%2Funiapp%2F1011717%2Flast-mile-fe%2Fend-collect-platform%2Fidentity-code"
    const val TAOBAO_PARCELS_URL = "https://pages-fast.m.taobao.com/wow/z/uniapp/1100333/last-mile-fe/m-end-school-tab/home"
    const val TAOBAO_ADD_PACKAGE_URL = "https://pages-fast.m.taobao.com/wow/z/uniapp/1011717/last-mile-fe/end-collect-platform/school-search-ssr?from=XY&openFrom=emptyPackage"
    const val CAINIAO_IDENTITY_URL = "https://page.cainiao.com/cn-app-web/identity-code/index.html#/"

    private val roots = listOf(
        "taobao.com",
        "tmall.com",
        "tmall.hk",
        "alipay.com",
        "cainiao.com",
        "alibaba.com",
        "aliyun.com",
        "alicdn.com",
        "aliapp.org",
        "alipayobjects.com",
        "fliggy.com",
        "alitrip.com",
        "1688.com",
        "etao.com",
    )
    private val taobaoPages = setOf("pages-fast.m.taobao.com", "pages.m.taobao.com")
    private val label = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")
    private val schemePattern = Regex("^[a-zA-Z][a-zA-Z0-9+.-]{0,31}$")
    private val authHosts = listOf("login.", "passport.", "pass.", "aq.", "sec.")
    private val authPaths = listOf("login", "punish", "verify", "baxia")

    // Guest responses can set a transient `cookie2` with Max-Age=-1. Require genuine user session markers.
    private val authenticatedCookieNames = setOf(
        "unb", "sgcookie", "csg", "_nk_", "tracknick", "lgc", "munb",
        "uc1", "uc3", "uc4", "dnk", "lid", "_l_g_", "existshop",
    )

    private class Page(val host: String, val path: String) {
        val auth get() = authHosts.any(host::startsWith) || authPaths.any { path.contains(it, ignoreCase = true) }
    }

    // Reject ambiguous authorities before case folding. Never decode or treat a redirect parameter as the host.
    private fun parse(raw: String): Page? {
        if (raw.length !in 9..8192 || !raw.startsWith("https://", ignoreCase = true)) return null
        if (raw.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
        val location = raw.substring(8).substringBefore('?').substringBefore('#')
        val authority = location.substringBefore('/')
        if (authority.any { it.code > 127 }) return null
        val host = authority.removeSuffix(":443").lowercase()
        if (host.length > 253 || roots.none { host == it || host.endsWith(".$it") }) return null
        if (!host.split('.').all(label::matches)) return null
        return Page(host, location.drop(authority.length))
    }

    fun isAllowedNavigationUrl(raw: String): Boolean = parse(raw) != null
    fun isAuthOrChallengeUrl(raw: String): Boolean = parse(raw)?.auth == true

    fun hasAuthenticatedTaobaoCookie(cookieNames: Collection<String>): Boolean =
        cookieNames.any { it.trim().lowercase() in authenticatedCookieNames }

    private fun matches(raw: String, hosts: Set<String>, entry: String): Boolean {
        val page = parse(raw) ?: return false
        return page.host in hosts && page.path == parse(entry)?.path
    }

    fun isTaobaoIdentityEntry(raw: String): Boolean = matches(raw, taobaoPages, TAOBAO_IDENTITY_URL)
    fun isTaobaoParcelsEntry(raw: String): Boolean = matches(raw, taobaoPages, TAOBAO_PARCELS_URL)
    fun isCainiaoIdentityEntry(raw: String): Boolean = matches(raw, setOf("page.cainiao.com"), CAINIAO_IDENTITY_URL)

    fun classifyNavigation(raw: String): ParcelNavigationDecision {
        val page = parse(raw) ?: return ParcelNavigationDecision.BLOCK_EXTERNAL
        return if (page.auth) ParcelNavigationDecision.ALLOW_AUTH_OR_CHALLENGE else ParcelNavigationDecision.ALLOW_CONTENT
    }

    /**
     * Upgrades an `http://` URL to `https://` ONLY when the resulting HTTPS URL passes the strict
     * official allowlist. Never weakens [isAllowedNavigationUrl] for raw `http://` inputs.
     */
    fun upgradeAllowedHttpUrl(raw: String): String? {
        if (!raw.startsWith("http://", ignoreCase = true)) return null
        val upgraded = "https://" + raw.substring(7)
        return upgraded.takeIf(::isAllowedNavigationUrl)
    }

    /**
     * Returns a sanitized, non-sensitive summary (scheme or hostname only; never path, query,
     * fragment, or credentials) explaining why a navigation target was blocked.
     */
    fun describeBlockedTarget(raw: String): ParcelBlockedSummary {
        val trimmed = raw.trim()
        val colon = trimmed.indexOf(':')
        if (colon <= 0) {
            return ParcelBlockedSummary(ParcelBlockedKind.INVALID_URL, "无效地址")
        }
        val scheme = trimmed.substring(0, colon).lowercase()
        if (!schemePattern.matches(scheme)) {
            return ParcelBlockedSummary(ParcelBlockedKind.INVALID_URL, "无效协议")
        }
        if (scheme == "http") {
            val host = extractSanitizedHost(trimmed.substring(colon + 1))
            return ParcelBlockedSummary(ParcelBlockedKind.NON_HTTPS_WEB, host ?: "http")
        }
        if (scheme == "https") {
            val host = extractSanitizedHost(trimmed.substring(colon + 1))
            return if (host != null) {
                ParcelBlockedSummary(ParcelBlockedKind.DISALLOWED_HOST, host)
            } else {
                ParcelBlockedSummary(ParcelBlockedKind.INVALID_URL, "异常链接")
            }
        }
        return ParcelBlockedSummary(ParcelBlockedKind.EXTERNAL_APP_SCHEME, "$scheme://")
    }

    fun formatBlockedNotice(raw: String): String {
        val summary = describeBlockedTarget(raw)
        return when (summary.kind) {
            ParcelBlockedKind.EXTERNAL_APP_SCHEME ->
                "已拦截外部 App 唤起（${summary.label}）。应用内不会跳转淘宝/支付宝客户端，请直接在本页使用「短信验证码登录」或「账号密码登录」"
            ParcelBlockedKind.DISALLOWED_HOST ->
                "已拦截非淘宝官方域名跳转（${summary.label}），请使用本页「短信验证码登录」或「账号密码登录」"
            ParcelBlockedKind.NON_HTTPS_WEB ->
                "已拦截非加密页面跳转（${summary.label}），请使用本页账号登录"
            ParcelBlockedKind.INVALID_URL ->
                "已拦截异常跳转链接，请使用本页「短信验证码登录」或「账号密码登录」"
        }
    }

    private fun extractSanitizedHost(afterColon: String): String? {
        if (!afterColon.startsWith("//")) return null
        val authority = afterColon.substring(2)
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
            .substringAfterLast('@')
        val host = authority.substringBefore(':').lowercase()
        if (host.isEmpty() || host.length > 253) return null
        return if (host.split('.').all(label::matches)) host else null
    }
}
