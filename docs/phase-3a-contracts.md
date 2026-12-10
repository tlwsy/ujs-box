# Phase 3A · 学校业务共享契约

Android 和 iOS 通过 `AppContainer` 创建并持有两个 ViewModel。原生视图在主线程发送事件。零参数 `AcademicViewModel()` 和 `PortalViewModel()` 保留给 Phase 1 预览，初态为 `Empty`。生产工厂注入共享的校园会话客户端、真实仓库和独立缓存命名空间。

## Kotlin · 壳工程入口

```kotlin
// AppContainer
val campusSessionClient: CampusSessionClient
fun makeAcademicViewModel(): AcademicViewModel
fun makePortalViewModel(): PortalViewModel

// AcademicViewModel
val state: StateFlow<AcademicUiState>
fun onEvent(event: AcademicUiEvent)

// PortalViewModel
val state: StateFlow<PortalUiState>
val activeLaunchPlan: StateFlow<PortalLaunchPlan?>
fun onEvent(event: PortalUiEvent)
```

### 教务

```kotlin
enum class AcademicTab { TIMETABLE, GRADES, EXAMS }
data class AcademicTerm(val academicYear: Int, val semesterCode: String, val displayLabel: String)
data class CourseBlockSummary(val courseId: String, val title: String, val room: String,
    val weekday: Int, val firstPeriod: Int, val periodCount: Int, val teacher: String = "",
    val weeksLabel: String = "", val weeks: List<Int> = emptyList())
data class GradeItem(val courseId: String, val courseName: String, val termLabel: String,
    val credit: Double, val scoreText: String, val gradePoint: Double?, val isPassed: Boolean)
data class ExamItem(val examId: String, val courseName: String, val examTimeText: String,
    val location: String, val seatNumber: String, val termLabel: String)
data class AcademicSnapshot(val term: AcademicTerm, val courses: List<CourseBlockSummary>,
    val grades: List<GradeItem>, val exams: List<ExamItem>, val updatedAtEpochMillis: Long)

sealed interface AcademicUiState {
    data object Loading : AcademicUiState
    data object Empty : AcademicUiState
    data class Error(val error: DomainError) : AcademicUiState
    data class VpnConflict(val error: DomainError.VpnConflict) : AcademicUiState
    data class Content(val selectedWeek: Int, val courses: List<CourseBlockSummary>,
        val activeTab: AcademicTab = AcademicTab.TIMETABLE, val termLabel: String = "",
        val grades: List<GradeItem> = emptyList(), val exams: List<ExamItem> = emptyList(),
        val isOfflineCached: Boolean = false, val inlineNotice: String? = null) : AcademicUiState
}
```

`AcademicUiEvent` 支持 `Refresh`、`SelectWeek(week: Int)`、`JumpToToday`、`SelectTab(tab: AcademicTab)`、`SelectTerm(year: Int, semesterCode: String)`、`RetryAfterVpnConflict`、`IgnoreVpnConflictAndRetry` 和 `DebugSetState(preset: AcademicPreset)`。

- 学年以起始年份表示。`AcademicTerm.forSemester(2026, "3")` 对应 `2026-2027 第一学期`，`"12"` 对应第二学期。默认按上海日期估计学期，9 月至次年 1 月为第一学期，2 至 8 月为第二学期。用户可以切换学期。
- `courses` 包含该学期全部课程块。按选中周展示时，保留 `weeks.isEmpty()` 或 `selectedWeek in weeks` 的课程。星期从 1（周一）到 7（周日）。`SelectWeek` 的有效范围是 1 至 30。`JumpToToday` 保留 Phase 1 的第 1 周行为，精确校历起始日尚未接入。
- 仓库先读取 `ACADEMIC` 中该登录、该学期的快照，再请求课程、分页成绩及分页考试。三组都成功才覆盖缓存。普通网络失败时保留缓存并在 `Content.inlineNotice` 解释原因。VPN 冲突进入可重试的 `VpnConflict`，CAS 登录表单或 401 进入 `Error(AuthExpired)`。这两种情况均保留数据库快照。切换账号或登出会使原快照的随机索引失效。
- 切换标签不会发出 HTTP 请求。三组数据均为空才进入 `Empty`。单个空标签由壳工程在 `Content` 内展示。

### 门户

```kotlin
data class PortalServiceEntry(val serviceId: String, val title: String, val subtitle: String,
    val targetUrl: String = "")
data class PortalLaunchPlan(val serviceId: String, val title: String, val resolvedUrl: String,
    val viaWebVpn: Boolean, val syncedCookies: List<SyncedWebCookie>)
data class SyncedWebCookie(val name: String, val value: String, val domain: String, val path: String,
    val secure: Boolean, val httpOnly: Boolean)
```

`PortalUiState` 包括 `Loading`、`Empty`、`Error(error: DomainError)`、`VpnConflict(error: DomainError.VpnConflict)`、`Content(services: List<PortalServiceEntry>)`。`PortalUiEvent` 支持 `Refresh`、`OpenService(serviceId: String)`、`DismissLaunchPlan`、`RetryAfterVpnConflict`、`IgnoreVpnConflictAndRetry` 和 `DebugSetState(preset: PortalPreset)`。两个模块均保留 `LOADING / EMPTY / ERROR / VPN_CONFLICT / CONTENT` 预览枚举。

生产门户初态直接显示 `ehall / jwc / lib / card / cas`。`PORTAL` 只保存上次成功打开的服务 ID，刷新时探测该入口。`OpenService` 的实际网络路由决定 `viaWebVpn`，包括 AUTO 直连失败后切换至 WebVPN 的情况。VPN 冲突重试会重放原操作，忽略只影响本次操作。

## Swift · SKIE 壳工程调用

`import UJSBoxShared`。下面的 Swift 调用沿用 Phase 1 的生成命名。Windows 未生成 Apple framework，macOS CI 应编译这些调用并确认生成接口。

```swift
let academic: AcademicViewModel = container.makeAcademicViewModel()
let portal: PortalViewModel = container.makePortalViewModel()
academic.onEvent(event: AcademicUiEventSelectTab(tab: .grades))
academic.onEvent(event: AcademicUiEventSelectTerm(year: Int32(2026), semesterCode: "3"))
academic.onEvent(event: AcademicUiEventSelectWeek(week: Int32(5)))
academic.onEvent(event: AcademicUiEventRefresh.shared)
portal.onEvent(event: PortalUiEventOpenService(serviceId: "lib"))

// In a lifecycle-bound Task, sibling to the task observing portal.state.
for await pending in portal.activeLaunchPlan {
    guard let plan: PortalLaunchPlan = pending else { continue }
    // Native handler applies plan.syncedCookies, then navigates to plan.resolvedUrl.
    await openCampusWebView(plan)
    portal.onEvent(event: PortalUiEventDismissLaunchPlan.shared)
}
```

`openCampusWebView(_:)` 是由原生壳实现的处理函数。`for await state in academic.state` 与 `portal.state` 的元素类型分别为 `AcademicUiState` 和 `PortalUiState`。两个状态均用 `switch onEnum(of: state)`，分支为 `.loading`、`.empty`、`.error(let value)`、`.vpnConflict(let value)`、`.content(let value)`。

| Swift 成员 | 参数或返回值 |
| --- | --- |
| `AcademicUiEventSelectTab(tab:)` | `AcademicTab`，取 `.timetable`、`.grades`、`.exams` |
| `AcademicUiEventSelectTerm(year:semesterCode:)` | `Int32, String` |
| `AcademicUiEventSelectWeek(week:)` | `Int32` |
| `AcademicUiEventJumpToToday.shared`、`AcademicUiEventRefresh.shared` | 单例事件 |
| `AcademicUiEventRetryAfterVpnConflict.shared`、`AcademicUiEventIgnoreVpnConflictAndRetry.shared` | 单例事件 |
| `PortalUiEventOpenService(serviceId:)` | `String` |
| `PortalUiEventDismissLaunchPlan.shared`、`PortalUiEventRefresh.shared` | 单例事件 |
| `PortalUiEventRetryAfterVpnConflict.shared`、`PortalUiEventIgnoreVpnConflictAndRetry.shared` | 单例事件 |
| `AcademicUiEventDebugSetState(preset:)`、`PortalUiEventDebugSetState(preset:)` | 对应预览枚举 `.loading / .empty / .error / .vpnConflict / .content` |

`Content`、课程、成绩、考试和门户模型沿用上述 Kotlin 属性名。整型标量为 `Int32`，快照时间戳为 `Int64`，`weeks` 内的 Kotlin 整数通过 `.intValue` 读取，`gradePoint` 通过 `?.doubleValue` 读取。`inlineNotice` 为 `String?`。

## 校园会话和 WebView 移交

```kotlin
interface CampusSessionClient {
    val sessionState: StateFlow<CampusAuthSessionState>
    val networkMode: StateFlow<CampusNetworkMode>
    val cacheScope: StateFlow<String?>
    suspend fun get(campusUrl: String, ignoreVpnConflict: Boolean = false): CampusResponse
    suspend fun postForm(campusUrl: String, formParams: Map<String, String>,
        ignoreVpnConflict: Boolean = false): CampusResponse
    fun resolveTargetUrl(campusUrl: String): String
    suspend fun exportCookiesForUrl(targetUrl: String): List<SyncedWebCookie>
}
```

`resolveTargetUrl` 在 AUTO 和 CAMPUS_DIRECT 下返回直连入口，在 WEBVPN 下返回已校验的网关地址。实际探测可以在 AUTO 下改变路由，因此 WebView 使用 `plan.resolvedUrl`。会话客户端对每次请求和每个跳转检查 HTTPS、443 端口及学校子域，拒绝带用户信息的 URL。网关 URL 还会校验还原出的上游。普通 HTTP 错误在响应的 `statusCode` 中返回，`requiresLogin` 标记 CAS 登录表单。`CampusFailure.error` 携带网络、超时或 VPN 冲突领域错误。

WebView 仅在校内专用 WebView 会话中使用 `syncedCookies`。以 `resolvedUrl` 为来源逐个设置 host-only Cookie，保留给定 path、secure、httpOnly，等待写入完成后再导航。`domain` 已收窄到请求主机，Android 写入时省略 `Domain` 扩域属性。在网关模式只同步网关目标路径匹配的 Cookie。页面导航也须逐次校验学校目标和网关上游。禁止记录、分析上报或持久化启动计划，关闭、登出或切换账号时清理原生校园 WebView 会话。

## 验证范围

2026-12-10 在 Windows、JDK 21.0.10 上运行 `verifyModuleBoundaries`、`testAndroidHostTest --rerun-tasks` 和 `:androidApp:assembleDebug`。三项均通过。19 份 JUnit XML 共 53 项测试，失败、错误和跳过均为 0。Android 调试构建的 Kotlin 编译警告为 0。模拟请求覆盖 CAS 跳转、AUTO 回退、Cookie 范围与非法目标，SQLite 内存数据库覆盖分页结果、部分请求失败、离线读取及退出后的账号隔离。线上 UJS 响应和原生 WebView 的端到端移交仍需设备验证。
