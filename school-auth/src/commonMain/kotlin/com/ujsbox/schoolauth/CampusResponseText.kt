package com.ujsbox.schoolauth

import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.contentType

// Read before decoding so real transport failures still reach the route/error handler.
// Keep the declared name intact even when Ktor's native charset registry lacks it.
internal suspend fun HttpResponse.campusText(): String {
    val bytes = bodyAsBytes()
    if (bytes.isEmpty()) return ""
    val charset = contentType()?.parameter("charset")?.trim().orEmpty()
    return when (charset.lowercase()) {
        "", "utf-8", "utf8" -> bytes.decodeToString()
        else -> bytes.decodeCampusCharset(charset)
    }
}

internal expect fun ByteArray.decodeCampusCharset(charset: String): String
