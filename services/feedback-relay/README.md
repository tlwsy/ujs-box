# UJSBox 意见反馈中继

Cloudflare Workers 接收应用内匿名反馈并通过 GitHub App 写入公开 Issues。D1 必选，R2 可选。完整协议及原生端接入见 [共享契约](../../docs/feedback-contracts.md)。

## 1. 本地验证

使用 Node.js 24 和 npm，在本目录执行以下命令。测试通过 Workers Vitest 运行本地 D1、R2 和临时生成的 RSA 密钥，GitHub HTTP 调用由测试替身接管，无需云端账号。

```powershell
npm ci
npm test
npx tsc --noEmit
Copy-Item wrangler.toml.example wrangler.toml
```

配置文件不含密钥。`wrangler.toml`、`.dev.vars`、`.env*` 和私钥文件已忽略。只需 D1 即可部署，不启用 R2 时无需开通 R2 计费。D1 图片限制 300 KiB，R2 限制 2 MiB。两者共用相同图片路由，可在保留 D1 数据的前提下增加 R2。已有 R2 图片仍需要原存储桶。

## 2. 配置 GitHub App

1. 选择目标仓库，启用 Issues，创建 `feedback`、`bug`、`enhancement`、`other`、`spam`、`invalid` 标签。建议先用独立测试仓库联调。
2. 在 GitHub 开发者设置中新建 GitHub App，仓库权限只授予 Issues 的 Read and write 和默认的 Metadata 读取。订阅 Issue comments 和 Issues 事件。首次部署前可暂时停用 Webhook，部署后开启。
3. 安装到选定仓库，记录 App ID 和安装管理页中的 installation ID。生成私钥，离线保管 GitHub 下载的 PEM。运行时支持 RSA PKCS#1 和 PKCS#8，使用原生 WebCrypto 签名 RS256 JWT 并按仓库申请安装令牌。
4. 用系统密码管理器分别生成两个独立的高熵随机值，建议各 32 随机字节再转为十六进制。一个用作 GitHub Webhook Secret，另一个只用于签发图片链接。不要把任何密钥粘贴进命令行参数、移动端构建或测试文件。

## 3. 创建数据库与可选存储桶

```powershell
npx wrangler login
npx wrangler d1 create ujsbox-feedback
```

将输出的 database_id 写入本地 `wrangler.toml`，保留绑定名 DB。按需调整 Worker 名称。执行迁移。

```powershell
npx wrangler d1 migrations apply ujsbox-feedback --local
npx wrangler d1 migrations apply ujsbox-feedback --remote
```

可选执行 `npx wrangler r2 bucket create ujsbox-feedback-images`，取消配置末尾 R2 段的注释。保持存储桶私有，使用 ATTACHMENTS_BUCKET 绑定，禁止配置公开桶地址。

## 4. 配置密钥并部署

在本地 `wrangler.toml` 第一个表头之前配置自定义域名。将示例主机名替换为 Cloudflare 托管区域内的主机名，并取消 routes 行的注释。

```toml
workers_dev = true
# routes = [{ pattern = "feedback.example.com", custom_domain = true }]
```

生产迁移将 `ujsbox-feedback.487965.xyz` 与 `ujsbox-feedback.forupage.workers.dev` 绑定至同一个 Worker，保留原 D1、R2 和签名密钥。保持 `workers_dev = true`，让 v0.5.0、历史截图和旧 Webhook 继续可用。确认双域健康检查、测试反馈写入及回调成功后，再将移动端构建变量切到新 HTTPS 源。

在交互式提示中依次输入值。仓库 owner 和 name 分开输入，不能带路径。私钥可以使用保留换行的 PEM 文件经标准输入导入，路径需指向仓库外的文件。普通单行提示也支持将 PEM 换行表示为字面量 `\n`。

```powershell
npx wrangler secret put GITHUB_APP_ID
npx wrangler secret put GITHUB_INSTALLATION_ID
npx wrangler secret put GITHUB_REPO_OWNER
npx wrangler secret put GITHUB_REPO_NAME
npx wrangler secret put GITHUB_WEBHOOK_SECRET
npx wrangler secret put ATTACHMENT_SIGNING_SECRET
Get-Content -Raw -LiteralPath 'C:\replace-with-your-path\private-key.pem' | npx wrangler secret put GITHUB_APP_PRIVATE_KEY
npx wrangler deploy
```

在未创建 Worker 的环境，按 Wrangler 提示创建同名 Worker。将公网 HTTPS 源记为 `FEEDBACK_RELAY_URL`，不包含 `/v1`。访问 `GET /v1/health` 核对 ok 和 storageMode。此接口只报告绑定模式，仍需测试真实的 GitHub 写入和回调。

将 GitHub App 的 Webhook URL 设为 `<FEEDBACK_RELAY_URL>/v1/webhooks/github`，启用 HTTPS 证书验证和 Webhook，设置同一 GITHUB_WEBHOOK_SECRET。检查最近一次 ping 投递成功。使用同一固定域名对外发布，避免域名切换导致旧图片链接或客户端匿名身份失效。

## 5. 接入移动端和验收

- Android 在壳工程通过 Gradle 属性或 CI 环境变量设置 `FEEDBACK_RELAY_URL`，生成对应 BuildConfig 字段。iOS 在 xcconfig 或 CI Build Settings 中提供同名配置并通过 Info.plist 读取。两端把 HTTPS 源传入 PlatformDependencies 的 feedbackRelayEndpoint，生产环境关闭 allowDebugLocalHttp。空值仍允许草稿和待发送队列。
- 进入反馈页时由原生端提供系统版本、App 版本和设备型号，展示公开提示并提醒截图打码。原生端压缩图片并移除 EXIF。网络恢复时派发 NetworkRestored，按监控器状态安排系统后台任务，仅读取后台返回的 notification。推送注册接口只存 token，尚无 APNs 或 FCM 推送发送器。
- 用测试数据断网创建带图工单和追评，联网后确认每条只写入一次。让维护者回复、修改、删除回复和关闭、重新打开工单，确认应用刷新后状态同步。将工单标记为 invalid 或 spam，确认不再生成通知。清除本机数据前提示用户可能失去历史访问权，已公开的内容仍然存在。

## 运维边界

- 502 只返回安全错误码。`github_jwt_invalid` 提示检查 App ID 和 PEM，`github_token_4xx` 提示核对安装 ID、仓库授权与 App 权限，`github_issue_4xx`、`github_comment_4xx` 提示核对仓库、Issues 开关、写权限与请求校验。后缀为实际 HTTP 状态码。禁止记录上游响应正文、请求头及私钥。
- 签名或换取安装令牌失败（含 `github_token_error`）时尚未发出写请求，可释放本次预约。写请求的 408、429、5xx 或响应异常返回 `github_upstream_error`，保留预约并走标记找回。未知异常使用 `github_unavailable`。

- 每小时按匿名身份和 IP 分别计数。新建 5 次、追评 20 次、上传 15 次、读取 120 次、登记推送 20 次。超额返回 429 和 Retry-After。IP 只作为散列桶键。公共图片地址由签名能力令牌保护，另可在边缘按需限制下载流量。避免开启记录请求头、请求体或完整 URL 查询参数的日志。
- 图片 URL 出现在公开 Issue，缓存有效期一年。不要上传敏感图片。轮换签名密钥前需规划旧链接迁移，已有 URL 的令牌摘要保存在 D1。定期审查未关联的图片、废弃推送令牌和限流记录的保留周期。删除 R2 数据前核查 D1 引用。
- GitHub 写入前以 D1 唯一键预约。若上游响应丢失，重试在最近更新的 Issues 或评论中按机器人唯一尾标找回，最多查五页。明确拒绝会释放预约。结果未知且查不到标记时返回 409，保留预约以免重复发帖。维护人员应核对 GitHub 记录与 deliveries 表，仅在确认写入未发生后释放相应预约。勿批量清表。
- Webhook 只接受绑定仓库的有效签名。只同步 OWNER、MEMBER、COLLABORATOR 的维护回复，忽略机器人。Webhook 投递失败时可从 GitHub 重投。需要同时保留 D1 和可选 R2 数据。D1 迁移和 Worker 上线前先在独立测试环境验证。
