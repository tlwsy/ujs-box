# AGENTS.md — 江苏大学校园 App 协作与工程规范

本文件定义了 AI Coding Agent 在本项目中的行为边界、架构红线与协作工作流。修改代码前必须先阅读并遵守本规范。

## 1. 项目概览与技术栈

- **架构模式**：Kotlin Multiplatform (KMP) 共享业务逻辑 + 双端全原生 UI。
- **共享业务层（KMP）**：Kotlin、Ktor（网络）、本地数据库（SQLDelight）、Kable（跨平台 BLE）、SKIE（Swift 互操作增强）。
- **Android 原生端**：Kotlin + Jetpack Compose（Material 3 / Dynamic Color）。
- **iOS 原生端**：Swift + SwiftUI（适配 iOS 26+ Liquid Glass 与 Live Activities；项目要求兼容 iOS 26 以下旧版本，所有 Liquid Glass 能力必须通过统一封装层做 `#available(iOS 26.0, *)` 保护并降级至系统材质，禁止在业务视图中裸写无版本保护的 iOS 26 API）。
- **可选轻量配置服务**：如项目包含远程配置/轻量后端服务，仅限承接 Feature Flag、维护公告、静态配置等非敏感元信息，严禁中转用户认证或接收任何凭据。
- **强制前置阅读**：涉及任何 UI/UX、组件样式、动效或灵动岛的修改，**必须先读取项目视觉与交互规范 `DESIGN.md`**。

---

## 2. 模块边界与依赖铁律（严禁破坏）

项目采用严格的单向分层依赖架构，**绝对禁止业务模块之间横向引用**：

- **双端原生壳工程（Android / iOS）**：仅负责导航路由、依赖注入装配、原生 UI 渲染与系统能力桥接（桌面微件 / Live Activities 等）。禁止在壳工程内编写网络爬虫、协议解析或蓝牙状态机。
- **校内业务模块（`academic`、`portal`、`volunteer`、`mail`、`card`）**：仅可依赖**校内鉴权域（`:school-auth`）**与非 BLE 基础设施层（`common` / `network` / `storage`），严禁依赖 `:core:ble` 或其他业务模块。
- **第三方 / 独立业务模块（`pangguai`、`quzhi`、`bus`、`library`、`parcel`）**：仅可依赖**基础设施层**；其中 `:core:ble` 仅允许 `:feature:quzhi` 依赖。**严禁依赖校内鉴权域**，严禁彼此互相依赖。
- **校内鉴权域（`:school-auth`）**：仅可依赖非 BLE 基础设施层（`common` / `network` / `storage`）。负责统一身份认证（CAS）、WebVPN 路径重写、校内会话 Cookie 托管及校园网/VPN 冲突探测。
- **基础设施层（`:core:common`、`:core:network`、`:core:storage`、`:core:ble`）**：零业务依赖。上述分层边界与禁用库清单（禁止 `androidx.security:security-crypto`、`material-icons-core`、`material-icons-extended`，且仅 `:shared-umbrella` 允许配置 SKIE）由根工程 `verifyModuleBoundaries` 任务强制校验。

### 关键隔离要求
1. **HTTP 客户端与 Cookie 强隔离**：禁止使用全局共享的 `HttpClient` 单例。每个业务模块必须通过网络基础设施层提供的工厂方法派生独立客户端与独立 Cookie 存储；在 iOS Darwin 引擎下，必须显式关闭底层 `NSURLSession` 的全局自动 Cookie 托管（防止经由系统共享容器跨模块串用或重复发送 Cookie），统一由共享层按模块托管。
2. **存储命名空间隔离**：调用本地持久化或加密存储基础设施时，必须显式传入模块专属命名空间（将校内鉴权域与各业务域彻底隔开），防止单模块清理缓存或登出时误删其他模块凭据。
3. **解析与领域解耦**：教务 HTML/JSON 解析、第三方协议编解码及外部数据清洗，必须封装在各自模块的数据层实现之后，不得向领域层、展示状态层或 UI 层泄露原始协议字段。
4. **熔断与降级**：所有第三方接入业务模块必须实现统一的模块入口契约，支持根据远程开关无缝切换至 `Maintenance` 降级态。

---

## 3. KMP 与双端互操作规范

1. **状态上收，视图下沉**：ViewModel 与 UI 状态机全部收口在 KMP 共享业务层，双端原生 UI 仅订阅不可变状态并派发用户事件/意图。
   - **统一状态模型**：以核心四态（`Loading` / `Empty` / `Error` / `Content`）为基础；校内业务模块按需支持 `VpnConflict` 态，第三方接入业务模块统一支持 `Maintenance` 降级态。
2. **对 Swift 友好的边界设计（配合 SKIE）**：
   - 多模块 KMP 面向 iOS 必须通过**单一聚合导出层（Umbrella Framework）**统一导出，SKIE 插件仅配置在该导出模块上，并注意避免跨模块公共顶层符号命名冲突。
   - 共享层暴露给 iOS 的状态流统一使用 `StateFlow<UiState>`，事件与错误模型优先使用 `sealed interface` / `sealed class`。
   - 避免在跨端公共边界暴露复杂泛型嵌套、跨边界内联函数或带默认参数的高阶函数，防止 Swift 调用侧体验劣化。
3. **`expect/actual` 最小化与探针审慎原则**：
   - 仅将必须调用平台原生 API 的能力下沉为 `expect/actual`（如系统加密存储、平台网络状态信号、日志输出等）。
   - **VPN 冲突判定原则**：iOS 侧不得仅凭存在 `utun` 接口或系统代理配置就一刀切判定冲突（避免误伤 iCloud Private Relay、系统隧道或自定义 DNS）；必须将平台网络信号作为弱参考，与校内服务实际连通性探针结果联合判定，并允许用户手动重试或忽略。

---

## 4. 安全与合规红线（不可妥协）

1. **零凭据上传与零敏感泄露**：严禁编写任何将用户学号、统一身份认证密码、教务 Cookie 或第三方账号 Token 上传至自有服务器、第三方统计/崩溃上报平台、或打印到非脱敏日志的代码。所有认证请求必须由客户端直连目标服务器；严禁在源码、示例配置或单元测试中硬编码真实账号凭据。
2. **敏感数据硬件级加密**：账号密码、会话凭据与持久 Token 必须通过安全存储基础设施写入系统级安全存储（Android 端推荐采用 Jetpack DataStore + Google Tink / Android Keystore，禁止引入已废弃的 `EncryptedSharedPreferences`；iOS 端使用 Keychain），禁止明文写入普通偏好设置或未加密数据库。
3. **控水业务安全（4G 云端主通道 + BLE 弱网 Fallback，高风险交易链路）**：
   - 趣智饮水/控水以 **4G 网络云端指令为主通道、BLE 蓝牙为弱网环境 Fallback**；停水结算可由 **App 端按钮或设备机身物理停止键** 任一触发。状态机必须兼容设备侧主动停水回执与云端状态同步，禁止假定仅 App 端可停水，亦禁止客户端单侧强行关闭会话并提前丢弃订单上下文。
   - 修改控水云端指令、BLE 水表协议或连接状态机时，**严禁删减或绕过网络超时/异常断连后的订单核对与补结算逻辑**。
   - 发起控水前必须将关键会话上下文（订单/设备标识、当前通道与状态）持久化落盘，确保网络超时、BLE 异常断连、已按机身停止键未回执、系统杀后台或重启后，仍可自动触发幂等核对、状态恢复与 UI 强提示。
   - 正常网络通道下不得因蓝牙关闭或未授权阻断控水；仅在弱网切入 BLE 兜底通道时，蓝牙关闭、缺少系统权限等前提异常必须映射为显式领域状态，不得静默失败。

---

## 5. 开发环境与验证工作流

- **宿主环境意识**：当前主力开发机为 Windows。
  - 在 Windows 环境下，**不要尝试执行 `xcodebuild` 或调用 iOS 模拟器**。
  - 执行 Gradle 命令时须适配当前终端环境（如 Windows PowerShell 使用 `.\gradlew.bat`，POSIX Shell 使用 `./gradlew`），具体模块名与任务名以仓库实际 Gradle 配置为准。
- **共享层与 Android 验证**：修改 KMP 共享层或 Android 代码后，必须运行 Gradle 校验：
  - 模块依赖边界检查（`verifyModuleBoundaries`）与受影响共享模块的 Android 宿主测试（`testAndroidHostTest`）。
  - Android 原生壳工程单元测试与调试构建（`:androidApp:testDebugUnitTest`、`:androidApp:assembleDebug`）。
- **iOS 验证**：修改 iOS 原生端（SwiftUI）代码时，需确保语法严格符合 Swift 6 与目标 iOS SDK 规范（含版本可用性保护），并提醒用户在 macOS 环境或 CI（如 GitHub Actions）中触发编译验证。

---

## 6. 代码修改与提交纪律

1. **先读后改**：修改任意模块前，先检查该模块的构建配置（如 `build.gradle.kts`）确认允许的依赖范围，禁止擅自引入未经确认的第三方库或破坏模块单向依赖。
2. **最小改动原则**：单次任务只聚焦当前目标模块，顺手重构无关文件前必须先征求确认。
3. **异常处理显性化**：严禁编写空的 `catch` 吞掉异常。网络超时、协议/页面解析失败、VPN 冲突、蓝牙权限缺失与断连等场景，必须映射为明确的领域错误类型透传给状态层与 UI。
4. **文档与契约归档维护**：现行有效的跨端共享契约统一维护于 `docs/`，新增或更名时须同步更新 `README.md` 契约索引；早期阶段交接、一次性重构基线或已被替代的历史文档归档至 `docs/archive/`，同步更新 `docs/archive/README.md` 与受影响的相对链接引用，确保全仓无失效链接。

---

## 7. 多 Agent 协作与调度协议（Orca Workflow）

本项目由三个 Agent 协同开发，严格遵守**“总控派发、边界隔离、契约先行”**原则：

### 7.1 角色分工
- **Gemini (Neon) [Orchestrator & UI/UX]**：唯一面向用户的交互窗口。负责需求拆解、任务分派、双端原生 UI 实现（SwiftUI Liquid Glass / Compose Material 3）、壳工程路由与界面集成验收。
- **GPT-6.3 Astra [Core & Security]**（Orca `codex`，模型 `gpt-6.3-astra`）：负责所有非 UI 的重型与防御性编码，包括 KMP 共享业务层、网络与校内鉴权（CAS/WebVPN）、控水/洗衣状态机与交易链路（含 BLE 弱网兜底）、加密存储基础设施、领域错误处理、测试/CI 基础设施以及可选轻量配置服务。
- **Gemini Helium [Fast Worker]**：不主动发起任务，仅响应 Neon 的定向指派，负责样板代码生成、单元测试补充、文档维护及 `DESIGN.md` 合规性快检。

### 7.2 默认自动派发原则（重要）
- **本仓库默认启用 Orca 多 Agent 协同**：凡任务涉及 Astra 职责域（KMP 共享层、网络/鉴权、控水与第三方协议/状态机、安全存储、跨端测试与 CI 链路等），Neon **必须默认通过 Orca 主动派发给 Astra（`codex` / `gpt-6.3-astra`），无需等待用户每次额外点名**；不得因通用保守策略而越界由 Neon 单人包揽。
- **目标导向派发**：派发给 Astra 时应明确业务目标、验收标准、接口契约与安全/设计红线（`AGENTS.md` / `DESIGN.md`），不强行规定底层实现细节。

### 7.3 标准协作流（新功能开发与跨层重构必须遵循）
1. **需求与契约对齐（Neon -> Astra）**：
   - Neon 根据用户需求，定义页面所需的状态覆盖（核心四态及该模块适用的 `VpnConflict` / `Maintenance` 特殊态）与交互事件，向 Astra 提出契约需求。
   - Astra 在共享业务层的领域/展示状态层中定义不可变 `UiState`、`UiEvent` 与 `ViewModel` 签名（符合 SKIE 导出规范），**锁定契约**。
2. **并行实现（模块与职责边界严格隔离）**：
   - **Astra** 实现底层网络、协议解析、BLE 状态机、本地缓存及必要配置接口，并确保通过对应共享模块的单元测试。
   - **Neon** 基于锁定的 `UiState` 契约，使用 Mock 状态并行编写 Android 与 iOS 双端原生 UI。
   - **禁止跨界写入与契约漂移**：Neon 不得直接修改校内鉴权、BLE 通信、加密存储及后端服务等核心防御逻辑；Astra 不得修改双端原生 UI 的视觉样式与动效代码。若 UI 开发中发现状态契约需增删字段，必须回流由 Astra 修订并重新对齐，禁止单侧擅自改动公共接口。
3. **辅助与质检（Neon -> Helium）**：
   - 逻辑与 UI 联调前，Neon 可指派 Helium 执行以下任务：
     - 为核心解析器与状态机补充边界条件单元测试。
     - 扫描双端原生 UI 代码，检查是否违反 `DESIGN.md`（如硬编码色值、滥用 `.glassEffect()`、遗漏低版本降级或遗漏 `VpnConflict` / `Maintenance` 状态处理）。
4. **安全审查（Astra 最终把关）**：
   - 任何涉及安全存储、网络请求与 Cookie 托管、控水结算（含 BLE 弱网链路）或远程配置服务的改动，合并前必须经由 Astra 复核，确保满足**零凭据上传**、**隔离边界不穿透**与**异常断联可恢复**红线。

---

## 8. 双端原生 UI 目录与拆分规范

为避免多 Agent 并行开发时目录风格割裂或单文件无限膨胀，双端原生 UI 代码统一遵守以下约束：

### 8.1 目录落位与双端对称
- **按业务域建子目录**：
  - Android：`androidApp/src/main/kotlin/com/ujsbox/app/ui/<feature>/`（全小写，对齐现有 `ui/academic/`）。文件移入子目录后，Kotlin `package` 必须同步改为 `com.ujsbox.app.ui.<feature>`（禁止目录与包名不一致），并同步更新导航路由与 `androidApp/src/test` 中的引用。
  - iOS：`iosApp/UJSBox/Features/<Feature>/`（大驼峰，对齐现有 `Features/Academic/`；`iosApp/project.yml` 已整目录扫描 `UJSBox`，CI 会自动执行 `xcodegen generate`，新增子目录无需手工修改 `project.yml`；macOS 本地使用 Xcode 时需重新运行 `xcodegen generate` 刷新 `.xcodeproj`）。
- **根目录只留公共壳层**：`ui/` 与 `Features/` 根目录仅允许存放全局导航、壳工程入口与跨模块公共弹窗（如 `Root*`、`ServicesHubScreen`、`CampusAuthSheet`、`DiagnosticsSheet` 等；首页仪表盘已拆分为多文件并收进 `dashboard/` / `Dashboard/`）。新功能及重构后的业务页一律收进各自子目录（如 `study/`、`card/`、`parcel/`、`bus/`、`quzhi/`、`bath/`、`pangguai/`、`mail/`、`scan/`、`dashboard/`）。
- **克制嵌套深度**：单个业务子目录下文件数不超过 8 个时直接平铺，禁止为 2–3 个文件继续建二级目录；仅在子业务明显独立（如 `academic/` 含课表、成绩、提醒、分享）时允许二级目录。

### 8.2 拆分触发信号与职责边界
- **行数作预警，不作硬指标**：单文件超过 **600–800 行** 时必须触发拆分评估；纯算法计算、枚举映射或单测文件只要高内聚，不强制按行数切分。
- **按变化原因切分，严禁“假解耦”**：
  - **独立业务域隔离**：不同业务（如趣智饮水与胖乖洗衣、空教室查询与图书馆选座）不得合写在同一个 UI 文件中。
  - **WebView 策略与 UI 分离**：WebView 隔离引擎、请求拦截门控、Cookie/Bootstrap 脚本注入逻辑与静默提取通道必须从 Dialog / Sheet 视图中剥离。
  - **重交互子视图独立**：地图图层、座位图网格、复杂编辑器、底部筛选抽屉等高交互组件应独立成文件，主文件只保留页面级状态分发与事件转发。
  - **展示辅助剥离**：日期/金额/电量格式化函数、状态文案与配色映射、UI 侧二次确认校验应独立存放，不堆在页面文件尾部。
- **KMP 共享层对齐原则**：KMP 共享业务层同样适用 600–800 行预警与按“传输层 / 协议解析器 / 子域协调器”拆分的原则，由 Astra 按模块内聚性统筹，拆分不得破坏既有对外 `StateFlow` / `UiEvent` 契约与 SKIE 导出符号。

### 8.3 双端统一文件命名后缀
| 职责角色 | Android 命名 | iOS 命名 | 说明 |
| :--- | :--- | :--- | :--- |
| 页面主入口 / 状态分发 | `*Screen.kt` | `*View.swift` / `*TabView.swift` | 承接 ViewModel 状态订阅与核心四态路由 |
| 子标签页 / 局部面板 | `*Pane.kt` | `*PaneView.swift` / `*SectionView.swift` | 页面内的独立 Tab 或功能区块 |
| 卡片 / 列表项组件 | `*Cards.kt` | `*CardsView.swift` | 可复用展示卡片与行视图 |
| 弹窗 / 底部抽屉 | `*Sheets.kt` / `*Dialogs.kt` | `*Sheets.swift` | 确认弹窗、筛选器、选择器等模态视图 |
| 重交互画布 / 地图 | `*Map.kt` / `*SeatMapSheet.kt` | `*MapView.swift` / `*SeatMapSheetView.swift` | 地图图层、座位网格等自定义绘制与手势 |
| WebView 策略与隔离 | `*WebPolicy.kt` / `*WebIsolation.kt` | `*WebPolicy.swift` / `*WebSession.swift` / `*WebIsolation.swift` | URL 路由判定、请求门控、Cookie 隔离与脚本桥接 |
| 系统能力桥接 / 副作用 | `*Effect.kt` / `*Bridge.kt` | `*Bridge.swift` / `*Notifications.swift` | 定位、闹钟/通知、日历、三方 App 唤起等平台桥接 |
| 格式化与展示辅助 | `*Presentation.kt` / `*Formatters.kt` | `*Presentation.swift` / `*Formatters.swift` | 纯格式化函数、状态文案与配色映射 |

> 表中为常用约定；领域特有文件（如条码渲染、离线地图缓存等）沿用同业务域既有命名风格。

### 8.4 拆分重构纪律（多 Agent 防冲突红线）
1. **先锁定清单再动文件**：拆分任务由总控（Neon）先给出明确的目标目录树和文件拆分清单，执行 Agent 须严格按清单落位，禁止自行发明目录或后缀。
2. **纯拆分独立提交与安全保底**：重构必须做成独立的 `refactor` commit，**严禁在拆分过程中顺手修改业务逻辑、调整 UI 样式或重构无关模块**。凡涉及 WebView 隔离引擎、Cookie 抓取或 URL 安全门控的文件拆分，仅允许无行为变动的原样搬迁，合并前须按 §7.3 第 4 条交由 Astra 复核安全边界。
3. **可见性、命名空间与并发标注收口**：
   - Android：尽量保持外部路由调用的顶层入口函数名不变；跨同模块文件共享的内部组件统一使用 `internal`，避免无意义暴露 `public`。
   - iOS：工程已启用 Swift 6 与严格并发检查（`SWIFT_STRICT_CONCURRENCY: complete`）；原同文件内的 `private` 视图或方法拆至同模块新文件时需移除 `private`（改为默认 `internal`），并确保 `@MainActor` 与 `Sendable` 语义不发生漂移。由于 Swift 同 target 共享全局命名空间，升级为 `internal` 的顶层类型与函数**必须带业务域前缀**（如 `Card*`、`Parcel*`、`Bus*`）或收口进无实例命名空间枚举（如 `enum CardPresentation`），严禁引发跨目录符号碰撞。
4. **单域逐批验收**：每次仅拆分一个业务域，完成后立即执行本仓校验命令（Windows PowerShell：`.\gradlew.bat verifyModuleBoundaries :androidApp:testDebugUnitTest :androidApp:assembleDebug`；POSIX：`./gradlew ...`）；本地校验通过后，由用户确认推送以触发 iOS CI 编译与快照测试验证。禁止一次跨多个业务域批量重构。
