package com.ujsbox.schoolauth

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class CampusAuthEdgeCaseTest {
    @Test fun onlyExactBrokerCanUseCleartext() {
        val wrd = WrdWebVpnUrlRewriter()
        val broker = "http://mailqzj.ujs.edu.cn"
        assertEquals(80, validateCampusTarget("$broker:80/", wrd).port)
        for (url in listOf("$broker:81/", "$broker.invalid/", "$broker@other.invalid", "$broker/%2e%2E/path",
            "http://mail.ujs.edu.cn/cgi-bin/readmail", "http://sub.mailqzj.ujs.edu.cn/")) {
            kotlin.test.assertFailsWith<IllegalArgumentException> { validateCampusTarget(url, wrd) }
        }
        assertEquals("https://mail.ujs.edu.cn/cgi-bin/frame_html", secureMailLanding("http://mail.ujs.edu.cn/cgi-bin/frame_html"))
    }

    @Test
    fun wrdRestoreReturnsNullOnMalformedInputs() {
        val wrd = WrdWebVpnUrlRewriter()
        val ivHex = "77726476706e69737468656265737421"

        // Malformed hex characters
        assertNull(wrd.restore("https://webvpn.ujs.edu.cn/https/${ivHex}zzzz"))
        // Odd-length hex payload
        assertNull(wrd.restore("https://webvpn.ujs.edu.cn/https/${ivHex}abc"))
        // Truncated IV (< 32 hex chars) and empty encrypted host
        assertNull(wrd.restore("https://webvpn.ujs.edu.cn/https/${ivHex.take(28)}"))
        assertNull(wrd.restore("https://webvpn.ujs.edu.cn/https/$ivHex"))
        // Invalid scheme or port segment
        assertNull(wrd.restore("https://webvpn.ujs.edu.cn/ftp/${ivHex}e0f6528f69256243300d8db9d6562d"))
        assertNull(wrd.restore("https://webvpn.ujs.edu.cn/http-0/${ivHex}e0f6528f69256243300d8db9d6562d"))
        assertNull(wrd.restore("https://webvpn.ujs.edu.cn/https-70000/${ivHex}e0f6528f69256243300d8db9d6562d"))
        // Non-gateway URL or wrong outer scheme
        assertNull(wrd.restore("https://pass.ujs.edu.cn/https/${ivHex}e0f6528f69256243300d8db9d6562d"))
        assertNull(wrd.restore("http://webvpn.ujs.edu.cn/https/${ivHex}e0f6528f69256243300d8db9d6562d"))
    }

    @Test
    fun casParserValidatesRequiredFieldsUppercaseAttrsAndEntities() {
        // Missing execution
        assertNull(
            CasLoginFormParser.parse("""<form><input id="pwdEncryptSalt" value="0123456789abcdef"></form>""")
        )
        // Missing pwdEncryptSalt / pwdDefaultEncryptSalt
        assertNull(
            CasLoginFormParser.parse("""<form><input name="execution" value="e1s1"></form>""")
        )

        val html = """
            <form>
                <INPUT NAME="execution" VALUE="e2s1">
                <INPUT ID="pwdEncryptSalt" VALUE="0123456789abcdef">
                <span id="showErrorTip">User &quot;2026&quot; &amp; &#39;auth&#39; &lt;failed&gt;</span>
            </form>
        """.trimIndent()
        val parsed = assertNotNull(CasLoginFormParser.parse(html))
        assertEquals("e2s1", parsed.execution)
        assertEquals("0123456789abcdef", parsed.pwdEncryptSalt)
        assertEquals("User \"2026\" & 'auth' <failed>", parsed.errorMessage)
    }

    @Test
    fun submitLoginToStringNeverExposesPassword() {
        val event = CampusAuthUiEvent.SubmitLogin(
            studentId = "20260001",
            password = "SuperSecretPass!99",
            rememberAccount = true,
            captchaCode = null,
        )
        assertFalse("SuperSecretPass!99" in event.toString())
    }
}
