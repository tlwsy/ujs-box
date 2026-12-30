# 校园认证过期与自动登录（Issue #45）

`:school-auth` 经 `:shared-umbrella` 的 UJSBoxShared 导出。Android 与 iOS 通过 `AppContainer.makeCampusAuthViewModel()` 取得模型，订阅现有 `state` 和新增的 `autoLoginStatus`。两条流可能先后到达。Swift 6 在主执行器上消费 SKIE 异步序列，视图退出时取消订阅。

## 公共契约

`CampusAuthRepository` 和 `CampusAuthViewModel` 均暴露 `val autoLoginStatus: StateFlow<CampusAutoLoginStatus>`。仓库首次收集时读取安全存储，水合前的 `.value` 只是内存初值。

```kotlin
data class CampusAutoLoginStatus(
    val hasLoggedInBefore: Boolean = false,
    val hasSavedCredentials: Boolean = false,
    val savedStudentIdHint: String = "",
    val autoLoginEnabled: Boolean = false,
    val isAutoLoggingIn: Boolean = false,
    val shouldPromptSetup: Boolean = false,
    val sessionKickedOut: Boolean = false,
    val isAutoLoginPaused: Boolean = false,
    val lastFailure: AutoLoginFailureInfo? = null,
    val pendingCredentialSave: PendingAutoLoginSave? = null,
)

data class PendingAutoLoginSave(val studentIdHint: String, val isUpdate: Boolean, val promptId: String)

data class AutoLoginFailureInfo(val reason: AutoLoginFailureReason, val userMessage: String)
enum class AutoLoginFailureReason {
    INVALID_CREDENTIALS, ACCOUNT_LOCKED, WEB_VERIFICATION, IMAGE_CAPTCHA,
    NETWORK, TIMEOUT, VPN_CONFLICT, SERVICE,
}

// CampusAuthUiEvent 新增子类型，通过 CampusAuthViewModel.onEvent(event) 派发
class SaveAutoLoginCredentials(val studentId: String, val password: String,
    val enableAutoLogin: Boolean, val triggerLoginIfNeeded: Boolean) : CampusAuthUiEvent
data class ConfirmPendingAutoLoginSave(val promptId: String, val enableAutoLogin: Boolean) : CampusAuthUiEvent
data class DiscardPendingAutoLoginSave(val promptId: String) : CampusAuthUiEvent
data class SetAutoLoginEnabled(val enabled: Boolean) : CampusAuthUiEvent
data object ClearSavedAutoLoginCredentials : CampusAuthUiEvent
data object TriggerAutoLogin : CampusAuthUiEvent
data object DismissAutoLoginPrompt : CampusAuthUiEvent

// CampusAuthViewModel 同步清理方法，Android 与 Swift 均在主线程调用
fun clearPendingLoginRetry()

// CampusAuthRepository 新增挂起函数，原生 UI 只派发事件
suspend fun saveAutoLoginCredentials(studentId: String, password: String,
    enableAutoLogin: Boolean, triggerLoginIfNeeded: Boolean)
suspend fun confirmPendingAutoLoginSave(promptId: String, enableAutoLogin: Boolean)
suspend fun discardPendingAutoLoginSave(promptId: String)
suspend fun setAutoLoginEnabled(enabled: Boolean)
suspend fun clearSavedAutoLoginCredentials()
suspend fun triggerAutoLogin(ignoreVpnConflict: Boolean = false)
suspend fun dismissAutoLoginPrompt()
```

`SubmitLogin(studentId: String, password: String, rememberAccount: Boolean, captchaCode: String?)` 签名不变。记住账号只影响原有学号回填。保存密码需要单独授权。Swift 侧传齐保存事件的四个参数，单例事件沿用项目现有的 `.shared` 调用方式。

## 已验证的原生密码登录

仅在 `SubmitLogin` 通过学校验证且会话建立后，共享层才考虑提供一键保存。图形验证码页面本身不会产生提示，以最终通过验证的那次提交为准。失败、取消、尚待验证、静默登录和会话恢复均不创建待保存凭据。

### 原生登录线路与验证

`SubmitLogin` 与已保存凭据登录共用认证预检。双端使用相同事件，由共享层按网络模式选择实际线路。

| 网络模式 | 预检和提交 |
| --- | --- |
| `CAMPUS_DIRECT` | 仅接受直连的官方 CAS 登录地址。预检跳转后若地址变更或附带其他服务参数，停止提交。 |
| `WEBVPN` | 从官方网关入口开始，确认改写后的 CAS 登录页只有一个 `service`，其值与 `WEBVPN_LOGIN_URL` 完全相同。完成网关登录后，再向办事大厅服务复核。 |
| `AUTO` | 先直连，只有预检传输失败才回落至上述网关流程。提交密码后不得切换线路重放。 |

图形验证码由用户输入。相同学号携带 `captchaCode` 再次派发 `SubmitLogin` 时沿用挑战表单、隔离 Cookie 和实际线路。若学校返回下一张验证码，重新核对 CAS 目标和服务。网关首页、验证码页面和未通过复核的响应均不能建立新会话或产生 `pendingCredentialSave`。

只有使用已保存凭据发起的登录才在提交前设置自动登录暂停标记。手动输入错误或账号被锁定时显示认证错误，保留已有的自动登录配置与暂停状态。

同页包含密码、动态码和扫码表单时，提交字段只取自密码表单。隐藏的本地校验文案和验证码模板不触发错误，页面级滑块标志仍然有效。学校明确提示验证码或滑块未通过，并随 HTTP 2xx 或 401 返回有效的新登录表单时，共享层再次核对 CAS 地址和服务，提示用户重新验证。此时不会签发会话或暂停自动登录。账号锁定和风控优先处理。没有验证码错误提示的 401 仍按凭据被拒处理。

### 原生手动滑块

直连、强制 WebVPN 和 AUTO 回落后的交互式 `SubmitLogin` 都由用户本人完成滑块。预检或密码提交后收到滑块表单时，共享层请求学校的拼图。拿到图片后直接等待手势，不运行图像匹配，也不自动尝试任何位移。已保存凭据的后台恢复沿用原流程。

```kotlin
// CampusAuthUiState
data class SliderCaptchaRequired(
    val studentId: String,
    val networkMode: CampusNetworkMode,
    val challengeId: String,
    val message: String,
    val isVerifying: Boolean = false,
) : CampusAuthUiState

class CampusSliderCaptchaImages(
    val challengeId: String,
    val backgroundPng: ByteArray,
    val piecePng: ByteArray,
)

// CampusAuthUiEvent
data class SubmitSliderCaptcha(val challengeId: String, val moveLength: Int) : CampusAuthUiEvent
data object RefreshSliderCaptcha : CampusAuthUiEvent
data object CancelSliderCaptcha : CampusAuthUiEvent

// CampusAuthViewModel 和 CampusAuthRepository
suspend fun loadSliderCaptchaImages(): CampusSliderCaptchaImages?

// CampusAuthRepository，原生视图通过 ViewModel.onEvent 派发上述事件
suspend fun submitSliderCaptcha(challengeId: String, moveLength: Int, ignoreVpnConflict: Boolean = false)
suspend fun refreshSliderCaptcha(ignoreVpnConflict: Boolean = false)
suspend fun cancelSliderCaptcha()
```

1. 收到 `SliderCaptchaRequired` 时在认证页内展示手动验证，隐藏密码表单和保存提示。按 `challengeId` 加载图片副本并清零拖动位置。仅当当前状态仍为同一挑战且返回图片的编号匹配时才渲染。返回空表示没有可用的当前图片。双端不得持久化图片或把图片放入日志。
2. 背景画布的逻辑宽度 `canvasLength = 280`。拼图与背景按相同比例显示。把用户从起点开始的实际水平位移乘以 280，除以当前显示的背景宽度，四舍五入到整数并限制在 `0..278`，两项长度需使用相同单位。仅在用户结束拖动时派发一次 `SubmitSliderCaptcha`，传入手势开始时的编号和 `moveLength`。Swift 使用 `Int32`。过期编号或越界值会被忽略。
3. `isVerifying` 为真时禁用拖动与刷新，允许取消。未对齐会换图、换编号并提示重新拖动。手动换图派发 `RefreshSliderCaptcha`。两者均保留本轮输入。服务端验证通过后才会提交密码，网关线路仍须完成办事大厅复核。登录成功后按同一规则生成 `pendingCredentialSave`。如学校继续要求验证，按新状态展示滑块或图形验证码。
4. 图片字段必须为合法 Base64，解码后每张 32 字节至 4 MiB。图片请求失败、格式错误或校验回执缺少有效签名时，停止原生提交并转入 `WebLoginRequired`。网页认证独立开始。验证或刷新遇到 VPN 冲突时，保留本轮挑战并支持 `RetryAfterVpnConflict` 与 `IgnoreVpnConflictAndRetry`。若密码已提交但结果未知，重试只取新图，需用户再次拖动。
5. 主动取消派发 `CancelSliderCaptcha`，共享层释放本轮暂存并在未登录时清理临时 Cookie，回到 `SignedOut`。关闭整个认证页时调用 `clearPendingLoginRetry()`。滑块暂存由仓库认证锁保护，重新登录、切换线路、恢复会话、转入网页登录或自动登录、退出账号、认证结束或致命失败都会撤销旧挑战。密码、签名和图片均不进入状态流和诊断。签名只用于本次提交。

### 保存与更新

| 认证前的已存凭据 | 登录成功后的提示 | 原有凭据处理 |
| --- | --- | --- |
| 无 | 保存并开启，`isUpdate = false` | 等待用户确认 |
| 学号相同、密码不同 | 更新已存密码，`isUpdate = true` | 保留原记录，关闭旧密码的静默重试 |
| 学号不同 | 更新已存密码，`isUpdate = true` | 维持换号清理行为，清除旧账号凭据，不允许新账号使用旧账号的私有缓存 |
| 学号、密码均相同 | 无 | 保持开关选择 |

学号去除首尾空白后精确比对，密码按原值比对。`isUpdate` 指登录前存在不同凭据，不能根据当前的 `hasSavedCredentials` 推导。用户放弃更新时，不会将新密码写入任何存储。

### 双端接入

1. 仅在 `state` 为 `Authenticated` 且 `autoLoginStatus.pendingCredentialSave` 非空时显示轻量确认框。两条流的到达顺序不固定。仅展示 `studentIdHint`（最多末四位），无需重新填写密码。Swift 端保留旧的九参数构造函数，使用新构造函数时可显式传入 `pendingCredentialSave: nil`。
2. 用当前弹窗创建时的 `promptId` 派发 `ConfirmPendingAutoLoginSave(promptId, enableAutoLogin = true)`。若用户明确选择只保存，传 `false`。确认会复用原子替换凭据、清除暂停和错误、设置自动登录开关的逻辑，不会再次发起认证。
3. 取消、滑动关闭或离开提示时派发 `DiscardPendingAutoLoginSave(promptId)`。提示消失或编号变化即撤下旧弹窗。不要在按钮回调里从最新状态取另一次登录的编号。重复操作和过期编号无效。
4. 一键提示与 `shouldPromptSetup` 互斥。放弃首次保存时也会记住跳过手动引导的选择。若写入该选择失败，本进程仍隐藏手动引导并报告错误，重启后按安全存储重新判断。此前跳过手动引导不会禁止下一次已验证的原生登录提供一键保存。

### 暂存与网页登录边界

待确认的密码只在认证锁保护的 `CampusAutoLoginStore` 内存中保留。状态流仅包含脱敏学号、更新标志及与凭据无关的随机提示编号。确认和放弃均先消费暂存，写入失败也不会恢复。保存失败由 `CampusAuthUiState.Error` 报告，用户可在设置中重新配置。密码事件与凭据对象的 `toString()` 脱敏，禁止记录密码、表单、存储原文或底层异常详情。

提示有效期为两分钟，超时清理并在确认时再次校验期限。进程终止、退出账号、手动保存、清除已存凭据、重新提交、打开或结束网页认证、切换线路和会话失效会撤销待保存凭据。移除引用不保证运行时立刻擦除不可变字符串。重启后不会恢复一键提示。

`CompleteWebLogin(studentId, rememberAccount, viaWebVpn, landingUrl, cookies)` 以及仓库的 `completeWebLogin` 签名保持不变。双端不注入密码读取脚本，不建立明文密码消息通道。网页、扫码或旧会话没有可供应用保存的已验证原生密码，按 `shouldPromptSetup` 使用手动配置。网页表单内容不能用作 `sessionStudentId`、`lastScopeStudentId` 或私有缓存所有权的证明。新网页会话重建 `privateCacheScope`，不签发 `passwordPrivateScope`。匿名网页登录保留既有教务缓存归属。

## 双端展示与交互

- 首次认证成功或旧版已有 `academicCacheScope`、`sessionStudentId`、`lastScopeStudentId` 任一记录时，`hasLoggedInBefore` 为真，可隐藏首次登录引导。退出校园账号会重置历史与提示。
- `sessionKickedOut` 表示曾登录且当前会话已失效。学校未提供可核实的下线原因。展示 `SignedOut.noticeMessage` 或统一常量 `CAMPUS_SESSION_EXPIRED_NOTICE: String`，只把其他端登录作为可能原因。网络超时、无法识别的响应、手动切到未登录线路不会单独触发此提示。
- `shouldPromptSetup` 为真时由原生界面显示一次 3 秒倒计时。避免与认证中、网页验证或验证码弹窗重叠。倒计时后关闭或跳过派发 `DismissAutoLoginPrompt`。保存成功会自动关闭提示，无需再发关闭事件。清除凭据后仍可从设置手动配置。
- 若通过 `DismissAutoLoginPrompt` 关闭手动引导时安全存储写入失败，共享层保留 `shouldPromptSetup` 并报告错误。双端本次会话可暂时隐藏提示，避免反复弹出。下次启动仍按安全存储中已确认的选择展示。
- `savedStudentIdHint` 只供展示，最多显示末四位，不能用于提交。界面提交后清空密码输入，不放入持久状态或日志。`triggerLoginIfNeeded=true` 会在尚未认证时立即尝试一次，即使静默开关关闭。已认证时仅保存。
- `isAutoLoggingIn` 为真时禁用重复提交，暂缓显示失效提示。失败后展示 `lastFailure?.userMessage`，与 `SignedOut.noticeMessage` 避免重复。开关和暂停分别显示。关闭静默开关保留凭据，清除凭据不退出当前会话。只要保存过凭据且当前未认证，用户可以主动派发 `TriggerAutoLogin`。
- 收到 `WebLoginRequired` 时打开返回的官方登录入口，禁止向网页注入保存的密码。收到 `CaptchaRequired` 时展示学校图形验证码，等待用户输入。VPN 冲突沿用 `RetryAfterVpnConflict` 与 `IgnoreVpnConflictAndRetry`。
- 退出整个认证页时调用 `campusAuthViewModel.clearPendingLoginRetry()`，释放手动密码与滑块重试，取消挂起的滑块验证。网页和一键登录重试继续保留。该方法可重复调用。认证页内暂时切换子视图时保留重试。
- `DebugSetState(AUTHENTICATED)` 只模拟首次成功后的提示，不改变真实认证状态。

## 恢复与安全边界

恢复、前台到期维护与业务重新校验共享认证锁。仅在原会话失效后尝试静默登录。不同的已知账号不能静默接管旧账号缓存。AUTO 仅在预检传输失败时回退，密码提交固定在选定的实际线路。WebVPN 从网关入口开始，核对 CAS 的 service、校验每个跳转并通过办事大厅服务复核。网关首页本身不能证明认证成功。

使用已保存凭据登录时，`INVALID_CREDENTIALS` 与 `ACCOUNT_LOCKED` 会持久暂停静默重试。提交期间若进程被终止或协程被取消，结果未知时也暂停，并以 `SERVICE` 提示。切换开关或重启无法解除。更新凭据或成功完成密码登录可解除。失败保留教务缓存作用域。凭据、开关、暂停原因和提示确认均只写入 `StorageNamespace.SCHOOL_AUTH` 的系统安全存储。Android 使用 Keystore/Tink 与 noBackupFilesDir，iOS 使用本机 Keychain 的 AfterFirstUnlockThisDeviceOnly。退出校园账号及成功全清会清除这些数据。

滑块图片只在设备内存中处理，不上传至自有服务或第三方识别服务。挑战、校验和密码提交沿用同一模块独立 Cookie 存储。直连与 WebVPN 均只允许学校官方 CAS 地址。服务端协议或图片格式变化时必须安全降级，不能跳过验证。

## 验证入口

- [CampusManualSliderTest](../school-auth/src/androidHostTest/kotlin/com/ujsbox/schoolauth/CampusManualSliderTest.kt) 覆盖真实手势事件契约、错误位移与过期编号、换图、后续验证码、密码被拒、确认保存、图片与签名校验、关闭竞态和 VPN 重试。网关及 AUTO 回落的滑块验证由 `CampusAutoLoginTest` 模拟复核。
- [CampusAutoLoginTest](../school-auth/src/androidHostTest/kotlin/com/ujsbox/schoolauth/CampusAutoLoginTest.kt) 覆盖原生登录后的保存与更新、相同凭据免打扰、过期或跨账号确认、放弃与写入失败、网页手动回退和私有缓存隔离，以及旧版水合、提示记忆、开关和清除、一键登录、自动恢复、并发与取消、跨重启暂停、验证码降级、WebVPN 回调、日志脱敏与预览事件。
- [CampusSliderCaptchaTest](../school-auth/src/commonTest/kotlin/com/ujsbox/schoolauth/CampusSliderCaptchaTest.kt) 与 [CampusLoginTest](../school-auth/src/androidHostTest/kotlin/com/ujsbox/schoolauth/CampusLoginTest.kt) 覆盖官方画布缩放、位置匹配、非法图片几何、直连/WebVPN 挑战请求、签名提取、一次刷新和畸形响应降级。
- [ReleaseContractTest](../shared-umbrella/src/androidHostTest/kotlin/com/ujsbox/shared/ReleaseContractTest.kt) 检查全清后安全存储和内存状态。测试使用模拟网络与内存安全存储，真实 CAS 与系统密钥存储仍需在设备上联调。
