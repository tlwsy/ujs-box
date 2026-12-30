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
)

data class AutoLoginFailureInfo(val reason: AutoLoginFailureReason, val userMessage: String)
enum class AutoLoginFailureReason {
    INVALID_CREDENTIALS, ACCOUNT_LOCKED, WEB_VERIFICATION, IMAGE_CAPTCHA,
    NETWORK, TIMEOUT, VPN_CONFLICT, SERVICE,
}

// CampusAuthUiEvent 新增子类型，通过 CampusAuthViewModel.onEvent(event) 派发
class SaveAutoLoginCredentials(val studentId: String, val password: String,
    val enableAutoLogin: Boolean, val triggerLoginIfNeeded: Boolean) : CampusAuthUiEvent
data class SetAutoLoginEnabled(val enabled: Boolean) : CampusAuthUiEvent
data object ClearSavedAutoLoginCredentials : CampusAuthUiEvent
data object TriggerAutoLogin : CampusAuthUiEvent
data object DismissAutoLoginPrompt : CampusAuthUiEvent

// CampusAuthViewModel 同步清理方法，Android 与 Swift 均在主线程调用
fun clearPendingLoginRetry()

// CampusAuthRepository 新增挂起函数，原生 UI 只派发事件
suspend fun saveAutoLoginCredentials(studentId: String, password: String,
    enableAutoLogin: Boolean, triggerLoginIfNeeded: Boolean)
suspend fun setAutoLoginEnabled(enabled: Boolean)
suspend fun clearSavedAutoLoginCredentials()
suspend fun triggerAutoLogin(ignoreVpnConflict: Boolean = false)
suspend fun dismissAutoLoginPrompt()
```

`SubmitLogin(studentId: String, password: String, rememberAccount: Boolean, captchaCode: String?)` 签名不变。记住账号只影响原有学号回填。保存密码需要单独授权。Swift 侧传齐保存事件的四个参数，单例事件沿用项目现有的 `.shared` 调用方式。

## 双端展示与交互

- 首次认证成功或旧版已有 `academicCacheScope`、`sessionStudentId`、`lastScopeStudentId` 任一记录时，`hasLoggedInBefore` 为真，可隐藏首次登录引导。退出校园账号会重置历史与提示。
- `sessionKickedOut` 表示曾登录且当前会话已失效。学校未提供可核实的下线原因。展示 `SignedOut.noticeMessage` 或统一常量 `CAMPUS_SESSION_EXPIRED_NOTICE: String`，只把其他端登录作为可能原因。网络超时、无法识别的响应、手动切到未登录线路不会单独触发此提示。
- `shouldPromptSetup` 为真时由原生界面显示一次 3 秒倒计时。避免与认证中、网页验证或验证码弹窗重叠。倒计时后关闭或跳过派发 `DismissAutoLoginPrompt`。保存成功会自动关闭提示，无需再发关闭事件。清除凭据后仍可从设置手动配置。
- 若关闭提示时安全存储写入失败，共享层保留 `shouldPromptSetup` 并报告错误。双端本次会话可暂时隐藏提示，避免反复弹出。下次启动仍按安全存储中已确认的选择展示。
- `savedStudentIdHint` 只供展示，最多显示末四位，不能用于提交。界面提交后清空密码输入，不放入持久状态或日志。`triggerLoginIfNeeded=true` 会在尚未认证时立即尝试一次，即使静默开关关闭。已认证时仅保存。
- `isAutoLoggingIn` 为真时禁用重复提交，暂缓显示失效提示。失败后展示 `lastFailure?.userMessage`，与 `SignedOut.noticeMessage` 避免重复。开关和暂停分别显示。关闭静默开关保留凭据，清除凭据不退出当前会话。只要保存过凭据且当前未认证，用户可以主动派发 `TriggerAutoLogin`。
- 服务端声明需要 `longbow.slidercaptcha` 拼图/缺口滑块时，共享层在现有校内隔离会话中取得背景图与拼图块，在本机识别位移并向官方 CAS 换取 `sign`，再随加密密码提交，无需打开网页或注入密码。识别或校验失败最多刷新一次，仍失败才由 `WebLoginRequired` 接管。旧式图形验证码继续由 `CaptchaRequired` 人工处理。网页只使用返回的登录入口，禁止注入保存的密码。VPN 冲突沿用 `RetryAfterVpnConflict` 与 `IgnoreVpnConflictAndRetry`。
- 退出整个认证页时调用 `campusAuthViewModel.clearPendingLoginRetry()`，仅释放手动密码登录的待重试事件，保留网页和一键登录重试。该方法可重复调用，不改变界面状态，不取消已提交的登录请求。认证页内暂时切换子视图时保留重试。
- `DebugSetState(AUTHENTICATED)` 只模拟首次成功后的提示，不改变真实认证状态。

## 恢复与安全边界

恢复、前台到期维护与业务重新校验共享认证锁。仅在原会话失效后尝试静默登录。不同的已知账号不能静默接管旧账号缓存。AUTO 仅在预检传输失败时回退，密码提交固定在选定的实际线路。WebVPN 从网关入口开始，核对 CAS 的 service、校验每个跳转并通过办事大厅服务复核。网关首页本身不能证明认证成功。

`INVALID_CREDENTIALS` 与 `ACCOUNT_LOCKED` 会持久暂停静默重试。密码提交期间若进程被终止或协程被取消，结果未知时也暂停，并以 `SERVICE` 提示。切换开关或重启无法解除。更新凭据或成功完成密码登录可解除。失败保留教务缓存作用域。凭据、开关、暂停原因和提示确认均只写入 `StorageNamespace.SCHOOL_AUTH` 的系统安全存储。Android 使用 Keystore/Tink 与 noBackupFilesDir，iOS 使用本机 Keychain 的 AfterFirstUnlockThisDeviceOnly。退出校园账号及成功全清会清除这些数据。

滑块图片只在设备内存中解码和匹配，不上传至自有服务或第三方识别服务。挑战、校验和密码提交沿用同一模块独立 Cookie 存储；直连与 WebVPN 均只允许学校官方 CAS 地址。服务端未签发有效签名前不会提交密码。Android 使用 `BitmapFactory`，iOS 使用 ImageIO/CoreGraphics 等价解码并统一为非预乘 ARGB；服务端协议或图片格式变化时必须安全降级，不能跳过验证。

## 验证入口

- [CampusAutoLoginTest](../school-auth/src/androidHostTest/kotlin/com/ujsbox/schoolauth/CampusAutoLoginTest.kt) 覆盖旧版水合、提示记忆、开关和清除、一键登录、三条自动恢复路径、并发与取消、错误分类和跨重启暂停、滑块签名提交与验证码降级、WebVPN 回调与服务复核、日志脱敏、损坏记录以及预览事件。
- [CampusSliderCaptchaTest](../school-auth/src/commonTest/kotlin/com/ujsbox/schoolauth/CampusSliderCaptchaTest.kt) 与 [CampusLoginTest](../school-auth/src/androidHostTest/kotlin/com/ujsbox/schoolauth/CampusLoginTest.kt) 覆盖官方画布缩放、位置匹配、非法图片几何、直连/WebVPN 挑战请求、签名提取、一次刷新和畸形响应降级。
- [ReleaseContractTest](../shared-umbrella/src/androidHostTest/kotlin/com/ujsbox/shared/ReleaseContractTest.kt) 检查全清后安全存储和内存状态。测试使用模拟网络与内存安全存储，真实 CAS 与系统密钥存储仍需在设备上联调。
