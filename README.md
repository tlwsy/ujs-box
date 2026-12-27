# UJS Box (`ujs-box`)

江苏大学校园客户端——基于 **Kotlin Multiplatform (KMP)** 共享业务层与 **Android (Jetpack Compose / Material 3)**、**iOS (SwiftUI / Liquid Glass & Live Activities)** 双端全原生 UI 构建。

- **零凭据中转**：客户端直连校内及第三方服务目标接口，不向任何自有服务端或统计平台上传学号、统一身份认证密码、会话 Cookie 或第三方 Token。
- **硬件级安全存储**：敏感凭据在 Android 端由 Jetpack DataStore + Google Tink（Android Keystore）加密存储，在 iOS 端写入系统 Keychain，并按模块命名空间与独立 Cookie 容器严格隔离。

## 模块结构

- `core/`：无业务依赖的基础设施层（`common`、`network`、`storage`、`ble`）
- `school-auth/`：校内统一身份认证（CAS）、WebVPN 重写与连通性/VPN 冲突探测
- `feature/`：按业务域隔离的功能模块（`academic`、`portal`、`card`、`volunteer`、`mail`、`library`、`parcel`、`bus`、`quzhi`、`pangguai`）
- `shared-umbrella/`：面向 iOS 的单一聚合导出层（配合 SKIE）
- `androidApp/`：Android 原生壳工程（Jetpack Compose、Glance 桌面小组件）
- `iosApp/`：iOS 原生壳工程（Swift 6、SwiftUI、WidgetKit、Live Activities）

## 本地构建与校验

### Android 与 KMP 共享层（JDK 21 + Android SDK）

```bash
# macOS / Linux
./gradlew verifyModuleBoundaries testAndroidHostTest :androidApp:testDebugUnitTest :androidApp:assembleDebug

# Windows PowerShell
.\gradlew.bat verifyModuleBoundaries testAndroidHostTest :androidApp:testDebugUnitTest :androidApp:assembleDebug
```

### iOS 原生端（macOS + Xcode + XcodeGen）

```bash
bash iosApp/scripts/fetch_alipay_sdk.sh
cd iosApp && xcodegen generate
```

生成 `iosApp/UJSBox.xcodeproj` 后即可通过 Xcode 或 `xcodebuild` 构建与运行。工程与视觉规范详见 [AGENTS.md](AGENTS.md) 与 [DESIGN.md](DESIGN.md)。

## 贡献与贡献者许可协议（CLA）

欢迎提交 Issue 与 Pull Request，流程与自查清单见 [CONTRIBUTING.md](CONTRIBUTING.md)。

为确保项目能够合法维护当前的附加许可例外，并保留将来演进或更换许可证的权利，所有向本仓库提交 Pull Request 的贡献者均需阅读并签署 **[贡献者许可协议（CLA.md）](CLA.md)**：

1. 提交 Pull Request 后，**CLA Assistant** 机器人会自动发起 `license/cla` 状态检查并在评论区给出签署链接。
2. 未完成签署前，PR 会被 `license/cla` 必检状态拦截；使用 GitHub 账号点击链接完成一次性电子签署后，状态检查将自动变绿放行。
3. 签署 CLA 为**许可授权而非版权转让**——你仍保留对自身贡献的著作权，同时授权维护者（`The ujs-box Maintainer (@tlwsy)`）及其继任者/受让人按需以任何许可证对贡献进行分许可或重新许可。

## 许可证（License）

Copyright (C) 2026 The ujs-box Maintainer (@tlwsy)

本项目基于 **GNU General Public License v3.0**（`GPL-3.0-only`）开源，并根据 GPL-3.0 第 7 条（Additional Permissions）附带两项附加许可例外：

1. **支付宝 SDK 链接例外（Alipay SDK Linking Exception）**：允许将本项目与蚂蚁集团官方专有支付宝移动端客户端 SDK（Android `com.alipay.sdk:alipaysdk-android`、iOS `AlipaySDK-iOS`）链接、打包并分发目标代码，且对应源代码（Corresponding Source）无需包含该闭源 SDK 的源码。
2. **Apple App Store 分发例外（App Store Distribution Exception）**：允许在遵守 GPL-3.0 源码公开义务的前提下，通过 Apple App Store（含 TestFlight）并在其平台服务条款、代码签名与 DRM 机制下分发目标代码。

完整条款请阅读根目录下的 **[LICENSE](LICENSE)** 与 **[LICENSE-EXCEPTIONS.md](LICENSE-EXCEPTIONS.md)**。

## 第三方组件许可证说明

本项目引入的第三方组件各自适用其原有许可证，不受本项目主许可证变更影响：

- **Apache License 2.0**：Kotlin Multiplatform / Kotlinx（Coroutines、Serialization、Datetime）、AndroidX 与 Jetpack Compose / Glance / CameraX / DataStore / Lifecycle / WebKit、Ktor、OkHttp、SQLDelight、Kable、Touchlab SKIE、Google Tink、ZXing Core。
- **BSD 2-Clause License**：MapLibre Native Android（`org.maplibre.gl:android-sdk-opengl`）。
- **蚂蚁集团专有 SDK 许可（Ant Group Proprietary License）**：支付宝移动端客户端 SDK（Android `com.alipay.sdk:alipaysdk-android`、iOS `AlipaySDK.xcframework` / `AlipaySDK.bundle`，仅用于支付拉起与结果回调，适用 [LICENSE-EXCEPTIONS.md](LICENSE-EXCEPTIONS.md) 第 1 条链接例外）。
- **仅测试期依赖（不随应用安装包分发）**：JUnit 4（**EPL-1.0**）、Robolectric（**MIT**）、AndroidX Test / Espresso（**Apache-2.0**）。
