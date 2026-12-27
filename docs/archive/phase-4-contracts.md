# Phase 4 共享契约：课程时段与公交实时活动

两个功能均通过 `UJSBoxShared` 导出。Kotlin 签名为声明摘要；Swift 部分列出预期的 SKIE 接口，仍需在 macOS 或 CI 对生成的 framework 编译确认。Swift 调用应传齐参数，不依赖 Kotlin 默认参数生成重载。

## 课程时段（`:feature:academic`）

```kotlin
// com.ujsbox.feature.academic
data class CourseClockSlot(
    val startText: String, val endText: String,
    val startMinuteOfDay: Int, val endMinuteOfDay: Int,
)
data class CourseLiveWindow(
    val courseId: String, val title: String, val room: String, val periodLabel: String,
    val startEpochSeconds: Long, val endEpochSeconds: Long, val isOngoing: Boolean,
)
object UjsClassSchedule {
    fun currentShanghaiMonth(): Int
    fun periodStartLabel(period: Int, month: Int = currentShanghaiMonth()): String
    fun slotForCourse(firstPeriod: Int, periodCount: Int, room: String = "",
                      month: Int = currentShanghaiMonth()): CourseClockSlot?
    fun todayCourseWindow(courses: List<CourseBlockSummary>, selectedWeek: Int,
                          nowEpochSeconds: Long = Clock.System.now().epochSeconds): CourseLiveWindow?
    fun windowForCourseToday(course: CourseBlockSummary,
                             nowEpochSeconds: Long = Clock.System.now().epochSeconds): CourseLiveWindow?
}
```

```swift
// UjsClassSchedule.shared
func currentShanghaiMonth() -> Int32
func periodStartLabel(period: Int32, month: Int32) -> String
func slotForCourse(firstPeriod: Int32, periodCount: Int32, room: String, month: Int32) -> CourseClockSlot?
func todayCourseWindow(courses: [CourseBlockSummary], selectedWeek: Int32, nowEpochSeconds: Int64) -> CourseLiveWindow?
func windowForCourseToday(course: CourseBlockSummary, nowEpochSeconds: Int64) -> CourseLiveWindow?

// CourseClockSlot — 初始化参数名、类型与同名只读属性一致
init(startText: String, endText: String, startMinuteOfDay: Int32, endMinuteOfDay: Int32)
// CourseLiveWindow
init(courseId: String, title: String, room: String, periodLabel: String,
     startEpochSeconds: Int64, endEpochSeconds: Int64, isOngoing: Bool)
```

- 使用 `Asia/Shanghai` 和 Unix **秒**。4–9 月为夏季，其余月份为冬季。节次 1–11，每节 45 分钟。左侧时间轴 `periodStartLabel` 返回未错峰的 `HH:mm`；实际课程须通过 `slotForCourse` 按教室计算第 3–4 节错峰和北固校区第 7–8 节提前。越界标签为空串，非法时段或窗口为 `null` / `nil`。
- `todayCourseWindow` 按上海日期、ISO 星期（周一为 1）和所选周次过滤；空 `weeks` 匹配所有周。起止时刻均含在窗口内，连堂包含中间休息时间。优先返回最早开始的进行中课程，否则返回今天最近的下一节。当天没有未结束的匹配课程时返回空。
- `windowForCourseToday` 用于手动选择：忽略原星期与周次，即便课程已结束也返回今天的窗口。`periodLabel` 示例为 `第5节`、`第3-4节`。

## 单次公交快照（`:feature:bus`、`:shared-umbrella`）

```kotlin
// com.ujsbox.feature.bus
data class BusLiveActivitySnapshot(
    val lineId: String, val lineNumber: String, val directionLabel: String,
    val boardingStop: String?, val stopsAway: Int?, val etaMinutes: Int?, val etaText: String?,
    val statusSummary: String, val updatedAtText: String, val isLive: Boolean, val isError: Boolean,
)
// DefaultBusRepository 实例方法
suspend fun fetchLiveActivitySnapshot(lineId: String, boardingStop: String? = null): BusLiveActivitySnapshot

// com.ujsbox.shared
object BusLiveActivityBridge {
    suspend fun fetchSnapshot(lineId: String, boardingStop: String? = null): BusLiveActivitySnapshot
}
// AppContainer 实例方法
suspend fun fetchBusLiveActivitySnapshot(lineId: String, boardingStop: String? = null): BusLiveActivitySnapshot
```

```swift
// BusLiveActivitySnapshot — 同名只读属性，两个可空整数为 KotlinInt?，按需读取 .int32Value
init(lineId: String, lineNumber: String, directionLabel: String, boardingStop: String?,
     stopsAway: KotlinInt?, etaMinutes: KotlinInt?, etaText: String?, statusSummary: String,
     updatedAtText: String, isLive: Bool, isError: Bool)
// BusLiveActivityBridge.shared
func fetchSnapshot(lineId: String, boardingStop: String?) async throws -> BusLiveActivitySnapshot
// AppContainer
func fetchBusLiveActivitySnapshot(lineId: String, boardingStop: String?) async throws -> BusLiveActivitySnapshot
// DefaultBusRepository
func fetchLiveActivitySnapshot(lineId: String, boardingStop: String?) async throws -> BusLiveActivitySnapshot
```

- 后台 `RefreshBusLiveActivityIntent` 调用 `try await BusLiveActivityBridge.shared.fetchSnapshot(lineId: id, boardingStop: stop)`。只认内置的 `campus-boxue`、`campus-qiushi`、`campus-mingde`，不初始化 `AppContainer`、SQLite、Keychain 或乘客定位。请求使用独立的 BUS 客户端、空 Cookie 存储，禁用重定向；无论成功、失败或取消都会关闭客户端。
- 前台 `AppContainer` 使用当前目录（含自定义线路）。如配置了 HTTPS 源，优先且仅查询该源；单次快照不读写历史车辆缓存。未匹配目录的线路直接返回 `isError = true`，不发请求。
- `LongYiXing` 按线路核验上车站，无效站名降为只查线路。并行查询两个方向和各个有效站序，每请求超时 8 秒；不轮询、不发送乘客坐标或凭据。`updatedAtText` 为上海本次刷新时间 `HH:mm:ss`。
- 使用 `statusSummary` 展示状态。延迟、历史位置不参与到站预报；`isLive` 不代表一定有 ETA。`isLive = false` 且 `isError = false` 可表示无车上报或仅历史数据。网络或解析失败且无实时数据时 `isError = true`；协程取消继续向上传播。
