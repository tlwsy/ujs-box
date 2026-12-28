package com.ujsbox.feature.portal

import androidx.lifecycle.ViewModel
import com.ujsbox.core.storage.NamespacedCacheStore
import com.ujsbox.core.storage.StorageNamespace
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class CampusServiceId { MAIL, VOLUNTEER, WATER, LAUNDRY, BUS, JWXT, EHALL, JWC, LIB, CAS, STUDY, PARCEL, CARD, BATH }
enum class CampusActionTarget {
    SCAN,
    CARD_PAYMENT_CODE,
    CARD_ELECTRICITY,
    CARD_BILLS,
    PARCEL_IDENTITY_CODE,
    PARCEL_PICKUP_CODES,
    ACADEMIC_TIMETABLE,
    ACADEMIC_GRADES,
    ACADEMIC_EXAMS,
    WATER_CONTROL,
    BATH_CODE,
    LAUNDRY_REMINDER,
    STUDY_CLASSROOM,
    BUS_MAP,
    MAIL_INBOX,
    VOLUNTEER_HOURS,
    ACCOUNT_CENTER,
    SETTINGS,
}
data class CampusQuickAction(
    val id: String,
    val title: String,
    val subtitle: String,
    val target: CampusActionTarget,
)
data class CampusService(val id: CampusServiceId, val title: String, val subtitle: String, val web: Boolean = false) {
    val key get() = id.name.lowercase()
}
data class CampusServiceGroup(val title: String, val services: List<CampusService>)
data class CampusHubState(
    val query: String,
    val groups: List<CampusServiceGroup>,
    val shortcuts: List<CampusService>,
    val cards: List<DashboardCard>,
    val preferenceError: Boolean = false,
    val quickActions: List<CampusQuickAction> = emptyList(),
) {
    val pinned: List<CampusService> get() = shortcuts
    val allServices: List<CampusService> get() = CampusServiceRegistry.allServices
}

object CampusServiceRegistry {
    private val groups = listOf(
        CampusServiceGroup("校务与沟通", listOf(
            CampusService(CampusServiceId.MAIL, "校园邮箱", "收件箱与安全读信"),
            CampusService(CampusServiceId.VOLUNTEER, "志愿服务", "时长汇总与明细统计"),
        ) + curated.map { CampusService(CampusServiceId.valueOf(it.serviceId.uppercase()), it.title, it.subtitle, true) }),
        CampusServiceGroup("宿舍与生活", listOf(
            CampusService(CampusServiceId.CARD, "校园卡", "付款码、余额账单与宿舍电费"),
            CampusService(CampusServiceId.WATER, "趣智饮水", "控水与订单核对"),
            CampusService(CampusServiceId.BATH, "洗浴热水", "洗浴与吹风使用码、余额账单"),
            CampusService(CampusServiceId.LAUNDRY, "胖乖洗衣", "洗衣状态与结束提醒"),
            CampusService(CampusServiceId.PARCEL, "驿站取件", "取件码与动态身份码"),
        )),
        CampusServiceGroup("出行与空间", listOf(
            CampusService(CampusServiceId.BUS, "实时公交", "地图追踪与到站预报"),
            CampusService(CampusServiceId.STUDY, "去哪自习", "空教室查询与自习空间"),
        )),
    )
    internal val allServices = groups.flatMap { it.services }
    private val services = allServices.associateBy { it.key }
    private val defaults = listOf("water", "bus", "mail", "volunteer").map(services::getValue)

    /** v1 only stored explicit pins. Preserve the shortcuts users actually saw. */
    internal fun restore(saved: String): CampusHubState {
        val shortcuts = (decodeServices(saved) + defaults).distinct()
        return state("", shortcuts, DashboardCardRegistry.restore(saved.substringAfter('|', ""), withDensity = false))
    }

    internal fun restoreV2(saved: String): CampusHubState {
        require('|' in saved) { "Invalid dashboard preferences" }
        return state("", decodeServices(saved), DashboardCardRegistry.restore(saved.substringAfter('|'), withDensity = true))
    }

    private fun decodeServices(saved: String) =
        saved.substringBefore('|').split(',').mapNotNull { find(it.trim()) }.distinct()

    private data class QuickActionSpec(
        val action: CampusQuickAction,
        val keywords: String,
    )

    private val quickActionSpecs = listOf(
        QuickActionSpec(
            CampusQuickAction("card_electricity", "宿舍电费与充值", "查询剩余电量并直达宿舍电费充值", CampusActionTarget.CARD_ELECTRICITY),
            "电费 电量 宿舍电费 充电费 买电 空调 电表 electricity card",
        ),
        QuickActionSpec(
            CampusQuickAction("card_payment_code", "校园卡付款码", "直接出示动态付款码", CampusActionTarget.CARD_PAYMENT_CODE),
            "付款码 刷卡 校园卡码 一卡通 二维码 消费 支付 亮码 paycode card",
        ),
        QuickActionSpec(
            CampusQuickAction("card_bills", "校园卡账单", "查看一卡通消费与充值流水", CampusActionTarget.CARD_BILLS),
            "账单 消费记录 流水 明细 余额 bills card",
        ),
        QuickActionSpec(
            CampusQuickAction("parcel_identity", "驿站动态身份码", "直接出示淘宝 / 菜鸟身份码取件", CampusActionTarget.PARCEL_IDENTITY_CODE),
            "身份码 菜鸟 淘宝 驿站码 刷码 亮码 取件 identity parcel",
        ),
        QuickActionSpec(
            CampusQuickAction("parcel_pickup", "驿站取件码", "查看待取快递与滞留预警", CampusActionTarget.PARCEL_PICKUP_CODES),
            "取件码 快递 包裹 驿站 运单 parcel pickup",
        ),
        QuickActionSpec(
            CampusQuickAction("scan", "统一扫一扫", "自动识别洗衣机、饮水机、单车与课表码", CampusActionTarget.SCAN),
            "扫一扫 扫码 二维码 扫 单车 美团 美团单车 共享单车 课表分享 scan qr",
        ),
        QuickActionSpec(
            CampusQuickAction("academic_grades", "成绩与 GPA", "查看本科成绩、绩点与出分提醒", CampusActionTarget.ACADEMIC_GRADES),
            "成绩 绩点 gpa 查分 出分 学分 挂科 评教 grades",
        ),
        QuickActionSpec(
            CampusQuickAction("academic_exams", "考试安排与倒计时", "查看考场、座位号与考试倒计时", CampusActionTarget.ACADEMIC_EXAMS),
            "考试 考场 座位 期末 倒计时 exams",
        ),
        QuickActionSpec(
            CampusQuickAction("academic_timetable", "课程表", "查看本周课表、错峰时间与课前提醒", CampusActionTarget.ACADEMIC_TIMETABLE),
            "课表 课程 上课 下节课 日程 错峰 timetable schedule",
        ),
        QuickActionSpec(
            CampusQuickAction("study_classroom", "去哪自习", "按教学楼与节次查空闲教室", CampusActionTarget.STUDY_CLASSROOM),
            "空教室 自习 教室 教学楼 图书馆 study classroom",
        ),
        QuickActionSpec(
            CampusQuickAction("water_control", "趣智饮水控水", "饮水开关与未结算订单核对", CampusActionTarget.WATER_CONTROL),
            "饮水 控水 喝水 热水 饮水机 趣智 订单核对 water",
        ),
        QuickActionSpec(
            CampusQuickAction("bath_code", "洗浴与吹风使用码", "查看洗浴码、吹风机使用码与余额", CampusActionTarget.BATH_CODE),
            "洗澡 洗浴 吹风机 吹风 热水 澡堂 bath",
        ),
        QuickActionSpec(
            CampusQuickAction("laundry_reminder", "胖乖洗衣", "查看设备状态与洗衣结束提醒", CampusActionTarget.LAUNDRY_REMINDER),
            "洗衣 洗衣机 烘干 洗鞋 胖乖 提醒 laundry",
        ),
        QuickActionSpec(
            CampusQuickAction("bus_map", "实时公交", "校内公交地图追踪与到站预报", CampusActionTarget.BUS_MAP),
            "公交 校车 巴士 站点 地图 博学 求是 明德 bus",
        ),
        QuickActionSpec(
            CampusQuickAction("mail_inbox", "校园邮箱", "收发校内邮件与未读提醒", CampusActionTarget.MAIL_INBOX),
            "邮箱 邮件 发邮件 收件箱 mail email",
        ),
        QuickActionSpec(
            CampusQuickAction("volunteer_hours", "志愿服务时长", "查看志愿时长汇总与目标进度", CampusActionTarget.VOLUNTEER_HOURS),
            "志愿 志愿时长 义工 活动 volunteer",
        ),
        QuickActionSpec(
            CampusQuickAction("account_center", "账号中心", "查看各服务登录状态与一键重登", CampusActionTarget.ACCOUNT_CENTER),
            "账号 登录 重登 登出 退出 绑定 统一认证 account login",
        ),
        QuickActionSpec(
            CampusQuickAction("settings", "外观与通知设置", "深色模式、通知免打扰、缓存与新手引导", CampusActionTarget.SETTINGS),
            "设置 外观 深色 暗黑 主题 通知 免打扰 缓存 关于 新手引导 settings",
        ),
    )

    internal fun matchQuickActions(rawQuery: String): List<CampusQuickAction> {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return emptyList()
        val tokens = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
        return quickActionSpecs
            .mapNotNull { spec ->
                val haystack = "${spec.action.title} ${spec.action.subtitle} ${spec.keywords} ${spec.action.id}"
                if (tokens.all { haystack.contains(it, ignoreCase = true) }) {
                    val rank = when {
                        spec.action.title.equals(trimmed, ignoreCase = true) -> 0
                        spec.action.title.startsWith(trimmed, ignoreCase = true) -> 1
                        spec.action.title.contains(trimmed, ignoreCase = true) -> 2
                        else -> 3
                    }
                    rank to spec.action
                } else null
            }
            .sortedBy { it.first }
            .map { it.second }
    }

    internal fun state(query: String, shortcuts: List<CampusService>, cards: List<DashboardCard>): CampusHubState {
        val trimmed = query.trim()
        val matches = groups.mapNotNull { group ->
            val items = group.services.filter { "${group.title} ${it.title} ${it.subtitle} ${it.key}".contains(trimmed, true) }
            if (items.isEmpty()) null else group.copy(services = items)
        }
        return CampusHubState(query, matches, shortcuts, cards, quickActions = matchQuickActions(trimmed))
    }
    internal fun find(key: String) = services[key]
}

private const val LEGACY_KEY = "dashboard.v1"
private const val PREFERENCES_KEY = "dashboard.v2"

// An empty first field is an explicit empty list. Only stable registry keys and enum names are stored.
private fun CampusHubState.encodeV2(): String =
    shortcuts.joinToString(",") { it.key } + "|" + cards.joinToString(",") {
        val key = if (it.visible) it.key else "-${it.key}"
        "$key:${it.density.name}"
    }

class CampusHubViewModel internal constructor(
    private val read: (String) -> String?,
    private val write: (String, String) -> Unit,
) : ViewModel() {
    constructor(cache: NamespacedCacheStore) : this(
        { key -> cache.read(StorageNamespace.PORTAL, key) },
        { key, value -> cache.write(StorageNamespace.PORTAL, key, value) },
    )

    private val registry = CampusServiceRegistry
    private var readFailed = false
    private val screen = MutableStateFlow(load())
    val state = screen.asStateFlow()

    fun search(query: String) {
        val old = screen.value
        screen.value = registry.state(query, old.shortcuts, old.cards).copy(preferenceError = old.preferenceError)
    }

    fun togglePin(key: String) = edit { old ->
        val service = registry.find(key) ?: return@edit old
        val shortcuts = old.shortcuts
        old.copy(shortcuts = if (service in shortcuts) shortcuts - service else shortcuts + service)
    }

    fun addShortcut(key: String) = edit { old ->
        val service = registry.find(key) ?: return@edit old
        if (service in old.shortcuts) old else old.copy(shortcuts = old.shortcuts + service)
    }

    fun removeShortcut(key: String) = edit { old ->
        old.copy(shortcuts = old.shortcuts.filterNot { it.key == key })
    }

    fun moveShortcut(fromIndex: Int, toIndex: Int) = edit { old ->
        old.copy(shortcuts = old.shortcuts.moved(fromIndex, toIndex))
    }

    fun reorderShortcuts(orderedKeys: List<String>) = edit { old ->
        old.copy(shortcuts = old.shortcuts.reordered(orderedKeys) { it.key })
    }

    fun toggleCard(key: String) = changeCard(key) { it.copy(visible = !it.visible) }

    fun setCardVisible(key: String, visible: Boolean) = changeCard(key) { it.copy(visible = visible) }

    fun setCardDensity(key: String, density: DashboardCardDensity) = changeCard(key) {
        if (it.supportsDensity) it.copy(density = density) else it
    }

    fun toggleCardDensity(key: String) = changeCard(key) {
        if (!it.supportsDensity) it else it.copy(density = when (it.density) {
            DashboardCardDensity.COMPACT -> DashboardCardDensity.DETAILED
            DashboardCardDensity.DETAILED -> DashboardCardDensity.COMPACT
        })
    }

    fun move(key: String, offset: Int) = edit { old ->
        val from = old.cards.indexOfFirst { it.key == key }
        old.copy(cards = old.cards.moved(from, from + offset))
    }

    fun moveCard(fromIndex: Int, toIndex: Int) = edit { old ->
        old.copy(cards = old.cards.moved(fromIndex, toIndex))
    }

    fun reorderCards(orderedKeys: List<String>) = edit { old ->
        old.copy(cards = old.cards.reordered(orderedKeys) { it.key })
    }

    fun resetDashboardPreferences() {
        // An explicit reset can replace a corrupt record even when ordinary edits cannot load it.
        val old = screen.value
        val defaults = registry.restore("")
        val next = registry.state(old.query, defaults.shortcuts, defaults.cards)
        if (next == old) return
        val result = save(old, next)
        if (!result.preferenceError) readFailed = false
        screen.value = result
    }

    private fun changeCard(key: String, change: (DashboardCard) -> DashboardCard) = edit { old ->
        old.copy(cards = old.cards.map { if (it.key == key) change(it) else it })
    }

    private fun load(): CampusHubState = try {
        val saved = read(PREFERENCES_KEY)
        if (saved != null) registry.restoreV2(saved) else {
            val legacy = read(LEGACY_KEY)
            val restored = registry.restore(legacy.orEmpty())
            if (legacy == null) restored else save(restored, restored)
        }
    } catch (_: Exception) {
        readFailed = true
        registry.restore("").copy(preferenceError = true)
    }

    private fun edit(change: (CampusHubState) -> CampusHubState) {
        // Never overwrite unread preferences with a mutation of the fallback defaults.
        if (readFailed) {
            readFailed = false
            val restored = load()
            if (readFailed) return
            screen.value = registry.state(screen.value.query, restored.shortcuts, restored.cards)
                .copy(preferenceError = restored.preferenceError)
        }
        val old = screen.value
        val next = change(old)
        if (next != old) screen.value = save(old, next)
    }

    private fun save(old: CampusHubState, next: CampusHubState): CampusHubState = try {
        write(PREFERENCES_KEY, next.encodeV2())
        next.copy(preferenceError = false)
    } catch (_: Exception) {
        old.copy(preferenceError = true)
    }
}

/** The destination is the final zero-based index, including hidden cards. */
private fun <T> List<T>.moved(fromIndex: Int, toIndex: Int): List<T> {
    if (fromIndex !in indices || toIndex !in indices || fromIndex == toIndex) return this
    return toMutableList().apply { add(toIndex, removeAt(fromIndex)) }
}

/** Reordering cannot add or remove items. Unmentioned keys keep their relative order at the end. */
private fun <T> List<T>.reordered(orderedKeys: List<String>, key: (T) -> String): List<T> {
    val remaining = associateByTo(linkedMapOf(), key)
    return orderedKeys.mapNotNull(remaining::remove) + remaining.values
}
