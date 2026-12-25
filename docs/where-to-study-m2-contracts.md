# 去哪自习 M2 · 图书馆共享契约

适用于 Issue #9 的场馆余量、座位图、预约区热度和本人预约只读展示。模块为 `:feature:library`，Kotlin 包为 `com.ujsbox.feature.library`，由 `UJSBoxShared` 聚合导出。模块完全独立于校内登录、教务和其他业务。

## 接入状态与授权边界

**生产环境未接入服务商正式授权，不能承诺登录后的真实余量或本人预约查询可用。** 两个只读 GraphQL 操作按任务提供的字段实现，使用模拟响应验证，未对江大实例做在线验证。没有预约、抢座、签到、退座、暂离或自动续期操作。

- 首次 `LoadInitial` 没有授权记录时进入 `AuthRequired`，无后台请求。展示 `reason` 和可选的 `authError`，引导用户在微信「江苏大学图书馆」公众号使用座位服务。图书馆授权不应打开校内统一认证。
- `ImportSessionCredential(rawInput)` 仅保留调用签名。任何输入都会返回明确提示，不解析、发送或保存外部登录材料。原生端请勿提供粘贴会话、读取剪贴板或抓取浏览器请求的入口。
- 手动 `Refresh` 或 `Retry` 只发送不带外部身份凭据的固定查询。未授权时服务端可能返回认证错误。HTTP 401、403 或 GraphQL 的授权过期信号进入 `AuthRequired(isExpired = true)`，清空内存中的预约和座位选择。无静默重试。服务器未返回到期时间时 `expiresAtEpochMillis` 为空，不推测两小时有效期。
- `ClearSession` 在维护期间也可用。清除图书馆安全存储、普通缓存、收藏、采样及内存状态，并使共享仓储上的其余实例和进行中的请求失效。
- 正式上线前需由服务商提供面向本应用的授权流程、只读权限、字段与状态码定义。完成授权后再验证真实数据和有效期。当前不应将模拟数据或缓存标为在线结果。

## 创建与订阅

```kotlin
// com.ujsbox.shared.AppContainer
fun makeLibraryViewModel(): LibraryViewModel

class LibraryViewModel(entry: LibraryModuleEntry, repository: LibraryRepository?) : ViewModel {
    constructor(entry: LibraryModuleEntry)
    constructor()
    val state: StateFlow<LibraryUiState>
    val headline: StateFlow<LibraryHeadline>
    fun onEvent(event: LibraryUiEvent)
}
```

生产使用容器工厂。建议首页和详情共享同一实例。主线程派发 `LoadInitial`，重复发送不会重复查询。下拉刷新使用 `Refresh`，失败使用 `Retry`。Android 分别使用 `collectAsStateWithLifecycle()` 订阅，SwiftUI 在独立 `.task` 中以 SKIE 的 `for await` 订阅，按 `onEnum(of:)` 分支处理。Kotlin 非空 Int 对应 Int32，集合内和可空数字按生成的 Kotlin 数字类型解包。时间均为 Unix 毫秒，按上海时区显示日期和时间。

无参构造和仅传 `LibraryModuleEntry` 的构造为本地预览，不联网或写盘。使用 `DebugSetState` 切换示例状态，生产实例忽略该事件。真实维护开关高于示例状态。远程配置键为 `library`，关闭后立即停止当前查询和清空个人展示，恢复后已加载的实例重新读取本地状态。

## 状态

```kotlin
sealed interface LibrarySeatMapUiState {
    data class Loading(val hall: LibraryHallSummary) : LibrarySeatMapUiState
    data class Error(
        val hall: LibraryHallSummary,
        val error: DomainError,
        val message: String,
        val canRetry: Boolean = true,
    ) : LibrarySeatMapUiState
    data class Content(
        val hall: LibraryHallSummary,
        val layout: LibrarySeatLayout,
        val selectedSeatKey: String?,
        val updatedAtEpochMillis: Long,
        val fromCache: Boolean,
        val isRefreshing: Boolean,
    ) : LibrarySeatMapUiState
}

sealed interface LibraryUiState {
    data object Loading : LibraryUiState
    data class Maintenance(val notice: MaintenanceNotice) : LibraryUiState
    data class AuthRequired(
        val isExpired: Boolean,
        val reason: String?,
        val authError: String? = null,
        val lastCachedSummary: LibraryCachedOverview? = null,
    ) : LibraryUiState
    data class Empty(
        val title: String,
        val message: String,
        val updatedAtEpochMillis: Long? = null,
        val fromCache: Boolean = false,
    ) : LibraryUiState
    data class Error(val error: DomainError, val message: String, val canRetry: Boolean = true) : LibraryUiState
    data class Content(
        val halls: List<LibraryHallSummary>,
        val allHallCount: Int,
        val openHallCount: Int,
        val totalAvailableSeats: Int,
        val totalReservedSeats: Int,
        val overallCrowding: LibraryCrowdingAssessment,
        val currentReservation: LibraryReservationSummary?,
        val availableFloors: List<String>,
        val selectedFloor: String,
        val onlyOpenHalls: Boolean,
        val favoriteHallIds: Set<Int>,
        val searchQuery: String,
        val sessionInfo: LibrarySessionInfo,
        val seatMapState: LibrarySeatMapUiState?,
        val dataSourceLabel: String = "我去图书馆（traceint）实时数据",
        val crowdingDisclaimer: String,
        val updatedAtEpochMillis: Long?,
        val fromCache: Boolean,
        val isRefreshing: Boolean,
        val inlineWarning: String?,
    ) : LibraryUiState
}
```

- `Loading` 展示占位，`Maintenance` 使用 `notice`，`Error` 展示 `message` 并遵循 `canRetry`。授权分支的 `lastCachedSummary` 仅用于明确标记为历史记录的匿名统计。
- `Empty` 表示服务返回空场馆且没有本人预约。筛选无结果仍是 `Content`，保留筛选器和清除入口。场馆按开放优先、收藏优先、可用数降序、名称升序排列。
- 全部统计独立于筛选。两个座位总数只统计开放场馆，`totalReservedSeats` 表示预约区容量。`overallCrowding` 使用各开放预约区合计余量分级，整体百分比始终为空。首页的 `quietestHallHint` 按开放场馆中剩余占比最高者生成。
- 当前预约只存在于内存。缓存或未授权时，预约为空代表无法确认。摘要 `myReservationSummary` 含个人信息，仅供应用内显示，禁止记录或发送给统计平台。
- 始终展示来源、更新时间、缓存标记和 `crowdingDisclaimer`，降级时附上 `inlineWarning`。座位图有独立的缓存标记和更新时间，需单独展示。界面关闭时 `seatMapState == null`，闭馆时打开返回不可重试的图内错误。座位坐标归一到从零开始的列 x、行 y。仅 `SEAT` 可高亮，未知状态视为不可用。缓存座位按坐标重新生成本地键，不保留本人标记。

## 模型

```kotlin
class LibraryModuleEntry(config: RemoteConfigStore) : CampusModuleEntry {
    override val id = ModuleId.LIBRARY
    override val availability = config.availabilityFor(id)
}

enum class LibraryCellKind { SEAT, AISLE, DESK, WALL, OTHER }
enum class LibrarySeatStatus { AVAILABLE, OCCUPIED, AWAY, BOOKED, UNAVAILABLE, MY_SEAT }
enum class LibraryCrowdingLevel { RELAXED, MODERATE, CROWDED, FULL, CLOSED }
enum class CrowdingConfidence { COLD_START_ESTIMATE, CALIBRATED_REALTIME, HISTORICAL_FORECAST }

data class HallCalibrationProfile(
    val libId: Int?, val reservedShareEstimate: Double = 0.65, val isCalibrated: Boolean = false,
)

data class LibraryCrowdingAssessment(
    val level: LibraryCrowdingLevel,
    val label: String,
    val reservedOccupancyPercent: Int?,
    val confidence: CrowdingConfidence,
    val confidenceNote: String,
)

data class LibraryHallSummary(
    val libId: Int,
    val name: String,
    val floor: String,
    val isOpen: Boolean,
    val seatsTotal: Int,
    val seatsUsed: Int,
    val seatsBooking: Int,
    val seatsAvailable: Int,
    val seatsLeave: Int,
    val crowding: LibraryCrowdingAssessment,
)

data class LibrarySeatCell(
    val key: String,
    val name: String,
    val x: Int,
    val y: Int,
    val cellKind: LibraryCellKind,
    val seatStatus: LibrarySeatStatus,
    val hasPower: Boolean,
    val nearWindow: Boolean,
)

data class LibrarySeatLayout(
    val libId: Int, val rows: Int, val cols: Int, val seats: List<LibrarySeatCell>,
)

data class LibraryReservationSummary(
    val libId: Int,
    val libName: String,
    val seatKey: String?,
    val seatName: String?,
    val status: String,
    val deadlineText: String?,
    val timeText: String?,
) {
    val summary: String get() = listOfNotNull(libName, seatName, status).joinToString(" · ")

}

data class LibrarySessionInfo(
    val expiresAtEpochMillis: Long?,
    val isExpiringSoon: Boolean,
)

data class LibraryCachedOverview(
    val halls: List<LibraryHallSummary>,
    val updatedAtEpochMillis: Long,
)

data class LibraryHeadline(
    val available: Boolean = false,
    val totalAvailableSeats: Int? = null,
    val overallCrowdingLevel: LibraryCrowdingLevel? = null,
    val overallCrowdingLabel: String = "",
    val quietestHallHint: String? = null,
    val myReservationSummary: String? = null,
    val needsAuth: Boolean = false,
    val isMaintenance: Boolean = false,
    val updatedAtEpochMillis: Long? = null,
    val fromCache: Boolean = false,
)
```

`LibraryCrowdingEstimator.assess(isOpen: Boolean, seatsTotal: Int, seatsAvailable: Int, profile: HallCalibrationProfile = HallCalibrationProfile(null)): LibraryCrowdingAssessment` 按预约区占用率分级。

| 规则 | 等级 |
| --- | --- |
| 闭馆或总量不大于零 | CLOSED 已闭馆 |
| 低于 45% | RELAXED 宽松 |
| 45% 至不足 72% | MODERATE 适中 |
| 72% 至不足 90% | CROWDED 拥挤 |
| 至少 90% 或没有余座 | FULL 爆满 |

默认 `COLD_START_ESTIMATE`。约 65% 是未核实的预约座位占比估计，仅用于说明。无法由预约区精确推出全馆人数或免预约区余量。当前不提供历史预测。

## 事件

```kotlin
enum class LibraryDebugPreset { LOADING, AUTH_REQUIRED, AUTH_EXPIRED, MAINTENANCE, EMPTY, ERROR, CONTENT, SEAT_MAP }

sealed interface LibraryUiEvent {
    data object LoadInitial : LibraryUiEvent
    data object Refresh : LibraryUiEvent
    data object Retry : LibraryUiEvent
    data class ImportSessionCredential(val rawInput: String) : LibraryUiEvent
    data object ClearSession : LibraryUiEvent
    data class SelectFloor(val floor: String) : LibraryUiEvent
    data class ToggleOnlyOpenHalls(val enabled: Boolean) : LibraryUiEvent
    data class UpdateSearchQuery(val query: String) : LibraryUiEvent
    data class ToggleFavoriteHall(val libId: Int) : LibraryUiEvent
    data object ClearFilters : LibraryUiEvent
    data class OpenHallSeatMap(val libId: Int) : LibraryUiEvent
    data object RefreshSeatMap : LibraryUiEvent
    data object CloseHallSeatMap : LibraryUiEvent
    data class SelectSeat(val seatKey: String?) : LibraryUiEvent
    data class DebugSetState(val preset: LibraryDebugPreset) : LibraryUiEvent
}
```

空楼层字符串表示全部。搜索、仅看开放、收藏和清除筛选均在本机处理。`ClearFilters` 保留收藏。`OpenHallSeatMap` 只接受本次概览中的场馆 ID，`RefreshSeatMap` 仅刷新当前图。`SelectSeat(null)` 清除选择，选座事件始终只做本地高亮。切换场馆或关闭图时取消旧查询。

## 存储与验证

- 独立 `NetworkNamespace.LIBRARY`，固定 HTTPS 服务，空 Cookie 容器，关闭重定向，工厂启用禁重放选项。诊断只记录查询名、HTTP 状态和数量。
- `StorageNamespace.LIBRARY` 的安全存储只记录服务响应的访问状态和可选到期时间。普通缓存使用 `library.overview.v1`、`library.seatmap.v1.<libId>`、`library.favorites.v1`。
- `library.crowding.samples.v1` 仅随成功的在线概览更新。每场馆 15 分钟最多一次，保留最近 500 条。字段仅有 `timestampEpochMillis`、`libId`、`seatsTotal`、`seatsUsed`、`seatsAvailable`、`weekday`、`hourOfDay`，星期一为 1。没有定时轮询。
- 单测使用人工构造的响应、Ktor MockEngine 和内存 SQLite。Windows 未编译 iOS 框架，Swift 接入请在 macOS 或 CI 核验。
