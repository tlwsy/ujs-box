package com.ujsbox.feature.quzhi

/** Vendor login transform. Never persist the digest or use MD5 for local password storage. */
object QzxyPasswordHasher {
    private val constants = intArrayOf(
        -680876936, -389564586, 606105819, -1044525330, -176418897, 1200080426, -1473231341, -45705983,
        1770035416, -1958414417, -42063, -1990404162, 1804603682, -40341101, -1502002290, 1236535329,
        -165796510, -1069501632, 643717713, -373897302, -701558691, 38016083, -660478335, -405537848,
        568446438, -1019803690, -187363961, 1163531501, -1444681467, -51403784, 1735328473, -1926607734,
        -378558, -2022574463, 1839030562, -35309556, -1530992060, 1272893353, -155497632, -1094730640,
        681279174, -358537222, -722521979, 76029189, -640364487, -421815835, 530742520, -995338651,
        -198630844, 1126891415, -1416354905, -57434055, 1700485571, -1894986606, -1051523, -2054922799,
        1873313359, -30611744, -1560198380, 1309151649, -145523070, -1120210379, 718787259, -343485551)
    private val shifts = intArrayOf(7,12,17,22, 5,9,14,20, 4,11,16,23, 6,10,15,21)
    fun hash(password: String): String = md5Hex(password).takeLast(10).uppercase()

    fun smsSecret(phone: String): String {
        require(phone.matches(Regex("""[0-9]{11}"""))) { "请输入 11 位手机号" }
        return md5Hex(phone.take(3) + phone.takeLast(4) + "klcx")
    }

    private fun md5Hex(input: String): String {
        val bytes = input.encodeToByteArray()
        val padded = bytes.copyOf(((bytes.size + 72) / 64) * 64)
        padded[bytes.size] = 0x80.toByte()
        for (i in 0..7) padded[padded.size - 8 + i] = ((bytes.size.toLong() * 8) ushr (8*i)).toByte()
        val state = intArrayOf(0x67452301, 0xefcdab89.toInt(), 0x98badcfe.toInt(), 0x10325476)
        for (offset in padded.indices step 64) {
            var (a,b,c,d) = state
            val words = IntArray(16) { word -> (0..3).fold(0) { acc, i -> acc or ((padded[offset + word*4 + i].toInt() and 255) shl (8*i)) } }
            repeat(64) { i ->
                val group = i / 16
                val f = when(group) { 0 -> (b and c) or (b.inv() and d); 1 -> (d and b) or (d.inv() and c); 2 -> b xor c xor d; else -> c xor (b or d.inv()) }
                val g = when(group) { 0 -> i; 1 -> 5*i+1; 2 -> 3*i+5; else -> 7*i } % 16
                val next = b + (a + f + constants[i] + words[g]).rotateLeft(shifts[group*4 + i%4])
                a=d; d=c; c=b; b=next
            }
            state[0]+=a; state[1]+=b; state[2]+=c; state[3]+=d
        }
        return ByteArray(16) { (state[it/4] ushr (8*(it%4))).toByte() }.toHexString()
    }
}
