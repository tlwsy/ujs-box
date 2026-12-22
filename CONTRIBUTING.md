# 贡献指南

感谢你对 UJS Box 的兴趣！

## 提 Issue
- Bug 请用 Bug 模板，写清复现步骤、平台与版本；截图请打码订单号、设备编号、宿舍位置。
- 功能建议请先描述场景，再描述方案。

## 提 PR
- 一个 PR 只做一件事：重构不混功能，功能不混重构。
- 双端行为保持一致；共享层改动需考虑 SKIE 导出面。
- 凭据、付款码、身份码、使用码不得进入日志、测试快照或截图。
- 提交前本地跑通 `./gradlew verifyModuleBoundaries testAndroidHostTest`。

## 代码约定
见 `AGENTS.md` 与 `DESIGN.md`。
