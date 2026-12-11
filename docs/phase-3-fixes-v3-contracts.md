# Phase 3 v3 共享契约

## 校内认证与教务

门户目录顺序为 `jwxt`、`ehall`、`jwc`、`lib`、`cas`。`PortalLaunchPlan` 的字段沿用 v2。原生 WebView 应按 `syncedCookies` 各项的 `domain`、`path`、`secure` 和 `httpOnly` 写入授权，再打开 `resolvedUrl`。直连计划包含业务目标及 CAS `/cas/login`、`/` 匹配的授权。WebVPN 计划包含实际网关目标及网关根路径匹配的授权。按域、路径、名称去重。网关根只用于导出。登录页或带票据的最终地址会回退到本次实际请求的入口。

共享层仅允许 `ehall.ujs.edu.cn` 和 `jwxt.ujs.edu.cn` 两个精确主机在端口 80 使用 HTTP。教务通过 `GET /sso/jziotlogin` 建立该业务的会话，然后用 AJAX 表单 POST 请求三个数据集。遇到 CAS 登录表单、正方登录页或 401 时返回 `AuthExpired`。404、405 或数据格式错误触发候选端点切换。课表为必需项，成绩和考试在候选耗尽后可返回空列表。网络中断、超时、VPN 冲突和 5xx 会保留错误并中止刷新。缓存按账号作用域和学期在成功后整份写入。

| Kotlin 构造签名 | Swift 初始化参数标签 |
|---|---|
| `CampusHttpExecutor(httpClient: IsolatedHttpClient, signalProvider: PlatformNetworkSignalProvider, vpnProbe: VpnConflictProbe, urlRewriter: WrdWebVpnUrlRewriter, diagnostics: DiagnosticLogStore? = null)` | `CampusHttpExecutor(httpClient:signalProvider:vpnProbe:urlRewriter:diagnostics:)` |
| `DefaultCampusAuthRepository(http: CampusHttpExecutor, cookies: SecureCookiesStorage, storage: SecureStorage, diagnostics: DiagnosticLogStore? = null)` | `DefaultCampusAuthRepository(http:cookies:storage:diagnostics:)` |
| `DefaultAcademicRepository(client: CampusSessionClient, cache: NamespacedCacheStore, endpoints: AcademicEndpointsConfig = AcademicEndpointsConfig(), diagnostics: DiagnosticLogStore? = null)` | `DefaultAcademicRepository(client:cache:endpoints:diagnostics:)` |
| `DefaultPortalRepository(client: CampusSessionClient, cache: NamespacedCacheStore, diagnostics: DiagnosticLogStore? = null)` | `DefaultPortalRepository(client:cache:diagnostics:)` |
| `AcademicEndpointsConfig(timetableUrls: List<String>, gradesUrls: List<String>, examsUrls: List<String>, ssoEntryUrl: String?)`，四项均有默认值 | `AcademicEndpointsConfig(timetableUrls:gradesUrls:examsUrls:ssoEntryUrl:)`，数组为 `[String]`，入口为 `String?` |
| `AcademicEndpointsConfig(timetableUrl: String, gradesUrl: String, examsUrl: String)` | `AcademicEndpointsConfig(timetableUrl:gradesUrl:examsUrl:)` |

主构造参数同时是配置对象的只读属性。菜单发现的候选排在配置候选之前，按完整 URL 去重并保持顺序。显式传 `ssoEntryUrl = null` 可用于独立测试数据源。

### 正方菜单与查询顺序

SSO 成功后，共享层从返回页面的 `clickMenu` 调用或同一菜单元素的链接属性提取授权码和入口路径。授权码格式为 `[A-Z][0-9]{3,10}`。入口限于 `/kbcx/`、`/cjcx/`、`/kwgl/` 下的单个 `.html` 文件，查询均使用 `http://jwxt.ujs.edu.cn` 的固定源。菜单发现的授权码只用于本次刷新。

| 数据集 | 默认 POST 路径与授权码，按尝试顺序 |
|---|---|
| 课表 | `kbcx/xskbcx_cxXsgrkb.html` 使用 `N2151`，再使用 `N253508`，最后以 `N253508` 请求 `kbcx/kbcx_cxXsgrkb.html?doType=query` |
| 成绩 | `cjcx/cjcx_cxDgXscj.html`、`cjcx/cjcx_cxXsgrcj.html`，均带 `doType=query` 和 `N305005` |
| 考试 | `kwgl/kscx_cxXsksxxIndex.html`、`kwgl/kwgl_cxXsksxx.html`，均带 `doType=query` 和 `N358105` |

课表表单包含 `xnm`、`xqm`、`kzlx=ck` 和空字段 `xsdm`。若某一数据集已发现授权入口，且首个 POST 的成功响应无法解析，客户端用该入口重新构造一次 GET，仅携带 `gnmkdm` 和 `layout=default`，然后重试同一个 POST。再次解析失败后切换到下一候选。合法空数组结束该数据集的查询，三个数据集均空时 `AcademicViewModel` 发布 `Empty`。

诊断记录结构化菜单授权码，以及 `JSON_NULL`、`JSON_STRING(len=…)`、`JSON_ARRAY(len=…)`、`HTML(len=…)` 或 `NON_JSON(len=…)` 等响应形态。菜单标题、原始菜单参数与响应值均留在解析边界内。

## 运行诊断

| Kotlin | Swift 使用方式 |
|---|---|
| `AppContainer.diagnosticLogStore: DiagnosticLogStore` | `container.diagnosticLogStore` |
| `enum class DiagnosticLogLevel { INFO, WARN, ERROR }` | `DiagnosticLogLevel.info`、`.warn`、`.error` |
| `DiagnosticLogEntry(id: Long, timestampEpochMillis: Long, tag: String, level: DiagnosticLogLevel, message: String)` | `DiagnosticLogEntry(id:timestampEpochMillis:tag:level:message:)`，前两项为 `Int64`，同名属性只读 |
| `sanitizeUrlForLog(rawUrl: String): String` | `DiagnosticLogKt.sanitizeUrlForLog(rawUrl:) -> String` |
| `DiagnosticLogStore(maxEntries: Int = 200)` | `DiagnosticLogStore(maxEntries:)`，容量为正 `Int32` |
| `entries: StateFlow<List<DiagnosticLogEntry>>` | `for await entries in store.entries` |
| `record(tag: String, message: String, level: DiagnosticLogLevel = INFO)` | `store.record(tag:message:level:)` |
| `clear()`、`exportText(): String` | `store.clear()`、`store.exportText() -> String` |

日志驻留内存，按记录顺序淘汰。调用方只提交诊断元数据。HTTP 记录请求方式、所选路径、地址的主机和路径、跳转数及结果。教务只记录结构键名、学期和数量，未识别的服务端键名折叠为 `[other]`。标记和消息在进入可订阅状态前完成脱敏。导出只读取该状态。

## 公交原生端接口

| Kotlin | Swift 使用方式 |
|---|---|
| `BusLineSummary(..., routePath: List<GeoPoint> = emptyList())` | `BusLineSummary(lineId:lineNumber:directionLabel:stopsAway:etaMinutes:nearestVehicleLocation:stops:serviceHours:isLiveTelemetry:routePath:)`。读取 `line.routePath` 获取有序 WGS84 折线 |
| `BusUiState.Content(..., isCustomCatalog: Boolean = false)` | `BusUiStateContent(lines:query:selectedLineId:isLiveTelemetry:isOfflineCached:inlineNotice:campusBounds:isCustomCatalog:)`。读取 `content.isCustomCatalog` |
| `BusUiEvent.ImportCustomCatalog(rawJson: String)` | `vm.onEvent(event: BusUiEventImportCustomCatalog(rawJson: json))` |
| `BusUiEvent.ResetCustomCatalog`、`BusUiEvent.ClearCatalogFeedback` | `BusUiEventResetCustomCatalog.shared`、`BusUiEventClearCatalogFeedback.shared`，通过 `onEvent(event:)` 派发 |
| `BusViewModel.catalogFeedback: StateFlow<String?>` | `for await message in vm.catalogFeedback`，`nil` 表示已清除 |
| `BusViewModel.exportActiveCatalogJson(): String` | `vm.exportActiveCatalogJson() -> String`。预览 VM 返回 `lines: []` 的 v1 JSON |
| `DefaultBusRepository(transport: IsolatedHttpClient, cache: NamespacedCacheStore, endpoint: BusRealtimeEndpointConfig? = null, diagnostics: DiagnosticLogStore? = null)` | `DefaultBusRepository(transport:cache:endpoint:diagnostics:)` |
| `activeCatalog(): Pair<List<BusLineSummary>, Boolean>` | `repo.activeCatalog()`，复杂返回值留在仓储层。原生端通过 `Content` 读取线路及自定义状态 |
| `importCustomCatalog(rawJson: String): Result<List<BusLineSummary>>` | 原生端使用 `BusUiEventImportCustomCatalog(rawJson:)` 与 `catalogFeedback`，避开跨语言 `Result` 装箱 |
| `resetCustomCatalog(): List<BusLineSummary>`、`exportActiveCatalogJson(): String` | `repo.resetCustomCatalog()`、`repo.exportActiveCatalogJson()` |

## 公交目录 JSON v1

```json
{
  "version": 1,
  "coordinateSystem": "WGS84",
  "lines": [{
    "lineId": "example", "lineNumber": "示例线", "directionLabel": "往东", "serviceHours": "07:00–18:00",
    "stops": [{"stopId": "west", "name": "西站", "lat": 32.201, "lon": 119.508}, {"name": "东站"}],
    "routePath": [{"lat": 32.201, "lon": 119.508}, {"lat": 32.202, "lon": 119.508}, {"lat": 32.202, "lon": 119.510}]
  }]
}
```

| 内部序列化类型 | 必填字段 | 可选字段与默认值 |
|---|---|---|
| `CustomBusCatalogJson` | `lines: List<CustomBusLineJson>` | `version: Int = 1`、`coordinateSystem: String = "WGS84"` |
| `CustomBusLineJson` | `lineId: String`、`lineNumber: String`、`stops: List<CustomBusStopJson>` | `directionLabel: String = ""`、`serviceHours: String = ""`、`routePath: List<CustomBusPointJson> = []` |
| `CustomBusStopJson` | `name: String` | `stopId: String = ""`、`lat: Double? = null`、`lon: Double? = null` |
| `CustomBusPointJson` | `lat: Double`、`lon: Double` | 无 |

目录至少包含一条线路，每条线路至少包含一个具名站点。线路标识去除首尾空白后须唯一，线路号须非空白。缺省站点标识按 `<lineId>-<从零起的索引>` 生成。站点经纬度须成对提供或一同缺省。输入接受大小写无关的 `WGS84` 和 `GCJ02`。所有提供的点经换算后均须落在闭区间 `32.185..32.220` 纬度与 `119.490..119.535` 经度内。接受后以 WGS84 持久化和导出，保持路径顶点顺序。自定义目录使用 `BUS/custom_campus_catalog.v1`。校验失败保留之前的活动目录，重置只清空这一个缓存键。实时及离线车辆信息叠加到已匹配的线路，保留导入的站点和折线。

## 验证记录

Windows，Oracle JDK `21.0.10+8-LTS-217`。下表来自 `build/test-results/testAndroidHostTest/TEST-*.xml`。

| 模块 | 测试数 | 失败 / 错误 / 跳过 |
|---|---:|---:|
| `:core:common` | 8 | 0 / 0 / 0 |
| `:core:network` | 3 | 0 / 0 / 0 |
| `:core:storage` | 10 | 0 / 0 / 0 |
| `:school-auth` | 28 | 0 / 0 / 0 |
| `:feature:academic` | 13 | 0 / 0 / 0 |
| `:feature:portal` | 1 | 0 / 0 / 0 |
| `:feature:pangguai` | 5 | 0 / 0 / 0 |
| `:feature:quzhi` | 8 | 0 / 0 / 0 |
| `:feature:bus` | 6 | 0 / 0 / 0 |
| `:shared-umbrella` | 17 | 0 / 0 / 0 |
| **合计** | **99** | **0 / 0 / 0** |

`verifyModuleBoundaries` 和 `:androidApp:assembleDebug` 通过。`:core:ble:testAndroidHostTest` 为 `NO-SOURCE`。HTTP 测试使用 Ktor MockEngine 模拟直连、WebVPN、票据跳转及备用接口。Swift 调用沿用现有 SKIE 桥接约定，生成的 Apple framework 和原生壳编译须在 macOS 或 CI 验证。已登录 Android 模拟器已验证门户免密跳转及教务 SSO 成功落地。本次菜单查询修复的真实账号数据回读待模拟器复测。
