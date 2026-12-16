package com.ujsbox.feature.mail

/** Rebuild a small formatting vocabulary; never copy source tags, styles, media or handlers.
 * Text is only emitted into HTML text nodes. Links require a user gesture in the native shell.
 */
internal object MailHtmlSanitizer {
    private val formatting = setOf("p", "br", "div", "span", "blockquote", "pre", "code", "em", "strong", "b", "i", "u",
        "s", "ol", "ul", "li", "hr", "h1", "h2", "h3", "h4", "table", "tr", "td", "th", "tbody", "thead", "a")
    private val hidden = setOf("script", "style", "iframe", "object", "svg", "math", "template", "head")
    private val name = Regex("^/?[a-zA-Z0-9]+")
    private val link = Regex("""\bhref\s*=\s*(['"])(https?://[^\s<>"'\\]+)\1""", RegexOption.IGNORE_CASE)
    private const val document = """<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'"><style>:root{color-scheme:light dark}body{font:1rem/1.55 system-ui;color:CanvasText;background:Canvas;overflow-wrap:anywhere;word-break:break-word}*{max-width:100%}pre{white-space:pre-wrap}table{display:block;overflow-x:auto}a{color:LinkText}</style></head><body>"""
    fun sanitize(raw: String): String = document + rebuild(raw) + "</body></html>"
    fun plainText(raw: String): String = rebuild(raw).replace(Regex("<[^>]*>"), " ").replace("&nbsp;", " ")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&").trim()

    private fun rebuild(raw: String) = buildString {
        var cursor = 0
        var skip: String? = null
        while (cursor < raw.length) {
            val start = raw.indexOf('<', cursor).let { if (it < 0) raw.length else it }
            if (skip == null) appendRange(raw, cursor, start)
            if (start == raw.length) break
            // A comparison in a text node is not an HTML start tag.
            if (raw.getOrNull(start + 1)?.let { it.isWhitespace() || it.isDigit() } == true) {
                if (skip == null) append("&lt;")
                cursor = start + 1
                continue
            }
            val end = raw.indexOf('>', start + 1)
            if (end < 0) {
                if (skip == null) append(raw.substring(start).replace("<", "&lt;"))
                break
            }
            val token = raw.substring(start + 1, end)
            cursor = end + 1
            val tag = name.find(token)?.value?.lowercase() ?: continue
            if (skip != null) {
                if (tag == "/$skip") skip = null
                continue
            }
            if (tag in hidden) { skip = tag; continue }
            if (tag.removePrefix("/") !in formatting) continue
            if (tag == "a") {
                val url = link.find(token)?.groupValues?.get(2) ?: continue
                append("<a rel=\"noreferrer noopener\" href=\"").append(url.replace("&amp;", "&").replace("&", "&amp;")).append("\">")
            } else append("<$tag>")
        }
    }
}
