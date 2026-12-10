package com.ujsbox.schoolauth

internal data class CasLoginForm(val execution: String, val pwdEncryptSalt: String, val lt: String, val dllt: String,
    val cllt: String, val eventId: String, val rmShown: String, val captchaRequired: Boolean,
    val captchaImagePath: String?, val errorMessage: String?) {
    override fun toString() = "CasLoginForm([REDACTED])"
}

internal object CasLoginFormParser {
    private val tags = Regex("""<(input|img)\b((?:[^'">]|'[^']*'|"[^"]*")*)>""", RegexOption.IGNORE_CASE)
    private val attrs = Regex("""([\w:-]+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""")
    private fun attributes(tag: String) = attrs.findAll(tag).associate {
        it.groupValues[1].lowercase() to decode(it.groupValues.drop(2).firstOrNull(String::isNotEmpty).orEmpty())
    }
    private fun decode(value: String) = value.replace("&quot;", "\"").replace("&#39;", "'")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
    private val banner = Regex("""<([a-z0-9]+)\b([^>]*\b(?:id|class)\s*=\s*['"][^'"]*\b(?:msg|auth_error|formError|showErrorTip)\b[^'"]*['"][^>]*)>([\s\S]*?)</\1\s*>""", RegexOption.IGNORE_CASE)
    fun errorMessage(html: String): String? = banner.findAll(html).map {
        decode(it.groupValues[3].replace(Regex("<[^>]*>"), "")).trim()
    }.firstOrNull(String::isNotEmpty)
    fun parse(html: String): CasLoginForm? {
        val fields = mutableMapOf<String, String>()
        var captcha = false
        var image: String? = null
        for (tag in tags.findAll(html)) {
            val a = attributes(tag.groupValues[2])
            val names = listOfNotNull(a["name"], a["id"]).map(String::lowercase)
            if (names.any { "captcha" in it } || (tag.groupValues[1].equals("img", true) && a["src"].orEmpty().contains("captcha", true))) {
                captcha = true
                if (tag.groupValues[1].equals("img", true)) image = a["src"]
            }
            if (tag.groupValues[1].equals("input", true)) for (name in names) fields[name] = a["value"].orEmpty()
        }
        val execution = fields["execution"]?.takeIf(String::isNotBlank) ?: return null
        val salt = fields["pwdencryptsalt"] ?: fields["pwddefaultencryptsalt"] ?: return null
        return CasLoginForm(execution, salt, fields["lt"].orEmpty(), fields["dllt"] ?: "userNamePasswordLogin",
            fields["cllt"] ?: "userNameLogin", fields["_eventid"] ?: "submit", fields["rmshown"] ?: "1",
            captcha, image, errorMessage(html))
    }
}
