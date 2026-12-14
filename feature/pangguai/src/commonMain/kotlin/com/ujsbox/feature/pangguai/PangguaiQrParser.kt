package com.ujsbox.feature.pangguai

import io.ktor.http.Url
import io.ktor.http.decodeURLPart

object PangguaiQrParser {
    private val sticker = Regex("[0-9]{4,32}")
    private val identifier = Regex("[0-9A-Za-z_-]{1,64}")
    private val parameters = listOf("goodsId", "goods_id", "deviceId", "equipmentId", "id")
    private val uuid = Regex("[0-9a-fA-F]{8}-(?:[0-9a-fA-F]{4}-){3}[0-9a-fA-F]{12}")
    private val vendorUrl = Regex("https?://(?:[a-z0-9-]+\\.)*qiekj\\.com/[^\\s#\\\\]*", RegexOption.IGNORE_CASE)

    // /skip is a mini-program entry, not a goods ID. Never visit the QR URL or store its payload.
    internal fun scanKey(raw: String): String? {
        val value = raw.trim()
        if (!value.startsWith("https://h5.qiekj.com/skip?", ignoreCase = true)) return null
        val url = parseUrl(value) ?: return null
        if (url.encodedPath != "/skip" || parameters.any { it in url.parameters }) return null
        return fingerprint(url.parameters.getAll("NQT")?.singleOrNull())
    }

    internal fun fingerprint(nqt: String?): String? = nqt?.takeIf(uuid::matches)?.let {
        "scan:" + sha256("pangguai-device:${it.lowercase()}").take(32)
    }

    fun extractGoodsId(raw: String): String? {
        val value = raw.trim()
        if (sticker.matches(value)) return value
        val url = parseUrl(value) ?: return null
        if ("NQT" in url.parameters || url.encodedPath == "/skip") return null
        val ids = parameters.flatMap { url.parameters.getAll(it).orEmpty() }
        if (ids.isNotEmpty()) return ids.singleOrNull()?.takeIf(identifier::matches)
        return try {
            url.encodedPath.split('/').zipWithNext().firstNotNullOfOrNull { (kind, id) ->
                if (kind == "goods" || kind == "device") id.decodeURLPart().takeIf(identifier::matches) else null
            }
        } catch (_: IllegalArgumentException) { null }
    }

    private fun parseUrl(value: String): Url? {
        if (value.length > 2048 || !vendorUrl.matches(value)) return null
        return try { Url(value) } catch (_: IllegalArgumentException) { null }
    }
}
