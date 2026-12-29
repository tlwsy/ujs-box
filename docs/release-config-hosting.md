# 0.5.0 静态配置与发布

## 静态站点

将 [remote-config.json](../config/remote-config.json) 和 [release-manifest.json](../config/release-manifest.json) 作为公共只读资源。两份示例均可独立部署。发布清单中的日期是示例值，正式发版后按实际发布时间替换，确认下载与校验和链接可用后再切换更新源。

1. 在 Cloudflare Pages 的构建步骤中执行 `mkdir -p public && cp config/remote-config.json config/release-manifest.json public/`，指定输出目录 `public`。只发布这两个文件，避免暴露其他构建资料。
2. 为站点绑定自有域名并启用 HTTPS。也可使用 Cloudflare Worker 的静态资源绑定，将这两个路径直接映射到随 Worker 部署的文件，仅开放 GET、HEAD。不要将请求中继到校内、支付或登录服务。
3. 返回 `Content-Type: application/json; charset=utf-8`，设置短期缓存，例如 `Cache-Control: public, max-age=300`，支持 ETag 与 If-None-Match。匹配时返回 304。关闭登录挑战、跨域重定向、Cookie 写入和带凭据的访问日志。不要以 HTML 错误页替代 JSON。
4. 验证两个最终地址均直接返回 200，可用 `curl -i https://config.example.org/remote-config.json` 检查响应，再带原 ETag 发送条件请求。不要在地址里嵌入密码、账号、查询串、访问令牌或片段。

## 注入端点

GitHub 仓库的 Settings → Secrets and variables → Actions → Variables 中设置以下公开变量。CI 和发布工作流会将其传入 Gradle 与 Xcode。它们可以从安装包中读取，不适合放置秘密。

| 变量 | 示例 | 原生读取位置 |
| --- | --- | --- |
| REMOTE_CONFIG_URL | `https://config.example.org/remote-config.json` | BuildConfig.REMOTE_CONFIG_URL / Info.plist UJSBoxRemoteConfigURL |
| UPDATE_FEED_URL | `https://config.example.org/release-manifest.json` | BuildConfig.UPDATE_FEED_URL / Info.plist UJSBoxUpdateFeedURL |
| UJSBOX_VERSION_CODE | `1` | Android versionCode 和 iOS CURRENT_PROJECT_VERSION，后续发布递增 |

Android 也可从用户级 Gradle 属性或同名环境变量读取，属性优先。使用 `-PUJSBOX_VERSION_NAME=0.5.0 -PUJSBOX_VERSION_CODE=1` 可覆盖默认值。iOS 通过 Xcode Build Settings 的同名字段注入静态地址。共享层接线见[原生契约](release-v0.5-contracts.md)。

## 校验与回退

- 开关配置按自定义主地址、`https://raw.githubusercontent.com/tlwsy/ujs-box/master/config/remote-config.json` 顺序请求。仅向原来源发送 ETag。网络失败切换到下一地址，304、所有来源均失败或返回无效 JSON 时保留上一份有效配置。冷启动无可用缓存时使用全启用的内置默认值。
- `modules` 中每个 key 必须是唯一的现有模块名。省略模块等同启用。维护时将 `active` 设为 false，并填写 `title`、`message` 与可选 HTTPS `originalServiceUrl`。配置只承载公开开关和公告，不能改变认证、支付或结算服务器。发布前用模拟配置验证维护页和恢复，保留上一份文件以供回滚。
- 更新源依次为自定义主地址、`https://raw.githubusercontent.com/tlwsy/ujs-box/master/config/release-manifest.json` 和 `https://api.github.com/repos/tlwsy/ujs-box/releases/latest`。主地址留空时从 GitHub Raw 开始。静态源网络、解析或链接校验失败时继续回退。成功的静态源会终止查询，发版时务必同步更新仓库中的清单。
- 清单包含字符串 `latestVersion`、`publishedAt`、`releaseNotes`、`githubReleaseUrl`。使用三段 SemVer，允许前缀 v、预发布与构建标识。填写正整数 `versionCode`。镜像页、APK、IPA、SHA256SUMS 和最低推荐版本可为空，所有非空链接都必须使用 HTTPS。更新只作提示，不自动执行安装。
- 公共配置和更新复用独立的 REMOTE_CONFIG 客户端，禁用 Cookie 与自动重定向。自定义域名或 GitHub 可见正常网络请求元信息，客户端不会附加校园或业务凭据。

## 构建与发布

- 手动运行 Release 工作流默认 `dry_run=true`，生成未签名 APK、未签名 IPA、发布说明与校验和，跳过对外发布。可指定 `tag_name`。正式运行必须选择与已有标签相同的提交。若标签不存在，将在当前提交创建。推送 `v0.5.0` 等版本标签直接进入正式流程。
- GitHub Actions Secrets 需要 `ANDROID_RELEASE_KEYSTORE_BASE64`、`ANDROID_RELEASE_STORE_PASSWORD`、`ANDROID_RELEASE_KEY_ALIAS`、`ANDROID_RELEASE_KEY_PASSWORD`。仅 Android 签名步骤解码到临时文件，校验 APK 签名并删除临时文件。Windows 本地使用文件路径变量 `ANDROID_RELEASE_KEYSTORE_PATH` 及后三项设置，全部留空时可构建未签名 Release 用于 R8 核验。不要提交密钥或在日志中输出其值。
- 发布时从 CHANGELOG.md 的对应二级标题提取说明，例如 `## [0.5.0] - 2026-12-28`。无匹配时使用版本标题。GitHub Release 上传 `UJSBox-v0.5.0-android-release.apk`、`UJSBox-v0.5.0-ios-release-unsigned.ipa`、`SHA256SUMS.txt`。可在下载目录使用 `sha256sum --check SHA256SUMS.txt` 核对文件。未签名 IPA 需要另行签名。
- 可选 Gitee 镜像需预建仓库，设置有推送和管理发布权限的 `GITEE_TOKEN` Secret，以及 `GITEE_REPO` 变量或 Secret（格式 `owner/repo`）。未同时配置时跳过。工作流以非强制方式同步标签，复用 GitHub 的同一组构建产物，更新同名附件。已有不同提交的同名标签会导致镜像失败，需人工核实。
- 补同步已发布的版本时，从包含新版工作流的分支手动运行 Release，填写 `tag_name=v0.5.0`，勾选 `mirror_only` 并取消勾选 `dry_run`。此模式要求已配置 Gitee 镜像且 GitHub 标签和公开发布均存在。工作流直接下载发布说明与三个附件，核对两个安装包的 SHA-256 后同步至 Gitee，跳过构建和 GitHub 发布，保留原标签指向。
