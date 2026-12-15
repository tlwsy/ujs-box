# 课表 Phase 3A 共享契约：用户叠加层、调休与考试

模块 `:feature:academic`，包 `com.ujsbox.feature.academic`，由 `:shared-umbrella` 的 `UJSBoxShared` 统一导出。这是 [Phase 1](timetable-phase-1-contracts.md) 和 [Phase 2](timetable-phase-2-contracts.md) 的增量契约。以下 Kotlin 省略实现；构造参数也是同名只读属性。Swift / SKIE 为预期接口，最终以 macOS / CI 生成的 framework 为准。实例通过 `对象名.shared` 调用；请传齐全部实参（包括 `nil`、空数组和默认值）。`Int` / `Long` → `Int32` / `Int64`，`Int?` → `KotlinInt?`，`List<Int>` → `[KotlinInt]`。新增接口均不暴露 `LocalDate`。

## 1. 编辑数据与稳定键

```kotlin
object TimetableOverlayKeys {
    fun courseKey(courseId: String, weekday: Int, firstPeriod: Int): String
    fun courseKey(course: CourseBlockSummary): String
}
@Serializable data class CustomCourseEntry(
    val id: String = "", val title: String, val room: String = "", val weekday: Int, val firstPeriod: Int,
    val periodCount: Int = 2, val weeks: List<Int> = emptyList(), val specificDateIso: String? = null,
    val customStartMinute: Int? = null, val customEndMinute: Int? = null,
    val note: String? = null, val toneIndex: Int? = null, val teacher: String = "",
)
@Serializable data class CourseOverrideRule(
    val targetCourseKey: String, val applyWeek: Int? = null, val aliasTitle: String? = null,
    val customRoom: String? = null, val customToneIndex: Int? = null, val note: String? = null,
    val isCancelled: Boolean = false, val rescheduledWeekday: Int? = null,
    val rescheduledFirstPeriod: Int? = null, val rescheduledPeriodCount: Int? = null,
)
@Serializable data class TimetableOverlayStoreData(
    val schemaVersion: Int = 1, val customCourses: List<CustomCourseEntry> = emptyList(),
    val courseOverrides: List<CourseOverrideRule> = emptyList(),
    val customHolidaySwaps: List<HolidaySwapRule> = emptyList(),
)
```

```swift
// TimetableOverlayKeys
func courseKey(courseId: String, weekday: Int32, firstPeriod: Int32) -> String
func courseKey(course: CourseBlockSummary) -> String
// CustomCourseEntry
init(id: String, title: String, room: String, weekday: Int32, firstPeriod: Int32, periodCount: Int32,
     weeks: [KotlinInt], specificDateIso: String?, customStartMinute: KotlinInt?, customEndMinute: KotlinInt?,
     note: String?, toneIndex: KotlinInt?, teacher: String)
// CourseOverrideRule
init(targetCourseKey: String, applyWeek: KotlinInt?, aliasTitle: String?, customRoom: String?,
     customToneIndex: KotlinInt?, note: String?, isCancelled: Bool, rescheduledWeekday: KotlinInt?,
     rescheduledFirstPeriod: KotlinInt?, rescheduledPeriodCount: KotlinInt?)
// TimetableOverlayStoreData
init(schemaVersion: Int32, customCourses: [CustomCourseEntry], courseOverrides: [CourseOverrideRule],
     customHolidaySwaps: [HolidaySwapRule])
```

- **教务课**：键为 `courseId.trim()|原星期|原起始节次`。编辑详情直接使用 `item.targetCourseKey`，不要以调课后的 `course` 重算。整课 `applyWeek = null`，单周用 `item.effectiveSourceWeek`，不是用户翻看的周次。按「键 + 周」替换整条记录，编辑时保留未修改字段；空白文本、越界色槽及无效调课分量清为 `null`，无任何效果即删除。无效的周次不提升为整课。非空单周字段逐项覆盖整课，停课取逻辑或。只换星期、起始节或长度均可，截止不超过第 11 节。原位置移除，按目的日期月份及新教室重算错峰。
- **自定义课**：新建传空 `id`，保存后从 `overlay` 读取生成的 `custom:` ID；修改、删除须沿用它。标题必填；标题、教室、教师及调休标签最多 80 字符，备注 300。色槽 0…7，未指定时按原课名稳定散列。星期 1…7，起始节 1…11，长度收敛到 1…`12 - firstPeriod`。空周列表表示每周，非空过滤至 1…30 并去重排序，循环日程过滤后无有效周则拒绝。单次传严格的 `YYYY-MM-DD`，自动修正星期。自由时间为上海当地从零点起的分钟，须同时为空或满足 `0 ≤ start < end ≤ 1439`；有效时无错峰标记，损坏旧记录回退到节次时钟。
- **调休**：沿用 Phase 1 `HolidaySwapRule(dateIso, kind, targetWeek, targetWeekday, label)`；日期须严格合法。`FOLLOW_WEEKDAY` 要求目标星期 1…7，目标周可空或 1…30；`DAY_OFF` 不需要目标。`effectiveHolidaySwaps` 已按日期去重、排序，自定义优先；删除自定义后恢复底层规则。重置校准不删除用户调休。

## 2. 状态、事件与持久化

```kotlin
sealed interface AcademicUiState {
    data class Content(val selectedWeek: Int, val courses: List<CourseBlockSummary>,
        val activeTab: AcademicTab = AcademicTab.TIMETABLE, val termLabel: String = "",
        val grades: List<GradeItem> = emptyList(), val exams: List<ExamItem> = emptyList(),
        val isOfflineCached: Boolean = false, val inlineNotice: String? = null,
        val currentRealWeek: Int? = null, val calendarState: CalendarCalibrationState? = null,
        val renderedWeek: RenderedWeekTimetable? = null, val todaySummary: TodayScheduleSummary? = null,
        val displayPrefs: TimetableDisplayPrefs = TimetableDisplayPrefs(),
        val selectedTerm: AcademicTerm = AcademicTerm.current(),
        val reminderSettings: CourseReminderSettings = CourseReminderSettings(),
        val overlay: TimetableOverlayStoreData = TimetableOverlayStoreData(),
        val effectiveHolidaySwaps: List<HolidaySwapRule> = emptyList(),
    ) : AcademicUiState
}
sealed interface AcademicUiEvent {
    data class SaveCustomCourse(val entry: CustomCourseEntry) : AcademicUiEvent
    data class DeleteCustomCourse(val id: String) : AcademicUiEvent
    data class UpsertCourseOverride(val rule: CourseOverrideRule) : AcademicUiEvent
    data class ClearCourseOverride(val targetCourseKey: String, val applyWeek: Int? = null,
        val clearAllWeeks: Boolean = false) : AcademicUiEvent
    data class SaveHolidaySwap(val rule: HolidaySwapRule) : AcademicUiEvent
    data class DeleteHolidaySwap(val dateIso: String) : AcademicUiEvent
    data class ToggleExamOverlay(val enabled: Boolean) : AcademicUiEvent
}
interface AcademicRepository {
    suspend fun readOverlay(scope: String, term: AcademicTerm): TimetableOverlayStoreData = TimetableOverlayStoreData()
    suspend fun writeOverlay(scope: String, term: AcademicTerm, overlay: TimetableOverlayStoreData) = Unit
}
```

```swift
// AcademicUiStateContent
init(selectedWeek: Int32, courses: [CourseBlockSummary], activeTab: AcademicTab, termLabel: String,
     grades: [GradeItem], exams: [ExamItem], isOfflineCached: Bool, inlineNotice: String?,
     currentRealWeek: KotlinInt?, calendarState: CalendarCalibrationState?, renderedWeek: RenderedWeekTimetable?,
     todaySummary: TodayScheduleSummary?, displayPrefs: TimetableDisplayPrefs, selectedTerm: AcademicTerm,
     reminderSettings: CourseReminderSettings, overlay: TimetableOverlayStoreData, effectiveHolidaySwaps: [HolidaySwapRule])
// AcademicRepository
func readOverlay(scope: String, term: AcademicTerm) async throws -> TimetableOverlayStoreData
func writeOverlay(scope: String, term: AcademicTerm, overlay: TimetableOverlayStoreData) async throws

// 在主线程派发；以下为独立操作示例，不是连续执行的事务。
vm.onEvent(event: AcademicUiEventSaveCustomCourse(entry: entry))
vm.onEvent(event: AcademicUiEventDeleteCustomCourse(id: entry.id))
vm.onEvent(event: AcademicUiEventUpsertCourseOverride(rule: rule))
vm.onEvent(event: AcademicUiEventClearCourseOverride(targetCourseKey: rule.targetCourseKey,
                                                    applyWeek: rule.applyWeek, clearAllWeeks: false))
vm.onEvent(event: AcademicUiEventSaveHolidaySwap(rule: swap))
vm.onEvent(event: AcademicUiEventDeleteHolidaySwap(dateIso: swap.dateIso))
vm.onEvent(event: AcademicUiEventToggleExamOverlay(enabled: true))
```

- `state`、`widgetSnapshot`、`reminderPlan` 三条流及 `ready` 语义沿用 Phase 2。事件即时重投影，按顺序异步落盘。`ClearCourseOverride` 默认只清整课规则，指定周只清该周，`clearAllWeeks = true` 清该键全部规则。无效输入通过 `Content.inlineNotice` 提示，不落盘。`DebugSetState(CONTENT)` 自带示例考试，仅在内存演练。
- `StorageNamespace.ACADEMIC` 内使用 `overlay.v1.<scope>.<year>.<semesterCode>`，不写回教务快照。自定义课 / 覆写 / 用户调休上限分别为 200 / 500 / 100，schema 只接受 1；读失败提示并保护原记录不被空数据覆盖。`calendar.v1`、`prefs.v1`、`reminders.v1`、`overlay.v1` 均忽略未知字段。只允许当前作用域读写，切号或登出清空内存源。原生端不拼存储键。
- `courses` 为未叠加的教务课，空列表不能用于判断空屏；远端为空但有本地日程仍是 `Content`。有效学期编辑同时更新屏幕、组件和提醒；归档编辑只更新当前屏幕和存储，时间刷新沿用有效源。考试开关与其他显示偏好一样按账号保存；从归档返回有效学期后会重新读取偏好。刷新网络、读取离线快照均不清用户编辑。

## 3. 渲染与详情

```kotlin
@Serializable data class TimetableDisplayPrefs(
    val showNonCurrentWeekCourses: Boolean = false, val gridDensity: TimetableGridDensity = TimetableGridDensity.STANDARD,
    val weekendDisplayMode: WeekendDisplayMode = WeekendDisplayMode.AUTO,
    val eveningDisplayMode: EveningDisplayMode = EveningDisplayMode.AUTO,
    val showClockTimeOnGrid: Boolean = true, val showExamOverlay: Boolean = true, val hideCancelledCourses: Boolean = false,
)
enum class CourseSlotKind { ACTIVE, GHOST, CANCELLED, EXAM }
enum class RenderedItemOrigin { OFFICIAL, CUSTOM, EXAM }
data class RenderedCourseItem(
    val course: CourseBlockSummary, val displayTitle: String, val clockSlot: CourseClockSlot?, val staggerBadge: String?,
    val toneIndex: Int, val kind: CourseSlotKind, val isPassedToday: Boolean,
    val origin: RenderedItemOrigin = RenderedItemOrigin.OFFICIAL,
    val targetCourseKey: String? = null, val customCourseId: String? = null, val examItem: ExamItem? = null,
    val note: String? = null, val hasOverride: Boolean = false, val hasSingleWeekOverride: Boolean = false,
    val isRescheduled: Boolean = false, val originalTitle: String = course.title, val originalRoom: String = course.room,
    val effectiveSourceWeek: Int? = null,
)
data class TodayScheduleSummary(
    val phase: TodaySchedulePhase, val course: CourseBlockSummary? = null, val clockSlot: CourseClockSlot? = null,
    val liveWindow: CourseLiveWindow? = null, val staggerBadge: String? = null,
    val transitionHint: CourseTransitionHint? = null, val remainingCount: Int = 0, val totalCountToday: Int = 0,
    val displayTitle: String = course?.title?.let(CourseTitleFormatter::compactTitle).orEmpty(),
    val isExam: Boolean = false, val note: String? = null, val renderedItem: RenderedCourseItem? = null,
)
```

```swift
// TimetableDisplayPrefs
init(showNonCurrentWeekCourses: Bool, gridDensity: TimetableGridDensity, weekendDisplayMode: WeekendDisplayMode,
     eveningDisplayMode: EveningDisplayMode, showClockTimeOnGrid: Bool, showExamOverlay: Bool, hideCancelledCourses: Bool)
// CourseSlotKind: .active, .ghost, .cancelled, .exam；RenderedItemOrigin: .official, .custom, .exam
// RenderedCourseItem
init(course: CourseBlockSummary, displayTitle: String, clockSlot: CourseClockSlot?, staggerBadge: String?,
     toneIndex: Int32, kind: CourseSlotKind, isPassedToday: Bool, origin: RenderedItemOrigin,
     targetCourseKey: String?, customCourseId: String?, examItem: ExamItem?, note: String?, hasOverride: Bool,
     hasSingleWeekOverride: Bool, isRescheduled: Bool, originalTitle: String, originalRoom: String,
     effectiveSourceWeek: KotlinInt?)
// TodayScheduleSummary
init(phase: TodaySchedulePhase, course: CourseBlockSummary?, clockSlot: CourseClockSlot?, liveWindow: CourseLiveWindow?,
     staggerBadge: String?, transitionHint: CourseTransitionHint?, remainingCount: Int32, totalCountToday: Int32,
     displayTitle: String, isExam: Bool, note: String?, renderedItem: RenderedCourseItem?)
```

- **详情入口**：点击今日摘要直接打开 `todaySummary.renderedItem`，不在 `courses` 里反查。`course` 是有效课，原始信息看 `originalTitle`、`originalRoom`。官方课使用稳定键；自定义课按 `customCourseId` 查 `overlay.customCourses`；考试详情直接取 `examItem`，仅展示、不作为教务课编辑。使用投影的 `clockSlot`、`liveWindow` 和 `displayTitle`，不要根据节次重算考试或自由时间。
- **优先级**：按节次区间传递重叠合组，组内 `EXAM > ACTIVE > CANCELLED > GHOST`，再按起始节升序、节数降序。`hasActiveCourse` 和 `totalActiveCourseCount` 只计 `ACTIVE`、`EXAM`。幽灵课只继承整课规则，停课默认保留在网格，可通过 `UpdateDisplayPrefs` 隐藏。摘要、组件、提醒始终排除两者。
- **日期**：官方课和循环自定义课按 `effectiveSourceWeek` 及 `effectiveSourceWeekday` 取课；单次和考试只匹配自然日，即使放假或已过教学周也生效。教学周外网格仍可翻到第 30 周；今日与提醒不会凭空生成教学周外的循环课程。

## 4. 纯函数投影、冲突提示与考试解析

```kotlin
object TimetableMerger {
    fun effectiveCalendarConfig(base: TermCalendarConfig, overlay: TimetableOverlayStoreData): TermCalendarConfig
    fun findScheduleConflicts(courses: List<CourseBlockSummary>, overlay: TimetableOverlayStoreData,
        termConfig: TermCalendarConfig, weekday: Int, firstPeriod: Int, periodCount: Int,
        weeks: List<Int> = emptyList(), specificDateIso: String? = null, excludeCustomCourseId: String? = null,
        excludeTargetCourseKey: String? = null, targetWeekForOverride: Int? = null): List<String>
}
@Serializable data class ParsedExamSchedule(val dateIso: String, val startMinuteOfDay: Int, val endMinuteOfDay: Int,
    val startText: String, val endText: String, val mappedFirstPeriod: Int, val mappedPeriodCount: Int)
object ZfExamTimeParser { fun parse(examTimeText: String): ParsedExamSchedule? }
object TimetableWeekProjector {
    fun project(courses: List<CourseBlockSummary>, termConfig: TermCalendarConfig, selectedWeek: Int,
        displayPrefs: TimetableDisplayPrefs, nowEpochSeconds: Long = Clock.System.now().epochSeconds,
        overlay: TimetableOverlayStoreData = TimetableOverlayStoreData(), exams: List<ExamItem> = emptyList()): RenderedWeekTimetable
}
object UjsClassSchedule {
    fun summarizeToday(courses: List<CourseBlockSummary>, termConfig: TermCalendarConfig,
        nowEpochSeconds: Long = Clock.System.now().epochSeconds, overlay: TimetableOverlayStoreData = TimetableOverlayStoreData(),
        exams: List<ExamItem> = emptyList(), displayPrefs: TimetableDisplayPrefs = TimetableDisplayPrefs()): TodayScheduleSummary
}
object TimetableWidgetSnapshotBuilder {
    fun build(termLabel: String, courses: List<CourseBlockSummary>, termConfig: TermCalendarConfig,
        nowEpochSeconds: Long = Clock.System.now().epochSeconds, overlay: TimetableOverlayStoreData = TimetableOverlayStoreData(),
        exams: List<ExamItem> = emptyList(), displayPrefs: TimetableDisplayPrefs = TimetableDisplayPrefs()): TimetableWidgetSnapshot
}
object CourseReminderPlanner {
    fun buildPlan(courses: List<CourseBlockSummary>, termConfig: TermCalendarConfig, settings: CourseReminderSettings,
        nowEpochSeconds: Long = Clock.System.now().epochSeconds, horizonDays: Int = 7, maxAlerts: Int = MAX_ALERTS,
        overlay: TimetableOverlayStoreData = TimetableOverlayStoreData(), exams: List<ExamItem> = emptyList(),
        displayPrefs: TimetableDisplayPrefs = TimetableDisplayPrefs()): CourseReminderPlan
}
```

```swift
// TimetableMerger
func effectiveCalendarConfig(base: TermCalendarConfig, overlay: TimetableOverlayStoreData) -> TermCalendarConfig
func findScheduleConflicts(courses: [CourseBlockSummary], overlay: TimetableOverlayStoreData, termConfig: TermCalendarConfig,
     weekday: Int32, firstPeriod: Int32, periodCount: Int32, weeks: [KotlinInt], specificDateIso: String?,
     excludeCustomCourseId: String?, excludeTargetCourseKey: String?, targetWeekForOverride: KotlinInt?) -> [String]
// ParsedExamSchedule / ZfExamTimeParser
init(dateIso: String, startMinuteOfDay: Int32, endMinuteOfDay: Int32, startText: String, endText: String,
     mappedFirstPeriod: Int32, mappedPeriodCount: Int32)
func parse(examTimeText: String) -> ParsedExamSchedule?
// TimetableWeekProjector
func project(courses: [CourseBlockSummary], termConfig: TermCalendarConfig, selectedWeek: Int32,
     displayPrefs: TimetableDisplayPrefs, nowEpochSeconds: Int64, overlay: TimetableOverlayStoreData,
     exams: [ExamItem]) -> RenderedWeekTimetable
// UjsClassSchedule
func summarizeToday(courses: [CourseBlockSummary], termConfig: TermCalendarConfig, nowEpochSeconds: Int64,
     overlay: TimetableOverlayStoreData, exams: [ExamItem], displayPrefs: TimetableDisplayPrefs) -> TodayScheduleSummary
// TimetableWidgetSnapshotBuilder
func build(termLabel: String, courses: [CourseBlockSummary], termConfig: TermCalendarConfig, nowEpochSeconds: Int64,
     overlay: TimetableOverlayStoreData, exams: [ExamItem], displayPrefs: TimetableDisplayPrefs) -> TimetableWidgetSnapshot
// CourseReminderPlanner
func buildPlan(courses: [CourseBlockSummary], termConfig: TermCalendarConfig, settings: CourseReminderSettings,
     nowEpochSeconds: Int64, horizonDays: Int32, maxAlerts: Int32, overlay: TimetableOverlayStoreData,
     exams: [ExamItem], displayPrefs: TimetableDisplayPrefs) -> CourseReminderPlan
```

- **翻页**：当前周直接读 `renderedWeek`，相邻周使用同一校准参数、`effectiveHolidaySwaps`、`courses`、`displayPrefs`、`overlay` 和 `exams` 调用 `project`。保留 Phase 2 五参数 `project` 和五参数偏好构造器以兼容旧 Swift 调用；新 UI 请传完整参数，避免丢弃叠加层或重置新增开关。
- **冲突**：按有效教学周及调休后的真实日期做节次交集，单次日程传 `specificDateIso`，单周调课传 `targetWeekForOverride`，编辑时按对应 ID 或键排除自己。结果是去重后的展示名，用于软提示而非阻止保存；签名不含考试或自由分钟，不做考试冲突和分钟级判定。
- **考试**：接受 `YYYY-M-D`、斜线、点或年月日日期，单/双位小时、全角冒号与括号、`- ~ ～ – — 至` 及首尾周次说明。非法日期或时钟（包括 `24:00`）、跨日、超长或待定文本返回 `null`，不改原考试列表。按考试月份、标准无错峰时钟取与 `[start,end)` 相交的全部节次；课间取最近、并列取较早节次。座位非空时备注为 `座位 <号>`。
- **系统输出**：组件 JSON 仍为 v1，`isExam`、`note`、`toneIndex` 使用已有字段；提醒键 `exam:<日期>:<起始节>:<examId>`，正文含时间、考场和可用座位。若教务未返回考试编号，使用课名、标准日期和起始时刻组合标识，不透传原时间附注。与课程、摘要共用 32 条预算、去重后缀及毫秒时间戳。仅投影必要展示字段，教师、成绩、学分、学号、凭据、作用域与整条业务对象不进入组件或计划。备注会在组件显示，编辑界面应提示勿填私人凭据，原生端不上传或记录内容。
