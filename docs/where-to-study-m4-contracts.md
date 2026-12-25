# 去哪自习 M4 · 课表联动推荐

Issue #9，包 `com.ujsbox.feature.academic`，仍由 `UJSBoxShared` 统一导出。首页和详情沿用同一生产 `EmptyClassroomViewModel`，在主线程派发事件。

## 共享契约

`EmptyClassroomUiState.Content` 与 `EmptyClassroomUiState.Empty` 末尾均追加 `val recommendation: StudyRecommendation? = null`。空教室先展示，本地课表读取完成后再更新。值为空时隐藏推荐区域。即使没有匹配教室也保留空档与一键查询入口。

`EmptyClassroomHeadline` 末尾追加 `val recommendationHint: String? = null`。首页可优先显示该摘要，缺省沿用原摘要。缓存标识和更新时间仍取自空教室查询。

```kotlin
enum class StudyGapPhase {
    BEFORE_FIRST_CLASS, BETWEEN_CLASSES, AFTER_CLASSES, NO_CLASS_TODAY, DAY_FINISHED, NO_TIMETABLE,
}

enum class StudyProximityTier { SAME_BUILDING, NEARBY_CLUSTER, OTHER_BUILDING }

data class StudyRecommendedRoom(
    val room: EmptyClassroomItem,
    val proximity: StudyProximityTier,
    val reasonLabel: String,
    val fitsEntireGap: Boolean,
)

data class StudyRecommendation(
    val phase: StudyGapPhase,
    val dateIso: String,
    val title: String,
    val detail: String,
    val anchorBuilding: String? = null,
    val anchorRoom: String? = null,
    val anchorIsExam: Boolean = false,
    val previousBuilding: String? = null,
    val anchorBuildingOptionId: String? = null,
    val gapMinutes: Int? = null,
    val suggestedPeriods: List<Int> = emptyList(),
    val recommendedRooms: List<StudyRecommendedRoom> = emptyList(),
    val sameBuildingCount: Int = 0,
)

// EmptyClassroomUiEvent 新增
data object ApplyScheduleGapFilter : EmptyClassroomUiEvent
```

## 原生端接入

- `title` 与 `detail` 可直接显示。仅在 `suggestedPeriods` 非空时派发 `ApplyScheduleGapFilter`。事件使用当前推荐的 `dateIso`、完整节次列表，清除预设、搜索、仅收藏、最低容量和楼宇限制，保留校区及收藏记录，走既有空教室查询流程。没有空档时忽略。
- `anchorBuildingOptionId` 有值时可派发已有的 `SelectBuilding(buildingId)`。不要把楼名拼成服务端 ID。`previousBuilding` 用于跨楼提示。`anchorIsExam` 区分考试与课程。
- Swift 端重新生成聚合框架，通过 SKIE 分别订阅 `state` 和 `headline`，用 `onEnum(of:)` 分派密封状态，事件分支需覆盖新增单例。Kotlin 默认参数仅保证 Kotlin 源码兼容，Swift 直接构造状态时显式传入新增参数。普通 Int 映射为 Int32，可空及列表中的数字按生成的 Kotlin 数字类型解包。
- 无参实例的 `LoadInitial` 或 `DebugSetState(CONTENT)` 提供固定课间示例，三江楼下课、下节在三山楼，可测试本地筛选、空结果及一键切回。生产实例忽略调试事件。

## 空档与锚点

| phase | 语义与锚点 |
| --- | --- |
| `BEFORE_FIRST_CLASS` | 首次教学安排之前，优先首课或首场考试所在楼 |
| `BETWEEN_CLASSES` | 课间空档，优先下节课或考试所在楼。正在上课时从下课后开始寻找完整节次 |
| `AFTER_CLASSES` | 最后一节课或考试结束后的空档，优先其所在楼 |
| `NO_CLASS_TODAY` | 所选日期无有效课程或考试，包括无具体安排的休息日 |
| `DAY_FINISHED` | 今日已无剩余完整自习节次 |
| `NO_TIMETABLE` | 没有该学期本地快照，或本地课表读取失败。具体提示见 `detail`，仍可查空教室 |

今天使用上海时间，取当前或接下来第一个至少含一整节课的空档。其他日期优先选段结束后最近的教学安排，没有后续安排时取最后一项。若选段与课程重叠、锚点旁没有完整空档，仍可按地点找楼，此时 `suggestedPeriods` 为空且 `gapMinutes` 为空。选段跨越多节时以最后一节为边界。

`gapMinutes` 表示空档起止时刻之差，包含课间休息。今天从当前时间和上一项结束时间中取较晚者，其他日期从首节上课或前一项结束算起。终点是下一项开始时间或第 11 节结束时间。考试和自定义时刻使用投影中的准确时间，普通课程与完整自习节次按江大教学楼错峰和查询月份作息计算，4 至 9 月下午及晚间顺延 30 分钟。该值不代表教室连续可用分钟数。

## 推荐依据与可信度

- `recommendedRooms` 只从当前筛选结果中选取，最多三间。`sameBuildingCount` 统计全部同楼匹配数。`SAME_BUILDING` 优先于 `NEARBY_CLUSTER`。本部片区分为三山楼、讲堂群、实践楼一组，三江楼、材料楼、机械楼一组，京江楼、主楼、实验楼一组。北固单独筛选，仅凭校区名无法确认同楼。
- 若目标楼和邻近片区均无结果，使用 `OTHER_BUILDING` 兜底。各等级内依次按收藏、连空终止节次、容量降序，最后按教室名称与 ID 排序。楼宇无法识别时只给连空推荐。没有步行时间或地理距离估算。
- `fitsEntireGap` 要求每个建议节次都由当前查询或成功的后续连空探测覆盖，且该教室的错峰时刻适合该空档。探测只覆盖已选最大节次之后，不能填补未选择的中间节次。为 false 时只展示 `reasonLabel` 和教室原有空闲信息，不承诺可坐满空档。摘要中的同楼数仅对应已查询时段。
- 课表读取独立于空教室请求，只访问登录账号和查询学期的本地快照、校历、覆写及显示偏好。沿用 `TimetableMerger.Projection.scheduled`，调休按实际教学日投影，取消的课程不作锚点，考试遵循显示偏好。重新查询时重新读取，搜索、收藏等本地操作仅重排。切换 `cacheScope` 时取消任务并清空推荐和摘要，不把推荐、课程或考试信息写入空教室缓存。

## 验证入口

共享算法与预览测试位于 `:feature:academic` 的 `commonTest`。该模块 `androidHostTest` 下的 `EmptyClassroomIntegrationTest` 使用内存 SQLite 和模拟校园会话覆盖账号隔离、慢读取取消、失败降级和请求范围。聚合层原有宿主测试继续覆盖空教室查询、缓存和会话流程。
