# Changelog

本项目遵循 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/) 规范与 [语义化版本（Semantic Versioning）](https://semver.org/lang/zh-CN/) 约定。

- **版本号格式**：`MAJOR.MINOR.PATCH`（如 `0.5.0`），发布 Tag 为 `v0.5.0`；Android `versionName` 与 iOS `MARKETING_VERSION` 保持严格一致。
- **构建号规则**：Android `versionCode` 与 iOS `CURRENT_PROJECT_VERSION` 须在每次对外发版时显式递增（发布流水线默认 `UJSBOX_VERSION_CODE=1`，正式增量发版前按需在构建参数或工程配置中递增）；Android 正式 Release APK 使用固定签名证书打包，覆盖安装升级可完整保留本机数据与加密凭据。

---

## [0.5.0] - 2026-12-29

首个公开预览版，完成双端基础合规页面、发布工程与质量门禁闭环。

### Added
- **双端完整关于与离线合规页面**：在共享层统一维护离线文案源，Android 与 iOS 同步上线完整「关于 UJS Box」页（图标、版本与构建号、简介、开发者信息、鸣谢与仓库/反馈入口），以及离线可读的「隐私政策」「用户协议与免责声明」「开源许可与第三方组件」三份独立详情页（含 GPL-3.0 附加许可例外与全量运行期依赖清单）。
- **应用内检查更新**：新增支持自定义域名主源与 GitHub Raw / GitHub Releases 兜底的版本检查引擎；启动时 24 小时节流静默检查（失败不打扰），发现新版本在「我的」Tab 与关于页展示轻量绿点，支持查看更新日志、选择 GitHub Release 或 Gitee 国内镜像下载、核对 SHA-256 及忽略当前版本。
- **远程配置运行时熔断闭环**：应用启动时自动同步远程配置（支持 ETag 协商与本地缓存校验），打通第三方接入模块生产环境 `Maintenance` 降级开关。
- **逐服务快捷登出与安全一键全清本地数据**：账号中心支持逐服务快捷退出；「数据与缓存」新增高危「清除全部本地数据（重置应用）」，二次确认并明确告知匿名反馈历史访问权变更；内置趣智控水未结算订单安全锁，存在进行中或待核对用水订单时自动阻止退出与清除，严守交易安全红线。
- **自动化 Release 与国内镜像流水线**：新增 `.github/workflows/release.yml`，支持 Tag 与手动触发全量门禁、签名 Android Release APK、未签名 iOS Release IPA、`SHA256SUMS.txt` 校验文件及可选 Gitee 国内镜像自动同步。

### Changed
- **双端版本与 SDK 基线统一**：Android 与 iOS 版本号统一为 `0.5.0`（构建号 `1`）；Android `compileSdk` 对齐至 `36`（与 `targetSdk = 36` 及 AGP `9.1.0` 一致），消除不支持的 `compileSdk` 构建警告。
- **Android Release 构建加固**：为 `androidApp` 启用 R8 代码压缩与资源缩减（`isMinifyEnabled` / `isShrinkResources`），补齐 `proguard-rules.pro` 规则并在 CI 中持续验证 `assembleRelease`。
- **CI 静态分析与单测补强**：接入 Android Lint、Detekt（基线化）与 SwiftLint 静态检查，并补齐 `:core:ble`、`:feature:volunteer`、`:feature:card` 及新增发布能力的核心单元测试。

### Fixed
- 修复 `MailDetailScreen` 在 Android 10（API 29）下误入 API 30 `importantForContentCapture` 调用的 `NewApi` 隐患。
- 修复 Compose 1.11.x 在 Robolectric 下的 UI 快照截图超时问题，并保持全量双端状态与异常恢复兜底一致。
