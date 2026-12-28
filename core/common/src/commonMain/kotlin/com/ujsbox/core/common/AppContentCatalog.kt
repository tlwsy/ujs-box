package com.ujsbox.core.common

data class AppAboutInfo(
    val name: String, val subtitle: String, val developer: String,
    val repositoryUrl: String, val issuesUrl: String, val acknowledgements: List<String>,
)
data class AppDocumentSection(val title: String, val paragraphs: List<String>)
data class AppDocument(val title: String, val sections: List<AppDocumentSection>)
data class AppLibraryNotice(val name: String, val license: String, val vendor: String, val url: String)

/** Human-readable content is bundled. Opening an external reference is always optional. */
object AppContentCatalog {
    private const val REPO = "https://github.com/tlwsy/ujs-box"
    val about = AppAboutInfo("UJS Box", "江苏大学学生的非官方开源校园助手", "@tlwsy", REPO, "$REPO/issues",
        listOf("感谢开源社区提供基础工具与组件。", "感谢每一位提交代码、文档与问题反馈的贡献者。", "感谢江苏大学参与内测的同学。"))

    private fun section(title: String, vararg paragraphs: String) = AppDocumentSection(title, paragraphs.toList())

    val privacyPolicy = AppDocument("隐私政策", listOf(
        section("登录与本地数据",
            "仅在你选择登录、恢复已授权的会话或使用相应服务时处理学号、登录信息、Cookie 和服务令牌。设备直接与学校或对应服务商通信。",
            "课表、成绩、志愿记录、包裹、校园卡、电量和公交等数据按功能缓存在本机，用于离线查看、提醒或减少重复请求。请妥善保护设备和锁屏通知。",
            "Android 使用 DataStore、Google Tink 与 Android Keystore，iOS 使用 Keychain。凭据按模块命名空间隔离，校内统一认证由校内鉴权模块托管。"),
        section("权限与诊断",
            "扫码、蓝牙弱网控水、附近站点定位、日历和通知仅在相关功能需要时申请权限。关闭权限可能影响对应功能。",
            "崩溃记录在本地脱敏，不自动上传。分享诊断内容前请检查文本与附件。"),
        section("学校和第三方服务",
            "江苏大学统一身份认证（CAS）、WebVPN、教务系统（JWXT）、网上办事大厅（eHall）、校园邮箱、志愿服务、校园卡与宿舍电费系统分别处理对应业务。",
            "趣智饮水与后勤洗浴、胖乖洗衣、淘宝与菜鸟包裹、校园公交及图书馆服务由各自平台提供。支付可能唤起支付宝或微信，交易信息由支付平台处理。",
            "选用相应服务时，服务商可能获知设备网络地址、请求时间及完成业务所需的数据。请同时阅读其隐私说明。"),
        section("公共服务与反馈",
            "不向开发者服务器、统计服务或崩溃平台上传学号、认证密码、Cookie 或业务令牌。可选静态配置、更新源、GitHub Raw 与 GitHub Releases 的公共请求不携带账号凭据。",
            "可选 Cloudflare 匿名反馈中继只用于你选择提交的反馈、附件、回复与可选推送通知，不接收校园或第三方登录凭据。请勿在反馈中填写密码、学号、令牌或附带付款码。"),
        section("退出与删除",
            "你可以分别退出账号或清除全部本机数据。清除前须先确认用水订单结算完成。本机删除不会注销学校或服务商账户，也不会删除已提交的反馈。"),
    ))

    val termsOfService = AppDocument("用户协议与免责声明", listOf(
        section("服务性质", "UJS Box 是学生维护的非官方开源客户端，与江苏大学及各第三方服务商无隶属、代理或背书关系。仅使用本人有权访问的账号并遵守服务方规则。"),
        section("核对重要信息", "成绩、课表、考试安排、余额、电费与电量、包裹状态及用水、洗浴和洗衣账单以官方系统为准。缓存与提醒可能延迟，重要事项请到官方渠道核实。"),
        section("账号安全", "请保护设备、密码、验证码与付款码。学校可能限制同一账号的并发会话，在其他设备登录可能使本机登录失效。共用设备请及时退出。"),
        section("停水与支付", "可使用应用停水按钮或机身停止键。离开前确认设备已经停水，等待官方结算。断网、蓝牙断连或缺少回执时请保留账号和订单，恢复网络后核对。",
            "支付返回、预扣或暂时零费用均不能证明结算完成。不要重复下单或付款。金额异常或设备未停止时，请立即联系服务方并保留订单凭证。"),
        section("服务可用性", "学校或服务商的接口、维护安排可能变化。本项目按现状提供，无法保证持续可用。遇到故障请使用官方渠道。"),
    ))

    const val licenseUrl = "$REPO/blob/master/LICENSE"
    const val exceptionsUrl = "$REPO/blob/master/LICENSE-EXCEPTIONS.md"
    val openSourceLicenses = AppDocument("开源许可与第三方组件", listOf(
        section("GNU GPL 第 3 版", "UJS Box 适用 GPL-3.0-only。版权归 @tlwsy 及相关贡献者所有。下列两项附加许可依据 GPL 第 7 条授予。", licenseUrl, exceptionsUrl),
        section("Alipay SDK Linking Exception", "允许与指定的官方支付宝移动 SDK 链接并分发应用。对应源码可排除该专有 SDK 二进制组件的源码。仍须遵守 SDK 条款并提供其余受保护作品的对应源码。"),
        section("Apple App Store Distribution Exception", "允许通过 Apple App Store 和 TestFlight 按平台签名、使用和数字版权管理规则分发目标代码。仅适用于这两个渠道，仍须向接收者显著、免费提供适用的完整对应源码。"),
        section("第三方组件", "以下为直接使用的运行库及其原许可。测试工具、构建插件和仅用于版本对齐的 BOM 不随应用分发。"),
    ))

    private fun apache(name: String, vendor: String, url: String) = AppLibraryNotice(name, "Apache-2.0", vendor, url)
    private fun jetpack(name: String, project: String) =
        apache(name, "Android Open Source Project", "https://developer.android.com/jetpack/androidx/releases/$project")
    private fun alipay(name: String) =
        AppLibraryNotice(name, "Ant Group Proprietary License", "蚂蚁集团", "https://opendocs.alipay.com/")

    val libraries = listOf(
        apache("Kotlin stdlib", "JetBrains", "https://github.com/JetBrains/kotlin"),
        apache("kotlinx-coroutines-core", "JetBrains", "https://github.com/Kotlin/kotlinx.coroutines"),
        apache("kotlinx-serialization-json", "JetBrains", "https://github.com/Kotlin/kotlinx.serialization"),
        apache("kotlinx-datetime", "JetBrains", "https://github.com/Kotlin/kotlinx-datetime"),
        apache("Ktor (ktor-http, ktor-client-core, ktor-client-content-negotiation, " +
            "ktor-serialization-kotlinx-json, ktor-client-okhttp, ktor-client-darwin)",
            "JetBrains", "https://github.com/ktorio/ktor"),
        apache("SQLDelight (coroutines-extensions, android-driver, native-driver)", "Cash App", "https://github.com/cashapp/sqldelight"),
        apache("Kable (kable-core)", "Juul Labs / Travis Wyatt", "https://github.com/JuulLabs/kable"),
        apache("SKIE runtime", "Touchlab", "https://github.com/touchlab/SKIE"),
        jetpack("Compose UI", "compose-ui"),
        jetpack("Compose Material 3 (material3)", "compose-material3"),
        jetpack("Glance (glance-appwidget, glance-material3)", "glance"),
        jetpack("Activity (activity-compose)", "activity"),
        jetpack("Lifecycle (lifecycle-viewmodel, lifecycle-runtime-compose)", "lifecycle"),
        jetpack("WebKit (webkit)", "webkit"),
        jetpack("DataStore (datastore)", "datastore"),
        jetpack("CameraX (camera-core, camera-camera2, camera-lifecycle, camera-view)", "camera"),
        apache("Tink (tink-android)", "Google", "https://github.com/tink-crypto/tink-java"),
        apache("OkHttp", "Square", "https://github.com/square/okhttp"),
        apache("ZXing Core", "ZXing Authors", "https://github.com/zxing/zxing"),
        AppLibraryNotice("MapLibre Native (android-sdk-opengl)", "BSD-2-Clause", "MapLibre", "https://github.com/maplibre/maplibre-native"),
        alipay("alipaysdk-android"),
        alipay("AlipaySDK-iOS"),
    )
}
