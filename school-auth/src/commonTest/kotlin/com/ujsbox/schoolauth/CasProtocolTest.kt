package com.ujsbox.schoolauth

import kotlin.test.*

class CasProtocolTest {
    private val aes = Aes128Core("2b7e151628aed2a6abf7158809cf4f3c".hexToByteArray())
    private val iv = "000102030405060708090a0b0c0d0e0f".hexToByteArray()
    private val plain = "6bc1bee22e409f96e93d7e117393172aae2d8a571e03ac9c9eb76fac45af8e51".hexToByteArray()
    @Test fun fips197Block() {
        val cipher = Aes128Core("000102030405060708090a0b0c0d0e0f".hexToByteArray())
        assertEquals("69c4e0d86a7b0430d8cdb78070b4c55a", cipher.block("00112233445566778899aabbccddeeff".hexToByteArray()).toHexString())
    }
    @Test fun nistSp80038aCbcAndCfb128() {
        val padded = aes.cbcPkcs7(plain, iv)
        assertEquals(48, padded.size)
        assertEquals("7649abac8119b246cee98e9b12e9197d5086cb9b507219ee95db113a917678b2", padded.copyOf(32).toHexString())
        val cfb = aes.cfb(plain, iv)
        assertEquals("3b3fd92eb72dad20333449f8e83cfb4ac8a64537a0b3a93fcde3cdad9f1ce58b", cfb.toHexString())
        assertContentEquals(plain, aes.cfb(cfb, iv, decrypt = true))
    }
    @Test fun wiscomUtf8AndPkcs7Fixture() {
        assertEquals("zwZOba0ytwj1iCB+1HKb7m9WZZwFZTNcsdxWYbIlzfNs8AWisRZEn9Kp2WcJ45/wUU7w2ofTsh1jkcroBdlWmY7bppNQywGTQb0sHbAHyFs=",
            WiscomCasCrypto.encryptPassword("fixture-密码", "0123456789abcdef", "A".repeat(64), "fedcba9876543210"))
    }
    @Test fun wrdKnownAnswerAndUrlRoundTrip() {
        val wrd = WrdWebVpnUrlRewriter()
        assertEquals("https://webvpn.ujs.edu.cn/https/77726476706e69737468656265737421e0f6528f69256243300d8db9d6562d/cas/login", wrd.rewrite("https://pass.ujs.edu.cn/cas/login"))
        for (address in listOf("http://test.ujs.edu.cn", "https://pass.ujs.edu.cn:8443/a%2Fb?q=a+b#c", "http://a.ujs.edu.cn:8080?x=3")) {
            val vpn = wrd.rewrite(address)
            assertEquals(vpn, wrd.rewrite(vpn)); assertEquals(address, wrd.restore(vpn))
        }
        assertNull(wrd.restore("https://foreign.invalid/https/00"))
    }
    @Test fun parserReadsHiddenFieldsAndChallenge() {
        val html = """<input value='exec&amp;1' name="execution"><input id="pwdDefaultEncryptSalt" value='0123456789abcdef'>
            <input name=lt value=x><input name=dllt value=y><input name=cllt value=z><input name=_eventId value=go><input name=rmShown value=0>"""
        val form = assertNotNull(CasLoginFormParser.parse(html))
        assertEquals(listOf("exec&1", "0123456789abcdef", "x", "y", "z", "go", "0"), listOf(form.execution,form.pwdEncryptSalt,form.lt,form.dllt,form.cllt,form.eventId,form.rmShown))
        assertFalse(form.captchaRequired)
        val challenge = assertNotNull(CasLoginFormParser.parse(html + "<IMG src='pic' id='captchaImg'><span class='auth_error'>Bad <b>code</b></span>"))
        assertTrue(challenge.captchaRequired); assertEquals("pic", challenge.captchaImagePath); assertEquals("Bad code", challenge.errorMessage)
        assertNull(CasLoginFormParser.parse("<html>maintenance</html>"))
    }
}
