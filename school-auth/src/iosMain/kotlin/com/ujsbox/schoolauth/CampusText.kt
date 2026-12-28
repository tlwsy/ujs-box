@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package com.ujsbox.schoolauth

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.CoreFoundation.*
import platform.Foundation.NSData
import platform.Foundation.NSString
import platform.Foundation.create

internal actual fun ByteArray.decodeCampusCharset(charset: String): String {
    if (isEmpty()) return ""
    val encoding = when (charset.lowercase()) {
        "gb18030", "gbk", "gb2312" -> kCFStringEncodingGB_18030_2000.toUInt()
        else -> {
            val name = CFStringCreateWithCString(null, charset, kCFStringEncodingUTF8) ?: return decodeToString()
            try {
                CFStringConvertIANACharSetNameToEncoding(name)
            } finally {
                CFRelease(name)
            }
        }
    }
    if (encoding == kCFStringEncodingInvalidId) return decodeToString()
    val data = usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }
    return NSString.create(data = data, encoding = CFStringConvertEncodingToNSStringEncoding(encoding))
        ?.toString() ?: decodeToString()
}
