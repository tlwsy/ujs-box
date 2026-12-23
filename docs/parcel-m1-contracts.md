# 驿站取件 M1 双端接入契约

共享包为 `com.ujsbox.feature.parcel`，iOS 由 `UJSBoxShared` 统一导出。服务键、首页卡片键和远程开关键都是 `parcel`。旧首页偏好会在末尾追加卡片，保留既有顺序和显隐设置。壳工程从 `AppContainer.makeParcelViewModel(): ParcelViewModel` 创建实例，首页与详情页可分别订阅同一容器内的共享记录。

## 双端入口

```kotlin
class ParcelModuleEntry(config: RemoteConfigStore) : CampusModuleEntry
class ParcelRepository(cache: NamespacedCacheStore)
class ParcelViewModel(entry: ParcelModuleEntry, repository: ParcelRepository) : ViewModel {
    val state: StateFlow<ParcelUiState>
    val headline: StateFlow<ParcelHeadlineSnapshot>
    fun onEvent(event: ParcelUiEvent)
    fun previewSmsImport(rawText: String): List<ParsedParcelDraft>
}
object ParcelSmsParser {
    fun parse(rawText: String): List<ParsedParcelDraft>
}
```

在主线程派发事件，Android 按生命周期收集，iOS 通过 SKIE 订阅并在页面销毁时取消。Swift 调用含默认值的事件构造器时显式传入全部参数，空消息传 `nil`。首次打开默认展示淘宝身份码。空列表由 `Content` 内的空数组表示，保留官方入口和手动添加。读取失败进入 `Error`，派发 `Refresh` 重读。写入失败保留原记录并给出 `inlineError`。本地操作成功后可用 `DismissNotice` 清除提示。

## 状态与事件签名

```kotlin
enum class ParcelTab { IDENTITY_CODE, PICKUP_CODES }
enum class ParcelIdentitySource { TAOBAO, CAINIAO }
enum class ParcelPickupStatus { PENDING, PICKED_UP }
enum class ParcelRecordSource { MANUAL, SMS_PASTE }
enum class ParcelOverdueLevel { NORMAL, SOON, OVERDUE }
enum class ParcelWebSessionPhase { IDLE, LOADING, LOGIN_REQUIRED, CHALLENGE_REQUIRED, READY, EXPIRED, ERROR }

data class ParcelRecord(
    val id: String,
    val pickupCode: String,
    val stationName: String,
    val courier: String,
    val shelfOrLocker: String,
    val note: String,
    val arrivedAtEpochMillis: Long,
    val pickedUpAtEpochMillis: Long?,
    val status: ParcelPickupStatus,
    val source: ParcelRecordSource,
    val overdueLevel: ParcelOverdueLevel,
)

data class ParcelStationGroup(val stationName: String, val parcels: List<ParcelRecord>)
data class ParsedParcelDraft(
    val pickupCode: String,
    val stationName: String,
    val courier: String,
    val shelfOrLocker: String,
)

data class ParcelHeadlineSnapshot(
    val pendingCount: Int,
    val overdueCount: Int,
    val latestParcel: ParcelRecord?,
    val isMaintenance: Boolean,
)

sealed interface ParcelUiState {
    data object Loading : ParcelUiState
    data class Maintenance(val notice: MaintenanceNotice) : ParcelUiState
    data class Error(val error: DomainError) : ParcelUiState
    data class Content(
        val activeTab: ParcelTab = ParcelTab.IDENTITY_CODE,
        val identitySource: ParcelIdentitySource = ParcelIdentitySource.TAOBAO,
        val pendingParcels: List<ParcelRecord> = emptyList(),
        val pickedUpParcels: List<ParcelRecord> = emptyList(),
        val stationGroups: List<ParcelStationGroup> = emptyList(),
        val pendingCount: Int = 0,
        val overdueCount: Int = 0,
        val showPickedUp: Boolean = false,
        val identityWebPhase: ParcelWebSessionPhase = ParcelWebSessionPhase.IDLE,
        val identityWebMessage: String? = null,
        val officialParcelsPhase: ParcelWebSessionPhase = ParcelWebSessionPhase.IDLE,
        val officialParcelsMessage: String? = null,
        val hasOfficialSessionHint: Boolean = false,
        val scanCodeVisible: Boolean = false,
        val logoutRequestToken: Long = 0,
        val isLoggingOutOfficialSession: Boolean = false,
        val inlineNotice: String? = null,
        val inlineError: String? = null,
    ) : ParcelUiState
}

sealed interface ParcelUiEvent {
    data class SelectTab(val tab: ParcelTab) : ParcelUiEvent
    data class SelectIdentitySource(val source: ParcelIdentitySource) : ParcelUiEvent
    data class ImportFromText(val rawText: String) : ParcelUiEvent
    data class AddManualParcel(
        val pickupCode: String, val stationName: String, val courier: String, val shelfOrLocker: String, val note: String,
    ) : ParcelUiEvent
    data class UpdateParcel(
        val id: String, val pickupCode: String, val stationName: String, val courier: String,
        val shelfOrLocker: String, val note: String,
    ) : ParcelUiEvent
    data class MarkPickedUp(val id: String) : ParcelUiEvent
    data class RestorePending(val id: String) : ParcelUiEvent
    data class DeleteParcel(val id: String) : ParcelUiEvent
    data object ClearPickedUp : ParcelUiEvent
    data object ToggleShowPickedUp : ParcelUiEvent
    data class ReportIdentityWebPhase(val phase: ParcelWebSessionPhase, val message: String? = null) : ParcelUiEvent
    data class ReportOfficialParcelsPhase(val phase: ParcelWebSessionPhase, val message: String? = null) : ParcelUiEvent
    data class ReportScanCodeVisibility(val visible: Boolean) : ParcelUiEvent
    data object RequestLogoutOfficialSession : ParcelUiEvent
    data class CompleteLogoutOfficialSession(
        val token: Long, val success: Boolean, val message: String? = null,
    ) : ParcelUiEvent
    data object DismissNotice : ParcelUiEvent
    data object Refresh : ParcelUiEvent
}
```

- 仅在用户主动粘贴后调用预览，确认后传 `ImportFromText`。不监听剪贴板，不读取系统短信，不保存原文。识别到多码逐条生成草稿。柜号和格口按 `7号柜 23-32` 合并，缺失字段为空字符串。用户可编辑识别结果。
- 手动添加与粘贴导入均按规范化取件码和站名对待取记录去重。忽略首尾连字符、大小写与站名空白。已取历史不阻止再次使用相同取件码。按到件时间倒序分组，首页最新记录取自待取列表，已取列表按取件时间倒序。
- 到件时间为添加或导入时的本地时钟。满 48 小时进入 `SOON`（临近滞留），满 72 小时进入 `OVERDUE`（建议尽快取件，避免退回）。仅后者计入 `overdueCount`。共享层在下一阈值自动重算，恢复前台可发 `Refresh` 校准时间。
- `StorageNamespace.PARCEL` 仅使用 `parcels.v1`（本地取件记录 JSON）和 `official_session_hint.v1`（布尔值）。该缓存不提供凭据保险箱能力。取件记录含个人信息，禁止记录日志、上报、跨域复用或上传。官方身份码、图片、手机号、会话、验证码及登录凭据均禁止写入。
- 远程配置示例为 `{"modules":[{"key":"parcel","active":false,"title":"临时维护","message":"请稍后重试"}]}`。维护时收起网页、禁止导入和编辑，首页只展示维护信息。空公告使用本地文案，未提供或不符合允许列表的回退地址使用官方淘宝身份码 HTTPS 入口。仅在用户主动选择后于隔离网页中打开。

## 官方页面与导航

```kotlin
enum class ParcelNavigationDecision { ALLOW_CONTENT, ALLOW_AUTH_OR_CHALLENGE, BLOCK_EXTERNAL }

object ParcelWebPolicy {
    const val TAOBAO_IDENTITY_URL = "https://pages-fast.m.taobao.com/wow/z/uniapp/1011717/last-mile-fe/end-collect-platform/identity-code"
    const val TAOBAO_PARCELS_URL = "https://pages-fast.m.taobao.com/wow/z/uniapp/1100333/last-mile-fe/m-end-school-tab/home"
    const val TAOBAO_ADD_PACKAGE_URL = "https://pages-fast.m.taobao.com/wow/z/uniapp/1011717/last-mile-fe/end-collect-platform/school-search-ssr?from=XY&openFrom=emptyPackage"
    const val CAINIAO_IDENTITY_URL = "https://page.cainiao.com/cn-app-web/identity-code/index.html#/"
    fun isAllowedNavigationUrl(raw: String): Boolean
    fun isAuthOrChallengeUrl(raw: String): Boolean
    fun isTaobaoIdentityEntry(raw: String): Boolean
    fun isTaobaoParcelsEntry(raw: String): Boolean
    fun isCainiaoIdentityEntry(raw: String): Boolean
    fun classifyNavigation(raw: String): ParcelNavigationDecision
}
```

1. 每次顶层导航、重定向、新窗口请求均先用原始 URL 调用 `classifyNavigation`。只允许 HTTPS、默认端口或显式 443，域名限于 taobao.com、tmall.com、alipay.com、cainiao.com、alibaba.com 及其子域。长度上限 8192，拒绝用户信息、控制符、空白、反斜线和非标准主机。禁止转交外部 App、Intent 或自定义协议。
2. `BLOCK_EXTERNAL` 取消导航。`ALLOW_AUTH_OR_CHALLENGE` 保留官方流程，登录、短信和滑块全部由原网页处理。回到匹配入口后再启用投影。`ALLOW_CONTENT` 仍需精确匹配入口路径才可以注入。淘宝入口同时支持 pages.m.taobao.com。添加包裹、搜索、绑定手机及其他页面保留官方交互。
3. 仅使用本模块专用的 WebView profile / WKWebsiteDataStore。切断与系统默认、校内和其他模块的 Cookie 共享。禁止读取、复制、注入或导出 Cookie，禁止原生登录代理、JS 消息接口、页面抓取、截图识码和整页调试日志。未配置独立存储时保留本地取件功能并提示网页不可用。

## 投影及回调顺序

```kotlin
object ParcelProjectionScripts {
    fun buildIdentityProbeAndProjectScript(
        source: ParcelIdentitySource, isDark: Boolean, reducedMotion: Boolean,
    ): String
    fun buildParcelsProbeAndProjectScript(isDark: Boolean): String
    val SCAN_CODE_VISIBILITY_SCRIPT: String
}
```

- 在匹配入口的主框架加载完成后执行脚本，SPA 内容更新、主题或减弱动态效果变化时可重复执行。探测结果是 JSON 字符串，例如 `{"phase":"ready","scanCodeVisible":true,"expanded":false}`。Android 的 evaluateJavascript 外层另有一层 JSON 字符串编码，先解开再解析。WKWebView 的 evaluateJavaScript 直接得到字符串。WKUserScript 仅负责注入，读取结果时仍需单独执行。仅接收下表有限状态和两个布尔量，未知结果按加载中处理，超时或执行失败报告 `ERROR` 并展示重试。
- 当前导航、来源和 WebView 实例均匹配时才派发网页事件。身份码先发 `ReportIdentityWebPhase`，再发 `ReportScanCodeVisibility`。包裹页面仅发 `ReportOfficialParcelsPhase`。切换来源、导航离开、后台或注销后丢弃旧回调，并停止探测。所有消息仅传固定本地文案，禁止传入网页内容、URL 或异常原文。

| phase | ParcelWebSessionPhase |
| --- | --- |
| loading | LOADING |
| login | LOGIN_REQUIRED |
| challenge | CHALLENGE_REQUIRED |
| ready | READY |
| expired | EXPIRED（仅身份码） |

- 身份码在网页内保持白底，点击旋转放大，再次点击恢复。`expanded` 只描述当前网页布局。刷新执行 `window.__ujsboxParcelRefresh && window.__ujsboxParcelRefresh()`，仅点击官方刷新控件。轻量探测 `SCAN_CODE_VISIBILITY_SCRIPT` 返回字符串 `"true"` 或 `"false"`，检查已标记的活动图像是否加载、显示且完整位于视口。仅在身份码页处于前台且 READY 时使用。无需监听页面文本或读取图片数据。
- 任一页面 READY 后设置提示位。该提示不能作为登录证明。用户确认退出后发 `RequestLogoutOfficialSession`。仅在 `isLoggingOutOfficialSession` 为真时按新 `logoutRequestToken` 执行一次本模块网页数据清理。回传 `CompleteLogoutOfficialSession(token, success, message)`。成功清除提示并重置两页，失败展示重试，重复和旧令牌忽略。退出不删除本地取件记录。
- 投影选择器随官方网页变化可能失效。离线 DOM 样例可验证脚本行为，仍需在 Android WebView 与 iOS WKWebView 中用正式页面核对登录、验证、实际条码、京东入站包裹、绑定与搜索。匹配失败时保留官方页面及本地取件入口，避免误报扫码就绪。
