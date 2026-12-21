package com.ujsbox.feature.pangguai

class QiekjRequestSigner(private val secret: String) {
    init { require(secret.isNotBlank()) }

    fun sign(channel: String, timestamp: String, token: String, version: String, path: String): String {
        require(path.startsWith('/') && !path.contains('?'))
        return sha256("appSecret=$secret&channel=$channel&timestamp=$timestamp&token=$token&version=$version&$path")
    }

    fun riskSign(
        channel: String,
        timestamp: String,
        token: String,
        version: String,
        path: String,
        imei: String,
        categoryCode: String,
        latitude: String,
        longitude: String,
    ): String {
        require(path.startsWith('/') && !path.contains('?'))
        return sha256(
            "appSecret=$secret&categoryCode=$categoryCode&channel=$channel" +
                "&imei=$imei&lat=$latitude&lng=$longitude" +
                "&timestamp=$timestamp&token=$token&version=$version&$path"
        )
    }

    companion object {
        const val PROTOCOL_VERSION = "1.144.0"
        const val PROTOCOL_BUILD = "294"
        const val PROTOCOL_CHANNEL = "android_app"
        // Public client-side wire constant for Android protocol compatibility; never an account credential.
        private const val DEFAULT_CLIENT_SECRET = "nFU9pbG8YQoAe1kFh+E7eyrdlSLglwEJeA0wwHB1j5o="

        fun defaultClient(): QiekjRequestSigner = QiekjRequestSigner(DEFAULT_CLIENT_SECRET)
    }
}
internal fun sha256(input: String): String {
    val bytes = input.encodeToByteArray()
    val padded = bytes.copyOf(((bytes.size + 72) / 64) * 64)
    padded[bytes.size] = 0x80.toByte()
    for (i in 0..7) padded[padded.lastIndex - i] = ((bytes.size.toLong() * 8) ushr (8*i)).toByte()
    val h = intArrayOf(1779033703, -1150833019, 1013904242, -1521486534, 1359893119, -1694144372, 528734635, 1541459225)
    for (offset in padded.indices step 64) {
        val w = IntArray(64)
        for (i in 0..15) w[i] = (0..3).fold(0) { acc, j -> (acc shl 8) or (padded[offset+i*4+j].toInt() and 255) }
        for (i in 16..63) {
            val x = w[i-15]; val y = w[i-2]
            w[i] = w[i-16] + (x.rotateRight(7) xor x.rotateRight(18) xor (x ushr 3)) + w[i-7] + (y.rotateRight(17) xor y.rotateRight(19) xor (y ushr 10))
        }
        val v = h.copyOf()
        for (i in 0..63) {
            val a=v[0]; val b=v[1]; val c=v[2]; val e=v[4]; val f=v[5]; val g=v[6]
            val t1 = v[7] + (e.rotateRight(6) xor e.rotateRight(11) xor e.rotateRight(25)) + ((e and f) xor (e.inv() and g)) + roundConstants[i] + w[i]
            val t2 = (a.rotateRight(2) xor a.rotateRight(13) xor a.rotateRight(22)) + ((a and b) xor (a and c) xor (b and c))
            for (j in 7 downTo 1) v[j]=v[j-1]
            v[4]+=t1; v[0]=t1+t2
        }
        for (i in h.indices) h[i]+=v[i]
    }
    return h.joinToString("") { it.toHexString() }
}
private val roundConstants = intArrayOf(
        1116352408, 1899447441, -1245643825, -373957723, 961987163, 1508970993, -1841331548, -1424204075,
        -670586216, 310598401, 607225278, 1426881987, 1925078388, -2132889090, -1680079193, -1046744716,
        -459576895, -272742522, 264347078, 604807628, 770255983, 1249150122, 1555081692, 1996064986,
        -1740746414, -1473132947, -1341970488, -1084653625, -958395405, -710438585, 113926993, 338241895,
        666307205, 773529912, 1294757372, 1396182291, 1695183700, 1986661051, -2117940946, -1838011259,
        -1564481375, -1474664885, -1035236496, -949202525, -778901479, -694614492, -200395387, 275423344,
        430227734, 506948616, 659060556, 883997877, 958139571, 1322822218, 1537002063, 1747873779,
        1955562222, 2024104815, -2067236844, -1933114872, -1866530822, -1538233109, -1090935817, -965641998)
