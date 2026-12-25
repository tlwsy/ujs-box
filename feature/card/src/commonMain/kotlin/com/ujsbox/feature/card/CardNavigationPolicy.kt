package com.ujsbox.feature.card

import com.ujsbox.schoolauth.WrdWebVpnUrlRewriter
import io.ktor.http.*

internal const val YKT = "https://ykt.ujs.edu.cn"
internal const val GATEWAY = "webvpn.ujs.edu.cn"
internal const val LOGIN = "$YKT/berserker-auth/cas/login/wisedu?targetUrl=https%3A%2F%2Fykt.ujs.edu.cn%2Fplat%2F%3Fname%3DloginTransit"
internal val authHosts = setOf("ykt.ujs.edu.cn", "pass.ujs.edu.cn", GATEWAY)
internal val webHosts = authHosts + setOf("ecardpay.ujs.edu.cn", "wx.tenpay.com")
internal val orderPattern = Regex("[a-zA-Z0-9_-]{1,200}")

object CardNavigationPolicy {
    private val rewriter = WrdWebVpnUrlRewriter()
    private val authority = Regex("""https://([a-z0-9.-]+)(?::443)?(?:[/?#].*)?""", RegexOption.IGNORE_CASE)
    private val malformed = Regex("""%(?![0-9a-fA-F]{2})|%0[ad]|%00|%5c""", RegexOption.IGNORE_CASE)
    private fun clean(value: String) = value.length in 1..32768 && !malformed.containsMatchIn(value) &&
        value.none { it.isWhitespace() || it.isISOControl() || it == '\\' }

    internal fun upstream(value: String): Url? = try {
        validated(value)
    } catch (_: IllegalArgumentException) { null }

    private fun validated(value: String): Url? {
        if (!clean(value)) return null
        val host = authority.matchEntire(value)?.groupValues?.get(1)?.lowercase() ?: return null
        if (host !in webHosts) return null
        val original = if (host == GATEWAY) rewriter.restore(value) ?: return null else value
        val target = authority.matchEntire(original)?.groupValues?.get(1)?.lowercase() ?: return null
        if (target !in webHosts || target == GATEWAY) return null
        val url = Url(original)
        if (url.host.lowercase() != target || url.port != 443 || url.user != null || url.password != null) return null
        val path = original.substringAfter("://").substringBefore('?').substringBefore('#').substringAfter('/', "")
        if (path.contains("%2f", true) || path.contains("%25", true) ||
            path.split('/').any { it.replace("%2e", ".", true) in setOf(".", "..") }) return null
        if (target == "wx.tenpay.com" && url.encodedPath != "/cgi-bin/mmpayweb-bin/checkmweb") return null
        return url
    }

    fun isAllowedWebUrl(url: String) = upstream(url) != null
    fun isAllowedAuthUrl(url: String) = upstream(url)?.host in authHosts
    fun isCardOrigin(url: String) = upstream(url)?.host == "ykt.ujs.edu.cn"
    fun isAllowedWechatPayUrl(url: String): Boolean {
        if (!clean(url) || !url.startsWith("weixin://wap/pay?") || '#' in url) return false
        return try {
            val ids = url.substringAfter('?').split('&').mapNotNull { part ->
                val key = part.substringBefore('=').decodeURLQueryComponent()
                when {
                    key == "prepayid" || key == "prepay_id" -> part.substringAfter('=', "").decodeURLQueryComponent()
                    '=' !in part && key.startsWith("prepayid=") -> key.substringAfter('=')
                    else -> null
                }
            }
            ids.singleOrNull()?.matches(Regex("[a-zA-Z0-9_-]{1,256}")) == true
        } catch (_: IllegalArgumentException) { false }
    }
    fun extractCheckoutOrderId(url: String): String? {
        val target = upstream(url) ?: return null
        if (target.host != "ykt.ujs.edu.cn" || '#' in url) return null
        val chargeApp = when (target.encodedPath) {
            "/payment/", "/payment/index" -> false
            "/charge-app", "/charge-app/" -> true
            else -> return null
        }
        // Count bare keys too. Ktor's parameter values collapse "orderid=a&orderid" to a single value.
        var orderId: String? = null
        var resultPage = false
        try {
            for (field in url.substringAfter('?', "").splitToSequence('&')) {
                val key = field.substringBefore('=').decodeURLQueryComponent()
                when {
                    key.equals("orderid", ignoreCase = true) -> {
                        if (key != "orderid" || orderId != null) return null
                        orderId = field.substringAfter('=', "").decodeURLQueryComponent().takeIf(orderPattern::matches)
                            ?: return null
                    }
                    chargeApp && key.equals("name", ignoreCase = true) -> {
                        if (key != "name" || resultPage || field.substringAfter('=', "").decodeURLQueryComponent() != "payResult") return null
                        resultPage = true
                    }
                }
            }
        } catch (_: IllegalArgumentException) { return null }
        return if (chargeApp && !resultPage) null else orderId
    }
}
