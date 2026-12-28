package com.ujsbox.schoolauth

import java.nio.charset.Charset

internal actual fun ByteArray.decodeCampusCharset(charset: String): String {
    val encoding = try {
        Charset.forName(charset)
    } catch (_: IllegalArgumentException) {
        Charsets.UTF_8
    }
    // The String constructor replaces malformed and unmappable input.
    return String(this, encoding)
}
