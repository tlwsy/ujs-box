package com.ujsbox.feature.mail

import com.ujsbox.core.common.DomainError

internal val MailEnvelope.singleRecipient: String?
    get() {
        val value = recipientLabel.trim()
        if ('、' in value || ',' in value || ';' in value) return null
        val address = if (value.endsWith('>') && value.count { it == '<' } == 1)
            value.substringAfter('<').dropLast(1) else value
        return address.takeIf(MailDraft::validAddress)
    }

/** In-memory only. Never put a draft into the mailbox cache or navigation arguments. */
@ConsistentCopyVisibility
data class MailDraft internal constructor(
    val recipient: String = "",
    val subject: String = "",
    val body: String = "",
    internal val originalId: String? = null,
    val error: DomainError? = null,
    val unconfirmed: Boolean = false,
    val dirty: Boolean = false,
    val files: List<MailFile> = emptyList(),
    val fileIssue: String = "",
) {
    val remainingBytes get() = MAX_TOTAL - files.sumOf { it.data.size }
    val confirmation get() = buildString {
        append("收件人：$recipient\n主题：$subject")
        if (files.isNotEmpty()) append("\n附件（" + files.size + "）：\n" + files.joinToString("\n") { it.name + " · " + it.sizeLabel })
    }
    val reply get() = originalId != null
    val validation: String get() = when {
        !validAddress(recipient) -> "请输入一个完整的收件地址"
        subject.isBlank() -> "请填写主题"
        subject.length > 200 || subject.any { it.isISOControl() || it == '\u2028' || it == '\u2029' } -> "主题须为单行，不超过 200 个字符"
        body.isBlank() && files.isEmpty() -> "请填写正文或添加附件"
        fileIssue.isNotEmpty() -> "请先处理附件提示"
        body.length > 50_000 || '\u0000' in body -> "请检查正文，最多可输入 5 万个字符"
        else -> ""
    }
    override fun toString() = "MailDraft([REDACTED])"

    internal companion object {
        private val localPart = Regex("[A-Za-z0-9_+%-]+(?:\\.[A-Za-z0-9_+%-]+)*")
        private val label = Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?")
        fun validAddress(value: String): Boolean {
            if (value.length !in 3..254) return false
            val local = value.substringBefore('@')
            val domain = value.substringAfter('@', "").split('.')
            return local.length <= 64 && localPart.matches(local) && domain.size > 1 && domain.all(label::matches)
        }
        fun replyTo(message: MailEnvelope, sent: Boolean): MailDraft {
            val title = message.subject.filterNot(Char::isISOControl).trim()
            return MailDraft(
                recipient = if (sent) message.singleRecipient.orEmpty() else message.senderAddress.takeIf(::validAddress).orEmpty(),
                subject = if (title.startsWith("Re:", true) || title.startsWith("回复：")) title else "Re: $title",
                originalId = message.mailId,
            )
        }
    }
}
