# 课表 Phase 2A 共享契约：小组件快照与课程提醒

模块 `:feature:academic`，包 `com.ujsbox.feature.academic`，仅由 `:shared-umbrella` 的 `UJSBoxShared` 导出。本文是 [Phase 1](timetable-phase-1-contracts.md) 的增量契约。Kotlin 声明略去实现，参数同时为只读属性。Swift 为预期的 SKIE 接口，调用时显式传齐所有参数，包括默认值、`nil` 和空数组；最终以 macOS / CI 生成的 framework 为准。新增公开接口不依赖 `LocalDate`。

## 1. 壳工程接入

```kotlin
class AcademicViewModel : ViewModel {
    constructor(repository: AcademicRepository?)
    constructor()
    val state: StateFlow<AcademicUiState>
    val widgetSnapshot: StateFlow<TimetableWidgetSnapshot?>
    val reminderPlan: StateFlow<CourseReminderPlan>
    fun onEvent(event: AcademicUiEvent)
}
sealed interface AcademicUiState {
    // 其余分支不变；Content 末尾追加 reminderSettings。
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
        val reminderSettings: CourseReminderSettings = CourseReminderSettings(),
    ) : AcademicUiState
}
sealed interface AcademicUiEvent {
    // 新增两个分支
    data class UpdateReminderSettings(val settings: CourseReminderSettings) : AcademicUiEvent
    data object RefreshTimeOutputs : AcademicUiEvent
}
interface AcademicRepository {
    // 新增两个带默认实现的方法
    suspend fun readReminderSettings(scope: String?): CourseReminderSettings = CourseReminderSettings()
    suspend fun writeReminderSettings(scope: String?, settings: CourseReminderSettings) = Unit
}
```

```swift
// AcademicViewModel
init(repository: AcademicRepository?)
init()
var state: SkieSwiftStateFlow<AcademicUiState> { get }
var widgetSnapshot: SkieSwiftOptionalStateFlow<TimetableWidgetSnapshot> { get }
var reminderPlan: SkieSwiftStateFlow<CourseReminderPlan> { get }
func onEvent(event: AcademicUiEvent)
// AcademicUiStateContent
init(selectedWeek: Int32, courses: [CourseBlockSummary], activeTab: AcademicTab, termLabel: String,
     grades: [GradeItem], exams: [ExamItem], isOfflineCached: Bool, inlineNotice: String?,
     currentRealWeek: KotlinInt?, calendarState: CalendarCalibrationState?, renderedWeek: RenderedWeekTimetable?,
     todaySummary: TodayScheduleSummary?, displayPrefs: TimetableDisplayPrefs, selectedTerm: AcademicTerm,
     reminderSettings: CourseReminderSettings)
// AcademicRepository
func readReminderSettings(scope: String?) async throws -> CourseReminderSettings
func writeReminderSettings(scope: String?, settings: CourseReminderSettings) async throws

// 在主线程派发；分别用 for await ... in vm.widgetSnapshot / vm.reminderPlan 订阅。
let settings = CourseReminderSettings(enabled: true, leadMinutes: 20, onlyFirstClassOfDay: false,
                                      eveningDigestEnabled: true, eveningDigestHour: 21)
vm.onEvent(event: AcademicUiEventUpdateReminderSettings(settings: settings))
vm.onEvent(event: AcademicUiEventRefreshTimeOutputs.shared)
```

- **未就绪 ≠ 清空。** 初值 `widgetSnapshot = null`、`reminderPlan = CourseReminderPlan(false, emptyList())`。`ready == false` 时不要撤销上次的系统通知或删除已有组件缓存。`ready == true` 表示可按 `alerts` 全量对账，空列表即撤销本模块提醒；只管理课程相关标识，不触碰洗衣等模块。快照为 `null` 且已确认就绪时删除本模块组件缓存。两条流独立、相等值可能不重复发射，原生端应组合观察或同步读取两者最新值，不要只等第二次 `null`。
- **有效数据源。** 采用当前真实学期，或校历判定今天处于学期内的课表。有效缓存可先发布，网络成功后更新；同账号加载、失败、VPN 冲突不主动清空。浏览往年学期（包括空学期）、切换标签或所看周不覆盖有效源。归档页改提醒或刷新时间仍使用有效源的课程和校历。若没有有效源，不能用归档作替代。
- **清除。** 已确认登出（含冷启动无会话）、切换账号、有效学期网络刷新确认为 `Empty` 或调试 `EMPTY` 时，清除旧源，发布 `null` 和 `ready = true, alerts = []`。新账号只使用自身设置和数据。调试 `CONTENT` 可用示例课程直接发布快照和就绪计划。
- **刷新。** 回前台、上海日期变化或需要滚动提醒窗口时派发 `RefreshTimeOutputs`，无需网络或重新读设置；更新可见 `renderedWeek`、`todaySummary` 和后台两条流，保留手选周次。离屏端无需自行推算校历或作息。
- **设置。** 默认全部关闭；`StorageNamespace.ACADEMIC` 下的 `reminders.v1.<scope>` 按账号、跨学期保存，仅无作用域时用 `reminders.v1.global`。仓储校验作用域；读写、事件与规划器均限制提前量和摘要小时。损坏数据以领域解析错误处理，页面回退默认值并提示。原生端不传账号标识、不自行拼键。

## 2. 小组件 Kotlin / Swift

```kotlin
@Serializable
data class WidgetCourseItem(
    val courseId: String,
    val displayTitle: String,
    val fullTitle: String,
    val room: String,
    val periodLabel: String,
    val firstPeriod: Int,
    val periodCount: Int,
    val startEpochSeconds: Long,
    val endEpochSeconds: Long,
    val startText: String,
    val endText: String,
    val staggerBadge: String? = null,
    val transitionHintLabel: String? = null,
    val toneIndex: Int,
    val isExam: Boolean = false,
    val isCancelled: Boolean = false,
    val note: String? = null,
)

@Serializable
data class WidgetWeekMiniItem(
    val courseId: String,
    val weekday: Int,
    val firstPeriod: Int,
    val periodCount: Int,
    val displayTitle: String,
    val room: String,
    val startText: String,
    val toneIndex: Int,
    val isExam: Boolean = false,
)

@Serializable
data class TimetableWidgetSnapshot(
    @Required val schemaVersion: Int = 1,
    val generatedAtEpochSeconds: Long,
    val termLabel: String,
    val currentWeek: Int?,
    val weekStatusLabel: String,
    val todayDateIso: String,
    val todayWeekday: Int,
    val todayHolidayBadge: String? = null,
    val tomorrowDateIso: String,
    val tomorrowWeekday: Int,
    val tomorrowHolidayBadge: String? = null,
    val todayItems: List<WidgetCourseItem>,
    val tomorrowPreviewItems: List<WidgetCourseItem>,
    val weekCompactItems: List<WidgetWeekMiniItem>,
)

object TimetableWidgetSnapshotBuilder {
    fun build(termLabel: String, courses: List<CourseBlockSummary>, termConfig: TermCalendarConfig,
              nowEpochSeconds: Long = Clock.System.now().epochSeconds): TimetableWidgetSnapshot
}
object TimetableWidgetSnapshotCodec {
    fun encode(snapshot: TimetableWidgetSnapshot): String
    fun decode(rawJson: String): TimetableWidgetSnapshot?
}
```

```swift
// WidgetCourseItem
init(courseId: String, displayTitle: String, fullTitle: String, room: String, periodLabel: String,
     firstPeriod: Int32, periodCount: Int32, startEpochSeconds: Int64, endEpochSeconds: Int64,
     startText: String, endText: String, staggerBadge: String?, transitionHintLabel: String?,
     toneIndex: Int32, isExam: Bool, isCancelled: Bool, note: String?)
// WidgetWeekMiniItem
init(courseId: String, weekday: Int32, firstPeriod: Int32, periodCount: Int32, displayTitle: String,
     room: String, startText: String, toneIndex: Int32, isExam: Bool)
// TimetableWidgetSnapshot
init(schemaVersion: Int32, generatedAtEpochSeconds: Int64, termLabel: String, currentWeek: KotlinInt?,
     weekStatusLabel: String, todayDateIso: String, todayWeekday: Int32, todayHolidayBadge: String?,
     tomorrowDateIso: String, tomorrowWeekday: Int32, tomorrowHolidayBadge: String?,
     todayItems: [WidgetCourseItem], tomorrowPreviewItems: [WidgetCourseItem], weekCompactItems: [WidgetWeekMiniItem])
// TimetableWidgetSnapshotBuilder.shared
func build(termLabel: String, courses: [CourseBlockSummary], termConfig: TermCalendarConfig,
           nowEpochSeconds: Int64) -> TimetableWidgetSnapshot
// TimetableWidgetSnapshotCodec.shared
func encode(snapshot: TimetableWidgetSnapshot) -> String
func decode(rawJson: String) -> TimetableWidgetSnapshot?
```

所有日期按 `Asia/Shanghai`，ISO `YYYY-MM-DD`，周一 = 1，周日 = 7，时刻 `HH:mm`，Unix **秒**。`currentWeek` 在学期外为空，状态文案为 `距开学 N 天` / `第 N 周` / `本学期已结束`。今日与明日独立求值，含当日已结束的课；今日最后一门课的最大 `endEpochSeconds` 过去后可切换至明日预览。周缩略用实际周，学期前后取推荐首周或末周。既不合并重叠课，也不投影非本周幽灵课或无效节次。

按目的日期取首条规则：`DAY_OFF` 清空；`FOLLOW_WEEKDAY` 只改变课程来源周/星期，不递归，跨学期边界也可补课，学期外未指定来源周时取推荐周。时间按目的日月份及教室错峰计算，不按来源日期。日列表按开始时间、首节、课程 ID 排，周列表按目的星期、首节、课程 ID 排。`transitionHintLabel` 只描述与当日紧前一项的跨楼或重叠，`toneIndex` 按原始课名稳定映射至 0…7。当前保留 `isExam = false`、`isCancelled = false`、`note = null`。

## 3. JSON v1（独立 WidgetKit / Glance）

主 App 调 `TimetableWidgetSnapshotCodec.encode` 写 UTF-8 JSON，`UJSBoxWidgets` 无须链接 `UJSBoxShared`。使用上节三个模型的**同名**字段建 Swift `Codable` 结构体，嵌套项仅为数组；`Int32` 可用 `Int`，`currentWeek` 在 JSON 侧用 `Int?` 而非 `KotlinInt?`，所有时间戳为 `Int64`，字符串、布尔类型不转换。`encodeDefaults = true`（包括 `false` 与 `[]`），`explicitNulls = false`（`currentWeek`、两日 `holidayBadge`、`staggerBadge`、`transitionHintLabel`、`note` 为空时省略，使用可选属性）。其余键编码时均存在。忽略未知键，必须检查 `schemaVersion == 1`；无版本、版本不匹配、空白或无法解码的数据按缓存未命中处理，不崩溃、不输出原文。

```json
{
  "schemaVersion": 1,
  "generatedAtEpochSeconds": 1797202800,
  "termLabel": "2026-2027 第一学期",
  "currentWeek": 16,
  "weekStatusLabel": "第 16 周",
  "todayDateIso": "2026-12-14",
  "todayWeekday": 1,
  "tomorrowDateIso": "2026-12-15",
  "tomorrowWeekday": 2,
  "tomorrowHolidayBadge": "休",
  "todayItems": [
    {
      "courseId": "math", "displayTitle": "数学", "fullTitle": "数学（理论）", "room": "三江楼 101",
      "periodLabel": "第1-2节", "firstPeriod": 1, "periodCount": 2,
      "startEpochSeconds": 1797206400, "endEpochSeconds": 1797212400,
      "startText": "08:00", "endText": "09:40", "toneIndex": 4, "isExam": false, "isCancelled": false
    },
    {
      "courseId": "phy", "displayTitle": "大学物理", "fullTitle": "大学物理", "room": "三山楼 301",
      "periodLabel": "第3-4节", "firstPeriod": 3, "periodCount": 2,
      "startEpochSeconds": 1797214800, "endEpochSeconds": 1797220800,
      "startText": "10:20", "endText": "12:00", "staggerBadge": "+20分",
      "transitionHintLabel": "三江楼 → 三山楼 · 间隔 40 分钟", "toneIndex": 7, "isExam": false, "isCancelled": false
    }
  ],
  "tomorrowPreviewItems": [],
  "weekCompactItems": [
    {"courseId": "math", "weekday": 1, "firstPeriod": 1, "periodCount": 2, "displayTitle": "数学",
     "room": "三江楼 101", "startText": "08:00", "toneIndex": 4, "isExam": false},
    {"courseId": "phy", "weekday": 1, "firstPeriod": 3, "periodCount": 2, "displayTitle": "大学物理",
     "room": "三山楼 301", "startText": "10:20", "toneIndex": 7, "isExam": false}
  ]
}
```

## 4. 课程提醒 Kotlin / Swift

```kotlin
@Serializable
data class CourseReminderSettings(
    val enabled: Boolean = false,
    val leadMinutes: Int = 20,
    val onlyFirstClassOfDay: Boolean = false,
    val eveningDigestEnabled: Boolean = false,
    val eveningDigestHour: Int = 21,
)

@Serializable
data class CourseAlert(
    val key: String,
    val fireAtMillis: Long,
    val validUntilMillis: Long,
    val title: String,
    val body: String,
    val deepLink: String = "ujsbox://academic",
)

@Serializable
data class CourseReminderPlan(val ready: Boolean, val alerts: List<CourseAlert>)

object CourseReminderPlanner {
    const val MAX_ALERTS: Int = 32
    fun buildPlan(courses: List<CourseBlockSummary>, termConfig: TermCalendarConfig, settings: CourseReminderSettings,
                  nowEpochSeconds: Long = Clock.System.now().epochSeconds, horizonDays: Int = 7,
                  maxAlerts: Int = MAX_ALERTS): CourseReminderPlan
}
object CourseReminderPlanCodec {
    fun encode(plan: CourseReminderPlan): String
    fun decode(rawJson: String): CourseReminderPlan?
}
```

```swift
// CourseReminderSettings
init(enabled: Bool, leadMinutes: Int32, onlyFirstClassOfDay: Bool, eveningDigestEnabled: Bool, eveningDigestHour: Int32)
// CourseAlert
init(key: String, fireAtMillis: Int64, validUntilMillis: Int64, title: String, body: String, deepLink: String)
// CourseReminderPlan
init(ready: Bool, alerts: [CourseAlert])
// CourseReminderPlanner.shared
var MAX_ALERTS: Int32 { get }
func buildPlan(courses: [CourseBlockSummary], termConfig: TermCalendarConfig, settings: CourseReminderSettings,
               nowEpochSeconds: Int64, horizonDays: Int32, maxAlerts: Int32) -> CourseReminderPlan
// CourseReminderPlanCodec.shared
func encode(plan: CourseReminderPlan) -> String
func decode(rawJson: String) -> CourseReminderPlan?
```

- 计划 JSON 与声明同名、同类型、无额外包装；如 `{"ready":true,"alerts":[]}`。编码包含 `deepLink` 默认值 `ujsbox://academic`，解码失败返回 `null`，不等于清空指令。两个开关相互独立，都关闭时规划结果就绪且为空。
- 规划以今天为第 0 天，`horizonDays` 限制在 1…14。课前扫描 `0..horizonDays`，按实际开始时间提前 5…60 分钟，到上课即失效。“仅第一节”包含所有同一最早时刻开始的课程，不因错过提醒而顺延。`course:<日期>:<首节>:<课程ID>` 重复时追加 `:2`、`:3` 等后缀。按完整键做幂等替换，不要自行解析或拼接。
- 晚间摘要在 `0 until horizonDays` 各日上海时间 18…23 点整提醒次日有课的情况；键为 `digest:<次日日期>`，两小时后失效。两类提醒的 `fireAtMillis`、`validUntilMillis` 均为 Unix **毫秒**，跳过触发时刻不晚于现在的项。按触发时间、键升序合并后截断；`maxAlerts` 限制为 0…32，给洗衣等其他系统通知留出预算。
- **隐私边界：** 只投影课程 ID、课名、教室、节次、日期、时刻、校历与呈现所需文本；不把原始 `AcademicSnapshot`、课程对象、教师、学分、成绩记录、学号、`cacheScope`、Cookie、密码或凭据写入组件、计划或日志。原生端仅作本地展示和调度，不记录或上传 JSON、提醒文案或标识。
