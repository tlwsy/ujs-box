package com.ujsbox.schoolauth

/** AES encryption primitive for the two legacy campus wire formats. Both modes use the forward cipher. */
internal class Aes128Core(key: ByteArray) {
    private val expanded = ByteArray(176)
    init {
        require(key.size == 16)
        key.copyInto(expanded)
        var rc = 1
        for (start in 16 until 176 step 4) {
            val word = expanded.copyOfRange(start - 4, start)
            if (start % 16 == 0) {
                val rotated = word.copyOf()
                for (i in 0..3) word[i] = sub(rotated[(i + 1) % 4]).toByte()
                word[0] = (word[0].toInt() xor rc).toByte()
                rc = xtime(rc)
            }
            for (i in 0..3) expanded[start + i] = (expanded[start + i - 16].toInt() xor word[i].toInt()).toByte()
        }
    }
    fun block(input: ByteArray): ByteArray {
        require(input.size == 16)
        val state = ByteArray(16) { (input[it].toInt() xor expanded[it].toInt()).toByte() }
        for (round in 1..10) {
            val shifted = IntArray(16) { pos -> sub(state[(pos + 4 * (pos % 4)) % 16]) }
            for (col in 0..3) {
                val start = col * 4
                val total = shifted[start] xor shifted[start+1] xor shifted[start+2] xor shifted[start+3]
                for (row in 0..3) {
                    val i = start + row
                    val mixed = if (round == 10) shifted[i] else
                        shifted[i] xor total xor xtime(shifted[i] xor shifted[start + (row+1)%4])
                    state[i] = (mixed xor expanded[round*16+i].toInt()).toByte()
                }
            }
        }
        return state
    }
    fun cbcPkcs7(input: ByteArray, iv: ByteArray): ByteArray {
        require(iv.size == 16)
        val pad = 16 - input.size % 16
        val out = input.copyOf(input.size + pad).apply { fill(pad.toByte(), input.size) }
        var previous = iv
        for (start in out.indices step 16) {
            previous = block(ByteArray(16) { (out[start + it].toInt() xor previous[it].toInt()).toByte() })
            previous.copyInto(out, start)
        }
        return out
    }
    fun cfb(input: ByteArray, iv: ByteArray, decrypt: Boolean = false): ByteArray {
        require(iv.size == 16)
        val out = ByteArray(input.size)
        var feedback = iv
        for (start in input.indices step 16) {
            val stream = block(feedback)
            val length = minOf(16, input.size - start)
            for (i in 0 until length) out[start+i] = (input[start+i].toInt() xor stream[i].toInt()).toByte()
            if (length == 16) feedback = (if (decrypt) input else out).copyOfRange(start, start+16)
        }
        return out
    }
    private companion object {
        fun xtime(x: Int) = ((x shl 1) and 255) xor (if ((x and 128) != 0) 0x1b else 0)
        fun sub(x: Byte) = sbox[x.toInt() and 255].toInt() and 255
        val sbox = ("637c777bf26b6fc53001672bfed7ab76ca82c97dfa5947f0add4a2af9ca472c0" +
            "b7fd9326363ff7cc34a5e5f171d8311504c723c31896059a071280e2eb27b275" +
            "09832c1a1b6e5aa0523bd6b329e32f8453d100ed20fcb15b6acbbe394a4c58cf" +
            "d0efaafb434d338545f9027f503c9fa851a3408f929d38f5bcb6da2110fff3d2" +
            "cd0c13ec5f974417c4a77e3d645d197360814fdc222a908846eeb814de5e0bdb" +
            "e0323a0a4906245cc2d3ac629195e479e7c8376d8dd54ea96c56f4ea657aae08" +
            "ba78252e1ca6b4c6e8dd741f4bbd8b8a703eb5664803f60e613557b986c11d9e" +
            "e1f8981169d98e949b1e87e9ce5528df8ca1890dbfe6426841992d0fb054bb16").hexToByteArray()
    }
}
