package com.ujsbox.feature.quzhi

import io.ktor.http.Url

enum class QuzhiQrRoute { WATER, BATH }

object QuzhiQrParser {
    private val mac = Regex("(?i)(?:[0-9a-f]{12}|(?:[0-9a-f]{2}:){5}[0-9a-f]{2}|(?:[0-9a-f]{2}-){5}[0-9a-f]{2})")
    private val parameters = listOf("mac", "macAddress", "snCode", "sn", "deviceCode")
    private fun normalize(value: String): String? = value.takeIf(mac::matches)?.replace(":", "")?.replace("-", "")?.uppercase()

    // Unified scanner: classify by origin before considering any URL parameters.
    fun classify(raw: String): QuzhiQrRoute? {
        val value = raw.trim()
        if (!value.startsWith("https://", true) && !value.startsWith("http://", true)) {
            if (Regex("(?i)(qzhq|趣智后勤|江苏大学洗浴)[:,，][^\\s]+").matches(value)) return QuzhiQrRoute.BATH
            return extractMac(value)?.let { QuzhiQrRoute.WATER }
        }
        val url = try { Url(value) } catch (_: IllegalArgumentException) { return null }
        val host = url.host.lowercase()
        if (host != "china-qzxy.cn" && !host.endsWith(".china-qzxy.cn")) return null
        val path = url.encodedPath.lowercase()
        return when {
            host.substringBefore('.').startsWith("qzhq") || path.split('/').any { it in setOf("qzhq", "bath", "shower", "combination") } -> QuzhiQrRoute.BATH
            host == "v3-api.china-qzxy.cn" || extractMac(value) != null -> QuzhiQrRoute.WATER
            else -> null
        }
    }

    fun extractMac(raw: String): String? {
        val value = raw.trim()
        normalize(value)?.let { return it }
        if (value.startsWith("KLCXKJ-Water,", ignoreCase = true)) {
            val fields = value.split(',')
            return if (fields.size == 3 && fields[1].trim().equals("M", true)) normalize(fields[2].trim()) else null
        }
        if (!value.startsWith("https://", true) && !value.startsWith("http://", true)) return null
        return try {
            val url = Url(value)
            parameters.firstNotNullOfOrNull { key -> url.parameters[key]?.let(::normalize) }
        } catch (_: IllegalArgumentException) { null }
    }
}
