# 驿站取件 M2 纯原生展示、自动提取与隔离授权契约

本次交付承接 [Issue #11](https://github.com/tlwsy/ujs-box/issues/11) M2 与模拟器实测反馈：

## 1. 产品形态与边界

- **仅保留淘宝身份码**：移除菜鸟身份码来源切换，聚焦单一淘宝身份码。
- **纯原生展示**：身份码页仅在原生 UI 渲染高清 Code128 条形码 + QR 二维码、等宽倒计时进度条（60s 周期、≤ 10s 静默换码、过期零展示）与 90° 横屏全屏扫码弹窗；隔离官方 WebView 仅作为未登录或触发安全验证时的临时弹窗，授权完成后自动关闭并返回原生页面。
- **取件码自动提取原生展示**：移除取件码页内嵌网页卡片；登录成功或手动点击同步后，自动提取官方待取包裹（含入库菜鸟驿站的京东等非淘系包裹）并直接合并进原生驿站分组列表。

## 2. 双层提取引擎（KMP MTOP + 静默同源兜底）

1. **主通道（KMP `DefaultParcelMtopClient`）**：
   - 使用独立 `NetworkNamespace.PARCEL` 与 `SecureCookiesStorage(StorageNamespace.PARCEL)`。
   - 对齐官方 `lib-mtop/2.7.3`：`jsv=2.7.3`、`appKey=12574478`、`Origin`/`Referer`、`miniappSrc=ST`、`asac=2A24C032ASAUX2BUE25HHF`、`productType=XY`，请求体携带 `stationType="XY"`，支持 `_m_h5_tk` 空令牌/过期令牌自动单次重试。
   - 会话判定通过 `ParcelWebPolicy.hasAuthenticatedTaobaoCookie` 识别真实登录态 Cookie（`unb`/`sgcookie`/`csg`/`_nk_`/`tracknick`/`lgc`/`uc1`/`uc3` 等），避免未登录访客 `cookie2` 误判。
2. **静默兜底通道（`ParcelSilentExtractorEffect` / `ParcelSilentWebExtractor`）**：
   - 当直连 HTTP MTOP 遇到 WAF/风控或网络瞬时异常时，由共享层递增 `silentIdentityExtractionToken` / `silentParcelsExtractionToken`，双端在隔离 WebView 会话内无界面静默调用同源 `lib-mtop`，并将原始 MTOP JSON 交回共享层 `DefaultParcelMtopClient.parseRawIdentityJson` / `parseRawParcelsJson` 统一解析，用户全程停留在原生页面。
   - 仅当确实需要人工登录或滑块验证时，引导弹出隔离授权弹窗，并在检测到认证 Cookie 后立即自动关闭。

## 3. 安全与隐私红线

- `:feature:parcel` 零依赖 `:school-auth` 及其他 `:feature:*` 模块。
- Android 隔离 `ujsbox_parcel` Multi-Profile WebView，iOS 隔离 `WKWebsiteDataStore(forIdentifier:)`；绝不读写默认 Cookie 容器。
- 所有敏感字段（Cookie、身份码值、取件码、运单号）零日志、零上传、全模型 `toString()` 脱敏。
- Android `FLAG_SECURE` 仅在 Release 包且真正展示动态身份码时生效（Debug 包放行投屏便于调试，Android 13+ 同步开启 `setRecentsScreenshotEnabled(false)`）。
