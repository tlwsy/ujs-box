package com.ujsbox.shared

import com.ujsbox.feature.academic.ShareDecodeResult
import com.ujsbox.feature.academic.SharedTimetable
import com.ujsbox.feature.academic.TimetableShareCodec
import com.ujsbox.feature.pangguai.PangguaiQrParser
import com.ujsbox.feature.quzhi.QuzhiQrParser
import com.ujsbox.feature.quzhi.QuzhiQrRoute
import io.ktor.http.URLParserException
import io.ktor.http.Url
import io.ktor.http.encodeURLParameter

fun interface ScanParser {
    fun parse(raw: String): ScanRoute?
}

enum class UnknownQrKind { HTTP_URL, TEXT }

sealed interface ScanRoute {
    data class Pangguai(val rawContent: String) : ScanRoute {
        override fun toString() = "Pangguai([redacted])"
    }

    data class QuzhiWater(val rawContent: String, val macAddress: String) : ScanRoute {
        override fun toString() = "QuzhiWater([redacted])"
    }

    data class QuzhiBath(val rawContent: String) : ScanRoute {
        override fun toString() = "QuzhiBath([redacted])"
    }

    data class TimetableShare(val rawContent: String, val timetable: SharedTimetable) : ScanRoute {
        override fun toString() = "TimetableShare([redacted])"
    }

    data class ExternalAppHandoff(
        val universalUrl: String,
        val appLaunchUris: List<String>,
        val androidPackage: String,
    ) : ScanRoute {
        override fun toString() = "ExternalAppHandoff([redacted])"
    }

    data class Unknown(
        val rawContent: String,
        val kind: UnknownQrKind,
        val safeUrl: String? = null,
    ) : ScanRoute {
        override fun toString() = "Unknown($kind, [redacted])"
    }
}

private const val MAX_SCAN_LENGTH = 16_384 // TimetableShareCodec's maximum input
private const val MAX_URL_LENGTH = 2048
private val scheme = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")

class ScanRouter(private val parsers: List<ScanParser>) {
    fun route(raw: String): ScanRoute {
        // Never act on a truncated code, even if the prefix alone would be valid.
        if (raw.length > MAX_SCAN_LENGTH) {
            return ScanRoute.Unknown(raw.take(MAX_SCAN_LENGTH).trim().dropLastWhile { it.isHighSurrogate() }, UnknownQrKind.TEXT)
        }
        val value = raw.trim()
        for (parser in parsers) parser.parse(value)?.let { return it }
        return if (httpUrl(value) != null) ScanRoute.Unknown(value, UnknownQrKind.HTTP_URL, value)
        else ScanRoute.Unknown(value, UnknownQrKind.TEXT)
    }
}

internal fun defaultScanRouter() = ScanRouter(listOf(
    ScanParser { raw ->
        // The paste decoder also accepts surrounding prose. A URI must not smuggle in a share token.
        if (!raw.startsWith(TimetableShareCodec.PREFIX) && scheme.containsMatchIn(raw)) return@ScanParser null
        (TimetableShareCodec.decode(raw) as? ShareDecodeResult.Success)?.let {
            ScanRoute.TimetableShare(raw, it.timetable)
        }
    },
    ScanParser { raw -> if (PangguaiQrParser.isUnifiedQr(raw)) ScanRoute.Pangguai(raw) else null },
    ScanParser { raw ->
        when (QuzhiQrParser.classify(raw)) {
            QuzhiQrRoute.WATER -> QuzhiQrParser.extractMac(raw)?.let { ScanRoute.QuzhiWater(raw, it) }
            QuzhiQrRoute.BATH -> ScanRoute.QuzhiBath(raw)
            null -> null
        }
    },
    ExternalBikeQrParser,
))

private object ExternalBikeQrParser : ScanParser {
    private val number = Regex("[0-9]{6,20}(?:_[0-9A-Za-z]{1,8})?")

    override fun parse(raw: String): ScanRoute? {
        if (raw.length > MAX_URL_LENGTH || '#' in raw || '?' !in raw) return null
        // Compare the literal authority and path before any platform URL normalization.
        val target = raw.substringAfter("://").substringBefore('?')
        val allowed = when (target.substringBefore('/').lowercase()) {
            "mobike.com", "www.mobike.com" -> target.substringAfter('/') == "download/app.html"
            "bike.meituan.com" -> target.substringAfter('/') in setOf(
                "mtbike/download/zh/index.html", "mtbike/lock_qrcode/zh/index.html",
            )
            else -> false
        }
        if (!allowed || httpUrl(raw) == null) return null
        // Count even valueless or percent-encoded aliases before accepting a single literal field.
        val field = raw.substringAfter('?').split('&').singleOrNull {
            val key = it.substringBefore('=')
            key == "b" || key == "%62"
        } ?: return null
        if (!field.startsWith("b=")) return null
        val b = field.substring(2).takeIf(number::matches) ?: return null
        val universal = "https://www.mobike.com/download/app.html?b=$b"
        return ScanRoute.ExternalAppHandoff(
            universal,
            listOf(
                "imeituan://www.meituan.com/bike/browser?noresult=1&_knbopeninapp=1&launchMode=1&url=${universal.encodeURLParameter()}",
                "imeituan://www.meituan.com/scanQRCode",
            ),
            "com.sankuai.meituan",
        )
    }
}

private val hostLabel = Regex("[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?")
private val invalidEscape = Regex("%(?![0-9A-Fa-f]{2})")

private fun httpUrl(value: String): Url? {
    if (value.length > MAX_URL_LENGTH || !(value.startsWith("https://", true) || value.startsWith("http://", true)) ||
        value.any { it.isWhitespace() || it.isISOControl() || it == '\\' } || invalidEscape.containsMatchIn(value)
    ) return null
    // Ktor may infer a host for relative paths. Require a literal authority without userinfo.
    val authority = value.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
    if (authority.isEmpty() || '@' in authority || authority.endsWith(':')) return null
    val url = try { Url(value) } catch (_: URLParserException) { return null }
        catch (_: IllegalArgumentException) { return null }
    val host = url.host
    if (host.isBlank() || url.user != null || url.password != null || url.port !in 1..65535) return null
    if (!authority.equals(host, true) && !authority.equals("$host:${url.port}", true)) return null
    if (host.startsWith('[') && host.endsWith(']')) {
        if (!validIpv6(host.substring(1, host.lastIndex))) return null
    } else {
        val name = host.removeSuffix(".")
        if (name.length > 253 || !name.split('.').all(hostLabel::matches)) return null
        if (name.all { it == '.' || it.isDigit() } && !validIpv4(name)) return null
    }
    return url
}

private fun validIpv4(host: String): Boolean {
    val parts = host.split('.')
    return parts.size == 4 && parts.all { it.length in 1..3 && it.toIntOrNull() in 0..255 }
}

private fun validIpv6(host: String): Boolean {
    val parts = host.split("::")
    if (parts.size > 2) return false
    val fields = parts.filter { it.isNotEmpty() }.flatMap { it.split(':') }
    val ipv4 = '.' in host
    if (ipv4 && !validIpv4(host.substringAfterLast(':'))) return false
    val size = fields.size + if (ipv4) 1 else 0
    if (parts.size == 1 && size != 8 || parts.size == 2 && size >= 8) return false
    return fields.dropLast(if (ipv4) 1 else 0).all { part ->
        part.length in 1..4 && part.all { it.digitToIntOrNull(16) != null }
    }
}
