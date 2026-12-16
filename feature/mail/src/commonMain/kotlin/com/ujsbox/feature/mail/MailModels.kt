package com.ujsbox.feature.mail

import com.ujsbox.core.common.DomainError
import com.ujsbox.schoolauth.SyncedWebCookie
import kotlinx.serialization.Serializable

@Serializable
data class MailFolder(val id: String, val name: String, val unreadCount: Int, val totalCount: Int) {
    override fun toString() = "MailFolder([REDACTED])"
}
internal class MailFolders(val accountAddress: String, val totalUnread: Int, val folders: List<MailFolder>)
internal class MailPage(val messages: List<MailEnvelope>, val nextPage: Int)
@Serializable
data class MailEnvelope(
    val mailId: String, val folderId: String, val subject: String, val snippet: String,
    val senderName: String, val senderAddress: String, val displayTime: String, val timestampEpochSec: Long,
    val isUnread: Boolean, val isStarred: Boolean, val hasAttachment: Boolean,
    val recipientLabel: String = "",
) {
    override fun toString() = "MailEnvelope([REDACTED])"
}
class MailAttachment(val name: String, val sizeLabel: String)
data class MailDetail(
    val envelope: MailEnvelope, val recipients: List<String>, val ccRecipients: List<String>, val sizeLabel: String,
    val sanitizedHtmlBody: String, val plainTextFallback: String, val attachments: List<MailAttachment>,
) {
    override fun toString() = "MailDetail([REDACTED])"
}
class MailHeadlineSnapshot(
    val accountAddress: String = "", val totalUnread: Int = 0, val latestMessages: List<MailEnvelope> = emptyList(),
    val fromCache: Boolean = false, val available: Boolean = false, val lastSyncedAtMillis: Long = 0,
)

// A launch is a one-shot presentation, not a navigation argument or saved state.
class MailWebLaunchPlan internal constructor(val url: String, private val origin: String, val syncedCookies: List<SyncedWebCookie>) {
    fun permitsDocument(candidate: String): Boolean = permits(candidate) &&
        candidate.substringBefore('#') == url.substringBefore('#')

    fun permits(candidate: String): Boolean = candidate.startsWith(origin) &&
        !candidate.removePrefix(origin).startsWith("cgi-bin/readmail", ignoreCase = true) &&
        '%' !in candidate.substringBefore('?').substringBefore('#') &&
        candidate.none { it == '\\' || it.isWhitespace() || it.isISOControl() } &&
        candidate.substringBefore('?').substringBefore('#').split('/').none { it == "." || it == ".." }
}

data class MailUiState(
    val loading: Boolean = false, val refreshing: Boolean = false, val error: DomainError? = null,
    val folders: List<MailFolder> = emptyList(), val folderId: String = "", val query: String = "",
    val remoteQuery: String = "", val messages: List<MailEnvelope> = emptyList(), val nextPage: Int = -1,
    val fromCache: Boolean = false, val detail: MailDetail? = null, val detailLoading: Boolean = false,
    val busy: Boolean = false, val feedback: String = "",
) {
    val visibleMessages: List<MailEnvelope> get() = if (query.isBlank() || query.trim() == remoteQuery) messages else
        messages.filter { "${it.senderName} ${it.senderAddress} ${it.recipientLabel} ${it.subject} ${it.snippet}".contains(query.trim(), true) }
    override fun toString() = "MailUiState([REDACTED])"
}

sealed interface MailUiEvent {
    data object RefreshHeadline : MailUiEvent
    class Refresh(val ignore: Boolean) : MailUiEvent
    class SelectFolder(val id: String) : MailUiEvent
    data object LoadNextPage : MailUiEvent
    class UpdateSearchQuery(val query: String) : MailUiEvent
    data object SubmitSearch : MailUiEvent
    class OpenMessage(val id: String) : MailUiEvent
    data object CloseMessage : MailUiEvent
    class ToggleRead(val id: String) : MailUiEvent
    class ToggleStar(val id: String) : MailUiEvent
    class DeleteMessage(val id: String) : MailUiEvent
    class OpenWebmail(val reply: Boolean) : MailUiEvent
    data object DismissWebmail : MailUiEvent
    data object DismissFeedback : MailUiEvent
}
