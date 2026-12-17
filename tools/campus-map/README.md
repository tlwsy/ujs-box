# 江苏大学校本部 · 校园地图与编辑器

## 直接使用

- 已构建的离线版在 `build/campus/campus-editor.html`。双击即可在桌面浏览器中使用；不需要 Key、联网、地图 SDK 或本地服务。`build/` 不纳入 Git，换机或清理构建后，从仓库根目录运行 `python tools/campus-map/bundle.py` 重新生成（Python 3.10+，仅标准库）。裸 `index.html` 是源模板，直接打开时需自行导入 `campus.geojson`。
- 搜索名称、楼号或 ID；点击左侧类别看列表，勾选框控制显隐。滚轮或双指缩放，拖动平移，方向键、`+`、`-` 也可操作。手机通过“图层”收起或展开编辑面板。
- “标地点”创建设施或校门；“画道路”画主路、支路、步道，可标记封闭；“画建筑”可改为宿舍、食堂、绿地、水面或运动场。按 Enter 或点“完成”收笔，Esc 取消。点要素后拖动顶点，拖动空心中点加点；也可直接修改经纬度，内院与外轮廓分别编辑。校界不可误删。保存要素后，可撤销/重做。**约位**仅表示大致方位，请在实地确认后再取消勾选。
- 草稿仅保存在当前浏览器，刷新页面时优先恢复它。换电脑、移动文件或恢复默认地图前请先导出备份。浏览器禁用存储时仍可导出。PNG 是当前显示图层和参考线路的全校图，不含选择框；GeoJSON 是完整可编辑底图，不会丢失隐藏图层。
- 校车线是独立的只读参考图层，路线修改用 [线路编辑器](../bus-route-editor/README.md)。封闭标记只影响显示，不能改变实际运营路线。App 的开发者模式导入框只接受**校车目录**，不接受底图。

## 将修改发布到 Android

1. 导出 `campus.geojson`，复核差异，备份后替换 `androidApp/src/main/assets/campus.geojson`。如新增道路影响校车走向，先核实真实站序、同步修改线路数据；不要自动改走机动车最短路。
2. 在仓库根目录运行下列命令。Node 校验只使用标准库，验证环、越界、重复 ID、关键地标以及校车每一段是否仍贴着道路；底图确实发生变化时要同时核对线路及断言。

```powershell
node tools/campus-map/check.test.js
python tools/campus-map/bundle.py
.\gradlew.bat verifyModuleBoundaries :feature:bus:testAndroidHostTest :shared-umbrella:testAndroidHostTest :androidApp:assembleDebug
```

3. 在手机上检查概览、放大、夜间、各线路和站点。安装新 APK 后才会更新内置校园数据；本阶段**没有远程发布服务**，没有运行时上传。Android 使用本地校园矢量数据和主题令牌。地名、站点与车辆标记由原生画布按地图投影绘制，使用系统字体。OpenFreeMap 仅提供校外参考层，SDK 缓存复核不会覆盖本地校园数据。无网络时校外环境和实时车辆可能不可用。iOS 仍用 MapKit，不加载该 Android 底图。

## 数据范围与证据

- `campus.geojson`：2026-12-12 09:39:06 UTC 的 OpenStreetMap 快照。路网及衍生数据库 © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright)，[ODbL 1.0](https://opendatacommons.org/licenses/odbl/1-0/)。再分发请保留署名、开放许可和可获得的数据库。`n/w/r` 前缀是 OSM 节点/道路或区域/关系 ID；`ujs-` 是本地标注，`edit-` 是用户绘制。学校图片、校对截图均未打包，不请求高德服务。
- 校对资料：[学校海外教育学院 2026 年报到指南，第 30–31 页](https://oec.ujs.edu.cn/2026baodaoxuzhi.pdf#page=19)、[已发布的 2027 年报到指南，第 29–30 页](https://oec.ujs.edu.cn/pdf/2027baodaozhinan.pdf#page=17)。仅用名称和相对方位，不将透视导览图视为测绘图，不据此虚构楼栋轮廓。校界采用 OSM way 286014325；保留东南侧水系和连接校园的部分边缘道路。部分宿舍按楼群归类，未核实的单栋不填楼号；建筑要素数不是独立楼栋普查数。
- [后勤处站序](https://hqc.ujs.edu.cn/HOMEPAGE/fwzn/clfw.htm)：明德线往返均经 G 区，B 区也称新 1 区。[基建处](https://jjc.ujs.edu.cn/) 公布的在建项目不直接当作已交付建筑。B 区宿舍片区标记不表示在建 B 组团已开放。西侧科技园保留原 OSM 建筑，耒耜大楼单独绘制在玉带路和泓江西路交会处西侧。未标出的楼宇、商户和道路仍可能存在。校门、服务点位置不代表出入口、开放时段或无障碍通行承诺。此图不是官方测绘成果。

## 本地校对版本 20261212-r3

以用户导出的底图为基础，保留已确认标注、海外教育学院位置和菜鸟驿站调整。机械工程学院（含内院）、材料学院、耒耜大楼按用户标注和截图所示的相对方位补画，用户确认后已移除约位标记，轮廓并非实测。医学院站、流体中心站在独立校车目录中校正至现有线路中心线，未改变线路走向。若浏览器提示旧草稿，选择“取消”查看新版；如有未导出编辑，先备份再保存新版。

## 维护者更新开放底图

仅维护时用 Overpass 拉取公开资料，App 和编辑器均不直连 Overpass。用以下查询的 `out geom` JSON（不是 GeoJSON）。脚本从当前 Android 资产继承 `ujs-` 和 `edit-` 标注，重建 OSM 要素，只生成候选文件。再按 ID 审查 OSM 改动，尤其留意人工改过的 OSM 轮廓和新出现的同名建筑。发布校对版时递增顶层 `revision`，不要篡改上游 `snapshot` 时间。

```text
[out:json][timeout:65][bbox:32.1945,119.5005,32.2112,119.5218];
(way[building];way[highway];way[landuse];way[natural];way[water];way[leisure];way[amenity];way[place];node[name];relation[amenity=university];relation[building];relation[natural=water];);
out geom;
```

```powershell
python tools/campus-map/extract.py build/campus/osm.json build/campus/candidate.geojson
node tools/campus-map/check.test.js "$PWD/build/campus/candidate.geojson"
```

数据契约：`FeatureCollection`，`schema:1`，`snapshot` 为原始数据 UTC 时间。坐标为 WGS84 `[经度,纬度]`，不接受 GCJ-02。每个要素有唯一字符串 `id`，属性 `name`、`kind`、`rank`（1 概览、2 街区、3 近景），可选 `approximate:true`、`sourceName`、道路 `status:"closed"`。支持 `Point`、`LineString`、含内环的 `Polygon`。不附带个人定位、身份或实时上报记录。
