# Issue 14 出分提醒与考试倒计时共享契约

接口锁定于 `:feature:academic` 的 `com.ujsbox.feature.academic`，由 `UJSBoxShared` 导出。双端复用同一 AppContainer 实例。Swift 签名为 SKIE 预期形式，需由 macOS CI 核验。Swift 调用须传齐默认值，Kotlin object 用 `.shared`。

## 原生接入点

```kotlin
// AppContainer
val gradeReleaseMonitor: GradeReleaseMonitor
// GradeReleaseMonitor
val state: StateFlow<GradeWatchUiState>
suspend fun checkForNewGrades(source: GradeWatchCheckSource, force: Boolean = false): GradeWatchCheckOutcome
// AcademicViewModel
val examWidgetSnapshot: StateFlow<ExamCountdownWidgetSnapshot?>
// GradesUiState 末尾
val gradeWatch: GradeWatchUiState = GradeWatchUiState()
// DisplayedGradeItem 末尾
val isNewlyReleased: Boolean = false
// AcademicUiEvent
data class UpdateGradeWatchSettings(val settings: GradeWatchSettings) : AcademicUiEvent
data object CheckGradeWatchNow : AcademicUiEvent
data class FocusHighlightedGrade(val recordKey: String?) : AcademicUiEvent
data object AcknowledgeNewGrades : AcademicUiEvent
data object SyncGradeWatchOnForeground : AcademicUiEvent
```

```swift
// AppContainer.gradeReleaseMonitor
var state: SkieSwiftStateFlow<GradeWatchUiState> { get }
func checkForNewGrades(source: GradeWatchCheckSource, force: Bool) async throws -> GradeWatchCheckOutcome
// AcademicViewModel
var examWidgetSnapshot: SkieSwiftOptionalStateFlow<ExamCountdownWidgetSnapshot> { get }
vm.onEvent(event: AcademicUiEventUpdateGradeWatchSettings(settings: settings))
vm.onEvent(event: AcademicUiEventCheckGradeWatchNow.shared)
vm.onEvent(event: AcademicUiEventFocusHighlightedGrade(recordKey: key))
vm.onEvent(event: AcademicUiEventAcknowledgeNewGrades.shared)
vm.onEvent(event: AcademicUiEventSyncGradeWatchOnForeground.shared)
let result = try await container.gradeReleaseMonitor.checkForNewGrades(source: .background, force: false)
if let payload = result.notification { /* 交给系统本地通知 */ }
```

- 等待 `gradeReleaseMonitor.state.value.ready` 后按 `shouldRunBackgroundChecks` 和 `recommendedIntervalMinutes` 调度或撤销。冷启动先恢复校园会话。后台只调用一次检查，仅读取非空 `outcome.notification` 投递。前台同步、立即检查和成绩页刷新通过状态显示新成绩，无需重复发通知。
- 深链 `ujsbox://academic?tab=grades&highlight=<UTF-8 百分号编码的 recordKey>` 或 `highlight=unseen`。选择 GRADES 并等待页面 gradeWatch.ready 后派发 FocusHighlightedGrade，单条传解码一次的键，批量传 null 定位首个未读。读取 `gradeWatch.focusedRecordKey` 并滚动。确认阅读后派发 AcknowledgeNewGrades 清除未读与焦点。过期链接 `ujsbox://academic?tab=grades&reauth=1` 走校园重新登录。
- 小组件与课表共用 `reminderPlan.ready` 就绪信号。组合读取最新快照与就绪状态。未就绪时保留旧缓存，就绪且快照为 null 时清理。只导出当前有效学期，切换账号、退出、确认空学期和调试 EMPTY 清除。回前台派发 RefreshTimeOutputs。
- 考试页调用 `ExamCountdownPresenter.present(exams, nowEpochSeconds)` 返回 `List<ExamCountdownDisplayItem>`，每项为 `exam: WidgetExamItem`、`phase: ExamDisplayPhase`、`countdownText: String`。组件用 `ExamCountdownPresenter.nextExam(snapshot, nowEpochSeconds)` 取可空展示项。Swift 对应 `ExamCountdownPresenter.shared.present(exams:nowEpochSeconds:)` 和 `.nextExam(snapshot:nowEpochSeconds:)`。按 ONGOING / UPCOMING / UNSCHEDULED / FINISHED 分组，组内按开始时间升序。

## 监控状态与检查结果

```kotlin
// AcademicRepository，默认委托 refreshAllGrades
suspend fun refreshGradesForWatch(ignoreVpnConflict: Boolean = false): GradeBookSnapshot

@Serializable
enum class GradeWatchCadence { SMART, MINUTES_30, HOURS_1, HOURS_3, HOURS_6 }

@Serializable
data class GradeWatchSettings(
    val enabled: Boolean = false,
    val cadence: GradeWatchCadence = GradeWatchCadence.SMART,
    val showScoreInNotification: Boolean = false,
    val quietHoursEnabled: Boolean = true,
)

@Serializable
enum class GradeWatchPhase { DISABLED, ACTIVE, SESSION_EXPIRED, EVALUATION_BLOCKED, VPN_CONFLICT, ERROR }

@Serializable
data class GradeReleaseItem(
    val recordKey: String, val courseId: String, val courseName: String, val termLabel: String,
    val credit: Double, val scoreText: String, val gradePoint: Double?, val isPassed: Boolean,
    val isScoreUpdate: Boolean = false, val detectedAtEpochMillis: Long,
)

@Serializable
data class GradeWatchStatus(
    val phase: GradeWatchPhase = GradeWatchPhase.DISABLED,
    val baselineInitialized: Boolean = false,
    val lastCheckedAtEpochMillis: Long? = null,
    val lastSucceededAtEpochMillis: Long? = null,
    val nextRecommendedCheckAtEpochMillis: Long? = null,
    val effectiveIntervalMinutes: Int = 360,
    val isPeakSeason: Boolean = false,
    val lastErrorMessage: String? = null,
    val sessionExpiredNotified: Boolean = false,
    val unseenNewGradeKeys: List<String> = emptyList(),
    val recentNewGrades: List<GradeReleaseItem> = emptyList(),
)

data class GradeWatchUiState(
    val settings: GradeWatchSettings = GradeWatchSettings(),
    val status: GradeWatchStatus = GradeWatchStatus(),
    val focusedRecordKey: String? = null,
    val ready: Boolean = false,
) {
    val shouldRunBackgroundChecks: Boolean get() = settings.enabled &&
        status.phase != GradeWatchPhase.SESSION_EXPIRED && status.phase != GradeWatchPhase.DISABLED
    val recommendedIntervalMinutes: Int get() = status.effectiveIntervalMinutes.coerceIn(30, 360)
}

@Serializable
data class GradeAlertNotification(
    val id: String, val title: String, val body: String, val deepLink: String,
    val isSessionExpired: Boolean = false,
    val highlightedRecordKeys: List<String> = emptyList(),
)

enum class GradeWatchCheckSource { BACKGROUND, FOREGROUND_AUTO, MANUAL }

sealed interface GradeWatchCheckOutcome {
    val notification: GradeAlertNotification? get() = null

    data object Disabled : GradeWatchCheckOutcome
    data object SkippedQuietOrThrottled : GradeWatchCheckOutcome
    data object BaselineInitialized : GradeWatchCheckOutcome
    data object NoChanges : GradeWatchCheckOutcome
    data class NewGradesFound(
        val items: List<GradeReleaseItem>, override val notification: GradeAlertNotification,
    ) : GradeWatchCheckOutcome
    data class SessionExpired(
        val shouldNotifyUser: Boolean, override val notification: GradeAlertNotification?,
    ) : GradeWatchCheckOutcome
    data object EvaluationBlocked : GradeWatchCheckOutcome
    data object VpnConflict : GradeWatchCheckOutcome
    data class TransientFailure(val message: String) : GradeWatchCheckOutcome
}
```

```swift
// AcademicRepository
func refreshGradesForWatch(ignoreVpnConflict: Bool) async throws -> GradeBookSnapshot
// GradesUiState / DisplayedGradeItem 的尾部只读属性
var gradeWatch: GradeWatchUiState { get }
var isNewlyReleased: Bool { get }
// GradeWatchSettings
init(enabled: Bool, cadence: GradeWatchCadence, showScoreInNotification: Bool, quietHoursEnabled: Bool)
// GradeReleaseItem
init(recordKey: String, courseId: String, courseName: String, termLabel: String, credit: Double,
     scoreText: String, gradePoint: KotlinDouble?, isPassed: Bool, isScoreUpdate: Bool, detectedAtEpochMillis: Int64)
// GradeWatchStatus
init(phase: GradeWatchPhase, baselineInitialized: Bool, lastCheckedAtEpochMillis: KotlinLong?,
     lastSucceededAtEpochMillis: KotlinLong?, nextRecommendedCheckAtEpochMillis: KotlinLong?,
     effectiveIntervalMinutes: Int32, isPeakSeason: Bool, lastErrorMessage: String?,
     sessionExpiredNotified: Bool, unseenNewGradeKeys: [String], recentNewGrades: [GradeReleaseItem])
// GradeWatchUiState
init(settings: GradeWatchSettings, status: GradeWatchStatus, focusedRecordKey: String?, ready: Bool)
var shouldRunBackgroundChecks: Bool { get }
var recommendedIntervalMinutes: Int32 { get }
// GradeAlertNotification
init(id: String, title: String, body: String, deepLink: String, isSessionExpired: Bool, highlightedRecordKeys: [String])
// GradeWatchCheckOutcome
var notification: GradeAlertNotification? { get }
// GradeWatchCheckOutcomeNewGradesFound
init(items: [GradeReleaseItem], notification: GradeAlertNotification)
// GradeWatchCheckOutcomeSessionExpired
init(shouldNotifyUser: Bool, notification: GradeAlertNotification?)
// GradeWatchCheckOutcomeTransientFailure
init(message: String)
```

Swift 枚举预期为 `.smart / .minutes30 / .hours1 / .hours3 / .hours6`、`.disabled / .active / .sessionExpired / .evaluationBlocked / .vpnConflict / .error` 和 `.background / .foregroundAuto / .manual`。结果单例为 `GradeWatchCheckOutcomeDisabled.shared`、`GradeWatchCheckOutcomeSkippedQuietOrThrottled.shared`、`GradeWatchCheckOutcomeBaselineInitialized.shared`、`GradeWatchCheckOutcomeNoChanges.shared`、`GradeWatchCheckOutcomeEvaluationBlocked.shared`、`GradeWatchCheckOutcomeVpnConflict.shared`。UI 应优先读取状态流。后台无需匹配所有子类型，使用公共可空 notification 即可。

### 轮询、会话与本地数据

- 默认关闭。SMART 按上海自然日计算，本学期考试日期在今天前 14 天至后 7 天内（含两端）、校历最后四周、结束后 21 天内使用 60 分钟，其余 360 分钟。跨入春季开学前仍检查上一学期末。固定间隔分别为 30、60、180、360 分钟。后台静默时段为上海时间 [23:00, 次日 07:00)。force 只放宽所选间隔，保留 30 分钟下限和后台静默时段。上次检查和建议检查时刻均为 Unix 毫秒，操作系统可以延后唤醒。
- 成绩页 RefreshGrades 继续走用户主动全量刷新，监控器复用结果，无额外网络请求。后台跳过 xsxy，沿用缓存计划外分类，保留评教预检、分页和会话检查。成绩与轮询请求在同一监控器内串行，轮询发起前持久化检查时刻。首次启用从本账号已有全量缓存静默建立基线，无缓存时首次成功查询静默建基线。受限或伴有评教提示的空结果保持旧基线。
- 缺少教学班 ID 时成绩键末段留空，旧缓存中的分数后缀在归一化时移除。重复项沿用 #序号。对成绩文字、绩点、通过与作废状态做内容比较。作废或待发布不提醒。改分、待公布转已公布和新增记录共用去重历史。默认通知仅含课程名及提示文案。只有显式选择显示分数才在单科通知中加入分数和可用绩点，多科显示前两门分数。
- 登录过期优先于节流和静默判断。观察会话只更新阶段，首次检查按需返回一次重新登录通知。重新认证后恢复启用的任务并保留未读。退出时清除内存成绩和公开设置，未启用的账号或冷启动无账号不会收到提醒。账号切换丢弃旧请求结果。
- 设置与基线保存在 StorageNamespace.ACADEMIC 的 `grade_watch.settings.v1.<scope>` 与 `grade_watch.state.v1.<scope>`。只接受 1 至 128 位字母、数字、下划线或短横线，排除 global。设置上限 4096 字符，状态上限 1000000 字符。按学期优先保留最多 600 条成绩，已消费指纹和未读键分别保留最多 600 条，近期成绩保留 32 条。超出保留窗口的更早记录无法保证永久去重。通知正文、记录键、作用域、凭据及成绩快照不得写入日志、统计或组件存储。

## 考试组件与考试页

```kotlin
@Serializable
data class WidgetExamItem(
    val examId: String, val courseName: String, val examTimeText: String,
    val dateIso: String?, val startText: String?, val endText: String?,
    val startEpochSeconds: Long?, val endEpochSeconds: Long?,
    val location: String, val seatNumber: String, val termLabel: String, val isTimeParsed: Boolean,
)

@Serializable
data class WidgetHolidayCountdown(
    val title: String, val subtitle: String, val targetDateIso: String?, val daysRemaining: Int?,
)

@Serializable
data class ExamCountdownWidgetSnapshot(
    @Required val schemaVersion: Int = 1,
    val generatedAtEpochSeconds: Long,
    val termLabel: String,
    val weekStatusLabel: String,
    val upcomingExams: List<WidgetExamItem>,
    val unscheduledExamCount: Int,
    val fallbackNextCourse: WidgetCourseItem?,
    val fallbackNextCourseDayLabel: String?,
    val holidayCountdown: WidgetHolidayCountdown?,
)

enum class ExamDisplayPhase { ONGOING, UPCOMING, UNSCHEDULED, FINISHED }

data class ExamCountdownDisplayItem(
    val exam: WidgetExamItem, val phase: ExamDisplayPhase, val countdownText: String,
)

object ExamCountdownWidgetSnapshotBuilder {
    fun build(termLabel: String, exams: List<ExamItem>, courses: List<CourseBlockSummary>, termConfig: TermCalendarConfig,
              nowEpochSeconds: Long = Clock.System.now().epochSeconds): ExamCountdownWidgetSnapshot
}
object ExamCountdownPresenter {
    fun present(exams: List<ExamItem>, nowEpochSeconds: Long): List<ExamCountdownDisplayItem>
    fun nextExam(snapshot: ExamCountdownWidgetSnapshot, nowEpochSeconds: Long): ExamCountdownDisplayItem?
}
object ExamCountdownWidgetSnapshotCodec {
    fun encode(snapshot: ExamCountdownWidgetSnapshot): String
    fun decode(rawJson: String): ExamCountdownWidgetSnapshot?
}
```

```swift
// WidgetExamItem
init(examId: String, courseName: String, examTimeText: String, dateIso: String?, startText: String?,
     endText: String?, startEpochSeconds: KotlinLong?, endEpochSeconds: KotlinLong?, location: String,
     seatNumber: String, termLabel: String, isTimeParsed: Bool)
// WidgetHolidayCountdown
init(title: String, subtitle: String, targetDateIso: String?, daysRemaining: KotlinInt?)
// ExamCountdownWidgetSnapshot
init(schemaVersion: Int32, generatedAtEpochSeconds: Int64, termLabel: String, weekStatusLabel: String,
     upcomingExams: [WidgetExamItem], unscheduledExamCount: Int32, fallbackNextCourse: WidgetCourseItem?,
     fallbackNextCourseDayLabel: String?, holidayCountdown: WidgetHolidayCountdown?)
// ExamCountdownDisplayItem
init(exam: WidgetExamItem, phase: ExamDisplayPhase, countdownText: String)
// ExamCountdownWidgetSnapshotBuilder.shared
func build(termLabel: String, exams: [ExamItem], courses: [CourseBlockSummary], termConfig: TermCalendarConfig,
           nowEpochSeconds: Int64) -> ExamCountdownWidgetSnapshot
// ExamCountdownPresenter.shared
func present(exams: [ExamItem], nowEpochSeconds: Int64) -> [ExamCountdownDisplayItem]
func nextExam(snapshot: ExamCountdownWidgetSnapshot, nowEpochSeconds: Int64) -> ExamCountdownDisplayItem?
// ExamCountdownWidgetSnapshotCodec.shared
func encode(snapshot: ExamCountdownWidgetSnapshot) -> String
func decode(rawJson: String) -> ExamCountdownWidgetSnapshot?
```

### JSON v1

UTF-8 使用上述模型同名字段，编码默认值，省略 null，忽略未知字段。Swift Codable 使用 Int、Int64 和原生可选类型。schemaVersion 必须为 1。无版本、版本不兼容、空白或损坏按缓存未命中处理。考试页保留时间待定和已结束项。小组件只保留开始时间升序的前 12 场可解析且未结束的考试，另计时间待定场数。起止时间为上海时间换算的 Unix 秒，按 [开始, 结束) 判定。WidgetKit 无须链接共享框架，在考试开始和结束时安排时间线节点，依次选首个 endEpochSeconds 大于当前时刻的考试。

无可用考试时选择今日未结束的首节课，随后取明日首节，过滤考试、取消项和已结束课程。fallbackNextCourse 复用 [WidgetCourseItem](timetable-phase-2-contracts.md)，去除自由备注和跨课提示。组件应再次检查课程结束时间。校历开学前倒数至首周周一，学期内倒数至末周周日，结束后省略日期和天数。跨日按上海日期重算天数与今日、明日标签。组件不含教师、账号信息、成绩或认证数据。

```json
{
  "schemaVersion": 1,
  "generatedAtEpochSeconds": 1797208200,
  "termLabel": "2026-2027 第一学期",
  "weekStatusLabel": "第 16 周",
  "upcomingExams": [{
    "examId": "math", "courseName": "数学", "examTimeText": "2026-12-14 08:00-10:00",
    "dateIso": "2026-12-14", "startText": "08:00", "endText": "10:00",
    "startEpochSeconds": 1797206400, "endEpochSeconds": 1797213600,
    "location": "三江楼 101", "seatNumber": "05", "termLabel": "2026-2027 第一学期", "isTimeParsed": true
  }],
  "unscheduledExamCount": 1,
  "holidayCountdown": {
    "title": "距本学期结束", "subtitle": "2027-01-17", "targetDateIso": "2027-01-17", "daysRemaining": 34
  }
}
```
