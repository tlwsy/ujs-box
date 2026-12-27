package com.ujsbox.feature.quzhi

import io.ktor.http.URLDecodeException
import io.ktor.http.URLParserException
import io.ktor.http.Url

enum class QuzhiQrRoute { WATER, BATH }

object QuzhiQrParser {
    private val mac = Regex("(?i)(?:[0-9a-f]{12}|(?:[0-9a-f]{2}:){5}[0-9a-f]{2}|(?:[0-9a-f]{2}-){5}[0-9a-f]{2})")
    private val parameters = listOf("mac", "macAddress", "snCode", "sn", "deviceCode")
    private fun normalize(value: String): String? = value.takeIf(mac::matches)?.replace(":", "")?.replace("-", "")?.uppercase()

    // Unified scanner: classify by origin before considering any URL parameters.
    fun classify(raw: String): QuzhiQrRoute? {
        val value = raw.trim()
        if (value.length > 2048 || value.any { it.isISOControl() }) return null
        if (!value.startsWith("https://", true) && !value.startsWith("http://", true)) {
            if (Regex("(?i)(qzhq|趣智后勤|江苏大学洗浴)[:,，][^\\s]+").matches(value)) return QuzhiQrRoute.BATH
            if (value.length == 12 && value.all { it in '0'..'9' }) return null
            return extractMac(value)?.let { QuzhiQrRoute.WATER }
        }
        if (value.any { it.isWhitespace() || it == '\\' || it == '#' }) return null
        val authority = value.substringAfter("://").substringBefore('/').substringBefore('?')
        if (authority.length > 253 || !vendorHost.matches(authority)) return null
        val url = parseUrl(value) ?: return null
        val host = url.host.lowercase()
        val path = url.encodedPath.lowercase()
        return when {
            host.substringBefore('.').startsWith("qzhq") || path.split('/').any { it in setOf("qzhq", "bath", "shower", "combination") } -> QuzhiQrRoute.BATH
            parameters.sumOf { url.parameters.getAll(it)?.size ?: 0 } == 1 && extractMac(url) != null -> QuzhiQrRoute.WATER
            else -> null
        }
    }

    private val vendorHost = Regex(
        """(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)*china-qzxy\.cn""", RegexOption.IGNORE_CASE,
    )

    fun extractMac(raw: String): String? {
        val value = raw.trim()
        normalize(value)?.let { return it }
        if (value.startsWith("KLCXKJ-Water,", ignoreCase = true)) {
            val fields = value.split(',')
            return if (fields.size == 3 && fields[1].trim().equals("M", true)) normalize(fields[2].trim()) else null
        }
        if (!value.startsWith("https://", true) && !value.startsWith("http://", true)) return null
        return parseUrl(value)?.let(::extractMac)
    }

    private fun extractMac(url: Url) = parameters.firstNotNullOfOrNull { key -> url.parameters[key]?.let(::normalize) }

    private fun parseUrl(value: String): Url? = try {
        Url(value).also { it.parameters }
    } catch (_: URLParserException) { null }
    catch (_: URLDecodeException) { null }
    catch (_: IllegalArgumentException) { null }
}
