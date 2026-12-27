package com.ujsbox.feature.pangguai

import io.ktor.http.URLDecodeException
import io.ktor.http.URLParserException
import io.ktor.http.Url
import io.ktor.http.decodeURLPart
import io.ktor.http.encodeURLParameter

object PangguaiQrParser {
    private val sticker = Regex("[0-9]{4,32}")
    private val identifier = Regex("[0-9A-Za-z_-]{1,64}")
    private val parameters = listOf("goodsId", "goods_id", "deviceId", "equipmentId", "id")
    private val uuid = Regex("[0-9a-fA-F]{8}-(?:[0-9a-fA-F]{4}-){3}[0-9a-fA-F]{12}")
    private val vendorUrl = Regex(
        """https?://(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)*qiekj\.com/[^\s#\\]*""", RegexOption.IGNORE_CASE,
    )

    // Bare sticker numbers are meaningful only in the dedicated device flow.
    fun isUnifiedQr(raw: String): Boolean {
        val value = raw.trim()
        if (!value.startsWith("http://", true) && !value.startsWith("https://", true)) return false
        return scanKey(value) != null || extractGoodsId(value)?.let(::isDeviceId) == true
    }

    // /skip is not a goods ID. No network access or persistence of the scanned URL.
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

    // Only the two observed sticker shapes can leave the app, on an explicit scan.
    // The read-only vendor lookup only needs NQT, never the URL or extra fields.
    private val stickerLink = Regex(
        """https://h5\.qiekj\.com/skip\?(?:Company=[A-Za-z0-9_-]{1,32}&CommunicateType=[0-9]{1,4}&Ver=[0-9]{1,4}&)?NQT=${uuid.pattern}"""
    )

    internal fun stickerNumber(raw: String): String? =
        raw.trim().takeIf(stickerLink::matches)?.substringAfterLast("NQT=")

    internal fun isDeviceId(value: String): Boolean =
        identifier.matches(value) && value.lowercase() !in setOf("null", "false", "true", "undefined")

    internal fun alipayHandoff(raw: String, deviceName: String): PangguaiHandoff? {
        val link = raw.trim().takeIf(stickerLink::matches) ?: return null
        // Alipay's web container opens the vendor's public landing page, not a pay order.
        return PangguaiHandoff(deviceName, "alipays://platformapi/startapp?appId=20000067&url=${link.encodeURLParameter()}",
            scanKey = scanKey(link))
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
        } catch (_: URLDecodeException) { null }
        catch (_: IllegalArgumentException) { null }
    }

    private fun parseUrl(value: String): Url? {
        if (value.length > 2048 || value.substringAfter("://").substringBefore('/').length > 253 ||
            value.any { it.isWhitespace() || it.isISOControl() } || !vendorUrl.matches(value)) return null
        // Query decoding is lazy, so force it inside the parser's error boundary.
        return try { Url(value).also { it.parameters } }
        catch (_: URLParserException) { null }
        catch (_: URLDecodeException) { null }
        catch (_: IllegalArgumentException) { null }
    }
}
