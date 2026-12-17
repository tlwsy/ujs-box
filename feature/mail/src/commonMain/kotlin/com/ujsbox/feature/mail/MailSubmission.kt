package com.ujsbox.feature.mail

/** Submit the campus form, never a URL or arbitrary hidden fields supplied by its HTML. */
internal object MailSubmission {
    private val action = Regex("""(?i)<form\s[^>]*?\baction\s*=\s*["']?/cgi-bin/compose_send(?:["'\s>])""")
    fun hasComposer(body: String) = action.containsMatchIn(body) && "content__html" in body

    fun fields(sid: String, draft: MailDraft, uploads: List<String> = emptyList()): Map<String, String> = buildMap {
        require(uploads.size == draft.files.size && uploads.distinct().size == uploads.size)
        if (uploads.isNotEmpty()) put("cattachelist", uploads.joinToString("|"))
        put("sid", sid)
        put("s", "comm")
        put("actiontype", "send")
        put("sendname", "alias")
        put("acctid", "0")
        put("savesendbox", "1")
        put("sendcharset", "UTF-8")
        put("separatedcopy", "false")
        put("to", draft.recipient)
        put("subject", draft.subject)
        val text = draft.body.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace("\r\n", "\n").replace('\r', '\n').replace("\n", "<br>")
        put("content__html", "<div>$text</div>")
        draft.originalId?.let {
            put("ReAndFw", "reply")
            put("ReAndFwMailid", it)
        }
    }
}
