# 贡献指南

感谢你对 UJS Box 的兴趣！

## 开发环境前置
- **JDK 21** 与 **Android SDK 37**（含 `platforms;android-37` 与 `build-tools;36.0.0`，用于共享层与 Android 端测试/构建）
- **iOS 端**（macOS 环境）：需安装 `xcodegen`，先在仓库根目录执行 `bash iosApp/scripts/fetch_alipay_sdk.sh` 拉取官方支付宝 iOS SDK，再在 `iosApp/` 目录下执行 `xcodegen generate` 生成工程

## 提 Issue
- Bug 请使用 Bug 模板，写清涉及模块、复现步骤、平台与版本；截图与日志请务必打码学号、Cookie、订单号、设备编号、宿舍位置。
- 功能建议请先描述真实使用场景，再描述期望方案。

## 提 PR
- **一个 PR 只做一件事**：重构不混功能，功能不混重构。
- **标题规范**：推荐使用 Conventional Commits 前缀（如 `feat(mail): ...`、`fix(quzhi): ...`、`refactor: ...`、`docs: ...`），便于自动分类与生成更新日志。
- **双端一致与互操作**：双端行为保持一致；共享层公开接口改动需考虑 SKIE 导出面；iOS 26 Liquid Glass 能力须保留 `#available(iOS 26.0, *)` 降级。
- **隐私与安全**：凭据、Cookie、付款码、身份码、使用码不得进入日志、测试快照或截图。
- **本地验证**：提交前请先跑通边界校验、单元测试与 Debug 组装检查：
  - macOS / Linux：`./gradlew verifyModuleBoundaries testAndroidHostTest :androidApp:testDebugUnitTest :androidApp:assembleDebug`
  - Windows PowerShell：`.\gradlew.bat verifyModuleBoundaries testAndroidHostTest :androidApp:testDebugUnitTest :androidApp:assembleDebug`

## 工程与视觉约定
详见 [AGENTS.md](AGENTS.md) 与 [DESIGN.md](DESIGN.md)。

## 许可证与贡献者许可协议（CLA）
- **项目许可证**：本项目以 **GNU General Public License v3.0**（[LICENSE](LICENSE)）发布，并附带 [LICENSE-EXCEPTIONS.md](LICENSE-EXCEPTIONS.md) 中的两项 GPL-3.0 第 7 条附加许可例外（**支付宝 SDK 链接例外**与 **Apple App Store 分发例外**），版权署名为 `The ujs-box Maintainer (@tlwsy)`。
- **签署 CLA（必检项）**：提交 Pull Request 时，**CLA Assistant** 会自动运行 `license/cla` 检查。首次贡献请点击 PR 评论中的链接，阅读并用 GitHub 账号电子签署 [CLA.md](CLA.md)（授予维护者及其继任者/受让人重新许可等权利，同时贡献者保留自身贡献的著作权）；未签署的 PR 会被 `license/cla` 检查拦截，签署后自动放行。
- **第三方组件合规**：各第三方依赖保留其既有许可证（Kotlin / Jetpack / Ktor / OkHttp / SQLDelight / Kable / SKIE / Tink / ZXing 为 Apache-2.0，MapLibre Native Android 为 BSD-2-Clause，支付宝客户端 SDK 为蚂蚁集团专有许可并受链接例外约束，JUnit 4 / Robolectric 等仅限测试依赖；详见 [README.md](README.md#第三方组件许可证说明)）。引入新依赖前须先确认模块边界（`verifyModuleBoundaries`）及与 GPL-3.0 的许可证兼容性，严禁擅自引入未经确认的不兼容闭源库。
