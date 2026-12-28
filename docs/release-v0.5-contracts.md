# UJS Box 0.5.0 共享契约

Android 引用 `com.ujsbox.shared`、`com.ujsbox.core.common` 和 `com.ujsbox.core.storage.StorageNamespace`。iOS 只导入 `UJSBoxShared`。下面的 Swift 示例按现有 SKIE 调用方式编写，需由 macOS CI 验证导出的接口。

## 容器与启动

```kotlin
RemoteConfigEndpointConfig(primaryUrl: String?)
RemoteConfigEndpointConfig(primaryUrl: String?, fallbackUrls: List<String>)
PlatformDependencies(
    database: DatabaseDriverFactory, network: NetworkPlatformContext,
    laundrySigner: QiekjRequestSigner?, laundryOrderAuthority: WasherOrderAuthority?,
    laundryPhoneBrand: String, feedbackRelayEndpoint: FeedbackRelayEndpointConfig?,
    remoteConfigEndpoint: RemoteConfigEndpointConfig?, updateFeedUrl: String?
)
AppContainer(platformDependencies: PlatformDependencies)
```

现有双参数、五参数、六参数生产构造和基于缓存的构造均保留。测试构造在原 `feedbackRelayEndpoint` 后追加相同两个可空参数，默认均为 `null`。单参数端点构造默认保留 GitHub Raw 兜底。静态托管见[部署说明](release-config-hosting.md)。

```kotlin
// AppContainer
val remoteConfigStore: RemoteConfigStore
val remoteConfigDataSource: RemoteConfigDataSource
suspend fun refreshRemoteConfig(): Unit
fun triggerRemoteConfigRefresh(): Unit
val appUpdateViewModel: AppUpdateViewModel
val accountManagement: AppAccountManagementCoordinator
fun hasUnsettledWaterSession(): Boolean
suspend fun wipeAllLocalData(): AppDataWipeResult
fun close(): Unit
```

构造容器时先同步读取并验证缓存，随后创建模块入口。原生壳在前台应用启动时调用一次 `triggerRemoteConfigRefresh()`，或在已有协程中调用 `refreshRemoteConfig()`。后台任务创建临时容器不触发额外网络请求。诊断页可调用 `remoteConfigStore.setModuleAvailabilityOverride(moduleId, availability)`。观察 `remoteConfigStore.snapshot: StateFlow<RemoteConfigSnapshot>` 或 `availabilityFor(moduleId: ModuleId): StateFlow<ModuleAvailability>`，有效维护公告会进入现有 Maintenance 分支。

```swift
let dependencies = PlatformDependencies(
    database: DatabaseDriverFactory(), network: NetworkPlatformContext(),
    laundrySigner: QiekjRequestSigner.companion.defaultClient(),
    laundryOrderAuthority: PangguaiLocationAuthorizer.makeAuthority(),
    laundryPhoneBrand: "Apple", feedbackRelayEndpoint: feedbackConfig,
    remoteConfigEndpoint: RemoteConfigEndpointConfig(primaryUrl:
        Bundle.main.object(forInfoDictionaryKey: "UJSBoxRemoteConfigURL") as? String),
    updateFeedUrl: Bundle.main.object(forInfoDictionaryKey: "UJSBoxUpdateFeedURL") as? String
)
let container = AppContainer(platformDependencies: dependencies)
container.triggerRemoteConfigRefresh()
// 可等待的入口为 try await container.refreshRemoteConfig()
```

Android 传入 `RemoteConfigEndpointConfig(BuildConfig.REMOTE_CONFIG_URL)` 和 `BuildConfig.UPDATE_FEED_URL`。未配置时传空串或 null。

## 关于与离线文档

Kotlin 访问 `AppContentCatalog`，Swift 访问 `AppContentCatalog.shared`，属性同名。文档与清单随二进制分发，无需网络、账号或远程开关。

| 属性 | 类型与字段 |
| --- | --- |
| `about` | `AppAboutInfo(name, subtitle, developer, repositoryUrl, issuesUrl, acknowledgements)`，前五项为 String，最后一项为 List<String> |
| `privacyPolicy`、`termsOfService`、`openSourceLicenses` | `AppDocument(title: String, sections: List<AppDocumentSection>)` |
| `sections` 元素 | `AppDocumentSection(title: String, paragraphs: List<String>)` |
| `licenseUrl`、`exceptionsUrl` | String，许可证原文与附加许可链接 |
| `libraries` | `List<AppLibraryNotice>`，元素字段 `name`、`license`、`vendor`、`url` 均为 String |

许可页依次展示 `openSourceLicenses.sections` 和 `libraries`。外链仅在点击时打开。当前版本使用安装包元数据。

## 更新检查

```kotlin
// AppUpdateViewModel，由 AppContainer 持有
val state: StateFlow<AppUpdateUiState>
fun checkOnLaunchIfDue(currentVersion: String, nowEpochMillis: Long): Unit
fun checkManually(currentVersion: String, nowEpochMillis: Long): Unit
fun ignoreVersion(version: String): Unit
fun clearIgnoredVersion(): Unit

// AppUpdateUiState
val currentVersion: String
val status: AppUpdateStatus
val hasUnreadUpdateBadge: Boolean
val ignoredVersion: String?
val lastCheckedEpochMillis: Long?
```

`AppUpdateStatus` 为 sealed interface，分支为 `Idle`、`Checking`、`UpToDate`、`UpdateAvailable(releaseInfo: AppReleaseInfo)`、`Failed(message: String)`。更新提示红点只读取 `hasUnreadUpdateBadge`。忽略不会隐藏手动检查结果。自动检查按上次尝试时间限频 24 小时，重启恢复时重新比较当前版本和已验证的本地发布信息。手动检查绕过限频，失败给出可展示的文案。所有命令返回 Unit，结果从 state 订阅。

```kotlin
AppReleaseInfo(
    version: String, versionCode: Int?, publishedAt: String, releaseNotes: String,
    githubReleaseUrl: String, giteeReleaseUrl: String?, androidDownloadUrl: String?,
    iosDownloadUrl: String?, sha256SummaryUrl: String?, minRecommendedVersion: String?
)
```

JSON 的 `latestVersion` 映射为 `releaseInfo.version`，移除前缀 v。Kotlin 和 Swift 均使用 `releaseInfo`，避免与 Objective-C 的 `NSObject.release` 冲突。可选链接缺失时隐藏对应操作，可退回 GitHub 发布页。Swift 的非空 Long 为 Int64，可空 Long 和 Int 分别桥接为 KotlinLong? 和 KotlinInt?，可读取 `.int64Value` 和 `.int32Value`。

```swift
let model = container.appUpdateViewModel
let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""
let now = Int64(Date().timeIntervalSince1970 * 1000)
model.checkOnLaunchIfDue(currentVersion: version, nowEpochMillis: now)
// 手动检查时重新取时间并调用 model.checkManually(currentVersion: version, nowEpochMillis: now)
for await state in model.state {
    switch onEnum(of: state.status) {
    case .idle, .checking, .upToDate: break
    case .updateAvailable(let value):
        print(value.releaseInfo.version)
        // 用户选择忽略时调用 model.ignoreVersion(version: value.releaseInfo.version)
    case .failed(let value): print(value.message)
    }
}
// 撤销忽略时调用 model.clearIgnoredVersion()
```

## 账号与清除

Swift 直接持有的 AndroidX ViewModel 需要在主线程显式释放。共享接口为 `AppViewModelLifetime.clear(model: ViewModel?): Unit`，Swift 调用 `AppViewModelLifetime.shared.clear(model: session.cardViewModel)`。在 `UjsSession.shutdown()` 中对旧会话持有的每个模型调用一次，再执行 `container.close()`。尚未创建的惰性教务模型传入 `nil`。此操作会取消该模型的协程并调用 `onCleared()`。Android 由 Activity 的 `viewModelStore.clear()` 统一处理。更新模型的协程归容器所有，两端都无需单独清理它。

```kotlin
// AppAccountManagementCoordinator
fun hasUnsettledWaterSession(): Boolean
suspend fun signOut(service: AppAccountService): AppSignOutResult
suspend fun wipeAllLocalData(): AppDataWipeResult
```

| Kotlin 枚举 | Swift | 单项退出范围 |
| --- | --- | --- |
| CAMPUS | .campus | 统一登录、关联校内会话及校园卡 |
| CARD | .card | 卡授权、卡缓存、付款码状态，保留统一登录 |
| QUZHI | .quzhi | 趣智饮水账号和设备，受订单保护 |
| BATH | .bath | 后勤洗浴账号，保留饮水和提醒偏好 |
| PANGGUAI | .pangguai | 洗衣账号，保留防重复下单的商户订单上下文 |
| PARCEL | .parcel | 官方会话和同步包裹，保留手动及短信导入记录 |

`AppSignOutResult` 包含 `Success`、`BlockedByUnsettledWater(orderId: String?, message: String)`、`Failed(message: String)`。校园卡退出后订阅现有状态，避免主动发出 `CardUiEvent.Refresh` 触发统一登录重新授权。

包裹快捷退出和业务页共用两阶段流程。向当前 `ParcelViewModel` 发送 `ParcelUiEvent.RequestLogoutOfficialSession`，或复用正在退出的 `logoutRequestToken`。Android 调用 `ParcelWebSessionCoordinator.requestLogoutCleanup(viewModel, token)`，iOS 调用 `ParcelWebSessionStore.shared.requestLogoutCleanup(for: model, token: token)`。等同一 token 的 `isLoggingOutOfficialSession` 变为 false 后，检查 `inlineError`、`hasNativeSession` 和 `hasOfficialSessionHint`。超时或清除失败时提示重试。单独调用 `signOut(PARCEL)` 无法清理平台隔离网页会话或取消页面上的同步任务。

网页回调可能先于安全存储清除完成。页面状态检查通过后，须在当前 `ParcelViewModel` 上调用 `suspend fun confirmOfficialLogout(token: Long): Boolean`，仅返回 true 时显示退出成功。Swift 调用 `let confirmed = try await model.confirmOfficialLogout(token: token)`，其中 token 为 Int64，通过 `((confirmed as Any) as? NSNumber)?.boolValue == true` 判断结果。等待上限为 4 秒，超时不会取消底层清理。令牌过期、清除失败、重新授权或未确认时均不显示成功。

`AppDataWipeResult` 包含 `Success(clearedNamespaces: List<StorageNamespace>)`、`BlockedByUnsettledWater(orderId: String?, message: String)`、`Failed(message: String)`。只在明确的 Success 后执行平台清理。前置查询只用于提示，执行时共享层在控水锁内再次检查。进行中、停水确认中、核对中、待上传的 BLE 结算和无法读取的记录一律阻止清除，保留原账号与轮询。不要将订单号写入日志。

```swift
let accounts = container.accountManagement
let hasPendingWater = accounts.hasUnsettledWaterSession()
let logout = try await accounts.signOut(service: .quzhi)
switch onEnum(of: logout) {
case .success: break
case .blockedByUnsettledWater(let value): print(value.message)
case .failed(let value): print(value.message)
}
// 另一个单独确认的操作
let result = try await container.wipeAllLocalData()
switch onEnum(of: result) {
case .success(let value): _ = value.clearedNamespaces
case .blockedByUnsettledWater(let value): print(value.message)
case .failed(let value): print(value.message)
}
```

清除操作期间暂停新导航和业务事件。多种安全存储与数据库之间无法跨系统原子提交，Failed 表示清理未完成，保留重试入口。成功后旧容器已停止监控并拒绝写入，须销毁旧页面和 ViewModel，调用 `container.close()`，清理 WebView Cookie 与 WebStorage、闹钟和通知、偏好、微件、Live Activities 和本地崩溃报告，然后重新创建容器。无需额外调用旧模型的 `clearIgnoredVersion()`。
