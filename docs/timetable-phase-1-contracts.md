# 课表 Phase 1A 共享契约：校历、错峰、今日摘要与周课表

模块 `:feature:academic`，包 `com.ujsbox.feature.academic`，由 `UJSBoxShared` 统一导出。以下为 Kotlin 声明摘要和预期的 Swift / SKIE 接口。Swift 传齐所有参数（包括 `nil`、空数组和各默认值），不依赖 Kotlin 默认实参生成重载。`Int` / `Long` 对应 `Int32` / `Int64`，`Int?` 对应 `KotlinInt?`（`.int32Value`），`Double?` 对应 `KotlinDouble?`（`.doubleValue`）。构造器参数也是同名只读属性。Swift 名称仍需在 macOS 或 CI 以生成的 framework 验证。

## 首选接入：订阅 Content，派发事件

```kotlin
@Serializable
data class CourseBlockSummary(val courseId: String, val title: String, val room: String, val weekday: Int,
    val firstPeriod: Int, val periodCount: Int, val teacher: String = "", val weeksLabel: String = "",
    val weeks: List<Int> = emptyList(), val credit: Double? = null)
@Serializable
data class AcademicTerm(val academicYear: Int, val semesterCode: String, val displayLabel: String)
sealed interface AcademicUiState {
    data object Loading : AcademicUiState
    data object Empty : AcademicUiState
    data class Error(val error: DomainError) : AcademicUiState
    data class VpnConflict(val error: DomainError.VpnConflict) : AcademicUiState
    data class Content(val selectedWeek: Int, val courses: List<CourseBlockSummary>,
        val activeTab: AcademicTab = AcademicTab.TIMETABLE, val termLabel: String = "",
        val grades: List<GradeItem> = emptyList(), val exams: List<ExamItem> = emptyList(),
        val isOfflineCached: Boolean = false, val inlineNotice: String? = null,
        val currentRealWeek: Int? = null,
        val calendarState: CalendarCalibrationState? = null,
        val renderedWeek: RenderedWeekTimetable? = null,
        val todaySummary: TodayScheduleSummary? = null,
        val displayPrefs: TimetableDisplayPrefs = TimetableDisplayPrefs(),
        val selectedTerm: AcademicTerm = AcademicTerm.current(),
    ) : AcademicUiState
}
enum class AcademicPreset { LOADING, EMPTY, ERROR, VPN_CONFLICT, CONTENT }
sealed interface AcademicUiEvent {
    data object Refresh : AcademicUiEvent
    data class DebugSetState(val preset: AcademicPreset) : AcademicUiEvent
    data object RetryAfterVpnConflict : AcademicUiEvent
    data object IgnoreVpnConflictAndRetry : AcademicUiEvent
    data class SelectWeek(val week: Int) : AcademicUiEvent
    data object JumpToToday : AcademicUiEvent
    data class CalibrateCurrentWeek(val week: Int) : AcademicUiEvent
    data class SetSemesterStartDate(val firstMondayIso: String) : AcademicUiEvent
    data object ResetCalendarCalibration : AcademicUiEvent
    data class UpdateDisplayPrefs(val prefs: TimetableDisplayPrefs) : AcademicUiEvent
    data class SelectTab(val tab: AcademicTab) : AcademicUiEvent
    data class SelectTerm(val year: Int, val semesterCode: String) : AcademicUiEvent
}
class AcademicViewModel : ViewModel {
    constructor(repository: AcademicRepository?)
    constructor()
    val state: StateFlow<AcademicUiState>
    fun onEvent(event: AcademicUiEvent)
}
```

```swift
// AcademicViewModel
init(repository: AcademicRepository?)
init()
var state: SkieSwiftStateFlow<AcademicUiState> { get }
func onEvent(event: AcademicUiEvent)
// CourseBlockSummary
init(courseId: String, title: String, room: String, weekday: Int32, firstPeriod: Int32,
     periodCount: Int32, teacher: String, weeksLabel: String, weeks: [KotlinInt], credit: KotlinDouble?)
// AcademicTerm
init(academicYear: Int32, semesterCode: String, displayLabel: String)
// AcademicUiStateContent
init(selectedWeek: Int32, courses: [CourseBlockSummary], activeTab: AcademicTab, termLabel: String,
     grades: [GradeItem], exams: [ExamItem], isOfflineCached: Bool, inlineNotice: String?,
     currentRealWeek: KotlinInt?, calendarState: CalendarCalibrationState?, renderedWeek: RenderedWeekTimetable?,
     todaySummary: TodayScheduleSummary?, displayPrefs: TimetableDisplayPrefs, selectedTerm: AcademicTerm)

// 示例：在主线程派发，使用 for await ... in vm.state 订阅
vm.onEvent(event: AcademicUiEventSelectTerm(year: 2026, semesterCode: "3"))
vm.onEvent(event: AcademicUiEventSelectWeek(week: Int32(4)))
vm.onEvent(event: AcademicUiEventJumpToToday.shared)
vm.onEvent(event: AcademicUiEventCalibrateCurrentWeek(week: Int32(16)))
vm.onEvent(event: AcademicUiEventSetSemesterStartDate(firstMondayIso: "2026-08-31"))
vm.onEvent(event: AcademicUiEventResetCalendarCalibration.shared)
vm.onEvent(event: AcademicUiEventUpdateDisplayPrefs(prefs: prefs))
```

- `selectedWeek` 是浏览周（1…30），`currentRealWeek` 只在学期内非空。首次加载、切换学期、校准、重置和 `JumpToToday` 都回到推荐周。浏览别周不改变 `todaySummary`。`renderedWeek` 和 `todaySummary` 为投影时快照，不是自动走时的计时器；再次选周可用当前时刻重算，不触发教务 HTTP 请求。
- 保留 `Loading`、`Empty`、`Error`、`VpnConflict`。仅一周无课不等同于无学期数据。预览用 `AcademicViewModel()` + `AcademicUiEventDebugSetState(preset: .content)`；生产使用容器装配的实例。
- 课表优先使用该行的有限非负学分（包括 0）。缺失或异常不使课表解析失败；仅在同一快照内按课程号、再按唯一全名匹配成绩，有歧义或成绩中只有占位 0 时不推断。`credit == nil` 表示未知，勿显示成 0。详情和网格使用同一份补全后的 `course`，不改写原始缓存。

## 上海校历与教学周

```kotlin
@Serializable enum class CalendarSource { USER_CALIBRATED, VERIFIED_BUNDLED, ESTIMATED_FALLBACK }
@Serializable enum class HolidaySwapKind { DAY_OFF, FOLLOW_WEEKDAY }

@Serializable
data class HolidaySwapRule(
    val dateIso: String, val kind: HolidaySwapKind,
    val targetWeek: Int? = null, val targetWeekday: Int? = null, val label: String = "",
)

@Serializable
data class TermCalendarConfig(
    val termKey: String, val firstMondayIso: String, val totalWeeks: Int = 20,
    val source: CalendarSource, val holidaySwaps: List<HolidaySwapRule> = emptyList(),
)

sealed interface CalendarWeekStatus {
    data class BeforeTerm(val daysUntilStart: Int) : CalendarWeekStatus
    data class InTerm(val week: Int) : CalendarWeekStatus
    data class AfterTerm(val lastWeek: Int) : CalendarWeekStatus
}

data class CalendarCalibrationState(
    val firstMondayIso: String, val totalWeeks: Int, val source: CalendarSource, val status: CalendarWeekStatus,
)

data class WeekDayHeader(
    val weekday: Int, val dateIso: String, val month: Int, val dayOfMonth: Int, val isToday: Boolean,
    val holidayBadge: String? = null, val isDayOff: Boolean = false,
    val effectiveSourceWeek: Int? = null, val effectiveSourceWeekday: Int? = null,
)
object UjsAcademicCalendar {
    fun termKeyFor(term: AcademicTerm): String
    fun currentShanghaiDate(nowEpochSeconds: Long = Clock.System.now().epochSeconds): LocalDate
    fun defaultConfigFor(term: AcademicTerm): TermCalendarConfig
    fun normalizeToMondayIso(isoDate: String): String?
    fun calibrateFirstMondayFromCurrentWeek(currentWeek: Int, todayDate: LocalDate = currentShanghaiDate()): String
    fun resolveWeekStatus(config: TermCalendarConfig, todayDate: LocalDate = currentShanghaiDate()): CalendarWeekStatus
    fun recommendedWeek(config: TermCalendarConfig, todayDate: LocalDate = currentShanghaiDate()): Int
    fun weekDaysFor(config: TermCalendarConfig, week: Int, todayDate: LocalDate = currentShanghaiDate()): List<WeekDayHeader>
}
```

```swift
// CalendarSource: .userCalibrated, .verifiedBundled, .estimatedFallback
// HolidaySwapKind: .dayOff, .followWeekday
// HolidaySwapRule
init(dateIso: String, kind: HolidaySwapKind, targetWeek: KotlinInt?, targetWeekday: KotlinInt?, label: String)
// TermCalendarConfig
init(termKey: String, firstMondayIso: String, totalWeeks: Int32, source: CalendarSource, holidaySwaps: [HolidaySwapRule])
// CalendarWeekStatusBeforeTerm / CalendarWeekStatusInTerm / CalendarWeekStatusAfterTerm
init(daysUntilStart: Int32)
init(week: Int32)
init(lastWeek: Int32)
// CalendarCalibrationState
init(firstMondayIso: String, totalWeeks: Int32, source: CalendarSource, status: CalendarWeekStatus)
// WeekDayHeader
init(weekday: Int32, dateIso: String, month: Int32, dayOfMonth: Int32, isToday: Bool, holidayBadge: String?,
     isDayOff: Bool, effectiveSourceWeek: KotlinInt?, effectiveSourceWeekday: KotlinInt?)

// UjsAcademicCalendar.shared；下述 LocalDate 仅代指 kotlinx.datetime.LocalDate 的桥接类型，不是 Foundation.Date。
func termKeyFor(term: AcademicTerm) -> String
func currentShanghaiDate(nowEpochSeconds: Int64) -> LocalDate
func defaultConfigFor(term: AcademicTerm) -> TermCalendarConfig
func normalizeToMondayIso(isoDate: String) -> String?
func calibrateFirstMondayFromCurrentWeek(currentWeek: Int32, todayDate: LocalDate) -> String
func resolveWeekStatus(config: TermCalendarConfig, todayDate: LocalDate) -> CalendarWeekStatus
func recommendedWeek(config: TermCalendarConfig, todayDate: LocalDate) -> Int32
func weekDaysFor(config: TermCalendarConfig, week: Int32, todayDate: LocalDate) -> [WeekDayHeader]
```

- `kotlinx-datetime` 是模块实现依赖，聚合层未显式导出它。不要在 Swift 壳层构造或硬编码该外部类型名；若生成接口可见，直接传入 `currentShanghaiDate(nowEpochSeconds:)` 的推断结果。页面优先读 `calendarState` / `renderedWeek.days`，日期校准只传 ISO 字符串。
- `Asia/Shanghai`，秒级 Unix 时间戳，周一为 1。`2026-3` 为用户确认的 2026–2027 第一学期：2026-08-31 起 20 周，2026-12-14 是第 16 周，2027-01-18 起为学期后。其余学期用当年 9 月 1 日或次年 3 月 1 日所在周的周一估算，不冒充已确认校历。
- 开学前推荐第 1 周，学期后推荐最后一周，学期内推荐实际周。日期校准对齐输入日期所在周的周一；按当前周校准限制在 1…30，必要时扩展总周数。非法日期不覆盖已有配置，读 `inlineNotice` 提示。
- `weekDaysFor` 始终给 7 天。按目的日 ISO 取首条规则；`DAY_OFF` 的两个来源字段为空，不显示任何课程。`FOLLOW_WEEKDAY` 仅替换有指定的来源周/星期，其余沿用原值，不递归追踪调课。普通日来源即当周、当天。日期、今日标记、季节作息始终取目的日。

## 错峰与今日摘要

`CourseClockSlot`、`CourseLiveWindow` 与原有 `UjsClassSchedule` 方法见 [archive/phase-4-contracts.md](archive/phase-4-contracts.md)，签名不变。新增：

```kotlin
data class CourseTransitionHint(
    val fromRoom: String, val toRoom: String, val gapMinutes: Int, val isCrossBuilding: Boolean, val label: String,
)

enum class TodaySchedulePhase { ONGOING, UPCOMING, FINISHED, NO_CLASS_TODAY }

data class TodayScheduleSummary(
    val phase: TodaySchedulePhase, val course: CourseBlockSummary? = null, val clockSlot: CourseClockSlot? = null,
    val liveWindow: CourseLiveWindow? = null, val staggerBadge: String? = null,
    val transitionHint: CourseTransitionHint? = null, val remainingCount: Int = 0, val totalCountToday: Int = 0,
)
object UjsClassSchedule {
    fun buildingOffsetMinutes(period: Int, room: String): Int
    fun staggerBadge(firstPeriod: Int, room: String): String?
    fun staggerExplanation(firstPeriod: Int, periodCount: Int, room: String, month: Int = currentShanghaiMonth()): String?
    fun buildingZone(room: String): String?
    fun transitionBetween(previous: CourseBlockSummary, next: CourseBlockSummary, month: Int = currentShanghaiMonth()): CourseTransitionHint?
    fun currentShanghaiMinuteOfDay(nowEpochSeconds: Long = Clock.System.now().epochSeconds): Int
    fun summarizeToday(courses: List<CourseBlockSummary>, termConfig: TermCalendarConfig,
                       nowEpochSeconds: Long = Clock.System.now().epochSeconds): TodayScheduleSummary
}
```

```swift
// CourseTransitionHint
init(fromRoom: String, toRoom: String, gapMinutes: Int32, isCrossBuilding: Bool, label: String)
// TodaySchedulePhase: .ongoing, .upcoming, .finished, .noClassToday
// TodayScheduleSummary
init(phase: TodaySchedulePhase, course: CourseBlockSummary?, clockSlot: CourseClockSlot?, liveWindow: CourseLiveWindow?,
     staggerBadge: String?, transitionHint: CourseTransitionHint?, remainingCount: Int32, totalCountToday: Int32)
// UjsClassSchedule.shared
func buildingOffsetMinutes(period: Int32, room: String) -> Int32
func staggerBadge(firstPeriod: Int32, room: String) -> String?
func staggerExplanation(firstPeriod: Int32, periodCount: Int32, room: String, month: Int32) -> String?
func buildingZone(room: String) -> String?
func transitionBetween(previous: CourseBlockSummary, next: CourseBlockSummary, month: Int32) -> CourseTransitionHint?
func currentShanghaiMinuteOfDay(nowEpochSeconds: Int64) -> Int32
func summarizeToday(courses: [CourseBlockSummary], termConfig: TermCalendarConfig, nowEpochSeconds: Int64) -> TodayScheduleSummary
```

- 第 3–4 节三山楼、讲堂群、实践楼 `+20分`，三江楼、材料、机械 `+10分`；第 7–8 节北固 `-10分`。无楼栋偏移时角标为空。4–9 月第 5 节起夏令顺延 30 分钟，解释使用实际月份。第 1–2 节三江楼 09:40 结束，三山楼第 3 节 10:20 开始，间隔 **40** 分钟。仅当两楼区均已知、不同且间隔 0…90 分钟时 `isCrossBuilding` 为真，负数代表重叠。
- `remainingCount` 含进行中课程，`totalCountToday` 按有效课程块计数。按实际开始时刻选最早尚未结束的课（起止秒均含），`transitionHint` 相对当天紧邻的前一课。全结束为 `FINISHED`，学期外、放假或当天无课为 `NO_CLASS_TODAY`；两者都没有活动窗口。今日信息不含非本周课。

## 周网格、标题与偏好

```kotlin
@Serializable enum class TimetableGridDensity { COMPACT, STANDARD, COMFORTABLE }
@Serializable enum class WeekendDisplayMode { AUTO, ALWAYS_SHOW, HIDE_EMPTY }
@Serializable enum class EveningDisplayMode { AUTO, ALWAYS_SHOW, HIDE_EMPTY }

@Serializable
data class TimetableDisplayPrefs(
    val showNonCurrentWeekCourses: Boolean = false,
    val gridDensity: TimetableGridDensity = TimetableGridDensity.STANDARD,
    val weekendDisplayMode: WeekendDisplayMode = WeekendDisplayMode.AUTO,
    val eveningDisplayMode: EveningDisplayMode = EveningDisplayMode.AUTO,
    val showClockTimeOnGrid: Boolean = true,
)
object CourseTitleFormatter {
    fun compactTitle(rawTitle: String): String
    fun stableToneIndex(courseTitle: String, paletteSize: Int = 8): Int
}
enum class CourseSlotKind { ACTIVE, GHOST }

data class RenderedCourseItem(
    val course: CourseBlockSummary, val displayTitle: String, val clockSlot: CourseClockSlot?, val staggerBadge: String?,
    val toneIndex: Int, val kind: CourseSlotKind, val isPassedToday: Boolean,
)

data class RenderedGridSlot(
    val slotId: String, val weekday: Int, val firstPeriod: Int, val lastPeriod: Int,
    val primary: RenderedCourseItem, val items: List<RenderedCourseItem>, val hasActiveCourse: Boolean,
)

data class RenderedDayColumn(val header: WeekDayHeader, val slots: List<RenderedGridSlot>)

data class RenderedWeekTimetable(
    val week: Int, val monthLabel: String, val days: List<RenderedDayColumn>, val visiblePeriodCount: Int,
    val hasWeekendCourses: Boolean, val hasEveningCourses: Boolean, val totalActiveCourseCount: Int,
)
object TimetableWeekProjector {
    fun project(courses: List<CourseBlockSummary>, termConfig: TermCalendarConfig, selectedWeek: Int,
                displayPrefs: TimetableDisplayPrefs, nowEpochSeconds: Long = Clock.System.now().epochSeconds): RenderedWeekTimetable
}
```

```swift
// TimetableGridDensity: .compact, .standard, .comfortable
// WeekendDisplayMode / EveningDisplayMode: .auto, .alwaysShow, .hideEmpty
// TimetableDisplayPrefs
init(showNonCurrentWeekCourses: Bool, gridDensity: TimetableGridDensity, weekendDisplayMode: WeekendDisplayMode,
     eveningDisplayMode: EveningDisplayMode, showClockTimeOnGrid: Bool)
// CourseTitleFormatter.shared
func compactTitle(rawTitle: String) -> String
func stableToneIndex(courseTitle: String, paletteSize: Int32) -> Int32
// CourseSlotKind: .active, .ghost
// RenderedCourseItem
init(course: CourseBlockSummary, displayTitle: String, clockSlot: CourseClockSlot?, staggerBadge: String?,
     toneIndex: Int32, kind: CourseSlotKind, isPassedToday: Bool)
// RenderedGridSlot
init(slotId: String, weekday: Int32, firstPeriod: Int32, lastPeriod: Int32, primary: RenderedCourseItem,
     items: [RenderedCourseItem], hasActiveCourse: Bool)
// RenderedDayColumn
init(header: WeekDayHeader, slots: [RenderedGridSlot])
// RenderedWeekTimetable
init(week: Int32, monthLabel: String, days: [RenderedDayColumn], visiblePeriodCount: Int32,
     hasWeekendCourses: Bool, hasEveningCourses: Bool, totalActiveCourseCount: Int32)
// TimetableWeekProjector.shared
func project(courses: [CourseBlockSummary], termConfig: TermCalendarConfig, selectedWeek: Int32,
             displayPrefs: TimetableDisplayPrefs, nowEpochSeconds: Int64) -> RenderedWeekTimetable
```

- 网格用 `displayTitle`，详情用原始 `course.title`。`toneIndex` 以原始课名 UTF-16 码元计算 32 位 FNV-1a，默认 0…7，对应端侧调色板，勿再取平台哈希。密度及是否绘制时钟由原生端读取偏好，隐藏时钟不丢弃 `clockSlot`。
- `slotId` 由目的日期与合并后的节次范围组成。连锁重叠合成一个格，相邻而不重叠的课程保持独立。`items` 先本周后非本周，再按首节升序、跨度降序；`primary` 是首项。非本周课程只在显式开启时展示。空 `weeks` 匹配全部周。只投影有有效 1…11 节钟点的课程；`totalActiveCourseCount` 按本周课程块计数，不是合并格数。
- 周末有展示内容就显示两天。无内容时 `ALWAYS_SHOW` 保留，`HIDE_EMPTY` 收起，`AUTO` 仅当今日是所看周的周六或周日才保留。达到第 9 节或晚间 `ALWAYS_SHOW` 时为 11 行，否则为 8 行。展示内容含已开启的非本周课。`monthLabel` 取完整周，如 `8/9月`。只有今天且结束分钟严格早于当前分钟，`isPassedToday` 才为真。

## 仓储与隔离

```kotlin
// AcademicRepository 新增 suspend 方法，旧实现有默认值；DefaultAcademicRepository 在后台读写。
suspend fun readCalendar(scope: String, term: AcademicTerm): TermCalendarConfig?
suspend fun writeCalendar(scope: String, term: AcademicTerm, config: TermCalendarConfig)
suspend fun resetCalendar(scope: String, term: AcademicTerm)
suspend fun readDisplayPrefs(scope: String?): TimetableDisplayPrefs
suspend fun writeDisplayPrefs(scope: String?, prefs: TimetableDisplayPrefs)
```

```swift
// AcademicRepository；原生界面只向 ViewModel 发事件，不直接拼接存储键。
func readCalendar(scope: String, term: AcademicTerm) async throws -> TermCalendarConfig?
func writeCalendar(scope: String, term: AcademicTerm, config: TermCalendarConfig) async throws
func resetCalendar(scope: String, term: AcademicTerm) async throws
func readDisplayPrefs(scope: String?) async throws -> TimetableDisplayPrefs
func writeDisplayPrefs(scope: String?, prefs: TimetableDisplayPrefs) async throws
```

仅使用 `StorageNamespace.ACADEMIC`。校准键 `calendar.v1.<scope>.<year>.<code>`，无会话作用域时不写校准；重置以 JSON `null` 覆盖当前键（存储层不支持单键删除），不清理其他学期、偏好或快照。偏好键 `prefs.v1.<scope>`，仅无作用域时读写 `prefs.v1.global`。作用域来自校园会话的隔离标识，不是学号。异步保存固定触发时的作用域与学期；不向日志、配置或快照加入凭据。
