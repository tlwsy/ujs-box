# UJS Box — Xcode 26 Icon Composer 分层源素材

本目录存放面向 **Apple Icon Composer（Xcode 26）** 的 3 层无阴影纯矢量 SVG（统一 `1024×1024` 画板，直接拖入即可像素对齐，无需手动挪动坐标）：

1. `01-outer-u.svg` — 外层蓝青 U 弧（底层前景）
2. `02-inner-u.svg` — 内层碧青 U 弧（中层前景）
3. `03-center-pill.svg` — 中心浅青胶囊（顶层前景）

## 在 macOS 上打包为 `AppIcon.icon` 的步骤

1. 打开 **Xcode 26 → Xcode → Open Developer Tool → Icon Composer**，新建图标并按 `01 → 02 → 03` 顺序拖入 3 个 SVG 分组叠放。
2. 背景渐变色参考（与现行正式图标一致）：
   - **Default（浅色）**：`#FFFFFF` → `#F4FAFD` → `#E4F2F8`（左上到右下）
   - **Dark（深色）**：`#0D1C2A` → `#142C3D`（或留用系统默认深色背景并提亮前景层）
3. 在 Icon Composer 中按需开启 Liquid Glass 折射、镜面高光与柔和投影，实时预览 Default / Dark / Clear / Tinted 四态后保存至 `iosApp/UJSBox/Resources/AppIcon.icon`。
4. 更新 `iosApp/project.yml`（关键：对 `.icon` 包声明 `type: file`，并从父目录扫描中排除）：
   ```yaml
   sources:
     - path: UJSBox
       excludes:
         - Info.plist
         - UJSBox.entitlements
         - Resources/AppIcon.icon
     - path: UJSBox/Resources/AppIcon.icon
       type: file
   ```
5. 保持 `ASSETCATALOG_COMPILER_APPICON_NAME: AppIcon` 不变，移除旧的 `iosApp/UJSBox/Resources/Assets.xcassets/AppIcon.appiconset`，运行 `cd iosApp && xcodegen generate` 即可。
