# 去哪自习 M1 · 空闲教室共享契约

适用范围为 Issue #9 的只读空教室查询。业务位于 `:feature:academic` 的 `com.ujsbox.feature.academic`，通过 `UJSBoxShared` 导出。服务注册在 `:feature:portal`，由原生壳负责路由。两个 feature 之间没有依赖。此入口不含图书馆账号或预约能力。

## 入口和生命周期

- `com.ujsbox.shared.AppContainer.makeEmptyClassroomViewModel(): EmptyClassroomViewModel` 每次创建新实例，容器内共享教务仓储和校园会话。建议在同一导航作用域复用实例，让首页卡片、服务角标和查询页观察同一个结果。
- `CampusServiceId.STUDY` 对应「出行与空间」下的「去哪自习」，服务键和卡片键均为 `study`。旧 `dashboard.v1` 顺序和隐藏设置保留，缺失的新卡片追加到末尾。
- 创建后是 `Loading`。首次展示卡片或页面时在主线程派发 `LoadInitial`，生产实例重复收到该事件不会重复加载。回到前台需要重新查询时派发 `Refresh`。
- Android 使用 `collectAsStateWithLifecycle()`。iOS 通过 SKIE 在独立的 `.task` 中分别订阅两个流，用 `for await` 消费，传入事件的参数名为 `event`。下方是双端共用的 Kotlin 源签名，Swift 侧以生成的框架头文件为准。可空数字以及集合中的数字可能需要解包 Kotlin 数值类型。
- `EmptyClassroomViewModel()` 是无网络、无持久化的预览实例，支持 `DebugSetState`。生产实例忽略该事件。

```kotlin
class EmptyClassroomViewModel(repository: DefaultEmptyClassroomRepository?) : ViewModel {
    constructor()
    val state: StateFlow<EmptyClassroomUiState>
    val headline: StateFlow<EmptyClassroomHeadline>
    fun onEvent(event: EmptyClassroomUiEvent)
}
```

## 状态与展示

```kotlin
sealed interface EmptyClassroomUiState {
    data object Loading : EmptyClassroomUiState

    data class Empty(
        val title: String,
        val message: String,
        val filter: EmptyClassroomFilterState,
        val updatedAtEpochMillis: Long? = null,
        val fromCache: Boolean = false,
    ) : EmptyClassroomUiState

    data class Error(
        val error: DomainError,
        val message: String,
        val canRetry: Boolean = true,
        val filter: EmptyClassroomFilterState? = null,
    ) : EmptyClassroomUiState

    data class VpnConflict(
        val error: DomainError.VpnConflict,
        val filter: EmptyClassroomFilterState? = null,
    ) : EmptyClassroomUiState

    data class Content(
        val filter: EmptyClassroomFilterState,
        val rooms: List<EmptyClassroomItem>,
        val totalMatchedCount: Int,
        val allFetchedCount: Int,
        val dataSourceLabel: String = "正方教务排课数据",
        val disclaimerText: String = "调课、考试或临时活动借用可能未反映在排课中，请以现场为准",
        val updatedAtEpochMillis: Long?,
        val fromCache: Boolean,
        val isRefreshing: Boolean,
        val availabilityProbed: Boolean,
        val inlineWarning: String?,
    ) : EmptyClassroomUiState
}
```

- `Loading` 使用轻量占位。刷新同一时段时，已有结果可保留在 `Content`，用 `isRefreshing` 表示刷新进度。
- `Empty` 保留筛选器。校历休息日或学期外日期没有可查询的教学周，不发教室列表请求，更新时间为空。筛选无结果时仍可改选日期和节次、清除条件。
- `Error` 使用 `message`，`DomainError.AuthExpired` 引导校内登录。遇到 `VpnConflict` 提供重试及按 `error.canIgnore` 启用的忽略重试入口。
- `Content` 展示 `dataSourceLabel`、`disclaimerText`、`updatedAtEpochMillis` 和 `inlineWarning`。时间是主查询完成的 Unix 毫秒，恢复缓存不改时间。缓存状态显式标记 `fromCache`。发生分页截断或后续查询降级时，展示警告。
- `rooms` 已按收藏楼优先、连续空闲节次降序、容量降序、教室名升序排列。`totalMatchedCount` 是筛选后数量，`allFetchedCount` 是本次主查询去重后、客户端筛选前的数量。

## 数据模型

```kotlin
data class ClassroomFilterOption(val id: String, val name: String)

data class ClassroomPeriodPreset(val id: String, val label: String, val periods: List<Int>)

data class EmptyClassroomFilterState(
    val selectedDateIso: String,
    val dayOffsetOrCustom: Int?,
    val selectedWeek: Int?,
    val selectedWeekday: Int,
    val termLabel: String,
    val calendarSource: CalendarSource,
    val isHolidayDayOff: Boolean,
    val selectedPeriods: List<Int>,
    val activePresetId: String?,
    val presets: List<ClassroomPeriodPreset>,
    val campuses: List<ClassroomFilterOption> = emptyList(),
    val selectedCampusId: String = "",
    val buildings: List<ClassroomFilterOption> = emptyList(),
    val selectedBuildingId: String = "",
    val favoriteBuildingIds: Set<String> = emptySet(),
    val onlyFavoriteBuildings: Boolean = false,
    val searchQuery: String = "",
    val minCapacity: Int? = null,
)

data class EmptyClassroomItem(
    val roomId: String,
    val name: String,
    val campusName: String,
    val campusId: String,
    val buildingName: String,
    val buildingId: String,
    val floor: Int?,
    val capacity: Int?,
    val roomType: String?,
    val freeUntilPeriod: Int,
    val nextOccupiedPeriod: Int?,
    val freeUntilClockText: String?,
    val isRemainingDayFree: Boolean,
    val availabilitySummary: String,
)

data class EmptyClassroomHeadline(
    val availableCount: Int? = null,
    val periodSummary: String = "",
    val topBuildingHint: String? = null,
    val updatedAtEpochMillis: Long? = null,
    val fromCache: Boolean = false,
    val available: Boolean = false,
)
```

- `dayOffsetOrCustom` 取 0、1、2 或 null（其他日期），日期和作息按上海时区计算。`selectedWeek`、`selectedWeekday` 使用调休后的教学周和星期。休息日或学期外 `selectedWeek == null`。`calendarSource` 沿用 `CalendarSource.USER_CALIBRATED / VERIFIED_BUNDLED / ESTIMATED_FALLBACK`。
- `selectedPeriods` 非空、升序且不重复。预设 ID 为 `now`、`p1_2`、`p3_4`、`p5_6`、`p7_8`、`p9_11`、`morning`、`afternoon`。上午为 1–4 节，下午为 5–8 节。`now` 使用未结束的第一个标准教学块，晚间结束后保留 9–11 节。手动选节后 `activePresetId` 为空。
- 选项 ID 是不透明字符串。空校区 ID 使用教务默认校区、首个校区或不限制校区。空楼宇 ID 表示全部教学楼。动态加载的选项可从教室结果补齐。未知容量、楼层和类型允许为空。
- `freeUntilPeriod` 至少是所选最大节次。标准教学块为 1–2、3–4、5–6、7–8、9–11。依次检查之后最多四个完整教学块。若自选结束于块中间，先补查本块未选的尾段，防止跳过未知节次。第一次不再出现时停止延长，`nextOccupiedPeriod` 是该时段首节，表示可能有课。结束钟点按所选月份和教室错峰计算。
- 展示 `availabilitySummary`。只有 `availabilityProbed` 为真且没有下一占用节次时，`isRemainingDayFree` 才为真。探测失败时只确认主查询时段。不能单独依据 `nextOccupiedPeriod == null` 判断全天空闲。
- `headline` 反映同一实例当前筛选结果。可用时 `availableCount` 可以为 0，`topBuildingHint` 显示匹配教室最多的教学楼及间数。未查询、无教学周、出错或 VPN 冲突时 `available` 为假，数量为空。首页展示缓存与自选日期时应结合 `state` 的日期、缓存标识及时间，避免将历史数据标作实时数据。

## 事件

```kotlin
enum class EmptyClassroomDebugPreset { LOADING, EMPTY, ERROR, VPN_CONFLICT, CONTENT }

sealed interface EmptyClassroomUiEvent {
    data object LoadInitial : EmptyClassroomUiEvent
    data object Refresh : EmptyClassroomUiEvent
    data object Retry : EmptyClassroomUiEvent
    data object RetryAfterVpnConflict : EmptyClassroomUiEvent
    data object IgnoreVpnConflictAndRetry : EmptyClassroomUiEvent
    data class SelectQuickDay(val dayOffset: Int) : EmptyClassroomUiEvent
    data class SelectDate(val dateIso: String) : EmptyClassroomUiEvent
    data class SelectPreset(val presetId: String) : EmptyClassroomUiEvent
    data class TogglePeriod(val period: Int) : EmptyClassroomUiEvent
    data class SelectCampus(val campusId: String) : EmptyClassroomUiEvent
    data class SelectBuilding(val buildingId: String) : EmptyClassroomUiEvent
    data class ToggleFavoriteBuilding(val buildingId: String) : EmptyClassroomUiEvent
    data class ToggleOnlyFavorites(val enabled: Boolean) : EmptyClassroomUiEvent
    data class UpdateSearchQuery(val query: String) : EmptyClassroomUiEvent
    data class SelectMinCapacity(val minCapacity: Int?) : EmptyClassroomUiEvent
    data object ClearFilters : EmptyClassroomUiEvent
    data class DebugSetState(val preset: EmptyClassroomDebugPreset) : EmptyClassroomUiEvent
}
```

- `SelectQuickDay` 只接受 0–2，`SelectDate` 接受 ISO 日期如 `2026-09-01`。`TogglePeriod` 接受 1–11，保留至少一节。`SelectCampus` 会清除楼宇选择。
- 搜索匹配教室名、教学楼名或类型。最低容量为空或非正数时不限，指定阈值时排除容量未知的教室。搜索、最低容量、收藏及仅看收藏在本地生效。`ClearFilters` 重置楼宇、仅看收藏、搜索和容量，保留日期、时段、校区及收藏。
- `RetryAfterVpnConflict` 正常检测，`IgnoreVpnConflictAndRetry` 仅本次忽略。查询期间换账号会取消旧任务并清空结果和摘要。

## 数据边界与验证

使用既有 `CampusSessionClient`，从正方菜单发现入口，缺失时采用 N2155。每次请求最多读取 10 页，每页 100 条。只读查询遇到认证过期且账号和网络模式未变时，最多重验并重试一次。仓储从 `AcademicRepository.readCalendar` 读取当前账号的校历。日志仅保留去查询参数的请求地址、状态及计数。

`StorageNamespace.ACADEMIC` 下使用 `classroom.favorites.v1.<scope>`、`classroom.last.v1.<scope>` 和 `classroom.probes.v1.<scope>`。最近一次快照不含搜索输入和收藏。重开时先展示同账号缓存，在线时刷新，当缓存日期已非今天时重新请求今天。探测按学期、日期、教学周、星期、校区、教学楼和节次掩码区分，内存与落盘各保留最多 24 条，10 分钟过期。索引按账号和网络模式在内存缓存 10 分钟。

协议及会话测试使用模拟响应和内存 SQLite。仍需用已登录的校内客户端核对江大正方实例的菜单、动态选项和返回字段。Windows 未做 iOS 框架编译，接入后在 macOS 或 CI 验证 Swift 调用。
