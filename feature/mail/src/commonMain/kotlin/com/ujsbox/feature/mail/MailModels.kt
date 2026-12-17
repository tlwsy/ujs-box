package com.ujsbox.feature.mail

import com.ujsbox.core.common.DomainError
import kotlinx.serialization.Serializable

@Serializable
data class MailFolder(val id: String, val name: String, val unreadCount: Int, val totalCount: Int) {
    override fun toString() = "MailFolder([REDACTED])"
}
internal class MailFolders(val accountAddress: String, val totalUnread: Int, val folders: List<MailFolder>,
    val sentFolderId: String? = null)
internal class MailPage(
    val messages: List<MailEnvelope>,
    val nextPage: Int,
    // A default used to display a missing flag is never proof of a successful write.
    private val explicitReadFlags: Set<String> = emptySet(),
) {
    fun confirmsReadChange(original: MailEnvelope): Boolean {
        val row = messages.singleOrNull { it.mailId == original.mailId } ?: return false
        return row.mailId in explicitReadFlags && row.folderId == original.folderId && row.isUnread != original.isUnread
    }
}
@Serializable
data class MailEnvelope(
    val mailId: String, val folderId: String, val subject: String, val snippet: String,
    val senderName: String, val senderAddress: String, val displayTime: String, val timestampEpochSec: Long,
    val isUnread: Boolean, val isStarred: Boolean, val hasAttachment: Boolean,
    val recipientLabel: String = "",
) {
    override fun toString() = "MailEnvelope([REDACTED])"
}
class MailAttachment(val name: String, val sizeLabel: String, internal val part: String? = null) {
    val downloadable get() = part != null
    override fun toString() = "MailAttachment([REDACTED])"
}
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

data class MailUiState(
    val loading: Boolean = false, val refreshing: Boolean = false, val error: DomainError? = null,
    val folders: List<MailFolder> = emptyList(), val folderId: String = "", val query: String = "",
    val remoteQuery: String = "", val messages: List<MailEnvelope> = emptyList(), val nextPage: Int = -1,
    val fromCache: Boolean = false, val detail: MailDetail? = null, val detailLoading: Boolean = false,
    val download: MailFile? = null, val downloading: MailAttachment? = null,
    val busy: Boolean = false, val feedback: String = "", val draft: MailDraft? = null,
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
    class Compose(val reply: Boolean) : MailUiEvent
    class EditDraft(val recipient: String? = null, val subject: String? = null, val body: String? = null) : MailUiEvent
    class AddFile(val draft: MailDraft, val name: String, val bytes: ByteArray) : MailUiEvent
    class RemoveFile(val file: MailFile) : MailUiEvent
    class FileIssue(val draft: MailDraft, val message: String) : MailUiEvent
    class Download(val attachment: MailAttachment) : MailUiEvent
    class FinishDownload(val file: MailFile, val saved: Boolean?) : MailUiEvent
    class Send(val confirmed: MailDraft, val ignore: Boolean) : MailUiEvent
    data object DiscardDraft : MailUiEvent
    data object DismissFeedback : MailUiEvent
}
