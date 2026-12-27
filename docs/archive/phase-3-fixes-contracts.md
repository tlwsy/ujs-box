# Phase 3 共享层契约交接

Android 与 iOS 通过 `AppContainer.makeCampusAuthViewModel()`、`makeQuzhiViewModel()`、`makeBusViewModel()` 获取实例。Swift 导入 `UJSBoxShared`，用 `for await` 订阅状态流，在主线程调用 `onEvent(event:)`。下表中的 Swift 拼写沿用现有壳工程的生成规则，最终由 macOS 构建验证。

## 校内网页认证

```kotlin
// CampusAuthViewModel
val state: StateFlow<CampusAuthUiState>
fun onEvent(event: CampusAuthUiEvent)

// CampusAuthUiState
data class WebLoginRequired(val studentId: String, val networkMode: CampusNetworkMode,
    val loginUrl: String, val viaWebVpn: Boolean, val message: String) : CampusAuthUiState
// CampusAuthPreset.WEB_LOGIN_REQUIRED

// CampusAuthUiEvent
data class OpenWebLogin(val studentId: String, val rememberAccount: Boolean) : CampusAuthUiEvent
class CompleteWebLogin(val studentId: String, val rememberAccount: Boolean, val viaWebVpn: Boolean,
    val landingUrl: String, val cookies: List<SyncedWebCookie>) : CampusAuthUiEvent
data object CancelWebLogin : CampusAuthUiEvent

data class SyncedWebCookie(val name: String, val value: String, val domain: String, val path: String,
    val secure: Boolean, val httpOnly: Boolean)

// CampusAuthRepository
suspend fun openWebLogin(studentId: String, rememberAccount: Boolean, ignoreVpnConflict: Boolean = false)
suspend fun completeWebLogin(studentId: String, rememberAccount: Boolean, viaWebVpn: Boolean, landingUrl: String,
    capturedCookies: List<SyncedWebCookie>, ignoreVpnConflict: Boolean = false)
fun cancelWebLogin()
```

| Kotlin 成员 | Swift 调用或状态分支 |
|---|---|
| `OpenWebLogin` | `CampusAuthUiEventOpenWebLogin(studentId:rememberAccount:)` |
| `WebLoginRequired` | `switch onEnum(of: state)` 中的 `.webLoginRequired(let page)` |
| `CompleteWebLogin` | `CampusAuthUiEventCompleteWebLogin(studentId:rememberAccount:viaWebVpn:landingUrl:cookies:)` |
| `CancelWebLogin` | `CampusAuthUiEventCancelWebLogin.shared` |
| `WEB_LOGIN_REQUIRED` | `CampusAuthPreset.webLoginRequired` |

1. 从网页登录入口发送 `OpenWebLogin`。密码登录遇到滑块也会进入 `WebLoginRequired`。打开 `page.loginUrl`，保留 `page.viaWebVpn` 和该次的 `rememberAccount`。在隔离且初始为空的原生 WebView 中由用户完成滑块和登录，关闭时清理该次浏览数据。
2. 用户点击完成后，从官方页面所属的浏览器 Cookie 存储取出校内 Cookie，保留真实的域、路径、Secure、HttpOnly 属性。将 Cookie 和实际落地 URL 作为一次性内存事件发送。WebVPN Cookie 保持网关域。请勿通过页面 JavaScript 读取 Cookie，或记录认证 URL、学号、Cookie 和表单内容。
3. 以 `Authenticated` 为成功依据。网页回跳本身不会触发成功。共享层重新请求官方 CAS，验证失败后清除导入数据。返回按钮派发 `CancelWebLogin`。`CaptchaRequired` 继续处理旧式图形验证码。`VpnConflict` 的重试和忽略也适用于 `OpenWebLogin`。
4. 门户从 `https://ehall.ujs.edu.cn/` 启动。直连仅允许精确主机 `ehall.ujs.edu.cn` 使用 HTTP 和默认端口 80。Secure Cookie 仅通过 HTTPS 导出。WebVPN 的外层仍使用 HTTPS，原生端也需对重定向执行同等的域名和端口校验。

## 趣智短信登录

```kotlin
// QuzhiViewModel
val accountState: StateFlow<QuzhiAccountState>
fun onEvent(event: WaterSessionUiEvent)

// WaterSessionUiEvent
class RequestSmsCode(val phone: String) : WaterSessionUiEvent
class LoginWithSms(val phone: String, val smsCode: String) : WaterSessionUiEvent
// QuzhiAccountState
data class SmsCodeSent(val maskedPhone: String) : QuzhiAccountState

const val QUZHI_ALIPAY_MINIPROGRAM_URI = "alipays://platformapi/startapp?appId=2018090661238647"
```

输入 11 位手机号后发送 `WaterSessionUiEventRequestSmsCode(phone:)`。`.smsCodeSent(let sent)` 只含掩码号码，当前表单保留用户输入的手机号用于提交。输入六位短信验证码后发送 `WaterSessionUiEventLoginWithSms(phone:smsCode:)`。订阅 `.signedIn` 和 `.error` 处理结果。原账号有未结算订单时，更换手机号或账户会返回账户错误，控水页面继续展示原订单。可通过常量打开官方支付宝小程序，URI 中仅含小程序 ID。

## 校园巴士

```kotlin
data class CampusMapBounds(val southLat: Double, val northLat: Double, val westLon: Double,
    val eastLon: Double, val center: GeoPoint) {
    fun containsWgs84(point: GeoPoint): Boolean
}
object UjsCampusMap { val bounds: CampusMapBounds }
// BusUiState
data class Content(val lines: List<BusLineSummary>, val query: String = "", val selectedLineId: String? = null,
    val isLiveTelemetry: Boolean = false, val isOfflineCached: Boolean = false, val inlineNotice: String? = null,
    val campusBounds: CampusMapBounds = UjsCampusMap.bounds) : BusUiState
```

Swift 通过 `content.campusBounds.center` 和四个边界值设置地图初始视野，用 `containsWgs84(point:)` 检查 WGS‑84 点。默认展示博学线、求是线、明德线，其 `lineId` 分别为 `campus-boxue`、`campus-qiushi`、`campus-mingde`。每条线内部以 `stopId` 为列表键，`location == null` 的站点保留在列表中。共享层提供 WGS‑84 点，使用 GCJ‑02 底图时仅在渲染前转换一次。离线时读取 `isOfflineCached` 和 `inlineNotice`，只把 `isLiveTelemetry` 为真的线路标为实时。

## 共享层验收

Windows、JDK 21.0.10 下 `verifyModuleBoundaries` 和指定的 11 个 `testAndroidHostTest` 任务均构建成功。24 份 JUnit XML 共 80 个测试，0 失败、0 错误、0 跳过。各模块用例数为 core/common 5、core/storage 10、core/network 3、school-auth 24、academic 9、portal 1、pangguai 3、quzhi 7、bus 5、shared-umbrella 13。core/ble 的宿主测试任务为 `NO-SOURCE`。认证和短信测试使用 MockEngine。原生 WebView 交互、真实账号联调、Android Debug 组装以及 Apple framework 编译由双端接入阶段验证。
