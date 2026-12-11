package com.ujsbox.feature.pangguai

import io.ktor.http.Url
import io.ktor.http.decodeURLPart

object PangguaiQrParser {
    private val sticker = Regex("[0-9]{4,32}")
    private val identifier = Regex("[0-9A-Za-z_-]{1,64}")
    private val parameters = listOf("goodsId", "goods_id", "deviceId", "equipmentId", "id")

    fun extractGoodsId(raw: String): String? {
        val value = raw.trim()
        if (sticker.matches(value)) return value
        if (!value.startsWith("https://", true) && !value.startsWith("http://", true)) return null
        return try {
            val url = Url(value)
            parameters.firstNotNullOfOrNull { url.parameters[it]?.takeIf(identifier::matches) }
                ?: url.encodedPath.split('/').zipWithNext().firstNotNullOfOrNull { (kind, id) ->
                    if (kind == "goods" || kind == "device") id.decodeURLPart().takeIf(identifier::matches) else null
                }
        } catch (_: IllegalArgumentException) { null }
    }
}
