# 校园卡共享契约（M1–M4）

共享包为 `com.ujsbox.feature.card`，通过 `UJSBoxShared` 导出。状态与事件定义见 [CardContracts.kt](../feature/card/src/commonMain/kotlin/com/ujsbox/feature/card/CardContracts.kt)。

## 接入与生命周期

- 使用 `AppContainer.makeCardViewModel()`。在同一校园账号的根导航作用域保留同一个实例，供今日、服务中心和详情页订阅。实例会监听校内会话并在已登录时加载。不要在每次绘制、进入弹窗或切换标签时反复构建。
- 注册项为 `ModuleId.CARD`、`CampusServiceId.CARD`，路由、服务与仪表卡的 key 都是 `card`。服务中心归入「宿舍与生活」。
- `CardViewModel.state: StateFlow<CardUiState>`、`headline: StateFlow<CardHeadlineSnapshot>`、`webAuthPlan: StateFlow<CardWebAuthPlan?>`、`rechargeLaunchPlan: StateFlow<CardRechargeLaunchPlan?>` 均只读。事件入口为 `onEvent(event: CardUiEvent)`，在主线程调用。Android 通过 `collectAsStateWithLifecycle()` 订阅，iOS 在 `@MainActor` 上通过 SwiftUI 的 `.task` 为每条流单独执行 `for await value in viewModel.state` 等循环。使用 SKIE 的 `onEnum(of:)` 处理密封层级，Swift 对可空数值按生成接口拆箱。Kotlin 带默认值的事件参数在 Swift 端显式传入，如 `capturedOrderId: nil`。
- 登录及充值计划是仅在当前流程有效的对象。每个非空实例仅启动一次浏览器。流变为 null、账号变化、页面销毁时，关闭对应浏览器、清空本次会话并丢弃迟到的回调。禁止在应用恢复、重组或返回导航时重复打开。
- `CardHeadlineSnapshot` 包含 `available`、`balanceFen: Long?`、`isLowBalance`、`boundDormTitle: String?`、`remainingKwh: Double?`、`isLowElectricity`、`fromCache`。非 Content 期间各布尔值为 false，其他值为 null。未获得金额或电量时显示「—」。金额统一用整数分，电量用 kWh，时间戳用 Unix 毫秒。

## 页面状态与事件

| CardUiState | 操作 |
| --- | --- |
| `Loading` | 等待本机缓存或网络响应 |
| `SignedOut` | 进入已有校内登录流程 |
| `CardAuthRequired(reason, canUseWebAuth)` | 用户点击授权后派发 `StartWebAuth`，也可用 `Refresh` 重试静默交换 |
| `Empty(message)` | 提示没有校园卡并允许 `Refresh` |
| `Error(error: DomainError)` | 显示领域错误并允许 `Refresh` |
| `VpnConflict(error: DomainError.VpnConflict)` | 提供 `RetryAfterVpnConflict` 和 `IgnoreVpnConflictAndRetry` |
| `Content` | 按下列子状态绘制，可派发 `Refresh` |

### 概览和账单

- `SelectSection(section)` 对应 `section: CardSection` 的 `OVERVIEW`、`BILLS`、`ELECTRICITY`。用 `SelectCard(id)` 在 `cards: List<CardSummary>` 中切换 `selectedCard`。卡片 id 仅用于当前列表。卡摘要包含 `id`、`name`、`maskedOwner`、`maskedNumber`、`displayBalanceFen`、`electronicBalanceFen`、`physicalBalanceFen`、`unsettledFen`、`isBlocked`。最后五项也直接暴露在 Content 上。实体卡金额已计入同一次返回的未结算金额，禁止二次加减。显示余额按学校账户配置计算，缺项或溢出时为 null。
- 显示 `lastSyncedEpochMillis`、`isFromCache`、`isRefreshing`、`inlineNotice`。缓存或刷新期间禁用付款码和充值，挂失、冻结时禁用付款码。低余额提醒使用 `alertsEnabled`、`lowBalanceThresholdFen`（默认 2000）、`isLowBalance`，修改时发送 `SetBalanceAlert(enabled, thresholdFen)`。
- `SetBillFilter(filter, month)` 会重置分页。对应字段是 `billFilter: BillDirectionFilter`（`ALL`、`EXPENSE`、`INCOME`）和 `billMonth: String?`（YYYY-MM 或 null）。根据 `billsPage`、`hasMoreBills`、`billsLoading`、`billsError` 显示 `LoadMoreBills`、重试或空列表。每页 30 条。重试第一页可重发筛选事件。
- `bills: List<CardBill>` 每项包含 `orderId`、`title`、`time`、`amountFen`、`balanceFen`、`direction`、`category`、`merchant`、`payment`、`description`。金额可空，按 direction 显示收支符号，ALL 表示方向未知。概览可截取列表前几项。缓存只保留最近 10 条摘要，订单号及详细说明可能为空。
- 快照调试可用无参 `CardViewModel()` 加 `DebugSetState(preset)`。可选 `CardPreset.LOADING`、`SIGNED_OUT`、`AUTH_REQUIRED`、`EMPTY`、`ERROR`、`VPN_CONFLICT`、`CONTENT`、`LOW_BALANCE`。

### 动态付款码

- 仅在前台且付款弹窗已打开时派发 `OpenPaymentCode`。每个关闭路径均发送 `ClosePaymentCode`。应用进入非活动或后台时立即发送 `SetPaymentCodeForeground(false)` 并清除原生位图和可见码，恢复时发送 `SetPaymentCodeForeground(true)`。弹窗仍在时共享层会重新取码。Android 应在窗口切换前处理隐私遮挡，iOS 应在 scene 失活时遮挡应用切换器快照。
- `paymentCode: PaymentCodeUiState` 有 `Hidden`、`Loading`、`Ready(codeValue, methodName, methods, selectedMethodId, remainingSeconds, totalSeconds)`、`Expired(reason)`、`Error(error)`。只有 Ready 且剩余秒数为正时渲染。每次收到其他状态立即移除旧码。用 `SelectCodeMethod(id)` 选择 `CodeMethod(id, name)`，失败后可再次发送 `OpenPaymentCode`。
- 有效期取接口和学校刷新间隔的较小值，扣除请求耗时。共享层在到期前最多 4 秒收回付款码并刷新。禁止将码值、位图、计划、凭据或原始响应写入剪贴板、截图缓存、持久化状态、日志、分析事件和崩溃附件。

### 宿舍电费

- `electricity: ElectricityUiState` 包含 `boundDorm: DormBinding?`、`remainingKwh`、`showDetails: List<ElectricityDetailItem>`（label、value）、`estimatedDaysRemaining`、`lastCheckedEpochMillis`、`isLoading`、`error`、`picker`、`rules: ElectricityRules?`（price、minFen、maxFen、remark）及 `customPrice`、`rechargeBlocked`、`tip`、`minFen`、`fixedFen`。用 `RefreshElectricity` 查询，`UnbindDorm` 移除绑定和历史。设置 `SetElectricityAlert(enabled, thresholdKwh)` 后读取 `alertsEnabled`、`lowElectricityThresholdKwh`（默认 15.0）和 `isLowElectricity`。两类低值提醒均在启用且读数小于等于阈值时生效。
- `OpenDormPicker` 打开 `DormPickerUiState(isOpen, selected, options, isLoading, error)`。按 `level` 从 0 到 3 显示校区、区域、楼栋、房间。选项是 `DormOption(id, name)`。派发 `SelectDormOption(id)`、`PreviousDormLevel` 或 `CloseDormPicker`。第四次选择自动绑定和查询。学校字段 `DormBinding(campus, building, floor, room)` 分别对应上述四级，拼接标题为 `title`。
- 读数变化才追加历史，每次成功查询更新检查时间。估算使用近 14 天连续下降且跨度至少 6 小时的样本。回升后重新采样，数据不足时估算为 null。

## 校园卡授权和官方充值

- 静默 CAS 只接受一卡通站点返回的结构有效且未过期的 JWT，服务端负责验证。需要 SPA 完成交换时，`StartWebAuth` 生成 `CardWebAuthPlan(loginUrl, viaWebVpn, syncedCookies)`。使用隔离临时 WebView，按 `SyncedWebCookie` 原有域、路径及安全属性预置 Cookie。只允许 `ykt.ujs.edu.cn`、`pass.ujs.edu.cn` 及其合法 `webvpn.ujs.edu.cn` 重写地址。通过 `CardNavigationPolicy.isAllowedAuthUrl(url)` 检查每次导航。
- 仅在已提交的顶层一卡通登录落地页读取本次会话的 `sessionStorage.access_token`。执行脚本前和回调时都检查 `CardNavigationPolicy.isCardOrigin(url)`、当前计划身份和线路。禁止向 iframe、统一认证页或其他 WebVPN 上游传递令牌。成功派发 `CompleteWebAuth(token)`，取消派发 `CancelWebAuth`，立即销毁临时浏览器及其存储，避免清除其他模块数据。
- `cardRechargeRules: CardRechargeRules?` 只用于展示，字段为 `minFen`、`maxFen`、`amounts`、`allowCustom`、`wholeYuanOnly`。派发 `OpenRecharge(kind)`，kind 为 `CardRechargeKind.CARD` 或 `ELECTRICITY`。遇到 `rechargeBlocked` 时不提供电费充值。
- `CardRechargeLaunchPlan(kind, title, targetUrl, originUrl, viaWebVpn, accessToken, allowedHosts)` 把用户交给学校官方页面。只在隔离 WebView 的受信任一卡通顶层文档按本次目标 URL 初始化 sessionStorage。不要把令牌拼进 URL、向通用请求追加凭据或跨上游共享存储。WebVPN 多个上游共用浏览器源，切换离开一卡通上游前清空该存储，无法确保隔离时终止本次交接。付款金额、选择宿舍和最终确认均由用户在学校页面完成。
- 所有导航均以 `CardNavigationPolicy.isAllowedWebUrl(url)` 为准，不能只比较 allowedHosts。HTTPS 限制为上述学校站点、`ecardpay.ujs.edu.cn` 和微信指定收银台路径。只有明确用户付款动作且 `isAllowedWechatPayUrl(url)` 通过时才交由微信打开。用 `extractCheckoutOrderId(url)` 仅提取学校收银台的订单标识，不保留整个链接。
- 从收银台返回或关闭页面时，在计划仍有效时发送一次 `OnRechargeReturned(kind, capturedOrderId)`，未取得订单号时传 null。共享层刷新余额及账单或宿舍读数，若提供订单号则发起一次只读核对。电费入账还须匹配流水、订单、金额及入账标志。显示 `rechargeNotice` 并提供 `DismissRechargeNotice`。未确认时提示用户核对原订单，禁止自动重复支付。未实现后台轮询或跨进程续查。
- `NetworkNamespace.CARD` 禁用自动重定向，校园卡 Cookie 仅在独立内存容器有效。凭据仅写入 `SecureStorage(StorageNamespace.CARD)` 并绑定校内私有 cacheScope。HTTP 或 JSON 401 仅撤销校园卡授权。账号切换、校内会话失效或登出会清空校园卡计划、缓存和凭据。学校 Cookie、邮箱及第三方业务数据不受校园卡清理影响。
