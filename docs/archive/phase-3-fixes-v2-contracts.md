# Phase 3.5 v2 共享层契约

## 原生端调用

Android 与 iOS 扫描器将原始二维码字符串交给对应的 ViewModel。共享层负责解析与设备查询。以下 Swift 拼写依照已集成的 `UJSBoxShared` 导出约定，Apple framework 编译仍需在 macOS 上验证。

| Kotlin | Swift |
|---|---|
| `WaterSessionUiEvent.BindDeviceByQr(qrContent: String)` | `WaterSessionUiEventBindDeviceByQr(qrContent:)` |
| `QuzhiQrParser.extractMac(raw: String): String?` | `QuzhiQrParser.shared.extractMac(raw:)` |
| `PangguaiUiEvent.BindDeviceByQr(qrContent: String)` | `PangguaiUiEventBindDeviceByQr(qrContent:)` |
| `PangguaiUiEvent.RemoveSavedDevice(deviceId: String)` | `PangguaiUiEventRemoveSavedDevice(deviceId:)` |
| `PangguaiQrParser.extractGoodsId(raw: String): String?` | `PangguaiQrParser.shared.extractGoodsId(raw:)` |

两端继续用 `onEvent`（Swift 为 `onEvent(event:)`）派发事件。已移除 `QUZHI_ALIPAY_MINIPROGRAM_URI` 及 Swift 的 `WaterContractsKt.QUZHI_ALIPAY_MINIPROGRAM_URI`。趣智支持机身 `KLCXKJ-Water,M,...`、独立 MAC 和带设备参数的 HTTP(S) 链接，统一生成 12 位大写十六进制 MAC。无效 QR 通过 `QuzhiAccountState.Error(ParseFailure)` 提示，成功查询后恢复 `SignedIn(balanceText)`。绑定只保存设备，开始供水仍需独立的 `Start` 事件。

胖乖支持 `qiekj.com` 及其子域链接中的设备查询参数、`/goods/<id>`、`/device/<id>` 及 4 至 32 位数字贴纸。登录后绑定成功会保存设备并通过 `Content.inlineNotice` 显示设备名称。`PANGGUAI/bound_devices` 排在最近使用记录之前，两者按 `deviceId` 去重。移除绑定后，最近使用列表中仍有的设备回到原排序。退出清除凭据、缓存及提醒，不抹除按账号隔离的未核对订单。格式错误或临时查询失败时保留已有 `Content` 的余额和列表。认证过期时通过 `AuthExpired` 提示重新短信登录。

`QiekjApiClient.deviceDetails(token: String, goodsId: String): LaundryDeviceSummary` 是模块内的挂起函数。绑定读取设备详情即可完成，服务端可省略 SKU、名称及可用状态。默认构建按 `qiekj-android` 的令牌流程查询；通过 `PlatformDependencies.laundrySigner` 注入 `QiekjRequestSigner` 时沿用签名流程。短信验证成功并安全保存令牌后即进入 `SignedIn`。设备和余额分别同步，非鉴权错误通过 `Content.inlineNotice` 提示，不要求重新登录。

### 胖乖生活：识别、状态与提醒

- `https://h5.qiekj.com/skip` 机身码包含 `NQT`，部分还带 `Company`、`CommunicateType` 和 `Ver`。登录后主动扫这两种格式时，已关联的在线设备按本机摘要匹配；未关联时由胖乖隔离客户端向固定的 `goods/scan/v2` 提交 `NQT`，不跟随任意扫码网址。返回的 `id` 用作 `goodsId` 查询设备详情，合并设备类别、名称和状态；不要求设备曾在账号历史中出现。原始二维码、`NQT` 和商户标识均不写入设备缓存。
- 无法确认映射或详情查询失败时保留本机卡，支持重新扫码、`RenameDevice` 命名及 `LinkDevice` 手动关联。自动关联按标识去重，保留本机手动提醒的截止时间，不按名称、位置或顺序猜测。设备显示为「已保存」只表示已关联，不代表空闲、已付款或正在运行。
- 仅在刚扫到已知的两种机身码格式时提供 `Content.handoff`（试用）。用户点「用支付宝打开机身码」后，原生端调用一次性 `takeLaunchUri()`，将官方机身链接交给支付宝网页容器。90 秒后、换码、登出或重启均不可复用。没有附带登录凭据、商户、金额或订单，不能保证与支付宝扫一扫的路由相同。系统打开结果经 `HandoffResult` 回传，成功仅触发下次前台同步，不能判断付款或启动提醒；未直达时建议使用支付宝扫一扫。
- 扫码关联在线设备或点击「模式与价格」时，`Content.catalog` 按需加载设备服务项，不随状态轮询重复查询。洗衣机显示原价及预计分钟数；吹风机按端口和启用的时长档位展示，不把端口基础费率当成套餐价。折扣及实付金额以胖乖官方页面为准。浏览、核价和模拟支付不持久化价格、选择与跳转信息。
- `SelectService` 对支持的预付洗衣模式只读核对可用性、单项报价和单次支付渠道。设备、服务项、数量或金额不符时停止；单次渠道不等于收银台订单。此流程不创建订单，不把模式、金额或凭据传给支付宝。报价流程参考 [简洗的流程复查](https://github.com/xiyuchengxu/jianxi/blob/main/PROTOCOL_AUDIT.md)，仅以模拟响应验证，不视为胖乖官方接口承诺。
- `StartModeTimer` 需用户确认已自行启动洗衣，按所选洗衣时长从点击时刻建立本地取衣提醒；不覆盖已有提醒。关闭目录、重扫或退出后，旧的服务项不能用于创建计时。
- 双端在页面处于前台时调用 `setMonitoring(true)`，退出或转入后台时停止。共享层每约 30 秒更新最近使用和已保存的在线设备，缺失状态不代表空闲。距上次采样超过 90 秒或同步失败时不允许依据旧数据新建跟随提醒。
- `StartReminder(deviceId, isPickup, minutes)` 的 `minutes=0` 使用可用的设备估时，`1..240` 为手动计时。排队提前 3 分钟提醒，取衣另在预计结束时提醒；同一设备重新设置会替换，`CancelReminder`、移除、退出与鉴权过期会清理对应提醒。计时不会产生订单、扣款或启动设备。

- 系统桥接在应用根部订阅 `reminderPlan`。`ready=false` 表示尚未恢复，不应清空系统通知。`ready=true` 的 `alerts` 为全量待调度计划；同一 `key` 的截止时间、标题或正文可能发生变化。离开页面后按最后一次估时发送本地通知，不代表服务器确认洗衣完成。

#### Android 洗衣付款演练（Debug）

- 打开洗衣机「模式与价格」，调试版默认开启「模拟支付」。点选有有效模式编号和正价的洗衣模式即可看到本机收银台。开关关闭后恢复原有只读核价流程，不会启用真实下单。吹风机、零元服务和价格不明的服务不进入模拟收银台。
- 模式列表仍来自设备查询。模拟下单、预付、取消和结果复查都仅在内存中进行，不把模拟订单传给 SDK、不启动机器、不设置真实提醒。待确认只复查同一单；切换目录或登出后旧回调失效。此功能不是支付宝沙箱。
- Android 通过 `com.alipay.sdk:alipaysdk-android` 编译 `PangguaiAlipay`，仅支持接收商户提供的单次 App 支付订单。共享层核对应用、订单号、金额与产品类型，禁止签约类附加项；原始订单串只消费一次，不写入日志或持久化。SDK 的结果不能替代商户确认。

#### Android 洗衣单次预付（受控接入，默认未配置）

- 正式接入需要在 `PlatformDependencies` 同时提供获授权的胖乖请求签名能力 `laundrySigner` 和下单授权实现 `laundryOrderAuthority`（指定商户支付宝应用 ID、用户同意的实时定位、该笔请求的服务商授权）。默认构建不提供这些能力，短信登录或关闭模拟都不会解锁正式下单。不要把签名密钥写入源码或 APK，也不要把用户令牌传给授权实现。
- 配置齐全且设备可用时，Release 打开目录可直接点付费模式，Debug 需关模拟并主动启用正式支付。`PayWithAlipay` 重新核对同一台预付洗衣机、模式、数量、金额、优惠和单次渠道。创建前先在系统安全存储的 `PANGGUAI` 命名空间写入按账号隔离的意图；返回后保存原单标识。未取到订单号的超时不可盲目重试，需到胖乖核对；当前没有按创建意图找回订单号的授权接口，此时不会自动解除下单限制。
- `WasherMerchant` 通过隔离客户端直连服务商创建订单、获取首次预付参数。只有通过应用、订单号和金额检查的单次支付串才能传入 `PangguaiAlipay.present`。不持久化支付串、定位或风控凭据。支付宝返回后由商户确认结果；取消收银台不等于关闭订单。未确认时可通过 `Content.pendingPayment` 重新打开原订单，`CheckPayment` 仅查询，不重新下单或调起付款。不调用余额扣款、代扣、设备启动或同步接口。
- 参考简洗公开的预付流程；`WasherOrderFlowTest` 只使用 MockEngine 和假收银台。正式接口授权、生产响应字段、商户应用与本包兼容性以及真机收银台均未验证。该测试不提交真实订单或扣款。

## 校内网页认证

`CampusAuthUiEventOpenWebLogin(studentId:rememberAccount:)`、`CampusAuthUiEventCompleteWebLogin(studentId:rememberAccount:viaWebVpn:landingUrl:cookies:)` 和 `.webLoginRequired(let page)` 的参数表沿用上一版。原生端应加载 `page.loginUrl` 并保留 `page.viaWebVpn`。

`openWebLogin` 请求带 ehall `service` 的 CAS 登录页，`login` 的密码登录仍使用裸 `/cas/login`。`completeWebLogin` 和 `restoreSession` 经由选定线路重新访问带 `service` 的入口。验证要求最终响应为 2xx、无登录表单和错误提示，并且检测到服务端新签发的授权 Cookie、CAS 登录成功页或 ehall 的 `/new/index.html`。WebVPN 请求上限为 12 次，直连使用相同上限。

通过校验的网页 Cookie 在 `SCHOOL_AUTH` 安全存储中最多保留七天。重新创建仓库后仍需由服务器确认会话。网页导入验证失败、退出或清除会话时删除对应凭据。测试覆盖伪造 CASTGC、隔离的重启恢复、长 WebVPN 跳转，以及已登录页面仅引用滑块脚本的情况。

## Windows 验证

在 JDK 21.0.10 下执行 `verifyModuleBoundaries` 并以 `--rerun` 重新执行各宿主测试任务。以下为本次 24 份 JUnit XML 的汇总。

| 模块 | 测试数 | 失败 | 错误 | 跳过 |
|---|---:|---:|---:|---:|
| `:core:common` | 5 | 0 | 0 | 0 |
| `:core:network` | 3 | 0 | 0 | 0 |
| `:core:storage` | 10 | 0 | 0 | 0 |
| `:school-auth` | 27 | 0 | 0 | 0 |
| `:feature:academic` | 9 | 0 | 0 | 0 |
| `:feature:portal` | 1 | 0 | 0 | 0 |
| `:feature:pangguai` | 5 | 0 | 0 | 0 |
| `:feature:quzhi` | 8 | 0 | 0 | 0 |
| `:feature:bus` | 5 | 0 | 0 | 0 |
| `:shared-umbrella` | 13 | 0 | 0 | 0 |
| **合计** | **86** | **0** | **0** | **0** |

`:core:ble:testAndroidHostTest` 返回 `NO-SOURCE`。`settings.gradle.kts` 中没有 `:core:config` 项目，其指定任务无法解析，远程配置测试归属 `:core:common`。本次 `:androidApp:assembleDebug` 因 `LifeServicesScreen.kt` 第 78、1143 行仍引用删除的支付宝常量而失败。iOS `LifeTabView.swift` 也需同步迁移。
