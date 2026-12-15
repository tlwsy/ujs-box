# 教务离线优先契约

双端继续订阅 `AcademicViewModel.state`、`widgetSnapshot` 和 `reminderPlan`，派发原有 `AcademicUiEvent`。不要在壳层按登录状态过滤课表或自行发起启动刷新。

## `AcademicUiState.Content`（Swift 预期 `AcademicUiStateContent`）

| Kotlin 追加字段 | Swift 预期读取方式 | 含义 |
| --- | --- | --- |
| `isRefreshing: Boolean = false` | `content.isRefreshing` | 正在同步；保留课表和选周，使用非阻塞进度提示。 |
| `needsReauth: Boolean = false` | `content.needsReauth` | CAS 已过期或教务要求重新认证；提供登录入口，仍允许本地编辑。 |
| `cachedAtEpochMillis: Long? = null` | `content.cachedAtEpochMillis?.int64Value` | 当前快照的 `updatedAtEpochMillis`，含在线成功结果；毫秒时间戳，不是本地编辑时间。无时间戳或预览时隐藏。 |

Swift 的可空 `Long` 预计为 `KotlinLong?`；请在 macOS/CI 重新生成 `UJSBoxShared` 后核对实际 SKIE 符号及装箱类型。`AcademicPreset.CONTENT` 保持三个默认值且 `isOfflineCached == false`。

- 本地快照、自定义课程或好友课表存在时，先给 `Content`。`isOfflineCached` 表示使用本地数据，不代表必须登录；刷新失败仍用 `Content` + `inlineNotice`，不弹全屏错误。仅本人的有效学期数据用于微件与提醒。
- 无本地数据：尚未登录或等待恢复时给 `Empty`，可引导登录；已登录同步中给 `Loading`；已过期给 `Error(AuthExpired)`。在线返回空课表也可能为 `Empty`。没有可保留的内容时才以 `Error` / `VpnConflict` 展示同步失败。
- `AcademicRepository.sessionState` 与 `cacheScope` 独立。仅 `Authenticated` 自动同步；手动 `Refresh`、`RetryAfterVpnConflict`、`IgnoreVpnConflictAndRetry` 可重试，最后一种只忽略本次冲突。无 scope 时手动刷新提示先登录，不发请求。

## 设备本地档案与会话

- `academicCacheScope` 是随机档案键，不是认证凭证。CAS 失效、切换线路、打开/取消/失败的网页登录均保留它，微件与提醒可继续使用。`lastScopeStudentId` 仅存于 `SCHOOL_AUTH` 安全存储；不得传给 SQLite、日志或统计。
- 同一学号或匿名网页登录沿用档案，匿名标签不覆盖已确认的所有者。**匿名登录不能确认是否换人**，共用设备换人前须显式退出。不同的已确认学号轮换档案键；显式退出解除绑定、清空校内认证存储、微件和提醒，不扫描或重绑遗留 SQLite 数据。
- `SecureCookiesStorage` 新增末尾参数 `persistSessionCookiesTtlMillis: Long? = null`。默认仅内存保存无期限 Cookie；仅 `AppContainer` 的 `SCHOOL_AUTH` 启用 7 天本地期限。显式 `Max-Age` / `Expires` 优先，删除或清空立即生效。该期限不延长服务端 CAS 会话，恢复仍需校验。
