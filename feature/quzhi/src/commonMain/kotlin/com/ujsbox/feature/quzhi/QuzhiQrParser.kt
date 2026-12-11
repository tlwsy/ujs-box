package com.ujsbox.feature.quzhi

import io.ktor.http.Url

object QuzhiQrParser {
    private val mac = Regex("(?i)(?:[0-9a-f]{12}|(?:[0-9a-f]{2}:){5}[0-9a-f]{2}|(?:[0-9a-f]{2}-){5}[0-9a-f]{2})")
    private val parameters = listOf("mac", "macAddress", "snCode", "sn", "deviceCode")
    private fun normalize(value: String): String? = value.takeIf(mac::matches)?.replace(":", "")?.replace("-", "")?.uppercase()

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
