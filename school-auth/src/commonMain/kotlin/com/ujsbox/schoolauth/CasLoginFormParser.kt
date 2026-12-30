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

        fun isLogin(slider: Boolean, explicitSlider: Boolean): Boolean {
            val execution = !fields["execution"].isNullOrBlank()
            val casFields = execution && salt != null
            val sliderForm = explicitSlider || (slider && (execution || salt != null))
            return passwordInput || casFields || sliderForm
        }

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
    private class Scanner {
        val page = Page()
        private var form = page.outside
        private var hiddenTag: String? = null
        private var hiddenDepth = 0
        private var bannerTag: String? = null
        private var bannerDepth = 0
        private val text = StringBuilder()

        fun scan(markup: String): Page {
            var last = 0
            for (tag in tags.findAll(markup)) {
                if (bannerTag != null && hiddenTag == null) text.append(markup, last, tag.range.first)
                last = tag.range.last + 1
                val name = tag.groupValues[2].lowercase()
                if (tag.groupValues[1].isNotEmpty()) close(name) else open(name, tag.groupValues[3])
            }
            return page
        }

        private fun close(name: String) {
            if (name == "form") form = page.outside
            if (hiddenTag != null) {
                if (name == hiddenTag && --hiddenDepth == 0) hiddenTag = null
            } else if (name == bannerTag && --bannerDepth == 0) {
                page.error = decode(text.toString()).trim().takeIf(String::isNotEmpty)
                text.clear()
                bannerTag = null
            }
        }

        private fun open(name: String, raw: String) {
            if (name == "form") form = Form().also { page.forms.add(it) }
            val a = attributes(raw)
            val hidden = "hidden" in a || displayNone.containsMatchIn(a["style"].orEmpty())
            if (name !in voidTags && !raw.trimEnd().endsWith('/')) openContainer(name, a, hidden)
            if (name == "input" || name == "img") {
                val names = listOfNotNull(a["name"], a["id"]).map(String::lowercase)
                if (name == "input") readInput(a, names)
                if (hiddenTag == null && !hidden) readCaptcha(name, a, names)
            }
        }

        private fun openContainer(name: String, a: Map<String, String>, hidden: Boolean) {
            if (hiddenTag != null || hidden) {
                if (hiddenTag == null) hiddenTag = name
                if (name == hiddenTag) hiddenDepth++
            } else if (page.error == null) {
                if (bannerTag == null && (banner.containsMatchIn(a["id"].orEmpty()) ||
                        banner.containsMatchIn(a["class"].orEmpty()))) bannerTag = name
                if (name == bannerTag) bannerDepth++
            }
        }

        private fun readInput(a: Map<String, String>, names: List<String>) {
            if (a["type"].equals("password", true)) form.passwordInput = true
            if ("isslidercaptcha" in names && a["value"].equals("true", true)) page.explicitSlider = true
            for (key in names) if (key in protocolFields) form.fields[key] = a["value"].orEmpty()
        }

        private fun readCaptcha(name: String, a: Map<String, String>, names: List<String>) {
            val namedCaptcha = names.any { "captcha" in it }
            if (name == "img") {
                if (namedCaptcha || a["src"].orEmpty().contains("captcha", true)) {
                    form.captcha = true
                    form.image = a["src"]?.takeIf(String::isNotBlank)
                }
            } else if (!a["type"].equals("hidden", true) && namedCaptcha && names.none { "slider" in it }) {
                form.captcha = true
            }
        }
    }

    private fun scan(html: String) = Scanner().scan(nonMarkup.replace(html, ""))

    fun parse(html: String): CasLoginForm? {
        val page = scan(html)
        val form = if (page.forms.isEmpty()) page.outside
            else page.forms.maxBy(Form::priority).takeIf { it.priority() > 0 }
        return form?.let { loginForm(it, page, html) }
    }

    private fun loginForm(form: Form, page: Page, html: String): CasLoginForm? {
        val fields = form.fields
        val slider = page.explicitSlider || sliderMarker.containsMatchIn(html)
        if (!form.isLogin(slider, page.explicitSlider)) return null
        return CasLoginForm(fields["execution"].orEmpty(), form.salt.orEmpty(), fields["lt"].orEmpty(), fields["dllt"] ?: "userNamePasswordLogin",
            fields["cllt"] ?: "userNameLogin", fields["_eventid"] ?: "submit", fields["rmshown"] ?: "1",
            form.captcha || page.outside.captcha, slider, form.image ?: page.outside.image, page.error)
    }
}
