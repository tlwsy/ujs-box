package com.ujsbox.schoolauth

import kotlinx.cinterop.*
import platform.Security.*

@OptIn(ExperimentalForeignApi::class)
internal actual fun secureRandomBytes(size: Int) = ByteArray(size).also { bytes ->
    if (size > 0) bytes.usePinned { check(SecRandomCopyBytes(kSecRandomDefault, size.toULong(), it.addressOf(0)) == errSecSuccess) }
}
