# Issue 16 意见反馈共享契约

`com.ujsbox.feature.feedback` 由 UJSBoxShared 导出。每个应用进程共用同一 AppContainer。Swift 签名按 SKIE 推导，须在 macOS CI 核验。

## 双端接入

```kotlin
// 原生壳新增构造方法，保留既有签名
PlatformDependencies(database, network, laundrySigner, laundryOrderAuthority, laundryPhoneBrand,
    feedbackRelayEndpoint = FeedbackRelayEndpointConfig(baseUrl = FEEDBACK_RELAY_URL, allowDebugLocalHttp = isDebug))
// AppContainer
val feedbackReplyMonitor: FeedbackReplyMonitor
fun makeFeedbackViewModel(): FeedbackViewModel

// FeedbackViewModel
val listState: StateFlow<FeedbackListUiState>
val composerState: StateFlow<FeedbackComposerUiState>
val detailState: StateFlow<FeedbackDetailUiState?>
val relaySettings: StateFlow<FeedbackRelaySettingsState>
val summaryState: StateFlow<FeedbackWatchUiState>
fun onEvent(event: FeedbackUiEvent)
fun setDebugRelayBaseUrl(url: String?)
suspend fun localAttachmentBytes(attachmentId: String): ByteArray?

// FeedbackReplyMonitor
val state: StateFlow<FeedbackWatchUiState>
suspend fun checkAndSync(source: FeedbackSyncSource, force: Boolean = false): FeedbackSyncOutcome
suspend fun registerPushToken(platform: String, token: String): Boolean
```

```swift
let config = FeedbackRelayEndpointConfig(baseUrl: relayUrl, fallbackGitHubIssuesUrl: "https://github.com/tlwsy/ujs-box/issues/new/choose", allowDebugLocalHttp: isDebug)
let dependencies = PlatformDependencies(database: database, network: network, laundrySigner: signer, laundryOrderAuthority: authority, laundryPhoneBrand: "Apple", feedbackRelayEndpoint: config)
let vm = container.makeFeedbackViewModel()
let monitor = container.feedbackReplyMonitor
vm.onEvent(event: FeedbackUiEventSetDeviceInfo(info: FeedbackDeviceInfo(appVersion: version, osVersion: os, deviceModel: model)))
vm.onEvent(event: FeedbackUiEventLoadInitial.shared)
vm.onEvent(event: FeedbackUiEventSetCategory(category: .bug))
vm.onEvent(event: FeedbackUiEventSetDescription(description: text))
vm.onEvent(event: FeedbackUiEventAddAttachment(bytes: bytes, contentType: "image/jpeg"))
vm.onEvent(event: FeedbackUiEventSubmit.shared)
vm.onEvent(event: FeedbackUiEventOpenDetail(id: id))
vm.onEvent(event: FeedbackUiEventSetFollowUpText(text: text))
vm.onEvent(event: FeedbackUiEventSendFollowUpComment.shared)
vm.setDebugRelayBaseUrl(url: overrideUrl)
let preview = try await vm.localAttachmentBytes(attachmentId: id)
let outcome = try await monitor.checkAndSync(source: .background, force: false)
let registered = try await monitor.registerPushToken(platform: "ios", token: token)
// FeedbackViewModel
var listState: SkieSwiftStateFlow<FeedbackListUiState> { get }
var composerState: SkieSwiftStateFlow<FeedbackComposerUiState> { get }
var detailState: SkieSwiftOptionalStateFlow<FeedbackDetailUiState> { get }
var relaySettings: SkieSwiftStateFlow<FeedbackRelaySettingsState> { get }
var summaryState: SkieSwiftStateFlow<FeedbackWatchUiState> { get }
// FeedbackReplyMonitor
var state: SkieSwiftStateFlow<FeedbackWatchUiState> { get }
func checkAndSync(source: FeedbackSyncSource, force: Bool) async throws -> FeedbackSyncOutcome
func registerPushToken(platform: String, token: String) async throws -> Bool
```

Swift 事件构造方法统一为 FeedbackUiEvent 加下表子类型名与同名参数，单例用 .shared。列表子类型用 FeedbackListUiStateLoading、Empty、Error、Content、Maintenance 同前缀。枚举用 lowerCamelCase，Int 与 Long 分别为 Int32 和 Int64，可空数字用 KotlinInt? 和 KotlinLong?，ByteArray 用 KotlinByteArray，List<T> 用 [T]。读取正文请用 bodyText 避开 NSObject.description。其余只读属性与下方同名。

- 原生进入页面派发 LoadInitial，提供经用户可见的应用版本、系统版本和设备型号 SetDeviceInfo。只传产品型号，禁止用户命名设备、标识符和日志。显示 publicDisclosure、screenshotReminder 和 clearDataWarning。提交前移除图片元数据，压缩至每张 300 KiB 以内，最多三张。客户端本地硬上限 400 KiB，超过 D1 上限时需要移除或改用 R2。关闭开关会省略设备数据。提交入队后 lastEnqueuedLocalId 变化且草稿清空。
- 列表链接 `ujsbox://feedback`，详情 `ujsbox://feedback?id=<localIdOrRemoteId>`。解码一次，传 OpenDetail，进入即标记已读。退出发 CloseDetail。详情从 ticket 读取 comments 和 pendingComments。状态依序为待发送、待处理、已回复、已关闭。未配置仍允许离线提交，保留 PENDING 并提供 fallbackGitHubUrl。维护时显示 notice 并停止联网。
- 系统网络恢复派发 NetworkRestored 或以 NETWORK_RESTORED 调 monitor。前台唤醒用 FOREGROUND_AUTO。手动刷新用 Refresh。观察 state.ready，按 shouldRunBackgroundChecks 和 recommendedIntervalMinutes 安排或取消 JobScheduler / BGAppRefreshTask。后台只投递非空 notification，禁止自行从未读数生成重复通知。推送注册仅预留，平台 android 或 ios。
- 匿名身份隔离到中继地址。仅信任构建或手动调试指定的 HTTPS 源，禁止由外部链接设置。显式允许调试时仅 localhost、127.0.0.1、10.0.2.2 可用 HTTP。开发机使用独立测试数据。

## 生产域名迁移与失败恢复（Issue 46）

双端继续使用原有的 `FeedbackRelayEndpointConfig`、`FeedbackUiEvent`、各 UiState 和 `FeedbackError` 枚举。直接展示共享的 `error.message` 与待发送项的 `lastErrorMessage`。NETWORK、TIMEOUT、SERVER 文案分别说明连接失败、超时、服务不可用和本机待发送队列的自动重试。AppContainer 注入 diagnosticLogStore，保留 FeedbackReplyMonitor 六参数构造，新增末尾可选参数 diagnostics。

仅在无调试覆盖且构建配置为 `https://ujsbox-feedback.487965.xyz` 时，接收旧源 `https://ujsbox-feedback.forupage.workers.dev` 的数据。首次使用新源身份时，仅在目标键不存在且旧身份有效时复制安全存储中的匿名身份，保留原键供回滚。历史和待发送项按 localId 或 remoteFeedbackId 合并，保留已有目标记录与未发送追评，移除旧桶并重置游标。已上传附件沿用 remoteAttachmentId，旧链接待全量刷新后由新源返回。调试覆盖不能触发迁移。

| 操作 | 连接超时 | 请求与套接字超时 |
|---|---|---|
| 拉取更新、登记推送 | 10 秒 | 20 秒 |
| 上传截图 | 12 秒 | 45 秒 |
| 提交、追评 | 12 秒 | 35 秒 |

仅网络故障、超时及临时 502/503/504 允许 800 毫秒后再试一次，原样复用请求与客户端幂等 ID。取消、维护、4xx、配置错误和明确的 GitHub 拒绝不触发本次请求内重试。后续同步仍按本机队列恢复。写入结果不明时中继保留预约并查找机器人标记，找不到时返回 409。

诊断标签 `feedback`，每次尝试或迁移只记录 stage、outcome、status、code、attempt、ms 和 host。仅记录已知错误码，缺失或不可信时使用 none。为兼容全局敏感词过滤，`github_token_*` 在诊断里显示为 `github_install_*`。禁止附带路径、原始错误、正文、标识、凭据、设备信息或附件。

## Relay v1

HTTPS 请求带 X-Submitter-Id（随机 UUIDv4）及 Authorization: Bearer 加 64 位小写十六进制随机令牌。首次写入以 D1 唯一键原子绑定 SHA-256 摘要。之后校验相同身份，冲突返回 401。未注册身份的读取无数据。凭据只存 FEEDBACK 系统安全存储，绝不写日志、普通缓存、GitHub 或其他域。随机身份防猜测，首次绑定依赖 TLS 与 UUID 保密，窃取 bearer 可冒用，幂等键只防重复写入。清除凭据后不可凭 ID 找回。截图 URL 为公开分享能力链接，持有者可读取并缓存。不要提交敏感内容。

所有时间均为 Unix 毫秒。除图片外均为 JSON，枚举为小写，失败返回 {error}，限流 429 带 Retry-After。路径如下。

| 方法与路径 | 请求与返回 |
|---|---|
| GET /v1/health | 公开，返回 {ok,storageMode} |
| POST /v1/attachments | 原始 JPEG/PNG，X-Client-Attachment-Id 为 UUIDv4，返回 {attachmentId,url,byteSize,contentType}。D1 300 KiB，R2 2 MiB |
| GET /v1/attachments/:id?token=… | 仅验证签名链接，返回图片 |
| POST /v1/feedback | {clientSubmissionId,category,title,description,deviceInfo?,attachmentIds}，标题 1–120，正文 1–5000，设备各字段最多 80，返回 Ticket |
| GET /v1/feedback?since=0 | 返回 {items: Ticket[],serverTimeEpochMillis,hasMore}。每页最多 18 条，按更新时间升序。服务器返回本页最后一个更新时间作为下次游标，空页沿用旧值。hasMore 为真时继续获取，重复项按 ID 合并 |
| GET /v1/feedback/:id | 返回 Ticket，含完整评论时间线 |
| POST /v1/feedback/:id/comments | {clientCommentId,body}，正文 1–2000，返回 Comment，关闭项重新打开，垃圾反馈禁止追评 |
| PUT /v1/devices/push-token | {platform,token}，返回 {ok} |
| POST /v1/webhooks/github | GitHub 原始请求体，X-Hub-Signature-256 验签，处理 issues 和 issue_comment |

Ticket 为 {id,clientSubmissionId,category,title,description,deviceInfo?,status,issueNumber,issueUrl,isSpam,createdAtEpochMillis,updatedAtEpochMillis,attachments,comments}。attachments 为上传结果另加 clientAttachmentId。Comment 为 {id,clientCommentId?,authorRole,authorLabel,body,createdAtEpochMillis,updatedAtEpochMillis}。提交与追评均按客户端 UUIDv4 去重，重试沿用相同 ID。上传确认后删除本地字节，服务只将图片链接写入 GitHub。回复、状态和已删除评论以每个变动 Ticket 的完整时间线为准，spam 或 invalid 禁止提醒。

## Kotlin 与 Swift 字段对照

```kotlin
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

```
