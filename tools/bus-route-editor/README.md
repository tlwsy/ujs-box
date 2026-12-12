# 校车线路与地图更新

**底图和校车走向是两组数据。** Android 的 MapLibre 在校园内使用 [校园底图](../campus-map/README.md)，校外参考层读取 OpenFreeMap 在线 TileJSON，不固定某期瓦片。联网创建地图时，距上次成功标记缓存过期满 24 小时再调用 `invalidateAmbientCache`，由 SDK 复核用到的资源，不清空缓存、不跟随车辆轮询刷新。服务商尚未发布的改动不会出现。iOS 的底图仍由 MapKit 管理。

内置校车线使用 **2026-12-12 09:39:06 UTC** 的 OpenStreetMap 道路中心线快照（WGS84）。路网数据 © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright)，按 [ODbL 1.0](https://opendatacommons.org/licenses/odbl/1-0/) 提供。路径根据原有标注、道路连接关系和公交站序推定，并非运营方实测轨迹。五棵松按环岛折返，明德线按[后勤处公布的站序](https://hqc.ujs.edu.cn/HOMEPAGE/fwzn/clfw.htm)往返均经 G 区。实时接口站序与公示不同，查询编号不可直接由显示目录推导。若有实地绕行或临时调整，须另行核对。

## 维护内置走向

在仓库根目录运行（PowerShell，Python 3.10+，仅标准库）。仅维护时查询公开路网，App 不访问 Overpass，也不上传任何定位或线路数据。

```powershell
New-Item -ItemType Directory -Force build/bus-geometry | Out-Null
curl.exe -fsSL -G -A 'UJSBox/campus-route-maintenance' 'https://overpass-api.de/api/interpreter' --data-urlencode 'data=[out:json][timeout:30];way[highway](32.1968,119.502,32.2092,119.514);out geom;' -o build/bus-geometry/roads.json
if ($LASTEXITCODE -ne 0) { throw '路网下载失败' }
python tools/bus-route-editor/sync_roads.py build/bus-geometry/roads.json
if ($LASTEXITCODE -ne 0) { throw '请核对道路与路口' }
.\gradlew.bat :feature:bus:testAndroidHostTest :androidApp:assembleDebug
```

- `sync_roads.py` 的 `trace` 使用人工核对的 OSM way 及路口 node ID，不用两站间汽车最短路代替校车路线。若道路被拆分、方向改变或不再相连，检查原始数据后更新 `trace`，不要直线补缺。
- 脚本更新 `CampusRoads.kt`、`index.html` 默认折线及 `ujs-campus-bus-catalog-smoothed.json`（沿用旧文件名，不再平滑转角）。核对快照时间、站序和 diff；站点和运营信息不是从 OSM 推导的。浏览器已有编辑稿优先，先导出备份再恢复默认值。
- 两端通过 `Content.mapGeometry` 绘制去重后的道路和站点，通过 `mapLines` 绘制原始车位。原始 `routePath` 仍保留行驶次序和折返。只有内置站台且偏差不超过 12 米才对齐到道路；自动选站仍用原坐标。自定义目录无有效折线时只画站点。
- 内置线路随应用发布。需要提前试用时，可在开发者模式下导入生成的 JSON。已有自定义目录不会被自动覆盖，恢复内置前请先备份。iOS 修改还需在 macOS 或 CI 上编译验证。
