package com.ujsbox.feature.parcel

import kotlin.test.Test
import kotlin.test.assertEquals

class ParcelMtopSignerTest {
    @Test fun computesRfc1321Md5Vectors() {
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", ParcelMtopSigner.md5Hex(""))
        assertEquals("0cc175b9c0f1b6a831c399e269772661", ParcelMtopSigner.md5Hex("a"))
        assertEquals("900150983cd24fb0d6963f7d28e17f72", ParcelMtopSigner.md5Hex("abc"))
        assertEquals("f96b697d7cb7938d525a2f31aaf161d0", ParcelMtopSigner.md5Hex("message digest"))
        assertEquals("c3fcd3d76192e4007dfb496cca67e13b", ParcelMtopSigner.md5Hex("abcdefghijklmnopqrstuvwxyz"))
    }

    @Test fun extractsH5TkTokenPrefixBeforeUnderscore() {
        assertEquals("8a7b6c5d4e3f2a1b", ParcelMtopSigner.extractToken("8a7b6c5d4e3f2a1b_1735556667000"))
        assertEquals("rawtoken", ParcelMtopSigner.extractToken(" rawtoken "))
        assertEquals("", ParcelMtopSigner.extractToken(null))
        assertEquals("", ParcelMtopSigner.extractToken(""))
    }

    @Test fun computesExpectedH5MtopSignature() {
        val token = ParcelMtopSigner.extractToken("token123_1735556667000")
        val actual = ParcelMtopSigner.sign(token, 1_735_556_667_000L, "12574478", "{}")
        val expected = ParcelMtopSigner.md5Hex("token123&1735556667000&12574478&{}")
        assertEquals(expected, actual)
        assertEquals(32, actual.length)
    }
}
