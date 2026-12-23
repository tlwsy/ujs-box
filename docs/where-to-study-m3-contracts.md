# 去哪自习 M3 · 图书馆预约与本地提醒契约

Issue #9，包 `com.ujsbox.feature.library`，由 `UJSBoxShared` 导出。本文锁定 [M2](where-to-study-m2-contracts.md) 之上的增量。所有 M2 事件、原有字段、`state`、`headline` 和 `AppContainer.makeLibraryViewModel(): LibraryViewModel` 保留。原生端使用同一个生产实例处理首页、详情和提醒，主线程派发事件。Android 使用生命周期感知收集，SwiftUI 用独立的 `.task` 和 SKIE 的 `for await` 订阅各流，使用 `onEnum(of:)` 分派密封类型。Swift 端重建框架后显式传入模式，Int 为 Int32，Long 为 Int64，可空数字按生成的 Kotlin 数字类型解包。

## 上线边界

**生产未配置服务商授权，写操作不可用。** 首次无授权进入 `AuthRequired`，点击任何写操作仍进入该态。M2 的手动刷新可发匿名只读请求，查询成功标记不能授予写权限。`ImportSessionCredential` 永远拒绝外部会话。请引导用户到微信「江苏大学图书馆」公众号使用官方服务。禁止粘贴、抓取或导入浏览器和微信登录材料，禁止转到校内登录。

共享模块内部的 `LibrarySessionProvider.authorizedSession(): LibraryAuthorization?` 是受信任的装配点。仅在注入正式提供方或测试替身时使用。记录含 `token: String` 和可选 `expiresAtEpochMillis: Long?`，只写 `SecureStorage` 的 `StorageNamespace.LIBRARY`，键为 `library.authorization.v1`。不向 UI 暴露令牌，过期时删除，不静默续期。退出或过期后需由正式授权流程重新装配。沿用独立 LIBRARY 网络客户端、空 Cookie 存储、禁重定向及禁重放。只记录固定操作名和 HTTP 状态。请勿记录事件、本人预约、座位选择、收藏、通知计划或响应正文。

以下是 **MockEngine 验证的适配假设**。江大实例的授权方案、GraphQL 路径、参数类型、成功标记和状态码尚待服务商核实。未向真实服务提交写操作。暂按固定 HTTPS 端点和 Bearer 授权，操作位于 `userAuth` 下。已授权的概览在 M2 的 current 和 prereserve 上增加 `phase`、`deadline_epoch_millis`、`away_kind`，匿名查询保留 M2 字段。写入只认指定字段的明确成功响应，拒绝空值、未识别结果和带错误的部分成功。服务商确认前保持生产授权关闭。

| 用户操作 | GraphQL 字段 | 变量 |
| --- | --- | --- |
| 当日选座 | `reserve.reserueSeat` | `libId: Int!`, `key: String!` |
| 次日预选 | `prereserve.save` | 同上 |
| 取消待签到 / 预选 | `reserve.cancel` / `prereserve.cancel` | 无 |
| 暂离 | `reserve.leave` | `kind: String!`，REGULAR 或 MEAL |
| 退座 | `reserve.release` | 无 |

## 新增状态与操作

```kotlin
enum class LibraryReserveMode { TODAY, PRERESERVE }
enum class LibraryAwayKind { REGULAR, MEAL }
enum class LibraryReservationPhase { PENDING_CHECKIN, PRERESERVED, CHECKED_IN, AWAY, UNKNOWN }

// LibraryReservationSummary 追加
val phase: LibraryReservationPhase = LibraryReservationPhase.UNKNOWN
val deadlineEpochMillis: Long? = null
val awayKind: LibraryAwayKind? = null
val canCancel: Boolean
val canHoldAway: Boolean
val canRelease: Boolean

data class FavoriteLibrarySeat(
    val libId: Int, val libName: String, val floor: String, val seatKey: String,
    val seatName: String, val hasPower: Boolean, val nearWindow: Boolean,
)

// LibraryUiState.Content 追加
val favoriteSeats: List<FavoriteLibrarySeat> = emptyList()
val mutationState: LibraryMutationState = LibraryMutationState.Idle
val reminderSettings: LibraryReminderSettings = LibraryReminderSettings()

// LibraryUiEvent 追加
data class ReserveSeat(val libId: Int, val seatKey: String, val mode: LibraryReserveMode = LibraryReserveMode.TODAY)
data object CancelReservation
data class HoldSeatAway(val awayKind: LibraryAwayKind)
data object ReleaseSeat
data class ToggleFavoriteSeat(val libId: Int, val seatKey: String)
data class QuickReserveFavoriteSeat(val libId: Int, val seatKey: String, val mode: LibraryReserveMode = LibraryReserveMode.TODAY)
data class UpdateReminderSettings(val enabled: Boolean, val leadMinutesBeforeDeadline: Int)
data object RefreshReminderPlan
data object DismissMutationFeedback

enum class LibraryMutationAction { RESERVE_SEAT, CANCEL_RESERVATION, HOLD_SEAT_AWAY, RELEASE_SEAT }
sealed interface LibraryMutationState {
    data object Idle : LibraryMutationState
    data class Submitting(val action: LibraryMutationAction) : LibraryMutationState
    data class Succeeded(val action: LibraryMutationAction, val message: String) : LibraryMutationState
    data class Failed(val action: LibraryMutationAction, val error: LibraryActionError) : LibraryMutationState
}

sealed interface LibraryActionError {
    val message: String
    data class SeatAlreadyTaken(override val message: String) : LibraryActionError
    data class HallClosed(override val message: String) : LibraryActionError
    data class OutsideBookingWindow(override val message: String) : LibraryActionError
    data class AlreadyHasReservation(override val message: String) : LibraryActionError
    data class AwayLimitReached(override val message: String) : LibraryActionError
    data class BlacklistRestricted(override val message: String) : LibraryActionError
    data class SessionExpired(override val message: String) : LibraryActionError
    data class NetworkOrServer(val error: DomainError, override val message: String) : LibraryActionError
}
```

| 预约阶段 | canCancel | canHoldAway | canRelease | 提醒 |
| --- | --- | --- | --- | --- |
| PENDING_CHECKIN / PRERESERVED | 是 | 否 | 否 | 签到 |
| CHECKED_IN | 否 | 是 | 是 | 无 |
| AWAY | 否 | 否 | 是 | 返回 |
| UNKNOWN | 否 | 否 | 否 | 无 |

- 保留 `SelectSeat` 本地高亮。只有用户本人确认才发送一次写事件。普通选座传入用户确认的服务端座位键，图打开时校验实时可用状态，禁止使用缓存图生成的坐标键。快捷选座只接受确实存在的收藏，使用相同的 RESERVE_SEAT 反馈。添加收藏只取实时图的 SEAT 单元，取消收藏可直接按场馆及座位键操作。最新收藏在前，超过 12 个移除最旧项。
- 按上海时间提示次日预选 20:00–24:00，普通暂离 30 分钟，用餐暂离 60 分钟，用餐时段 11:30–14:00、17:00–18:30，每日最多暂离 5 次且须间隔 20 分钟。时段、次数、冷却和黑名单由服务端裁定。严禁定时选座、轮询、批量、自动重试和绕过限制。签到或返回需本人到馆操作，手动刷新核对。
- 提交中禁用写按钮。仓储共享互斥锁，重复点击丢弃。服务确认后立即读取概览和本人预约，若图仍打开则一并重查，随后发布成功反馈。以服务端返回的当前阶段为准。座位图有独立错误与缓存态。写成功但概览同步失败时只保留历史统计，展示警告并提示刷新。超时或未知结果也先手动刷新核对，切勿重放写入。`DismissMutationFeedback` 清除成功或失败提示。
- HTTP 401 / 403 或 GraphQL 授权失效直接进入 `AuthRequired(isExpired = true)`，清空预约、选择和计划。维护开关优先于所有业务状态。`ClearSession` 在维护时也生效，清理整个图书馆命名空间、失效进行中的请求。常用座位、提醒偏好使用 `NamespacedCacheStore` 的 LIBRARY 键 `library.favorite_seats.v1`、`library.reminders.v1`。收藏为用户主动保存的座位元数据，匿名图缓存仍不保留提供方座位键或本人标记。

## 本地通知

```kotlin
enum class LibraryAlertKind { CHECK_IN_DEADLINE, AWAY_RETURN_DEADLINE }
data class LibraryAlert(
    val key: String, val kind: LibraryAlertKind, val fireAtMillis: Long,
    val validUntilMillis: Long, val title: String, val body: String,
)
data class LibraryReminderPlan(val ready: Boolean = false, val alerts: List<LibraryAlert> = emptyList())
data class LibraryReminderSettings(val enabled: Boolean = true, val leadMinutesBeforeDeadline: Int = 10)
// LibraryViewModel
val reminderPlan: StateFlow<LibraryReminderPlan>
```

- `ready == false` 表示初始化尚未完成，保持原生计划。为 true 时按 key 覆盖对应通知时间和文案，取消本模块未出现在列表中的旧通知。空列表立即撤销本模块全部提醒。Android AlarmManager 与 iOS UNUserNotificationCenter 的接入由原生壳负责，勿把预览实例连到真实调度器。
- 只有非缓存 Content、有明确截止时间、阶段符合且偏好开启才会计划。ISO 带偏移时间按其偏移解析，无偏移完整日期时间按 Asia/Shanghai 解析。仅时分、非法或缺失值不推测。时间为 Unix 毫秒。提前量限制在 5–25 分钟，大于 5 分钟时追加截止前 5 分钟提醒。只保留未来触发点，过期不补发，`validUntilMillis` 等于截止时间。通知不含个人或座位信息。
- 回到前台派发 `RefreshReminderPlan` 仅按本地当前时间裁剪。签到、取消、退座等变更以新概览为准。已签到、授权失效、清除会话、维护、缓存和关闭偏好均撤销计划。

## 预览与测试

无参 `LibraryViewModel()` 与只传 entry 的实例全程离线。LoadInitial / CONTENT 从无预约开始，SEAT_MAP 自动打开场馆 1，可用键为 `"0"` 等。新增 `LibraryDebugPreset.RESERVED_PENDING_CHECKIN`、`CHECKED_IN`、`AWAY`。用 `DebugSetState` 模拟到馆或返回后服务端已签到，切换预设会重置本机预览偏好。生产忽略该调试事件。测试使用人工响应、MockEngine、内存安全存储及内存 SQLite。Swift 框架和原生通知需在 macOS 或 CI 另行验证。
