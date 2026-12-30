package com.ujsbox.schoolauth

import kotlin.test.*

// The CAS page repeats casLoginForm for the QR tab. The slider flag is outside all forms.
internal val multiTabCasPage = """
    <form id="casLoginForm">
      <input type="password" name="password">
      <span id="usernameError" style="display:none;" class="auth_error">请输入用户名</span>
      <span id="passwordError" style=" color:red; DISPLAY : none !important;" class="auth_error">请输入密码</span>
      <input type="hidden" name="lt" value="first">
      <input type="hidden" name="dllt" value="userNamePasswordLogin">
      <input type="hidden" name="cllt" value="userNameLogin">
      <input type="hidden" name="execution" value="e1s1">
      <input type="hidden" name="_eventId" value="submit">
      <input type="hidden" name="rmShown" value="1">
      <input type="hidden" id="pwdDefaultEncryptSalt" value="0123456789abcdef">
    </form>
    <input type="hidden" id="isSliderCaptcha" value="true"/>
    <form id="casDynamicLoginForm">
      <input type="hidden" name="dllt" value="dynamicLogin"/>
      <input type="hidden" id="dynamicPwdEncryptSalt" value="other"/>
      <input name="execution" value="dynamic"><input name="lt" value="other">
    </form>
    <form id="casLoginForm">
      <input type="hidden" name="dllt" value="qrLogin"/>
      <input type="hidden" name="uuid" id="uuid" value=""/>
      <input name="cllt" value="qr"><input name="_eventId" value="qr"><input name="rmShown" value="0">
    </form>
    <div id="hidenCaptchaDiv" style="display: none;">
      <div><input name="captchaResponse"></div><img id="captchaImg" src="template"/>
      <span id="cpatchaError" style="display:none;" class="auth_error">请输入验证码</span>
    </div>
""".trimIndent()

class CasLoginFormParserTest {
    @Test fun onlyPasswordTabSuppliesFieldsButTheSliderFlagIsPageWide() {
        val parsed = assertNotNull(CasLoginFormParser.parse(multiTabCasPage))
        assertEquals("userNamePasswordLogin", parsed.dllt)
        assertEquals("userNameLogin", parsed.cllt)
        assertEquals("submit", parsed.eventId)
        assertEquals("1", parsed.rmShown)
        assertEquals("first", parsed.lt)
        assertEquals("e1s1", parsed.execution)
        assertEquals("0123456789abcdef", parsed.pwdEncryptSalt)
        assertTrue(parsed.sliderCaptchaRequired)
        assertFalse(parsed.captchaRequired)
        assertNull(parsed.captchaImagePath)
        assertNull(parsed.errorMessage)
        assertNull(CasLoginFormParser.errorMessage(multiTabCasPage))
    }

    @Test fun hiddenAttributesAndAncestorsDoNotMaskTheFirstVisibleError() {
        val html = multiTabCasPage + """
            <div hidden><span class='auth_error'>请输入用户名</span></div>
            <span id='msg' HIDDEN>请输入密码</span>
            <span hidden="hidden" class="auth_error">请填写验证码</span>
            <span id="msg" class="auth_error" data-hidden="true" aria-hidden="false">验证码<b>认证</b>失败</span>
        """
        assertEquals("验证码认证失败", CasLoginFormParser.errorMessage(html))
        assertEquals("验证码认证失败", CasLoginFormParser.parse(html)?.errorMessage)
    }

    @Test fun wrapperlessFormRetainsVisibleCaptchaAfterHiddenTemplates() {
        val html = """
            <input name=execution value=step><input id=pwdEncryptSalt value=0123456789abcdef>
            <div hidden><img id=captchaImg src=hidden></div>
            <img id=captchaImg src=picture><input name=captchaResponse>
            <img id=captchaImg src=hidden style="display : NONE">
        """
        val parsed = assertNotNull(CasLoginFormParser.parse(html))
        assertTrue(parsed.captchaRequired)
        assertFalse(parsed.sliderCaptchaRequired)
        assertEquals("picture", parsed.captchaImagePath)
    }

    @Test fun markerOutsideThePasswordFormSurvivesWhileHiddenAndOtherTabCaptchasAreIgnored() {
        val html = multiTabCasPage.replace("""<input type="hidden" id="isSliderCaptcha" value="true"/>""",
            "<script src='longbow.slidercaptcha.js'></script>")
            .replace("<form id=\"casDynamicLoginForm\">", "<form id='casDynamicLoginForm'><input name='captchaResponse'>")
        val parsed = assertNotNull(CasLoginFormParser.parse(html))
        assertTrue(parsed.sliderCaptchaRequired)
        assertFalse(parsed.captchaRequired)
        assertNull(parsed.errorMessage)
    }

    @Test fun passwordFormIsSelectedByContentAndNeverBorrowsFieldsFromOtherTabs() {
        val other = "<form><input type='password'><input name='dllt' value='dynamicLogin'><input name='execution' value='other'></form>"
        val password = "<form><input id='pwdEncryptSalt' value='0123456789abcdef'><input name='execution' value='right'></form>"
        val parsed = assertNotNull(CasLoginFormParser.parse(other + password + other))
        assertEquals("right", parsed.execution)
        assertEquals("userNamePasswordLogin", parsed.dllt)
        assertNull(CasLoginFormParser.parse(password.replace("name='execution'", "name='unrelated'") +
            "<form><input name='execution' value='other'><input name='dllt' value='qrLogin'></form>"))
    }
}
