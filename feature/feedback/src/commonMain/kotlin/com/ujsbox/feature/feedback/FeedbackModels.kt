package com.ujsbox.feature.feedback

import com.ujsbox.core.common.*
import kotlinx.serialization.Serializable

class FeedbackModuleEntry(store: RemoteConfigStore) : CampusModuleEntry {
    override val id = ModuleId.FEEDBACK
    override val availability = store.availabilityFor(id)
}

data class FeedbackRelayEndpointConfig(
    val baseUrl: String?,
    val fallbackGitHubIssuesUrl: String = "https://github.com/tlwsy/ujs-box/issues/new/choose",
    val allowDebugLocalHttp: Boolean = false,
)

data class FeedbackRelaySettingsState(
    val effectiveBaseUrl: String?, val debugOverrideUrl: String?, val relayConfigured: Boolean,
    val fallbackGitHubUrl: String,
)

@Serializable enum class FeedbackCategory { BUG, SUGGESTION, OTHER }
@Serializable enum class FeedbackAttachmentStatus { LOCAL_PENDING, UPLOADING, UPLOADED, FAILED }
@Serializable enum class FeedbackOutboxState { PENDING, UPLOADING_ATTACHMENTS, SUBMITTING, ATTACHMENT_FAILED, FAILED, SYNCED }
@Serializable enum class FeedbackTicketStatus { PENDING_SEND, OPEN, REPLIED, CLOSED }
@Serializable enum class FeedbackCommentStatus { PENDING, SENDING, FAILED }
@Serializable enum class FeedbackAuthorRole { SUBMITTER, MAINTAINER }

@Serializable
data class FeedbackDeviceInfo(val appVersion: String, val osVersion: String, val deviceModel: String)

@Serializable
data class FeedbackAttachmentItem(
    val attachmentId: String, val contentType: String, val byteSize: Int,
    val status: FeedbackAttachmentStatus = FeedbackAttachmentStatus.LOCAL_PENDING,
    val remoteAttachmentId: String? = null, val url: String? = null, val lastErrorMessage: String? = null,
)

@Serializable
data class FeedbackDraft(
    val category: FeedbackCategory = FeedbackCategory.BUG, val title: String = "", val description: String = "",
    val includeDeviceInfo: Boolean = true, val attachments: List<FeedbackAttachmentItem> = emptyList(),
) { val bodyText get() = description }

@Serializable
data class FeedbackPendingComment(
    val clientCommentId: String, val body: String, val createdAtEpochMillis: Long,
    val status: FeedbackCommentStatus = FeedbackCommentStatus.PENDING, val lastErrorMessage: String? = null,
)

@Serializable
data class FeedbackComment(
    val id: String, val authorRole: FeedbackAuthorRole, val authorLabel: String, val body: String,
    val createdAtEpochMillis: Long, val updatedAtEpochMillis: Long, val clientCommentId: String? = null,
)

@Serializable
data class FeedbackTicket(
    val localId: String, val category: FeedbackCategory, val title: String, val description: String,
    val deviceInfo: FeedbackDeviceInfo?, val createdAtEpochMillis: Long, val updatedAtEpochMillis: Long,
    val attachments: List<FeedbackAttachmentItem> = emptyList(),
    val remoteFeedbackId: String? = null, val issueNumber: Int? = null, val issueUrl: String? = null,
    val outboxState: FeedbackOutboxState = FeedbackOutboxState.PENDING,
    val ticketStatus: FeedbackTicketStatus = FeedbackTicketStatus.PENDING_SEND,
    val lastErrorMessage: String? = null, val hasUnreadUpdates: Boolean = false, val unreadReplyCount: Int = 0,
    val comments: List<FeedbackComment> = emptyList(), val pendingComments: List<FeedbackPendingComment> = emptyList(),
    val isSpam: Boolean = false,
) { val bodyText get() = description }

enum class FeedbackError(val message: String) {
    UNCONFIGURED("反馈服务尚未配置，内容已保存在本机"),
    MAINTENANCE("反馈服务维护中"), INVALID_ENDPOINT("反馈服务地址无效"),
    STORAGE("本机反馈数据读写失败"), IDENTITY("无法读取或保存匿名身份"),
    NETWORK("无法连接反馈服务，请检查网络。待发送内容已保存在本机，联网后会自动重试"),
    TIMEOUT("反馈请求超时。待发送内容已保存在本机，稍后会自动重试"),
    UNAUTHORIZED("匿名身份验证失败"), RATE_LIMITED("请求过于频繁，请稍后重试"),
    SERVER("反馈服务暂时不可用。待发送内容已保存在本机，稍后会自动重试"), PARSE("无法解析反馈服务响应"),
    INVALID_INPUT("请检查反馈内容和长度"), INVALID_ATTACHMENT("最多 3 张 JPEG 或 PNG 截图，请压缩至每张 300 KB 以内"),
    NOT_FOUND("找不到这条反馈"), REJECTED("反馈服务未接受此请求"),
}

sealed interface FeedbackListUiState {
    data object Loading : FeedbackListUiState
    data object Empty : FeedbackListUiState
    data class Error(val error: FeedbackError) : FeedbackListUiState
    data class Content(val tickets: List<FeedbackTicket>, val refreshing: Boolean, val error: FeedbackError?) : FeedbackListUiState
    data class Maintenance(val notice: MaintenanceNotice) : FeedbackListUiState
}

data class FeedbackComposerUiState(
    val draft: FeedbackDraft, val deviceInfo: FeedbackDeviceInfo?, val validationMessage: String?,
    val submitting: Boolean, val relayConfigured: Boolean, val fallbackGitHubUrl: String,
    val lastEnqueuedLocalId: String?, val error: FeedbackError?,
    val publicDisclosure: String = "反馈、截图和追评将公开发布到 GitHub。",
    val screenshotReminder: String = "请遮挡学号、姓名、二维码等个人信息。",
    val clearDataWarning: String = "清除应用数据可能失去匿名身份和反馈记录，已公开的内容仍会保留。",
) {
    val attachments get() = draft.attachments
    val canSubmit get() = !submitting && validationMessage == null
}

data class FeedbackDetailUiState(
    val ticket: FeedbackTicket?, val followUpText: String, val loading: Boolean, val error: FeedbackError?,
)

enum class FeedbackSyncSource { FOREGROUND_AUTO, BACKGROUND, MANUAL, NETWORK_RESTORED }
data class FeedbackWatchUiState(
    val ready: Boolean = false, val unreadCount: Int = 0, val pendingOutboxCount: Int = 0,
    val activeTicketCount: Int = 0, val shouldRunBackgroundChecks: Boolean = false,
    val recommendedIntervalMinutes: Int = 60, val lastSyncedAtEpochMillis: Long? = null,
)
data class FeedbackReplyNotification(val id: String, val title: String, val body: String, val deepLink: String)
data class FeedbackSyncOutcome(val notification: FeedbackReplyNotification? = null, val error: FeedbackError? = null)

sealed interface FeedbackUiEvent {
    data object LoadInitial : FeedbackUiEvent
    data object Refresh : FeedbackUiEvent
    data object NetworkRestored : FeedbackUiEvent
    data class SetCategory(val category: FeedbackCategory) : FeedbackUiEvent
    data class SetTitle(val title: String) : FeedbackUiEvent
    data class SetDescription(val description: String) : FeedbackUiEvent
    data class SetIncludeDeviceInfo(val include: Boolean) : FeedbackUiEvent
    data class SetDeviceInfo(val info: FeedbackDeviceInfo) : FeedbackUiEvent
    data class AddAttachment(val bytes: ByteArray, val contentType: String) : FeedbackUiEvent
    data class RemoveAttachment(val attachmentId: String) : FeedbackUiEvent
    data object ClearDraft : FeedbackUiEvent
    data object Submit : FeedbackUiEvent
    data class OpenDetail(val id: String) : FeedbackUiEvent
    data object CloseDetail : FeedbackUiEvent
    data class RetrySubmission(val localId: String) : FeedbackUiEvent
    data class RetryAttachmentUpload(val localId: String, val attachmentId: String) : FeedbackUiEvent
    data class SubmitWithoutFailedAttachments(val localId: String) : FeedbackUiEvent
    data class SetFollowUpText(val text: String) : FeedbackUiEvent
    data object SendFollowUpComment : FeedbackUiEvent
    data class RetryFollowUpComment(val localId: String, val clientCommentId: String) : FeedbackUiEvent
    data class SetDebugRelayBaseUrl(val url: String?) : FeedbackUiEvent
}
