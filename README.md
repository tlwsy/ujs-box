<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/assets/hero-dark.svg">
  <source media="(prefers-color-scheme: light)" srcset="docs/assets/hero-light.svg">
  <img alt="UJS Box — 江苏大学双端原生校园客户端" src="docs/assets/hero-light.svg" width="100%">
</picture>

<br />

<h3>告别十几个小程序、网页与广告壳——专为江苏大学打造的开源双端全原生校园客户端 ✨</h3>

<p>
  基于 <strong>Kotlin Multiplatform (KMP)</strong> 共享业务逻辑，搭配
  <strong>Android Jetpack Compose (Material 3)</strong> 与
  <strong>iOS SwiftUI (Liquid Glass &amp; Live Activities)</strong> 双端全原生体验。
</p>

<p>
  <a href="https://github.com/tlwsy/ujs-box/actions/workflows/ci.yml">
    <img src="https://github.com/tlwsy/ujs-box/actions/workflows/ci.yml/badge.svg" alt="UJS Box CI">
  </a>
  <img src="https://img.shields.io/badge/Kotlin_Multiplatform-2.4.21-7F52FF?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin Multiplatform">
  <img src="https://img.shields.io/badge/Android-Compose_M3_%7C_API_26+-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android Jetpack Compose Material 3">
  <img src="https://img.shields.io/badge/iOS-SwiftUI_6_%7C_Liquid_Glass-007AFF?style=flat-square&logo=apple&logoColor=white" alt="iOS SwiftUI Liquid Glass">
</p>

<p>
  <img src="https://img.shields.io/badge/Database-SQLDelight-0D9488?style=flat-square" alt="SQLDelight">
  <img src="https://img.shields.io/badge/Auth-Zero_Credential_Relay-0E6BA8?style=flat-square" alt="Zero Credential Relay">
  <a href="LICENSE">
    <img src="https://img.shields.io/badge/License-GPL--3.0_%2B_Exceptions-1E3A5F?style=flat-square" alt="GPL-3.0 + Section 7 Exceptions">
  </a>
  <a href="CLA.md">
    <img src="https://img.shields.io/badge/CLA-Required_for_PRs-F59E0B?style=flat-square" alt="CLA Required">
  </a>
</p>

<p>
  <a href="#-核心亮点">✨ 核心亮点</a> ·
  <a href="#-双端实拍">📱 双端实拍</a> ·
  <a href="#-获取与体验">📦 获取与体验</a> ·
  <a href="#-架构与模块边界">🏗️ 架构与边界</a> ·
  <a href="#-快速上手">🚀 快速上手</a> ·
  <a href="#-ci-流水线与质量门禁">⚙️ CI 说明</a> ·
  <a href="#-契约文档索引">📚 契约索引</a>
</p>

</div>

---

## ✨ 核心亮点

<table>
  <tr>
    <td width="50%" valign="top">
      <h3>🛡️ 零凭据中转，硬件级加密</h3>
      客户端直连校内及第三方目标接口，<strong>绝不向任何自有服务端或统计平台上传</strong>学号、统一身份认证密码、会话 Cookie 或第三方 Token。Android 采用 <code>DataStore + Google Tink (Android Keystore)</code>，iOS 写入系统 <code>Keychain</code>，按模块命名空间与独立 Cookie 容器强隔离。
    </td>
    <td width="50%" valign="top">
      <h3>💎 双端全原生，拒绝“套壳混血”</h3>
      KMP 共享层统一收口状态机与协议解析，UI 层各自拥抱平台灵魂：Android 遵循 <strong>Material 3 + Dynamic Color</strong>，iOS 适配 <strong>iOS 26+ Liquid Glass</strong> 并通过统一封装层优雅降级至 iOS 17+，绝不用跨平台皮囊敷衍体验。
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <h3>📅 离线优先的学业中枢</h3>
      覆盖周课表、错峰作息、多口径 GPA 计算、出分提醒、考试倒计时、空闲教室推荐、调休/自定义课程叠加、课表分享码与系统日历同步——教学楼信号再差，打开就能秒查下一节课。
    </td>
    <td width="50%" valign="top">
      <h3>🚌 校园日常一站直达</h3>
      把实时校车地图、校园卡与电费、驿站取件码、趣智控水/洗浴（4G 云端主通道 + BLE 弱网兜底与断连补结算）、胖乖洗衣、校园邮箱、志愿服务与统一扫码放进同一套清爽界面。
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <h3>🏝️ 深度融入桌面与锁屏</h3>
      不只是打开才有用的 App：提供 <strong>Android Glance 桌面小组件</strong>（今日课表、考试倒计时、驿站取件）与 <strong>iOS WidgetKit + 灵动岛实时活动</strong>（课程、公交、控水），关键信息抬眼可见。
    </td>
    <td width="50%" valign="top">
      <h3>🧱 工程级隔离与韧性设计</h3>
      所有异步页面均完备处理 <code>Loading / Empty / Error / Content</code> 以及 <code>VpnConflict</code>、<code>Maintenance</code> 特殊态，并用 Gradle <code>verifyModuleBoundaries</code> 自动守住模块单向依赖红线。
    </td>
  </tr>
</table>

---

## 📱 双端实拍

> [!NOTE]
> 以下为仓库 CI 真实渲染的 Android（Material 3）与 iOS（SwiftUI）UI 快照对比——共享同一份 KMP `StateFlow` 契约，呈现截然不同却同样地道的双端原生质感。

<table>
  <thead>
    <tr>
      <th align="center">🤖 Android · Material 3（成绩与 GPA 概览）</th>
      <th align="center">🍎 iOS · SwiftUI（成绩与 GPA 概览）</th>
      <th align="center">🤖 Android · Material 3（今日页自定义）</th>
      <th align="center">🍎 iOS · SwiftUI（今日页自定义）</th>
    </tr>
  </thead>
  <tbody>
    <tr>
      <td align="center">
        <img src="androidApp/src/test/snapshots/state_content.png" alt="Android Material 3 成绩概览" width="220" />
      </td>
      <td align="center">
        <img src="iosApp/UJSBoxTests/Snapshots/ios_state_content.png" alt="iOS SwiftUI 成绩概览" width="220" />
      </td>
      <td align="center">
        <img src="androidApp/src/test/snapshots/dashboard_edit_mode.png" alt="Android Material 3 今日页自定义" width="220" />
      </td>
      <td align="center">
        <img src="iosApp/UJSBoxTests/Snapshots/ios_dashboard_edit_mode.png" alt="iOS SwiftUI 今日页自定义" width="220" />
      </td>
    </tr>
  </tbody>
</table>

---

## 📦 获取与体验

项目当前正在筹备首个公开预览版（**`v0.5.0`**，变更记录见 [CHANGELOG.md](CHANGELOG.md)），推送发布 Tag 后将通过以下渠道分发：

- 🏷️ **GitHub Releases（主通道）**：在 **[GitHub Releases](https://github.com/tlwsy/ujs-box/releases)** 下载对应平台的 `UJSBox-v*-android-release.apk`（使用固定签名证书构建的正式 Release 包，后续覆盖升级可保留本机数据与凭据）或 `UJSBox-v*-ios-release-unsigned.ipa`（未签名包，需通过自签工具 / TrollStore / Xcode 签名安装）。
- 🇨🇳 **Gitee 国内镜像（可选配置）**：若仓库配置了 Gitee 镜像，国内校园网与移动网络可直接从镜像下载同份产物（应用内「关于 → 检查更新」也会在配置镜像后展示国内下载入口）。
- 🔐 **SHA-256 完整性校验**：每次 Release 均附带 `SHA256SUMS.txt`，安装前建议核对文件哈希：
  ```powershell
  # Windows PowerShell
  Get-FileHash .\UJSBox-v0.5.0-android-release.apk -Algorithm SHA256
  ```
  ```bash
  # macOS / Linux
  sha256sum --check SHA256SUMS.txt
  # 或 macOS 无 sha256sum 时：
  shasum -a 256 -c SHA256SUMS.txt
  ```
- 🛠️ **从源码编译体验**：按下方 [🚀 快速上手](#-快速上手) 即可在本地编译安装到 Android / iOS 真机或模拟器。

---

## 🏗️ 架构与模块边界

> [!IMPORTANT]
> 本项目采用严格的单向分层架构，**绝对禁止业务模块之间横向依赖**，并由根工程 Gradle 任务 `verifyModuleBoundaries` 在本地与 CI 强制把关。

```mermaid
flowchart TB
    subgraph Native["双端全原生壳工程（路由 · DI · 原生 UI · 小组件 / 灵动岛）"]
        Android["androidApp<br/>Jetpack Compose · Material 3 · Glance"]
        iOS["iosApp<br/>Swift 6 · SwiftUI · WidgetKit · Live Activities"]
    end

    Umbrella[":shared-umbrella<br/>单一 iOS 聚合导出层（SKIE）"]

    subgraph CampusFeatures["校内业务域（可依赖 :school-auth）"]
        F_Campus[":feature:academic · :feature:portal · :feature:card<br/>:feature:volunteer · :feature:mail"]
    end

    subgraph ExternalFeatures["第三方 / 独立业务域（严禁依赖 :school-auth）"]
        F_Quzhi[":feature:quzhi<br/>控水 / 洗浴（唯一可依赖 BLE）"]
        F_Others[":feature:pangguai · :feature:bus<br/>:feature:library · :feature:parcel"]
    end

    Auth[":school-auth<br/>CAS · WebVPN · Cookie 托管 · VPN 冲突探测"]

    subgraph Core["基础设施层（零业务依赖）"]
        CoreBase[":core:common · :core:network<br/>:core:storage (SQLDelight + SecureStorage)"]
        CoreBle[":core:ble<br/>Kable 跨平台蓝牙"]
    end

    Android --> Umbrella
    iOS --> Umbrella
    Umbrella --> F_Campus
    Umbrella --> F_Quzhi
    Umbrella --> F_Others
    Umbrella --> Auth

    F_Campus --> Auth
    F_Campus --> CoreBase
    F_Quzhi --> CoreBase
    F_Quzhi --> CoreBle
    F_Others --> CoreBase
    Auth --> CoreBase
```

### `verifyModuleBoundaries` 自动化门禁速查

| 规则维度 | 强制约束（源码见 [build.gradle.kts](build.gradle.kts)） |
| :--- | :--- |
| **SKIE 插件归属** | 仅 `:shared-umbrella` 允许应用 `co.touchlab.skie`，防止跨模块导出符号冲突 |
| **校内业务域依赖** | 仅 `:feature:academic` / `portal` / `volunteer` / `mail` / `card` 可依赖 `:school-auth`，且均不得依赖 `:core:ble` |
| **独立 / 第三方业务域** | `:feature:pangguai` / `quzhi` / `bus` / `library` / `parcel` **严禁依赖 `:school-auth`**，严禁业务模块间横向引用 |
| **蓝牙能力隔离** | `:core:ble` 仅允许 `:feature:quzhi` 与基础设施内部依赖，防止其他模块越权触碰蓝牙栈 |
| **禁用依赖黑名单** | 禁止引入已废弃的 `androidx.security:security-crypto` 及全量图标库 `material-icons-core` / `material-icons-extended` |

<details>
<summary>📂 <strong>展开查看完整仓库目录结构（含 <code>tools/</code> 辅助工具）</strong></summary>

<br />

| 目录 | 定位与职责 |
| :--- | :--- |
| `core/` | 无业务依赖的基础设施：`common`（通用模型与工具）、`network`（Ktor 独立客户端工厂与 Cookie 隔离）、`storage`（SQLDelight 本地缓存 + Android Tink / iOS Keychain 安全存储）、`ble`（Kable 跨平台蓝牙） |
| `school-auth/` | 江苏大学统一身份认证（CAS）、WebVPN 路径重写、校内会话 Cookie 托管与校园网/VPN 冲突联合探测 |
| `feature/` | 10 个按业务域严格隔离的 KMP 功能模块：`academic`、`portal`、`card`、`volunteer`、`mail`、`library`、`parcel`、`bus`、`quzhi`、`pangguai` |
| `shared-umbrella/` | 面向双端壳工程的聚合装配与 iOS `UJSBoxShared.framework` 单一导出层（配置 SKIE） |
| `androidApp/` | Android 原生壳工程（Jetpack Compose Material 3、Glance 小组件、Robolectric UI 快照测试） |
| `iosApp/` | iOS 原生壳工程（Swift 6 严格并发、SwiftUI + Liquid Glass 封装层、WidgetKit、Live Activities、`project.yml` XcodeGen 定义） |
| `tools/` | 离线数据与地图辅助工具：`tools/bus-route-editor`（校园公交路线平滑与同步工具）、`tools/campus-map`（校园底图数据提取与编辑工具） |
| `docs/` | 当前有效的跨端共享契约文档；历史阶段交接与重构基线统一归档于 `docs/archive/` |

</details>

---

## 🚀 快速上手

### 环境前置

- **共享层与 Android 端**：**JDK 21**、**Android SDK 36**（`platforms;android-36` 与 `build-tools;36.0.0`）
- **iOS 端（仅 macOS）**：**Xcode**（支持 Swift 6 / iOS 17+ 部署目标，建议 Xcode 26 SDK 以编译 Liquid Glass 路径）、**XcodeGen**（`brew install xcodegen`）

### 1. 克隆仓库

```bash
git clone https://github.com/tlwsy/ujs-box.git
cd ujs-box
```

### 2. Android 与 KMP 共享层构建与全量校验

```bash
# macOS / Linux
./gradlew verifyModuleBoundaries detekt testAndroidHostTest :androidApp:testDebugUnitTest :androidApp:lintDebug :androidApp:assembleDebug :androidApp:assembleRelease
```

```powershell
# Windows PowerShell
.\gradlew.bat verifyModuleBoundaries detekt testAndroidHostTest :androidApp:testDebugUnitTest :androidApp:lintDebug :androidApp:assembleDebug :androidApp:assembleRelease
```

> [!TIP]
> 在 Windows 开发机上即可完成所有 KMP 共享层宿主测试（`testAndroidHostTest`）、模块边界检查、Android 单元测试与 Debug APK 组装；iOS 端改动请交由 macOS 本地或 GitHub Actions CI 验证编译。

### 3. iOS 原生端生成工程与构建（macOS）

```bash
# 拉取官方 AlipaySDK-iOS 二进制依赖（不入库）
bash iosApp/scripts/fetch_alipay_sdk.sh

# 通过 XcodeGen 生成 iosApp/UJSBox.xcodeproj
cd iosApp && xcodegen generate
```

生成 `iosApp/UJSBox.xcodeproj` 后，直接用 Xcode 打开运行（首次编译会通过 Pre-build Script 自动触发 `:shared-umbrella:embedAndSignAppleFrameworkForXcode` 构建 KMP 框架）。

<details>
<summary>🧪 <strong>展开查看 UI 快照测试录制与 iOS 命令行构建方式</strong></summary>

<br />

- **录制 / 更新 Android UI 快照基线**（输出至 `androidApp/src/test/snapshots/`）：
  ```bash
  # macOS / Linux
  ./gradlew :androidApp:testDebugUnitTest -Dujsbox.recordSnapshots=true

  # Windows PowerShell
  .\gradlew.bat :androidApp:testDebugUnitTest "-Dujsbox.recordSnapshots=true"
  ```
- **录制 / 更新 iOS UI 快照基线**：在 GitHub Actions 中手动触发 `UJS Box CI`（`workflow_dispatch`）并勾选 `record_ios_snapshots`，即可从 Artifact 下载最新基线图。
- **iOS 无签名命令行构建校验（与 CI 一致）**：
  ```bash
  xcodebuild \
    -project iosApp/UJSBox.xcodeproj \
    -scheme UJSBox \
    -destination 'generic/platform=iOS' \
    -configuration Debug \
    CODE_SIGNING_ALLOWED=NO \
    CODE_SIGNING_REQUIRED=NO \
    CODE_SIGN_IDENTITY="" \
    CODE_SIGN_ENTITLEMENTS="" \
    build
  ```

</details>

---

## ⚙️ CI 流水线与质量门禁

每次向 `main` / `master` 推送或提交 Pull Request 时，会自动触发 **[UJS Box CI](.github/workflows/ci.yml)** 与 CLA 检查：

| 检查项 | 运行环境 | 校验内容与产物 |
| :--- | :--- | :--- |
| **`Shared Tests & Android Build`** | `ubuntu-latest` (JDK 21 + SDK 36) | 执行 `verifyModuleBoundaries`、`detekt`、KMP 共享层 `testAndroidHostTest`、`:androidApp:testDebugUnitTest`（含 UI 快照校验）、`:androidApp:lintDebug`、`:androidApp:assembleDebug` 及 R8 混淆 `:androidApp:assembleRelease`，上传 CI 校验用 Debug APK 产物（失败时附带测试报告、Lint 与 UI 差异快照） |
| **`iOS SwiftUI & SKIE Build Check`** | `macos-26` (JDK 21 + XcodeGen + SwiftLint) | 运行 `SwiftLint` 静态检查、拉取 AlipaySDK、生成 Xcode 工程、无签名真机构建 `arm64`（含 KMP/SKIE + WidgetKit + Live Activities），在 iPhone 模拟器运行单测与 UI 快照测试，上传 CI 校验用未签名 IPA 产物（支持 `workflow_dispatch` 勾选 `record_ios_snapshots` 录制快照基线） |
| **`Release`**（[release.yml](.github/workflows/release.yml)） | `ubuntu-latest` + `macos-26` | 监听 `v*` Tag 或手动触发：运行全量验证门禁，产出签名 Android Release APK、未签名 iOS Release IPA 与 `SHA256SUMS.txt` 并发布至 GitHub Release；检测到 Gitee 镜像配置时自动同步 Tag 与 Gitee Release |
| **`license/cla`** | CLA Assistant | 所有 PR 合并前的必检项，验证贡献者已完成一次性 [CLA.md](CLA.md) 电子签署 |

仓库同时配置了自动 Issue/PR 标签、Release Notes 草稿生成与陈旧议题清理等辅助工作流（见 `.github/workflows/`）。

---

## 📚 契约文档索引

参与开发前请优先阅读核心工程与设计规范：

- 📐 **[AGENTS.md](AGENTS.md)**：模块边界铁律、KMP / SKIE 互操作规范、安全合规红线、UI 目录拆分规范与多 Agent 协作流
- 🎨 **[DESIGN.md](DESIGN.md)**：双端原生视觉规范、统一 Design Tokens、iOS 26 Liquid Glass 与 Material 3 红线
- 🤝 **[CONTRIBUTING.md](CONTRIBUTING.md)**：Issue / PR 规范、本地验证清单与合规要求
- 🗂️ **[docs/archive/README.md](docs/archive/README.md)**：早期 `phase-1` ~ `phase-4` 交接与重构基线归档（共 10 份，仅作历史溯源）

<details>
<summary>📑 <strong>展开查看当前有效的 21 份跨端共享契约与发布文档索引（<code>docs/</code>）</strong></summary>

<br />

### 发布、配置、反馈与体验（`shared-umbrella` / `:feature:feedback` / `:feature:portal`）
- [docs/release-v0.5-contracts.md](docs/release-v0.5-contracts.md) — v0.5.0 公开版共享契约（离线合规文档、远程配置同步、应用更新检查、账号登出与安全全清）
- [docs/release-config-hosting.md](docs/release-config-hosting.md) — 远程熔断配置与版本清单自定义域名托管与回退部署指南
- [docs/feedback-contracts.md](docs/feedback-contracts.md) — 应用内匿名意见反馈与离线同步契约
- [docs/ux-audit-issue-19.md](docs/ux-audit-issue-19.md) — 使用体验走查与设置中心演进记录

### 校园认证（`:school-auth`）
- [docs/campus-auto-login-contracts.md](docs/campus-auto-login-contracts.md) — 会话失效提示、自动登录、验证降级与凭据清理

### 教务、课表与成绩（`:feature:academic`）
- [docs/timetable-offline-first-contracts.md](docs/timetable-offline-first-contracts.md) — 教务离线优先与缓存刷新契约
- [docs/timetable-phase-1-contracts.md](docs/timetable-phase-1-contracts.md) — 课表 Phase 1A：校历、错峰作息、今日摘要与周课表
- [docs/timetable-phase-2-contracts.md](docs/timetable-phase-2-contracts.md) — 课表 Phase 2A：桌面小组件快照与课程提醒
- [docs/timetable-phase-3-contracts.md](docs/timetable-phase-3-contracts.md) — 课表 Phase 3A：用户叠加层、调休与考试安排
- [docs/timetable-phase-4-contracts.md](docs/timetable-phase-4-contracts.md) — 课表 Phase 4A：系统日历导出、分享码与共同空课
- [docs/grades-gpa-contracts.md](docs/grades-gpa-contracts.md) — 成绩与多口径 GPA 解耦契约
- [docs/grade-alerts-exam-widget-contracts.md](docs/grade-alerts-exam-widget-contracts.md) — 出分提醒与考试倒计时小组件契约

### 去哪自习：空教室与图书馆（`:feature:academic` / `:feature:library`）
- [docs/where-to-study-m1-contracts.md](docs/where-to-study-m1-contracts.md) — 去哪自习 M1：空闲教室查询契约
- [docs/where-to-study-m2-contracts.md](docs/where-to-study-m2-contracts.md) — 去哪自习 M2：图书馆只读查询与授权边界契约
- [docs/where-to-study-m3-contracts.md](docs/where-to-study-m3-contracts.md) — 去哪自习 M3：图书馆预约与本地提醒增量契约
- [docs/where-to-study-m4-contracts.md](docs/where-to-study-m4-contracts.md) — 去哪自习 M4：课表空档联动自习推荐契约

### 驿站取件（`:feature:parcel`）
- [docs/parcel-m1-contracts.md](docs/parcel-m1-contracts.md) — 驿站取件 M1：双端基础接入与首页卡片契约
- [docs/parcel-m2-contracts.md](docs/parcel-m2-contracts.md) — 驿站取件 M2：纯原生展示、自动提取与隔离授权契约
- [docs/parcel-m3-contracts.md](docs/parcel-m3-contracts.md) — 驿站取件 M3：增量演进契约

### 校园卡与洗浴热水（`:feature:card` / `:feature:quzhi`）
- [docs/campus-card-contracts.md](docs/campus-card-contracts.md) — 校园卡与电费查询共享契约（M1–M4）
- [docs/bath-logistics-contracts.md](docs/bath-logistics-contracts.md) — 洗浴热水共享契约

</details>

---

## 🤝 贡献与贡献者许可协议（CLA）

欢迎提交 Issue 与 Pull Request，流程与自查清单见 [CONTRIBUTING.md](CONTRIBUTING.md)。

为确保项目能够合法维护当前的附加许可例外，并保留将来演进或更换许可证的权利，所有向本仓库提交 Pull Request 的贡献者均需阅读并签署 **[贡献者许可协议（CLA.md）](CLA.md)**：

1. 提交 Pull Request 后，**CLA Assistant** 机器人会自动发起 `license/cla` 状态检查并在评论区给出签署链接。
2. 未完成签署前，PR 会被 `license/cla` 必检状态拦截；使用 GitHub 账号点击链接完成一次性电子签署后，状态检查将自动变绿放行。
3. 签署 CLA 为**许可授权而非版权转让**——你仍保留对自身贡献的著作权，同时授权维护者（`The ujs-box Maintainer (@tlwsy)`）及其继任者/受让人按需以任何许可证对贡献进行分许可或重新许可。

---

## ⚖️ 许可证（License）

Copyright (C) 2026 The ujs-box Maintainer (@tlwsy)

本项目基于 **GNU General Public License v3.0**（`GPL-3.0-only`）开源，并根据 GPL-3.0 第 7 条（Additional Permissions）附带两项附加许可例外：

1. **支付宝 SDK 链接例外（Alipay SDK Linking Exception）**：允许将本项目与蚂蚁集团官方专有支付宝移动端客户端 SDK（Android `com.alipay.sdk:alipaysdk-android`、iOS `AlipaySDK-iOS`）链接、打包并分发目标代码，且对应源代码（Corresponding Source）无需包含该闭源 SDK 的源码。
2. **Apple App Store 分发例外（App Store Distribution Exception）**：允许在遵守 GPL-3.0 源码公开义务的前提下，通过 Apple App Store（含 TestFlight）并在其平台服务条款、代码签名与 DRM 机制下分发目标代码。

完整条款请阅读根目录下的 **[LICENSE](LICENSE)** 与 **[LICENSE-EXCEPTIONS.md](LICENSE-EXCEPTIONS.md)**。

### 第三方组件许可证说明

本项目引入的第三方组件各自适用其原有许可证，不受本项目主许可证变更影响：

- **Apache License 2.0**：Kotlin Multiplatform / Kotlinx（Coroutines、Serialization、Datetime）、AndroidX 与 Jetpack Compose / Glance / CameraX / DataStore / Lifecycle / WebKit、Ktor、OkHttp、SQLDelight、Kable、Touchlab SKIE、Google Tink、ZXing Core。
- **BSD 2-Clause License**：MapLibre Native Android（`org.maplibre.gl:android-sdk-opengl`）。
- **蚂蚁集团专有 SDK 许可（Ant Group Proprietary License）**：支付宝移动端客户端 SDK（Android `com.alipay.sdk:alipaysdk-android`、iOS `AlipaySDK.xcframework` / `AlipaySDK.bundle`，仅用于支付拉起与结果回调，适用 [LICENSE-EXCEPTIONS.md](LICENSE-EXCEPTIONS.md) 第 1 条链接例外）。
- **仅测试期依赖（不随应用安装包分发）**：JUnit 4（**EPL-1.0**）、Robolectric（**MIT**）、AndroidX Test / Espresso（**Apache-2.0**）。
