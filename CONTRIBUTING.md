# 贡献指南

感谢你对 UJS Box 的兴趣！

## 开发环境前置
- **JDK 21** 与 Android SDK（用于共享层与 Android 端测试/构建）
- **iOS 端**（macOS 环境）：需安装 `xcodegen`，在 `iosApp/` 目录下执行 `xcodegen generate` 生成工程

## 提 Issue
- Bug 请使用 Bug 模板，写清涉及模块、复现步骤、平台与版本；截图与日志请务必打码学号、Cookie、订单号、设备编号、宿舍位置。
- 功能建议请先描述真实使用场景，再描述期望方案。

## 提 PR
- **一个 PR 只做一件事**：重构不混功能，功能不混重构。
- **标题规范**：推荐使用 Conventional Commits 前缀（如 `feat(mail): ...`、`fix(quzhi): ...`、`refactor: ...`、`docs: ...`），便于自动分类与生成更新日志。
- **双端一致与互操作**：双端行为保持一致；共享层公开接口改动需考虑 SKIE 导出面；iOS 26 Liquid Glass 能力须保留 `#available(iOS 26.0, *)` 降级。
- **隐私与安全**：凭据、Cookie、付款码、身份码、使用码不得进入日志、测试快照或截图。
- **本地验证**：提交前请先跑通边界校验与单元测试：
  - macOS / Linux：`./gradlew verifyModuleBoundaries testAndroidHostTest :androidApp:testDebugUnitTest`
  - Windows PowerShell：`.\gradlew.bat verifyModuleBoundaries testAndroidHostTest :androidApp:testDebugUnitTest`

## 工程与视觉约定
详见 [AGENTS.md](AGENTS.md) 与 [DESIGN.md](DESIGN.md)。
