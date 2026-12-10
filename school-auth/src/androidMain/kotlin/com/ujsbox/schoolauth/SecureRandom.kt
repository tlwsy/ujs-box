package com.ujsbox.schoolauth

private val source = java.security.SecureRandom()
internal actual fun secureRandomBytes(size: Int) = ByteArray(size).also(source::nextBytes)
