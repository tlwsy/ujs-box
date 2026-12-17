package com.ujsbox.feature.mail

import com.ujsbox.core.common.DomainError
import com.ujsbox.schoolauth.CampusFailure

/** Only retained by the active draft or the outstanding system save dialog. */
class MailFile internal constructor(val name: String, internal val data: ByteArray) {
    val sizeLabel = if (data.size < 1024) data.size.toString() + " B" else ((data.size + 1023) / 1024).toString() + " KB"
    fun copyBytes() = data.copyOf()
    override fun toString() = "MailFile([REDACTED])"
}

internal const val MAX_FILES = 5
internal const val MAX_TOTAL = 10 * 1024 * 1024
internal fun safeMailName(name: String) = name.isNotBlank() && name.length <= 180 &&
    name == name.trim() && !name.startsWith('.') && !name.endsWith('.') &&
    name.none { it.isISOControl() || it in "/\\\":*?<>|" || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }

internal fun MailDraft.attach(name: String, bytes: ByteArray): MailDraft {
    val issue = when {
        !safeMailName(name) -> "请重命名文件，避免特殊字符或过长的名称"
        bytes.isEmpty() -> "无法添加空文件"
        files.size >= MAX_FILES -> "一封邮件最多添加 5 个附件"
        bytes.size > remainingBytes -> "附件合计不能超过 10 MB"
        files.any { it.name.equals(name, true) } -> "已添加同名文件，请先移除或重命名"
        else -> return copy(files = files + MailFile(name, bytes.copyOf()), dirty = true, fileIssue = "", error = null)
    }
    return copy(fileIssue = issue)
}

internal object MailUpload {
    // Never execute a response or submit a path; only the final opaque identifier belongs in the form.
    private val field = Regex("""(?:^|[,{])\s*["']?filename["']?\s*:\s*["']([^"']+)["']""")
    private val id = Regex("[a-zA-Z0-9_.-]{1,255}")
    fun parse(body: String): String {
        val text = body.trim()
        val path = if (text.startsWith("/data/")) text else field.findAll(text).singleOrNull()?.groupValues?.get(1)
        val key = path?.substringAfterLast('/')
        if (path == null || !path.startsWith("/data/") || key == null || !id.matches(key) || key.startsWith('.')) {
            throw CampusFailure(DomainError.ParseFailure("附件上传未确认，邮件未发送"))
        }
        return key
    }
}
