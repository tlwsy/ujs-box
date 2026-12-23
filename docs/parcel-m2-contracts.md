# 驿站取件 M2 已实现的隐私与生命周期契约

本次增量沿用 [M1 共享层接口](parcel-m1-contracts.md)。身份码和官方包裹列表仍由隔离的官方 H5 展示。共享层不读取网页 Cookie，不接收身份码值，不写入运单数据，也没有原生同步客户端。后续原生接入需要服务方为本应用提供正式授权的 SDK 或 API。

## 前后台事件

包名为 `com.ujsbox.feature.parcel`，iOS 聚合框架为 `UJSBoxShared`。新增事件位于 `ParcelUiEvent` 内。

```kotlin
data class SetIdentityForegroundActive(val active: Boolean) : ParcelUiEvent

viewModel.onEvent(ParcelUiEvent.SetIdentityForegroundActive(active = false))
```

Swift 侧预期调用形式如下，待 macOS 构建验证导出名称。

```swift
model.onEvent(event: ParcelUiEventSetIdentityForegroundActive(active: false))
```

- 身份码页面失去前台、切换到其他页面或销毁前发送 `false`，并由壳工程停止网页探测、恢复亮度、废弃旧导航回调。共享层立即重置身份码网页阶段和提示，清除 `scanCodeVisible`，忽略非活动期间的身份码阶段和可见性上报。
- 回到身份码页前台发送 `true`，随后由当前网页重新报告 `READY` 和可见性。单独恢复前台不会恢复之前的扫码状态。旧壳未派发该事件时继续由 M1 的平台生命周期控制。
- 本事件只管理身份码页。官方包裹页的前后台控制仍由对应网页宿主负责。共享层不会启动后台网页轮询。

## 退出、维护与数据隔离

收到 `RequestLogoutOfficialSession` 后，立即重置两页网页阶段、消息及扫码可见性。原生端仍按 M1 契约清理专属网页存储，只发送 `CompleteLogoutOfficialSession(token, success, message)`，消息限固定本地文案。共享层仅接受本实例正在等待的令牌一次。

若清理期间切换至维护态，仍接受该次清理结果，保持维护页面和空首页摘要。维护结束时，尚未完成的请求继续使用原令牌，失败提示恢复显示。成功只清除本地布尔提示 `official_session_hint.v1`，保留 `parcels.v1`。本地提示位不能用于判断登录授权。

含用户输入、记录标识和消息的事件、分组及页面状态提供脱敏字符串表示。禁止另外打印字段、短信、网页数据或序列化内容。
