package com.ujsbox.schoolauth

internal data class CasLoginForm(val execution: String, val pwdEncryptSalt: String, val lt: String, val dllt: String,
    val cllt: String, val eventId: String, val rmShown: String, val captchaRequired: Boolean,
    val sliderCaptchaRequired: Boolean, val captchaImagePath: String?, val errorMessage: String?) {
    override fun toString() = "CasLoginForm([REDACTED])"
}

internal object CasLoginFormParser {
    private val tags = Regex("""<(/?)([a-z][\w:-]*)\b([^'"<>]*(?:'[^']*'[^'"<>]*|"[^"]*"[^'"<>]*)*)>""", RegexOption.IGNORE_CASE)
    private val attrs = Regex("""([\w:-]+)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+)))?""")
    private val nonMarkup = Regex("""<!--[\s\S]*?-->|<(script|style)\b[^>]*>[\s\S]*?</\1\s*>""", RegexOption.IGNORE_CASE)
    private val displayNone = Regex("""(?:^|;)\s*display\s*:\s*none\b""", RegexOption.IGNORE_CASE)
    private val voidTags = setOf("area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr")
    private val protocolFields = setOf("execution", "lt", "dllt", "cllt", "_eventid", "rmshown", "pwdencryptsalt", "pwddefaultencryptsalt")
    private fun attributes(tag: String) = attrs.findAll(tag).associate {
        it.groupValues[1].lowercase() to decode(it.groupValues.drop(2).firstOrNull(String::isNotEmpty).orEmpty())
    }
    private fun decode(value: String) = value.replace("&quot;", "\"").replace("&#39;", "'")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
    private val banner = Regex("""\b(?:msg|auth_error|formError|showErrorTip)\b""", RegexOption.IGNORE_CASE)
    fun errorMessage(html: String): String? = if (banner.containsMatchIn(html)) scan(html).error else null
    // The flag's value is authoritative; other slider scripts and elements request interactive login.
    private val sliderMarker = Regex("""(?<!is)slidercaptcha|openSliderCaptcha|login-sliderCaptchaCreate""", RegexOption.IGNORE_CASE)
    fun hasPasswordInput(html: String) = html.contains("password", true) && tags.findAll(html).any { tag ->
        tag.groupValues[2].equals("input", true) && attributes(tag.groupValues[3])["type"].equals("password", true)
    }

    private class Form {
        val fields = mutableMapOf<String, String>()
        var passwordInput = false
        var captcha = false
        var image: String? = null
        val salt get() = fields["pwdencryptsalt"] ?: fields["pwddefaultencryptsalt"]

        // CAS reuses the same form id for password and QR login. Never merge the tabs.
        fun priority() = when {
            fields["dllt"].equals("userNamePasswordLogin", true) -> 3
            fields["dllt"].equals("qrLogin", true) || fields["dllt"].equals("dynamicLogin", true) -> 0
            salt != null -> 2
            passwordInput -> 1
            else -> 0
        }
    }

    private class Page {
        val outside = Form()
        val forms = mutableListOf<Form>()
        var explicitSlider = false
        var error: String? = null
    }

    // Track the outer hidden subtree and the first visible banner independently. Hidden
    // protocol fields remain meaningful, unlike a hidden captcha template or validation label.
    private fun scan(html: String): Page {
        val page = Page()
        val markup = nonMarkup.replace(html, "")
        var form = page.outside
        var hiddenTag: String? = null
        var hiddenDepth = 0
        var bannerTag: String? = null
        var bannerDepth = 0
        val text = StringBuilder()
        var last = 0
        for (tag in tags.findAll(markup)) {
            if (bannerTag != null && hiddenTag == null) text.append(markup, last, tag.range.first)
            last = tag.range.last + 1
            val name = tag.groupValues[2].lowercase()
            if (tag.groupValues[1].isNotEmpty()) {
                if (name == "form") form = page.outside
                if (hiddenTag != null) {
                    if (name == hiddenTag && --hiddenDepth == 0) hiddenTag = null
                } else if (name == bannerTag && --bannerDepth == 0) {
                    page.error = decode(text.toString()).trim().takeIf(String::isNotEmpty)
                    text.clear()
                    bannerTag = null
                }
                continue
            }
            if (name == "form") form = Form().also { page.forms.add(it) }
            val raw = tag.groupValues[3]
            val a = attributes(raw)
            val container = name !in voidTags && !raw.trimEnd().endsWith('/')
            val hidden = "hidden" in a || displayNone.containsMatchIn(a["style"].orEmpty())
            if (container && (hiddenTag != null || hidden)) {
                if (hiddenTag == null) hiddenTag = name
                if (name == hiddenTag) hiddenDepth++
            } else if (container && page.error == null) {
                if (bannerTag == null && (banner.containsMatchIn(a["id"].orEmpty()) ||
                        banner.containsMatchIn(a["class"].orEmpty()))) bannerTag = name
                if (name == bannerTag) bannerDepth++
            }
            if (name != "input" && name != "img") continue
            val names = listOfNotNull(a["name"], a["id"]).map(String::lowercase)
            if (name == "input") {
                if (a["type"].equals("password", true)) form.passwordInput = true
                if ("isslidercaptcha" in names && a["value"].equals("true", true)) page.explicitSlider = true
                for (key in names) if (key in protocolFields) form.fields[key] = a["value"].orEmpty()
            }
            if (hiddenTag != null || hidden) continue
            val namedCaptcha = names.any { "captcha" in it }
            if (name == "img" && (namedCaptcha || a["src"].orEmpty().contains("captcha", true))) {
                form.captcha = true
                form.image = a["src"]?.takeIf(String::isNotBlank)
            } else if (name == "input" && !a["type"].equals("hidden", true) && namedCaptcha && names.none { "slider" in it }) {
                form.captcha = true
            }
        }
        return page
    }

    fun parse(html: String): CasLoginForm? {
        val page = scan(html)
        val form = if (page.forms.isEmpty()) page.outside
            else page.forms.maxBy(Form::priority).takeIf { it.priority() > 0 } ?: return null
        val fields = form.fields
        val execution = fields["execution"].orEmpty()
        val salt = form.salt
        val slider = page.explicitSlider || sliderMarker.containsMatchIn(html)
        val casFields = execution.isNotBlank() && salt != null
        val sliderForm = page.explicitSlider || (slider && (execution.isNotBlank() || salt != null))
        if (!form.passwordInput && !casFields && !sliderForm) return null
        return CasLoginForm(execution, salt.orEmpty(), fields["lt"].orEmpty(), fields["dllt"] ?: "userNamePasswordLogin",
            fields["cllt"] ?: "userNameLogin", fields["_eventid"] ?: "submit", fields["rmshown"] ?: "1",
            form.captcha || page.outside.captcha, slider, form.image ?: page.outside.image, page.error)
    }
}
