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

胖乖支持 `qiekj.com` 及其子域链接中的设备查询参数、`/goods/<id>`、`/device/<id>` 及 4 至 32 位数字贴纸。登录后绑定成功会保存设备并通过 `Content.inlineNotice` 显示设备名称。`PANGGUAI/bound_devices` 排在最近使用记录之前，两者按 `deviceId` 去重。移除绑定后，最近使用列表中仍有的设备回到原排序。退出会清理胖乖命名空间。格式错误或临时查询失败时保留已有 `Content` 的余额和列表。认证过期时通过 `AuthExpired` 提示重新短信登录。

`QiekjApiClient.deviceDetails(token: String, goodsId: String): LaundryDeviceSummary` 是模块内的挂起函数。绑定读取设备详情即可完成，服务端可省略 SKU、名称及可用状态。默认构建按 `qiekj-android` 的令牌流程查询；通过 `PlatformDependencies.laundrySigner` 注入 `QiekjRequestSigner` 时沿用签名流程。短信验证成功并安全保存令牌后即进入 `SignedIn`。设备和余额分别同步，非鉴权错误通过 `Content.inlineNotice` 提示，不要求重新登录。

### 胖乖生活：识别、状态与提醒

- `https://h5.qiekj.com/skip` 机身码以 `NQT` 标识设备，可能附带厂商参数。共享层只保存该标识的摘要，不访问二维码链接，不将标识当作 `goodsId`。仅当设备记录提供匹配标识时自动关联；其余可通过 `RenameDevice` 命名和 `LinkDevice` 手动确认关联，不按设备名或顺序猜测。
- 双端在页面处于前台时调用 `setMonitoring(true)`，退出或转入后台时停止。共享层每约 30 秒更新最近使用和已保存的在线设备，缺失状态不代表空闲。距上次采样超过 90 秒或同步失败时不允许依据旧数据新建跟随提醒。
- `StartReminder(deviceId, isPickup, minutes)` 的 `minutes=0` 使用可用的设备估时，`1..240` 为手动计时。排队提前 3 分钟提醒，取衣另在预计结束时提醒；同一设备重新设置会替换，`CancelReminder`、移除、退出与鉴权过期会清理对应提醒。计时不会产生订单、扣款或启动设备。
- 系统桥接在应用根部订阅 `reminderPlan`。`ready=false` 表示尚未恢复，不应清空系统通知。`ready=true` 的 `alerts` 为全量待调度计划；同一 `key` 的截止时间、标题或正文可能发生变化。离开页面后按最后一次估时发送本地通知，不代表服务器确认洗衣完成。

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
