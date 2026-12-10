package com.ujsbox.schoolauth

import kotlin.io.encoding.Base64

internal expect fun secureRandomBytes(size: Int): ByteArray
internal object WiscomCasCrypto {
    private const val alphabet = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
    private fun randomAlphaNum(size: Int) = buildString {
        while (length < size) for (byte in secureRandomBytes(size - length)) {
            val n = byte.toInt() and 255
            if (n < 248) append(alphabet[n % alphabet.length])
        }
    }
    fun encryptPassword(rawPassword: String, salt: String, randomPrefix64: String = randomAlphaNum(64), iv16: String = randomAlphaNum(16)): String {
        require(randomPrefix64.encodeToByteArray().size == 64)
        return Base64.encode(Aes128Core(salt.encodeToByteArray()).cbcPkcs7((randomPrefix64 + rawPassword).encodeToByteArray(), iv16.encodeToByteArray()))
    }
}
