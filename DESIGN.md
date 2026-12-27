# DESIGN.md — 江苏大学校园 App UI/UX 设计与实现约束

本文件是 AI Coding Agent 在本项目编写、修改任何前端界面代码时的**强制性规范**，与 `AGENTS.md` 配套生效。
项目采用 **KMP（Kotlin Multiplatform）共享业务逻辑 + 双端全原生 UI** 架构：
- **iOS 端**：Swift + SwiftUI（适配 iOS 26+ Liquid Glass 液态玻璃规范，并向下兼容旧版 iOS）
- **Android 端**：Kotlin + Jetpack Compose（遵循 Material 3 规范，按项目锁定版本渐进采用 Material 3 Expressive 能力）

---

## 1. 核心红线（Global Hard Rules）

1. **严禁跨平台视觉混血**
   - 严禁在 Android 端用自定义 Shader 或模糊层强行仿写 iOS 液态玻璃。
   - 严禁在 iOS 端照搬 Material Design 的水波纹、底部悬浮圆钮（FAB）或 Android 风格弹窗。
2. **禁止硬编码魔法数字与色值**
   - 禁止出现随意拼凑的间距（如 `13.dp`、`padding(11)`）或散落的十六进制颜色（如 `Color(0xFF1A73E8)`）。
   - 所有间距、圆角、字号与颜色必须引用双端预定义的 Design Tokens 或系统语义色。
3. **强制状态完备（拒绝只写理想态）**
   - 每个消费异步数据的页面或卡片，必须完整实现**核心四态**，并按所属模块类型实现专属特殊态（与 `AGENTS.md` 保持一致）：
     - `Loading`：使用骨架屏（Skeleton）或轻量占位，禁止全屏阻塞式菊花转圈。
     - `Empty`：提供清晰的空状态图标与简短说明（如“本周无课”）。
     - `Error`：区分普通网络/服务异常与可恢复重试提示，严禁展示原始异常堆栈或生硬错误码。
     - `Content`：正常数据展示。
     - `VpnConflict`（**校内业务模块按需**）：明确提示疑似校园网/VPN 冲突并提供排查指引，**必须同时提供“重试”与“忽略并继续尝试”入口**（防止误伤 iCloud Private Relay、系统隧道或自定义 DNS）。
     - `Maintenance`（**第三方接入业务模块统一支持**）：展示维护公告与**拉起原版 App / 小程序兜底入口**。
4. **去“AI 廉价感（Anti-Slop）”与资源红线**
   - 禁止在卡片背景滥用高饱和度彩虹渐变或夸张发光阴影。
   - 禁止手写粗糙的自定义 SVG Path 充当常规图标：
     - iOS 强制使用 **SF Symbols**。
     - Android 强制使用 **Material Symbols**（按需导出 Vector Drawable XML 放入 `res/drawable` 并通过 `painterResource` 加载；**严禁引入已废弃的 `material-icons-core` / `material-icons-extended` 全量图标库**）。
   - 所有界面必须原生支持**浅色模式与深色模式**，禁止写死纯白背景或纯黑文字。
   - 所有可点击控件必须满足平台无障碍最小热区（iOS ≥ `44pt` / Android ≥ `48dp`），特殊防误触场景按第 5 节上调。
5. **界面自解释与文案极简（让界面和图标自己说话）**
   - 凡是 UI 布局、组件形态、图标或数据本身已经表达清楚的地方，**严禁额外添加解释性文字、引导语或冗余副标题**，让界面和图标自己说话。
   - 禁止在页面顶部、分组标题、卡片或控件下方堆砌“介绍该功能是什么 / 怎么用”的凑字数文案（例如标题已明确为“我的快递”或“成绩查询”时，不再附加重复语义的副标题或操作指引）。
   - 仅在存在**不可见业务约束、高风险交易提示、空态或可恢复异常**（如控水未结算订单核对、VPN 冲突排查、删除/扣费二次确认）时保留简短克制的必要说明；常规信息与状态优先依靠清晰层级、系统图标与原生控件语义直接传达。

---

## 2. 统一设计令牌（Design Tokens）

双端共享同一套空间与层级节奏，但在具体组件形态上各自遵循平台原生规范。

- **间距阶梯（Spacing）**：严格限定为 `4 / 8 / 12 / 16 / 20 / 24 / 32`（单位：iOS `pt` / Android `dp`）。
  - 页面水平安全边距：`16`
  - 卡片内部边距：`16`（紧凑卡片 `12`）
  - 列表项/卡片垂直间距：`12`
- **圆角阶梯（Corner Radius）**：
  - 小元素（标签、课程小块、徽章）：`8`
  - 标准卡片与弹窗：`16` ~ `20`（iOS 优先使用 `.continuous` 曲率）
  - 悬浮胶囊与主按钮：全圆角（iOS `Capsule()` / Android `CircleShape`，即 50% 圆角胶囊形态）
- **排版层级（Typography）**：
  - 优先使用系统动态字体（iOS `Font.headline / .body / .caption`，Android `MaterialTheme.typography`），严禁写死固定像素字号导致无障碍字体缩放失效。
  - 时间、倒计时、余额、公交站数等高频变动数字，强制启用**等宽数字**（iOS `.monospacedDigit()` / Android `fontFeatureSettings = "tnum"`），防止数字跳动引起布局抖动。

---

## 3. iOS 端规范（SwiftUI + iOS 26 Liquid Glass）

### 3.1 液态玻璃（Liquid Glass）使用铁律
核心原则：**“内容铺底，控制悬浮；原生优先，统一封装”**。

- **优先使用系统原生组件**：导航栏、工具栏、底部 `TabView`、Sheet 及标准按钮（`.buttonStyle(.glass)` / `.buttonStyle(.glassProminent)`）在 iOS 26+ 会自动获得 Liquid Glass 表现，能用系统组件则不手写自定义玻璃。
- **允许自定义玻璃的场景**：
  - 页面内悬浮控制胶囊（如“第 X 周”切换、“回到今天”按钮）。
  - 覆盖在地图或课表网格之上的悬浮工具条与轻交互浮层。
  - 控水核心操作盘与关键悬浮操作控件。
- **严禁使用的场景**：
  - 禁止给高频阅读的数据内容层套用液态玻璃（如课表中的每一个课程格子、成绩单的每一行、长文本列表）。
  - 禁止在玻璃容器内部再嵌套一层液态玻璃。
- **标准 API 与组合规范**：
  - 多个相邻的自定义玻璃控件必须包裹在 `GlassEffectContainer` 中，配合 `.glassEffectID(_:in:)` + `@Namespace` 实现融合与形变过渡动画。
  - 可交互的自定义玻璃控件必须通过 `Glass` 样式启用交互反馈（如 `.glassEffect(.regular.interactive(), in: .capsule)`），不可误写为独立的 View Modifier。

### 3.2 统一封装层、版本降级与无障碍兼容
- **统一封装层铁律（对齐 `AGENTS.md`）**：所有 iOS 26+ Liquid Glass 能力（`.glassEffect`、`GlassEffectContainer`、`.buttonStyle(.glass)` 等）**必须收口在 Design System 统一封装层中做 `if #available(iOS 26.0, *)` 保护**，严禁在业务视图中裸写无版本保护的 iOS 26 API。
- **低版本降级**：iOS 26 以下版本自动回退至 `.ultraThinMaterial`、标准系统材质或 `.bordered` / `.borderedProminent` 按钮样式，确保视觉层次清晰。
- **无障碍与低功耗降级**：
  - 统一封装层必须监听 `@Environment(\.accessibilityReduceTransparency)`，当用户开启“降低透明度”时，自定义玻璃容器回退为高对比度不透明语义底色。
  - 涉及融合形变等强动效时，尊重 `@Environment(\.accessibilityReduceMotion)`，开启后降级为轻量淡入淡出或直接切换。

### 3.3 触感与灵动岛（Haptics & Live Activities）
- 关键操作（开水/停水、切换周次、刷新公交）配合轻量的 `.sensoryFeedback()` 触感反馈（若项目最低兼容版本低于 iOS 17，同样收口至封装层降级）。
- 灵动岛与锁屏实时活动优先使用系统原生计时 `Text(timerInterval:countsDown:)` 配合 `.monospacedDigit()`，避免高频后台轮询耗电。
- 交互按钮使用 `LiveActivityIntent`（`AppIntent` 子协议）：
  - **只读/状态同步类操作**（如刷新公交实时到站、同步饮水机当前订单状态）可直接通过 `LiveActivityIntent` 原地触发。
  - **控水停水等交易级操作**不在锁屏强行直接关阀或假定单端强行结束；灵动岛/锁屏以展示当前出水状态、一键拉起 App 直达控水操作盘为主，并在云端或设备回执确认（含机身物理停止键停水）后自动同步结束实时活动。

---

## 4. Android 端规范（Jetpack Compose + Material 3）

- **色彩系统**：Android 12（API 31）及以上默认支持 **Dynamic Color（`dynamicLightColorScheme` / `dynamicDarkColorScheme`）**；低版本或用户关闭时回退至克制的校色主题（低饱和度蓝/青色系），严禁高饱和荧光色。
- **层级表达**：严格通过 Material 3 语义化容器色阶（`surfaceContainerLowest` → `surfaceContainerLow` → `surfaceContainer` → `surfaceContainerHigh` → `surfaceContainerHighest`）表达表面层次，**避免依赖旧版 `tonalElevation` 动态叠色，严禁堆砌厚重阴影或粗黑边框**。
- **Expressive 能力渐进采用**：遵循 Material 3 动效与组件体系，按项目锁定的 `androidx.compose.material3` 版本渐进采用稳定的 Material 3 Expressive 能力，不因追新引入破坏稳定性的实验依赖。
- **边到边与手势动效**：
  - 完整适配 Edge-to-Edge（`enableEdgeToEdge()`），正确处理 `WindowInsets`（状态栏、底部导航手势条与软键盘 `imePadding` 避让）。
  - 遵循预测性返回手势（Predictive Back）与原生共享元素过渡，并尊重系统“移除动画 / 动画缩放”无障碍设置。

---

## 5. 核心业务域页面约束（Domain-Specific Rules）

> 具体 Gradle 模块名与包路径以仓库实际配置为准，下述约束按业务域适用。

### 5.1 教务与课表域（校内业务）
- **网格优先清晰度**：课程格子采用低饱和度语义色块 + 清晰文字对比度（满足 WCAG AA ≥ 4.5:1，浅色/深色主题分别映射柔和底色与前景文字），严禁花哨装饰。
- **单手可达性**：周次切换与“回到今天”快捷操作应置于单手易触区域；点击课程弹出轻量详情浮层（Sheet），不整页跳转打断浏览上下文。

### 5.2 饮水控水与生活设备域（第三方接入业务）
- **趣智饮水/控水（4G 云端主通道 + BLE 弱网 Fallback，高风险交易链路）**：
  - **通道与会话强显性**：顶部常驻展示当前通信通道（如网络在线 / BLE 弱网兜底 / 结算核对中）、设备标识与实时计时/计费（等宽数字）。
  - **双端停水与非强行关闭原则**：停水结算可由 **App 端按钮** 或 **饮水机机身物理停止键** 任一触发。界面需清晰提示“可在此点击停水，或直接按机身停止键结束”；点击 App 端停水后应进入“停水结算确认中”态等待云端/设备回执，**严禁直接强行关闭本地会话或提前丢弃订单上下文**；若用户在设备机身按停止键，App 端应通过状态同步平滑切换至已结算结果态。
  - **湿手大热区与防连点**：开水/停水核心控件热区不小于 `56pt/dp`，并具备清晰加载锁与防重复触发反馈，防止水房湿手误触导致重复请求。
  - **按需蓝牙引导与异常闭环（对齐 `AGENTS.md`）**：正常网络通道下**不得因蓝牙关闭或缺少蓝牙权限而阻断出水/停水**；仅在弱网切入 BLE 兜底通道时，显式展示蓝牙开启与权限引导态。若发生网络超时、BLE 异常断连、杀后台或重启后尚未收到最终结算回执（包括已按机身停止键但手机断网），必须以高对比度语义警示色（红/橙）常驻提示并引导完成**未结算订单幂等核对**。
- **洗衣等其他第三方生活设备业务**：突出设备占用、运行阶段与剩余倒计时（等宽数字），异常态统一支持 `Maintenance` 原版入口兜底。

### 5.3 实时公交出行域（第三方接入业务）
- **地图铺满全屏**：底部列表/线路详情采用三段式可拖拽抽屉（收起 / 半屏 / 全屏），确保地图始终是视觉主角，顶部/悬浮控制条遵循各自平台原生规范。
- **信息减噪**：单条线路卡片默认只突出展示**线路号、运行方向、最近一班车剩余站数/预计分钟数**，站点明细与发车计划收纳进展开态。

---

## 6. 状态接入与代码审查清单（Agent Self-Check）

在提交任何 UI 代码或由 Hydrogen 执行合规快检时，必须逐项核对以下 7 项：
1. **单向数据流与契约边界**：View 层是否仅订阅 KMP 共享层暴露的不可变 `StateFlow`（Android 使用 `collectAsStateWithLifecycle()`；iOS 通过 SKIE `AsyncSequence` 在 `.task` 中订阅）并派发 `UiEvent`？未在 UI 层私自写网络请求、协议解析或蓝牙状态机，且未擅自改动共享层契约？
2. **状态覆盖完备**：是否完整实现核心四态（`Loading` / `Empty` / `Error` / `Content`），以及对应模块要求的 `VpnConflict`（含重试与忽略入口）、`Maintenance`（含原版兜底入口），或控水场景下的弱网 BLE 按需权限引导 / 停水结算确认 / 异常断连订单核对态？
3. **令牌与资源合规**：是否清除了所有硬编码色值、魔法间距、自定义常规 SVG 图标以及 Android 已废弃的 `material-icons-*` 依赖？高频变动数字是否启用等宽数字？
4. **iOS 规范合规**：所有 iOS 26 Liquid Glass API 是否均通过统一封装层调用（业务视图无裸写）？相邻自定义玻璃是否置于 `GlassEffectContainer` 且交互使用 `.glassEffect(.regular.interactive())`？是否完备覆盖低版本降级与 `accessibilityReduceTransparency`？
5. **Android 规范合规**：是否使用 `surfaceContainer*` 色阶表达层级、正确处理 Edge-to-Edge `WindowInsets` 避让，并完整支持浅色/深色模式与 Dynamic Color 回退？
6. **无障碍与防误触**：普通控件热区是否满足 iOS `44pt` / Android `48dp`，控水核心按钮是否满足 `56pt/dp` 及防连点/确认保护？
7. **界面自解释与文案去冗余**：是否清除了 UI、布局或图标已足够表达的解释性文字、引导语与冗余副标题，仅在不可见约束、高风险提示、空态或异常态保留必要文案？
