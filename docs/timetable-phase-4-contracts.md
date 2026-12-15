# 课表 Phase 4A 共享契约：系统日历、分享码与共同空课

模块 `:feature:academic`，包 `com.ujsbox.feature.academic`，由 `:shared-umbrella` 的 `UJSBoxShared` 统一导出。这是 [Phase 3](timetable-phase-3-contracts.md) 的增量契约。Kotlin 省略实现；构造参数也是同名只读属性。Swift / SKIE 为预期接口，最终以 macOS / CI 生成的 framework 为准。对象通过 `对象名.shared` 调用，显式传齐所有实参（包括 `nil`、空数组和默认值）。`Int` / `Long` → `Int32` / `Int64`，`Int?` → `KotlinInt?`（读 `.int32Value`），`List<Int>` → `[KotlinInt]`。无新增 `LocalDate` 公共边界。

**三个入口均取同一份 `AcademicUiState.Content` 快照。** 传 `selectedTerm`、`termLabel`、未叠加的 `courses`、`overlay`，按需传 `exams` / `displayPrefs`。从 `calendarState` 还原校历，未就绪时不要假设开学日期。不要把当前屏幕可见格子当作全学期数据。

```kotlin
val c = content.calendarState ?: return
val config = TermCalendarConfig(UjsAcademicCalendar.termKeyFor(content.selectedTerm), c.firstMondayIso,
    c.totalWeeks, c.source, content.effectiveHolidaySwaps)
```

```swift
guard let c = content.calendarState else { return }
let config = TermCalendarConfig(termKey: UjsAcademicCalendar.shared.termKeyFor(term: content.selectedTerm),
    firstMondayIso: c.firstMondayIso, totalWeeks: c.totalWeeks, source: c.source,
    holidaySwaps: content.effectiveHolidaySwaps)
```

## 1. 日历事件与 .ics

```kotlin
data class CalendarExportOptions(val includeExams: Boolean = true, val reminderMinutes: Int? = 15)
data class CalendarExportEvent(
    val uid: String, val title: String, val location: String, val notes: String, val dateIso: String,
    val startEpochSeconds: Long, val endEpochSeconds: Long, val startText: String, val endText: String,
    val isExam: Boolean, val reminderMinutes: Int?,
)
data class CalendarExportResult(
    val calendarName: String = "UJS Box 课表", val termLabel: String, val filename: String,
    val events: List<CalendarExportEvent>, val icsContent: String,
)
object IcsCalendarExporter {
    fun exportFilename(term: AcademicTerm): String
    fun exportTerm(term: AcademicTerm, termLabel: String, courses: List<CourseBlockSummary>, termConfig: TermCalendarConfig,
        overlay: TimetableOverlayStoreData = TimetableOverlayStoreData(), exams: List<ExamItem> = emptyList(),
        options: CalendarExportOptions = CalendarExportOptions(), generatedAtEpochSeconds: Long = Clock.System.now().epochSeconds
    ): CalendarExportResult
}
```

```swift
// CalendarExportOptions / CalendarExportEvent / CalendarExportResult
init(includeExams: Bool, reminderMinutes: KotlinInt?)
init(uid: String, title: String, location: String, notes: String, dateIso: String,
     startEpochSeconds: Int64, endEpochSeconds: Int64, startText: String, endText: String,
     isExam: Bool, reminderMinutes: KotlinInt?)
init(calendarName: String, termLabel: String, filename: String, events: [CalendarExportEvent], icsContent: String)
// IcsCalendarExporter
func exportFilename(term: AcademicTerm) -> String
func exportTerm(term: AcademicTerm, termLabel: String, courses: [CourseBlockSummary], termConfig: TermCalendarConfig,
     overlay: TimetableOverlayStoreData, exams: [ExamItem], options: CalendarExportOptions,
     generatedAtEpochSeconds: Int64) -> CalendarExportResult
```

- **一份事件，两种出口。** `events` 和 `icsContent` 同源，按上海日期、起始时刻排序，不发 `RRULE`。从首周周一起，取总周数和课程、自定义课、覆写、调休目标周的最大值（1…30），另纳入范围外的有效调休日、单次日程和已启用的可解析考试日期。逐日应用调休、单周调整、停课过滤、楼宇错峰和自由时间。4 月 1 日 / 10 月 1 日按目的日切换，沿用 `UjsClassSchedule`：第 5 / 9 节冬令 13:30 / 18:30、夏令 14:00 / 19:00。考试由导出选项控制，不受网格开关限制。
- **时间与标识。** 时间戳是 Unix **秒**，`dateIso` 为 `YYYY-MM-DD`，`startText` / `endText` 为当地 `HH:mm`。提醒 `null` 或非正数关闭，正值最多 180 分钟。`uid` 不含明文内部标识，相同输入可重现，碰撞追加序号；改名、换教室、改时刻可能换 UID，不承诺系统自动去重。`generatedAtEpochSeconds` 只用于 UTC `DTSTAMP`。文件名如 `ujsbox-timetable-2026-3.ics`；原样写 UTF-8，不重排 CRLF、折行或转义。原生端读取 `event.notes`，对应 Android 的 `CalendarContract.Events.DESCRIPTION`、iOS 的 `EKEvent.notes` 和 .ics 中的 `DESCRIPTION`。
- **隐私。** 日历包含课名、教室、时间、节次或自由时间、可用的错峰标记、课程备注或考试座位，考试标题带 `[考试] `。不投影教师、学号、成绩、学分、凭据、Cookie、`cacheScope` 或原考试时间附注。用户输入的备注等文本不是自动脱敏的；写系统日历或分享文件前提示可能同步至日历账号或被接收人看到。

## 2. 分享码 UJSKB1

```kotlin
@Serializable enum class SharePrivacyMode { FULL, BUSY_ONLY }
@Serializable data class SharedTimetableSlot(val weekday: Int, val firstPeriod: Int, val periodCount: Int,
    val weeks: List<Int>, val title: String? = null, val room: String? = null)
@Serializable data class SharedTimetable(val id: String = "", val nickname: String, val termKey: String,
    val termLabel: String, val privacyMode: SharePrivacyMode, val slots: List<SharedTimetableSlot>)
sealed interface ShareDecodeResult {
    data class Success(val timetable: SharedTimetable) : ShareDecodeResult
    data class Failure(val message: String) : ShareDecodeResult
}
object TimetableShareCodec {
    const val PREFIX = "UJSKB1:"
    fun encode(nickname: String, term: AcademicTerm, termLabel: String, courses: List<CourseBlockSummary>,
        termConfig: TermCalendarConfig, overlay: TimetableOverlayStoreData = TimetableOverlayStoreData(),
        privacyMode: SharePrivacyMode = SharePrivacyMode.BUSY_ONLY): String
    fun decode(rawInput: String): ShareDecodeResult
}
```

```swift
// SharePrivacyMode: .full, .busyOnly
// SharedTimetableSlot / SharedTimetable
init(weekday: Int32, firstPeriod: Int32, periodCount: Int32, weeks: [KotlinInt], title: String?, room: String?)
init(id: String, nickname: String, termKey: String, termLabel: String, privacyMode: SharePrivacyMode,
     slots: [SharedTimetableSlot])
// ShareDecodeResultSuccess / ShareDecodeResultFailure
init(timetable: SharedTimetable)
init(message: String)
// TimetableShareCodec
var PREFIX: String { get }
func encode(nickname: String, term: AcademicTerm, termLabel: String, courses: [CourseBlockSummary],
     termConfig: TermCalendarConfig, overlay: TimetableOverlayStoreData, privacyMode: SharePrivacyMode) -> String
func decode(rawInput: String) -> ShareDecodeResult
```

- **分享来源周，不预先调休。** 按上述最大教学周逐周取无调休的周一至周日；保留单周停课、调课、别名、换教室、自定义课。单次日程按自然日映射到 1…30 周，即使在最大教学周之后也只补该日单次项，不延长循环课。自由时间只保留所属节次，不含分钟；不分享考试。接收端只按自己的校历应用一次调休。码中没有单次标记，所以好友单次项也随来源周平移，不能恢复为绝对日期。
- **默认仅忙闲。** `BUSY_ONLY` 编码前去掉课名、教室，解码、落盘、比较时也不信任这两个字段。`FULL` 额外保留有效课名和教室。两种模式都不序列化内部 ID、学号、真实姓名字段、教师、成绩、学分、备注、考试、凭据、Cookie 或作用域。昵称、学期名、完整模式的课名和教室均是可见文本，勿填敏感信息；不从账号资料生成昵称。分享码是编码，不是加密或身份认证。
- **线格式。** `UJSKB1:` + UTF-8 JSON 的无填充 Base64 URL-safe。`v=1`、`n` 昵称、`k` 学期键 `YYYY-3` / `YYYY-12`、`l` 学期名、`p` 为 `BUSY_ONLY` / `FULL`、`s` 为槽数组。`d` 星期 1…7、`f` 首节 1…11、`c` 长度 1…`12-f`、`w` 非空 30 位掩码（第 W 周置第 W−1 位）、可选 `t` 课名 / `r` 教室。相同星期、首节、长度及可见文本合并周次。昵称、学期名、课名、教室去控制字符和首尾空白，分别限 24 / 40 / 60 / 40 个 UTF-16 码元；空昵称用“同学”。
- **失败。** 最多 300 槽，输入、码、解码字节均限 16,384；可直接粘贴聊天文本，提取首个匹配的码。无效输入返回 `Failure.message`，不回显原文。`encode` 对非法学期键、无效首周日期或超限返回空串，不截断课表；壳层不得分享空串，可提示改用仅忙闲或缩减日程。二维码容不下时提供文本复制，不上传生成二维码。

## 3. 好友状态、事件与本地存储

```kotlin
const val MAX_SAVED_FRIENDS = 4
@Serializable data class FriendTimetableStoreData(@Required val schemaVersion: Int = 1,
    val friends: List<SharedTimetable> = emptyList())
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
        val friendTimetables: List<SharedTimetable> = emptyList(),
    ) : AcademicUiState
}
sealed interface AcademicUiEvent {
    data class ImportFriendTimetable(val shareCode: String, val nicknameOverride: String? = null) : AcademicUiEvent
    data class RemoveFriendTimetable(val id: String) : AcademicUiEvent
    data class RenameFriendTimetable(val id: String, val nickname: String) : AcademicUiEvent
}
interface AcademicRepository {
    suspend fun readFriendTimetables(scope: String, term: AcademicTerm): List<SharedTimetable> = emptyList()
    suspend fun writeFriendTimetables(scope: String, term: AcademicTerm, friends: List<SharedTimetable>) = Unit
}
```

```swift
// FreeSlotComparatorKt.MAX_SAVED_FRIENDS: Int32；FriendTimetableStoreData
init(schemaVersion: Int32, friends: [SharedTimetable])
// AcademicUiStateContent
init(selectedWeek: Int32, courses: [CourseBlockSummary], activeTab: AcademicTab, termLabel: String,
     grades: [GradeItem], exams: [ExamItem], isOfflineCached: Bool, inlineNotice: String?,
     currentRealWeek: KotlinInt?, calendarState: CalendarCalibrationState?, renderedWeek: RenderedWeekTimetable?,
     todaySummary: TodayScheduleSummary?, displayPrefs: TimetableDisplayPrefs, selectedTerm: AcademicTerm,
     reminderSettings: CourseReminderSettings, overlay: TimetableOverlayStoreData,
     effectiveHolidaySwaps: [HolidaySwapRule], friendTimetables: [SharedTimetable])
// AcademicRepository
func readFriendTimetables(scope: String, term: AcademicTerm) async throws -> [SharedTimetable]
func writeFriendTimetables(scope: String, term: AcademicTerm, friends: [SharedTimetable]) async throws
// 主线程独立派发示例
vm.onEvent(event: AcademicUiEventImportFriendTimetable(shareCode: input, nicknameOverride: nil))
vm.onEvent(event: AcademicUiEventRenameFriendTimetable(id: friend.id, nickname: name))
vm.onEvent(event: AcademicUiEventRemoveFriendTimetable(id: friend.id))
```

- 订阅 `vm.state`；`decode` 可预览，实际导入派发原码，由共享层分配唯一 `friend:<hex>`。覆盖昵称清洗后为空则沿用导入值；重命名拒绝空值。跨学期仍保存到当前学期，以 `inlineNotice` 提示来源；按周号比较，不对齐不同学期的自然日期。满 4 份不自动淘汰。
- `StorageNamespace.ACADEMIC` 内 `friends.v1.<scope>.<year>.<semesterCode>`，仅限当前账号，版本 1、最多 500,000 字符，忽略未知键，读写均校验。读取失败禁止覆盖，刷新可重试。切号、登出、切学期、调试预设清空内存副本；调试编辑不落盘。刷新与离线回退保留好友，不进入教务快照、组件、提醒或其他业务域。

## 4. 共同空课矩阵

```kotlin
data class FreeSlotParticipant(val id: String, val nickname: String, val isSelf: Boolean)
data class BusySlotDetail(val participantId: String, val nickname: String, val isSelf: Boolean,
    val title: String?, val room: String?)
data class PeriodFreeSlotCell(val weekday: Int, val period: Int, val totalParticipants: Int, val busyCount: Int,
    val isAllFree: Boolean, val freeNames: List<String>, val busyDetails: List<BusySlotDetail>)
data class CommonFreeBlock(val weekday: Int, val dayLabel: String, val firstPeriod: Int, val periodCount: Int,
    val periodLabel: String)
data class DayFreeSlotSummary(val weekday: Int, val dayLabel: String, val dateLabel: String,
    val cells: List<PeriodFreeSlotCell>, val allFreePeriodCount: Int)
data class WeekFreeSlotMatrix(val week: Int, val participants: List<FreeSlotParticipant>,
    val days: List<DayFreeSlotSummary>, val totalAllFreeSlots: Int, val commonFreeBlocks: List<CommonFreeBlock>)
object FreeSlotComparator {
    fun compareWeek(selfNickname: String = "我", courses: List<CourseBlockSummary>, termConfig: TermCalendarConfig,
        overlay: TimetableOverlayStoreData = TimetableOverlayStoreData(), exams: List<ExamItem> = emptyList(),
        displayPrefs: TimetableDisplayPrefs = TimetableDisplayPrefs(), friends: List<SharedTimetable>, week: Int,
        selectedFriendIds: List<String> = emptyList()): WeekFreeSlotMatrix
}
```

```swift
// FreeSlotParticipant / BusySlotDetail / PeriodFreeSlotCell
init(id: String, nickname: String, isSelf: Bool)
init(participantId: String, nickname: String, isSelf: Bool, title: String?, room: String?)
init(weekday: Int32, period: Int32, totalParticipants: Int32, busyCount: Int32, isAllFree: Bool,
     freeNames: [String], busyDetails: [BusySlotDetail])
// CommonFreeBlock / DayFreeSlotSummary / WeekFreeSlotMatrix
init(weekday: Int32, dayLabel: String, firstPeriod: Int32, periodCount: Int32, periodLabel: String)
init(weekday: Int32, dayLabel: String, dateLabel: String, cells: [PeriodFreeSlotCell], allFreePeriodCount: Int32)
init(week: Int32, participants: [FreeSlotParticipant], days: [DayFreeSlotSummary], totalAllFreeSlots: Int32,
     commonFreeBlocks: [CommonFreeBlock])
// FreeSlotComparator
func compareWeek(selfNickname: String, courses: [CourseBlockSummary], termConfig: TermCalendarConfig,
     overlay: TimetableOverlayStoreData, exams: [ExamItem], displayPrefs: TimetableDisplayPrefs,
     friends: [SharedTimetable], week: Int32, selectedFriendIds: [String]) -> WeekFreeSlotMatrix
```

- `week` 收敛至 1…30。本人 `self` 固定排首位。传 `content.friendTimetables`，空选择表示全选，否则按传入好友顺序筛选指定 ID，再取前 4 人；只看自己传 `friends = []`。固定周一到周日 × 第 1…11 节，不随网格裁剪。`dayLabel` 如 `周一`，`dateLabel` 如 `8/31`。
- 本人只计有效课程及按 `showExamOverlay` 启用的考试；单次项和考试保留自然日。双方循环项按 `effectiveSourceWeek` / `effectiveSourceWeekday` 对齐，放假日不计好友槽。每人每节最多一条忙碌详情（重叠取首条），仅忙闲好友不显示课名、地点。`totalAllFreeSlots` 统计节数；`commonFreeBlocks` 只合并同日连续全空节次，如 `第 3-4 节`，不是连续分钟或课间可用时长。

## 5. 原生接入边界

- **Android / Compose**：订阅 `state`，共享计算离开重组热路径。用户确认后用 `CalendarContract` 写入选定可写日历，按需请求日历权限；`DTSTART` / `DTEND` 用秒乘 `1000L`，时区 `Asia/Shanghai`，提醒用事件返回的分钟数。分享文件将 `icsContent` 写入专用临时目录，用 `FileProvider` 的 `content://` URI、`text/calendar` 和临时只读授权，不暴露整个缓存目录。
- **iOS / SwiftUI**：用 `for await` 订阅 `state`。用户确认后按系统版本申请 EventKit 写入所需最小权限；`EKEvent` 起止使用 `Date(timeIntervalSince1970: TimeInterval(seconds))`，时区 `Asia/Shanghai`，`EKAlarm` 相对秒数为负的分钟数 × 60。文件写入临时 URL，用 `ShareLink` 分享；不为文件分享申请日历权限。
- 两端均应在写入前显示事件数量、目标日历和提醒设置，处理拒绝授权、空结果、重复导入、部分失败及临时文件清理。原生端不重算时钟、不解析协议、不把分享码、课表文本、好友详情或系统日历数据记入日志或上传。
