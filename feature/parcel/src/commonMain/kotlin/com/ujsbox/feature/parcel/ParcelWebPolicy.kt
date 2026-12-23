package com.ujsbox.feature.parcel

enum class ParcelNavigationDecision { ALLOW_CONTENT, ALLOW_AUTH_OR_CHALLENGE, BLOCK_EXTERNAL }

object ParcelWebPolicy {
    const val TAOBAO_IDENTITY_URL = "https://pages-fast.m.taobao.com/wow/z/uniapp/1011717/last-mile-fe/end-collect-platform/identity-code"
    const val TAOBAO_PARCELS_URL = "https://pages-fast.m.taobao.com/wow/z/uniapp/1100333/last-mile-fe/m-end-school-tab/home"
    const val TAOBAO_ADD_PACKAGE_URL = "https://pages-fast.m.taobao.com/wow/z/uniapp/1011717/last-mile-fe/end-collect-platform/school-search-ssr?from=XY&openFrom=emptyPackage"
    const val CAINIAO_IDENTITY_URL = "https://page.cainiao.com/cn-app-web/identity-code/index.html#/"

    private val roots = listOf("taobao.com", "tmall.com", "alipay.com", "cainiao.com", "alibaba.com")
    private val taobaoPages = setOf("pages-fast.m.taobao.com", "pages.m.taobao.com")
    private val label = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")
    private val authHosts = listOf("login.", "passport.", "aq.", "sec.")
    private val authPaths = listOf("login", "punish", "verify", "baxia")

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
}
