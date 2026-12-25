# 洗浴热水共享契约（Issue #13）

共享包 `com.ujsbox.feature.quzhi` 由 `UJSBoxShared` 聚合导出。字段定义见 [BathContracts.kt](../feature/quzhi/src/commonMain/kotlin/com/ujsbox/feature/quzhi/BathContracts.kt)，事件入口见 [BathViewModel.kt](../feature/quzhi/src/commonMain/kotlin/com/ujsbox/feature/quzhi/BathViewModel.kt)。

## 接入和生命周期

- `ModuleId.BATH`、`CampusServiceId.BATH`、今日可选卡片共用 key `bath`。服务中心在「宿舍与生活」显示「洗浴热水」，副标题为「洗浴与吹风使用码、余额账单」。今日卡片默认隐藏，可在仪表盘设置中开启。
- 根导航持有一个 `AppContainer.makeBathViewModel()` 实例，供今日、服务中心与详情共用。首次需要数据时派发 `onEvent(BathUiEvent.LoadInitial)`，再次进入可派发 `Refresh`。避免重组或每个弹窗重新创建实例。
- 订阅只读 `state: StateFlow<BathUiState>` 和 `headline: StateFlow<BathHeadlineSnapshot>`。Android 使用 `collectAsStateWithLifecycle()`。iOS 在 `@MainActor` 上用两个独立的 SwiftUI `.task` 执行 `for await value in viewModel.state` 和 `for await value in viewModel.headline`。用 SKIE 的 `onEnum(of:)` 匹配密封状态，事件的 Kotlin object 使用生成类型的 `.shared`，构造事件时显式传入全部参数。可空 Long / Int / Boolean 按生成接口用 `int64Value` / `int32Value` / `boolValue` 拆箱。Swift 不需要创建仓库或订阅底层账号对象。
- 页面仅向 `onEvent(event: BathUiEvent)` 派发意图。登录表单只保留短期输入，提交或关闭后清空密码、验证码和前缀。不要将这些值、使用码、候选码、状态截图写入日志、恢复状态、埋点或通知。

## 页面状态

| BathUiState | 双端处理 |
| --- | --- |
| `Loading` | 初次等待数据或尚无可用账号时的加载占位 |
| `Empty(data)` | 双账号均未登录，展示后勤登录入口和趣智校园登录引导。发送短信成功后读取 `data.logistics.smsSent` |
| `Error(error, data)` | 无已登录账号且请求失败或登录失效。保留两处登录入口，按领域错误展示重试 |
| `Content(data)` | 至少一端已登录。两个面板按各自 `account`、`busy`、`error` 独立渲染，可同时出现已登录和另一端失效 |
| `Maintenance(notice)` | 关闭敏感弹窗，展示 `title`、`message` 和可选的 `originalServiceUrl` 原服务入口。开关恢复后自动刷新已启动的实例 |

`BathDashboard` 包含 `logistics: BathLogistics`、`dryer: BathDryer` 和 `alerts: BathAlerts`。两个面板中的 `BathAccountStatus` 取 `SIGNED_OUT`、`SIGNED_IN`、`EXPIRED`。会话失效时仅该面板引导重新登录。吹风机未登录时提示「需登录趣智校园账号（与后勤热水账号独立）」，跳转既有趣智饮水账号入口。不得借用学校登录或胖乖账号。

- 两端面板都有 `code: BathCode`、`ledger: BathLedger`、`busy: Boolean` 和 `error: DomainError?`。请求中禁止重复提交。渲染 `Timeout`、`NetworkUnavailable`、`HttpFailure`、`ParseFailure`、`AuthExpired`、`Unknown` 时只提供友好提示和适当操作。局部错误不遮挡另一端。
- `BathLogistics` 另有 `maskedPhone: String?`、`projects: List<BathProject>`、`selectedProjectId: String?`、`smsSent: Boolean`。按 `projectId: String` 选区，显示 `label: String`。归属分区来自后勤登录，无返回时采用 43。清单去重并去掉名称中的「江苏大学洗浴」前缀。
- `BathDryer` 另有 `randomEnabled: Boolean?`、`resetAllowed: Boolean?`、`resetWarning: String?`、`remainTimes: Int?`。未知数值显示「—」。`resetAllowed == false` 或 `remainTimes == 0` 时禁用再次生成，提示原因。最后一次生成后剩余次数可能为零，当前候选仍可确认。仅当 `candidate: String?` 非空且 `candidateSeconds: Int > 0` 时显示预览，初始本地时限 60 秒。候选不可作为当前使用码复制或展示。
- `BathAlerts` 提供 `alertsEnabled: Boolean`（默认开启）和 `lowBalanceThresholdFen: Long`（默认 1000 分），为本机后勤命名空间独立偏好。金额统一用整数分，时间戳为 Unix 毫秒，未知值不按零处理。

## 使用码和弱网约束

只有账号已登录、`status == ENABLED`、`!isFromCache`、`fullCode != null` 且当前未提交变更时才展示可复制的 8 位数字。字符串保留前导零。失效、退出、换区、关闭、进入维护或刷新丢失完整码时，清空原生视图的旧值和弹窗。

| BathCodeStatus | 显示和操作 |
| --- | --- |
| `UNKNOWN` | 暂无有效结果，可刷新 |
| `UNSET` | 分区未设置，允许重设。服务端空值优先于旧前缀 |
| `DISABLED` | 已停用，仅提供开启入口 |
| `NEEDS_PREFIX` | 只可提示当前返回的 `suffix: String?` 后三位，允许本机补录已有五位或重设。缓存无后缀时先刷新 |
| `ENABLED` | 仅使用共享层已确认的 `fullCode: String?`，UI 不自行拼接 |
| `CACHED_ENABLED` | 上次同步时开启，当前可用性未知，完整码为空 |
| `INVALID` | 格式异常或回查不一致，请刷新核对 |

`BathCode` 与 `BathLedger` 各自有 `isFromCache: Boolean`、`lastSyncedEpochMillis: Long?`。离线时分别标记缓存来源与上次同步时间。账单只缓存后勤第一页，离线时禁用翻页。普通 500、超时或断网保留登录，任何缓存状态均不返回可复制码。后勤 401、业务失效码或明确失效提示只允许当前请求版本清理会话、可见码和缓存。改码请求发出前移除本机旧前缀，超时回查只接受服务端确认内容，仅有后缀时需重新补录。

## 账单和首页摘要

`BathLedger` 的 `bills: List<BathBill>` 可为空。`balanceFen: Long?` 与 `balanceSource: BathBalanceSource?` 配对，`WALLET` 表示钱包或直接余额，`LAST_TRANSACTION` 表示最新有效流水后的余额，需标为「最近流水余额」。`page: Int` 从 1 开始，0 表示暂未分页，`hasMore: Boolean` 控制下一页。后续页追加记录并保留首页余额和同步时间。趣智校园仅查询上海时区当月吹风机及热水器记录。

`BathBill` 提供 `source: BathSource`（`LOGISTICS` 趣智后勤、`CAMPUS` 趣智校园）、`kind: BathBillKind`（`BATH` 洗浴、`DRYER` 吹风、`WATER_HEATER` 热水器、`RECHARGE` 充值、`REFUND` 退款、`OTHER` 其他）、`description: String`、`time: String?`、`amountFen: Long?`、`afterMoneyFen: Long?`。消费为负，充值退款为正，无法精确转换的金额为 null。时间可能为中文本地日期时间或紧凑年月日时分秒。

`BathHeadlineSnapshot` 包含 `available`、`logisticsBalanceFen: Long?`、`campusBalanceFen: Long?`、`isLowBalance`、`isFromCache`、`lastSyncedEpochMillis: Long?`、`isMaintenance`。提醒已开启且任一已知余额小于等于阈值时标低余额。摘要标记任一已知余额来自缓存，时间取已知余额较早的同步时间。维护期间仅 `isMaintenance` 为真。首页和徽章无需读取任何使用码。

## 事件签名

| BathUiEvent | 语义 |
| --- | --- |
| `LoadInitial`、`Refresh` | 首次加载、主动重新查询两个独立账号 |
| `RequestSmsCode(phone: String)` | 向趣智后勤申请短信，手机号为 11 位 ASCII 数字 |
| `LoginWithPassword(phone: String, password: String)`、`LoginWithSms(phone: String, smsCode: String)` | 后勤密码登录或六位短信登录，传入原始输入，仅在共享层按协议转换 |
| `SignOutLogistics` | 清后勤凭据、前缀和账号缓存，保留本机提醒偏好 |
| `SelectProject(projectId: String)` | 从返回清单选区，独立查询使用码和流水 |
| `SaveLocalPrefix(prefix: String)` | 仅在获得新鲜后缀时补录已有五位数字，仅写本机安全存储 |
| `SetPrefix(prefix: String)` | 远端重设并回查。可用 `BathCodePolicy.validPrefix(prefix)` 预检，五位 ASCII 数字，不得三连同、递增或递减 |
| `SetBathEnabled(enabled: Boolean)`、`SetDryerEnabled(enabled: Boolean)` | 分别切换并回查，等远端确认后更新 |
| `LoadMoreBills` | 当前分区后勤账单下一页 |
| `RefreshDryer` | 刷新趣智校园使用码、钱包与当月记录。校园登录变更会自动刷新 |
| `GenerateDryerCode`、`ConfirmDryerCode`、`CancelDryerCode` | 生成预览、确认替换并回查、关闭预览。关闭弹窗或页面时派发取消，UI 不回传候选字符串 |
| `UpdateAlerts(alertsEnabled: Boolean, lowBalanceThresholdFen: Long)` | 保存提醒开关和非负整数分阈值 |
| `DebugSetState(preset: BathPreset)` | 预览专用，支持 `LOADING`、`EMPTY`、`CONTENT`、`NEEDS_PREFIX`、`EXPIRED`、`OFFLINE`、`ERROR`、`MAINTENANCE`。真实维护优先。发出正常事件后恢复真实状态 |

## 隔离与扫码

后勤仅直连 `qzhqapi.china-qzxy.cn`，独立 `QUZHI_LOGISTICS` 客户端使用无状态 Cookie 存储，关闭重定向和请求重放。登录会话与按手机号、分区隔离的前缀进入安全存储，普通缓存只含分区选择、状态元数据、后勤首页账单和偏好。密码、摘要、短信、完整码、后缀和候选码不持久化。吹风机复用 `QUZHI` 账号及其客户端，直连 `v3-api.china-qzxy.cn`，不从洗浴页面清理校园会话或控水订单。校内认证与胖乖均不参与。

统一扫码调用 `QuzhiQrParser.classify(raw: String): QuzhiQrRoute?`。裸 MAC、合法 KLCXKJ-Water 和趣智校园设备链接走 `WATER`，后勤域名、趣智洗浴路径或明确后勤标识走 `BATH`。null 交给其他解析器。分类仅决定导航，不自动请求设备、开启用水或替换使用码。
