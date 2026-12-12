# 实时公交 UI 交接（供后续优化）

> 可直接交给 Gemini 的任务：先读 `AGENTS.md`、`DESIGN.md` 和双端构建配置。在现有公交页上优化车辆标记、线路卡片、抽屉和无障碍体验，保持 Android 原生 Compose / MapLibre、iOS 原生 SwiftUI / MapKit。只改原生展示，保留共享层状态、事件与网络行为，不引入新 SDK。不要将无车、定位过期或网络故障展示成“待发车”。

## 从哪改

- Android：`androidApp/src/main/kotlin/com/ujsbox/app/ui/BusScreen.kt`。当前用主题色圆点表示车辆。优先让车与站点容易区分，并让用户在不展开线路时也能认出车辆所属线路。可用已有公交图标或线路简称，注意多辆车靠近时的遮挡。
- iOS：`iosApp/UJSBox/Features/BusTabView.swift`。已用 `bus.fill` 加线路名。优化相邻车辆、站点和浮层的避让；保持系统字体、材质封装和低版本降级。
- 两端：保留全屏地图与三段抽屉。让“选择候车站”在抽屉收起时也容易找到。选站后，折叠行优先展示下一班的剩余站数和预计分钟数，展开后显示各辆车的预报；未选站时显示在线车辆数和上报时间。考虑把站点经纬度收进开发者模式。更新车标时不要重置地图视角、滚动位置、搜索词或抽屉高度，不要用动画模拟未上报的轨迹。

## 不要改错的数据边界

- `feature/bus/.../BusContracts.kt` 是唯一展示契约。列表用 `Content.lines`，地图用 `Content.mapLines`（展开某线时仅显示该线车辆）。`line.vehicles` 按上报时间从新到旧排列，按 `markerId` 保持标记身份，不要在 UI 展示 ID。
- 车辆 `location` 是 WGS84。Android 直接用；iOS 沿用 `mapKitCoordinate`，不能重复转换。`reportedTime` 是车辆上报的北京时间，不是手机刷新时间。`nextStopName` 是车辆下一站，不等于用户候车站。
- `Content.boardingStops` 是可选候车站，`boardingStop` 是手动或自动选定的本站。派发 `SelectBoardingStop(name)` 对所有线路生效，传 `null` 返回“仅看车辆位置”。两者都会关闭自动选站并使未完成的定位回调失效。搜索和选择候车站是独立操作。不要用本地站点下标推测运营方站序。
- 预报优先使用 `line.stopsAway` 与 `line.etaText`（不足一分钟显示“1 分钟内”），无预报时显示 `line.arrivalNotice`；展开时 `vehicle.arrivalText` 对应每辆车。已过站车辆可以留在地图上，但不计入下一班。六食堂按终点到达预报，不是首站发车时间。
- 继续兼容自定义 HTTPS 数据源的 `nearestVehicleLocation`、`stopsAway`、`etaMinutes` 以及 `isOfflineCached` 历史标记。线路有 `telemetryError` 时其他线路仍可能正常；保留 `inlineNotice`、手动刷新、维护提示与原版入口。
- 只有公交页位于前台才派发 `SetTrackingVisible(true)`；切页、后台或卸载必须派发 `false`。KMP 负责获取和过滤，UI 不写定时器、请求或解析。看车和手动选站都无需用户定位权限。

## 自动选站

- 保留“自动选站 / 重新定位”和手动选站两个入口。首次由用户点击触发 `LocateNearestStop`，之后进入公交页自动定位一次，不需要跟随车辆轮询。显示 `Content.nearby.notice`：这里的米数是**用户到站点的直线距离**，不是车辆距离或步行路线。定位中仍允许手动选站。
- Android `BusLocationEffect.kt` 与 iOS `BusLocationBridge.swift` 只负责前台一次性系统定位。以 `Content.nearby.request.requestId` 关联结果，只有 `askPermission` 为真才能主动申请权限。不要开启后台定位、将设备位置交给地图 SDK 或写入日志。KMP 只保存自动选站开关，公交接口仍只接收线路、方向和站序。
- 在真机验证首次授权、拒绝、仅大致位置、定位关闭、定位中手动切站、切后台、重新进入和重启后偏好恢复。校外、误差过大、两个站点难以区分时应提示手动选站，不要猜测。

## 验收

1. 检查单车、多车、无车、部分线路失败、全网断开、恢复、维护与自定义线路；失效标记消失，线路仍可查。调试预设的 Content 是静态目录，不是真实车辆数据。
2. 选京江楼对比博学线和求是线，快速切到图书馆，确认旧预报不会串站；检查六食堂终点提示、五棵松重复站、明德线往返站以及“仅看车辆位置”。展开/收起博学线，搜索京江楼，拖动地图，等待两轮上报，确认不跳镜头、不丢选中。切走再回来应重新取数，不能短暂展示上一轮为实时。
3. 检查深浅色、大字体、读屏、减少动效与触控热区。Windows 运行 `.\gradlew.bat :feature:bus:testAndroidHostTest :androidApp:assembleDebug`；iOS 在 macOS 或 CI 编译并真机核对车标与道路对齐。
