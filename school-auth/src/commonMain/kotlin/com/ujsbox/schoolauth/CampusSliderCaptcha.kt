package com.ujsbox.schoolauth

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.math.roundToInt
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/** A decoded, non-premultiplied ARGB image used by the local slider matcher. */
internal data class CampusSliderImage(val width: Int, val height: Int, val pixels: IntArray) {
    init {
        require(width > 0 && height > 0 && width <= 2_048 && height <= 2_048 &&
            pixels.size == width * height)
    }

    fun pixel(x: Int, y: Int) = pixels[y * width + x]
}

internal expect fun decodeCampusSliderImage(bytes: ByteArray): CampusSliderImage?

internal class SliderChallenge(val background: ByteArray, val piece: ByteArray) {
    override fun toString() = "[REDACTED]"
}
internal class SliderVerification(val code: Int, val sign: String?) {
    override fun toString() = "[REDACTED]"
}

internal fun interface CampusSliderChallengeSolver {
    suspend fun solve(page: CampusResponse, ignoreVpnConflict: Boolean): String?
}

/**
 * Solves the school's longbow.slidercaptcha protocol inside the existing isolated CAS session.
 * Images never leave the device. A failed match only falls back to the existing manual web login;
 * the password is not posted until the server has issued a slider signature.
 */
internal class CampusSliderCaptchaSolver(
    private val http: CampusHttpExecutor,
    private val decoder: (ByteArray) -> CampusSliderImage? = ::decodeCampusSliderImage,
) : CampusSliderChallengeSolver {
    override suspend fun solve(page: CampusResponse, ignoreVpnConflict: Boolean): String? {
        // A wrong offset does not submit credentials. Refresh only once to avoid hammering CAS.
        val first = verifyChallenge(page, ignoreVpnConflict) ?: return null
        return first.validSign() ?: verifyChallenge(page, ignoreVpnConflict)?.validSign()
    }

    private fun SliderVerification.validSign() = sign?.takeIf { code == 0 && it.isNotBlank() }

    private suspend fun verifyChallenge(page: CampusResponse, ignoreVpnConflict: Boolean): SliderVerification? {
        val response = http.sliderChallenge(page, ignoreVpnConflict)
        val offset = response.takeIf { it.statusCode in 200..299 }
            ?.let { CampusSliderResponses.parseChallenge(it.body) }
            ?.let { match(it) } ?: return null
        val verification = http.verifySlider(page, offset, ignoreVpnConflict)
        return if (verification.statusCode in 200..299) CampusSliderResponses.parseVerification(verification.body) else null
    }

    private fun match(challenge: SliderChallenge): Int? {
        val background = decoder(challenge.background) ?: return null
        return decoder(challenge.piece)?.let { findSliderOffset(background, it) }
    }
}

internal object CampusSliderResponses {
    private const val MAX_BYTES = 4 * 1024 * 1024
    private const val MAX_ENCODED = ((MAX_BYTES + 2) / 3) * 4

    @OptIn(ExperimentalEncodingApi::class)
    private fun image(value: String?): ByteArray? {
        if (value == null || value.length !in 43..MAX_ENCODED) return null
        return Base64.Default.decode(value).takeIf { it.size in 32..MAX_BYTES }
    }

    fun parseChallenge(body: String): SliderChallenge? = try {
        if (body.length > MAX_ENCODED * 2 + 65_536) return null
        val json = Json.parseToJsonElement(body).jsonObject
        val background = image(json.string("bigImage")) ?: return null
        val piece = image(json.string("smallImage")) ?: return null
        SliderChallenge(background, piece)
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    fun parseVerification(body: String): SliderVerification? = try {
        val json = Json.parseToJsonElement(body).jsonObject
        val code = (json["code"] as? JsonPrimitive)?.intOrNull ?: return null
        val sign = json.string("sign")?.takeIf {
            it.length <= 2_048 && it.none(Char::isISOControl)
        }
        SliderVerification(code, sign)
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun JsonObject.string(name: String) =
        (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
}

private const val SLIDER_VERIFY_WIDTH = 280

/**
 * Matches the piece's transparent mask against the darkened, white-outlined hole at native image
 * resolution. Matching before canvas scaling avoids sub-pixel outline drift. The server expects
 * the resulting native x coordinate converted to the official 280 px slider coordinate system.
 */
internal fun findSliderOffset(background: CampusSliderImage, piece: CampusSliderImage): Int? {
    if (piece.width !in 8 until background.width || piece.height != background.height) return null
    return sliderMask(piece)?.let { mask -> bestOffset(background, mask) }
}

private class SliderMask(val width: Int, val edge: List<Int>, val interior: List<Int>)

private fun sliderMask(piece: CampusSliderImage): SliderMask? {
    val width = piece.width
    val height = piece.height
    val edge = ArrayList<Int>(width * 2)
    val interior = ArrayList<Int>(width * height / 4)
    for (y in 1 until height - 1) {
        for (x in 1 until width - 1) {
            val alpha = piece.pixel(x, y) ushr 24
            if (alpha <= 128) continue
            val isEdge = piece.pixel(x - 1, y) ushr 24 <= 128 ||
                piece.pixel(x + 1, y) ushr 24 <= 128 ||
                piece.pixel(x, y - 1) ushr 24 <= 128 ||
                piece.pixel(x, y + 1) ushr 24 <= 128
            if (isEdge) edge += y * width + x
            else if (alpha > 220) interior += y * width + x
        }
    }
    return if (edge.size < 24 || interior.size < 48) null else SliderMask(width, edge, interior)
}

private fun bestOffset(background: CampusSliderImage, mask: SliderMask): Int? {
    val width = mask.width
    val edge = mask.edge
    val interior = mask.interior

    // The official widget restricts movement to the useful part of its 280 px track. Retain that
    // bound while searching in native pixels; the returned conversion remains server-compatible.
    val first = (50.0 * background.width / SLIDER_VERIFY_WIDTH).roundToInt()
        .coerceAtLeast(0)
    val last = (220.0 * background.width / SLIDER_VERIFY_WIDTH).roundToInt()
        .coerceAtMost(background.width - width)
    var bestX = -1
    var bestScore = Long.MAX_VALUE
    for (offset in first..last) {
        var edgeScore = 0L
        for (packed in edge) {
            val x = packed % width
            val y = packed / width
            val target = background.pixel(offset + x, y)
            val red = (target ushr 16) and 0xff
            val green = (target ushr 8) and 0xff
            val blue = target and 0xff
            val min = minOf(red, green, blue)
            val max = maxOf(red, green, blue)
            // The generated hole has a neutral white border. Saturation and darkness both penalize.
            edgeScore += (255 - min) * 4L + (max - min)
        }
        var interiorScore = 0L
        for (packed in interior) {
            val x = packed % width
            val y = packed / width
            val target = background.pixel(offset + x, y)
            val red = (target ushr 16) and 0xff
            val green = (target ushr 8) and 0xff
            val blue = target and 0xff
            // The hole interior is darkened; this rejects naturally white areas with a false edge.
            interiorScore += (red * 2 + green * 5 + blue) / 8
        }
        val score = edgeScore / edge.size + interiorScore / interior.size
        if (score < bestScore) {
            bestScore = score
            bestX = offset
        }
    }
    if (bestX < 0) return null
    return (bestX * SLIDER_VERIFY_WIDTH.toDouble() / background.width).roundToInt()
        .takeIf { it in 0 until SLIDER_VERIFY_WIDTH }
}
