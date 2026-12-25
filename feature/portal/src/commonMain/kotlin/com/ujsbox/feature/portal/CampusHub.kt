package com.ujsbox.feature.portal

import androidx.lifecycle.ViewModel
import com.ujsbox.core.storage.NamespacedCacheStore
import com.ujsbox.core.storage.StorageNamespace
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class CampusServiceId { MAIL, VOLUNTEER, WATER, LAUNDRY, BUS, JWXT, EHALL, JWC, LIB, CAS, STUDY, PARCEL, CARD, BATH }
data class CampusService(val id: CampusServiceId, val title: String, val subtitle: String, val web: Boolean = false) {
    val key get() = id.name.lowercase()
}
data class CampusServiceGroup(val title: String, val services: List<CampusService>)
data class DashboardCard(val key: String, val title: String, val visible: Boolean = true)
data class CampusHubState(
    val query: String, val groups: List<CampusServiceGroup>, val pinned: List<CampusService>,
    val shortcuts: List<CampusService>, val cards: List<DashboardCard>, val preferenceError: Boolean = false,
)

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
    private val services = groups.flatMap { it.services }.associateBy { it.key }
    private val cards = listOf(DashboardCard("academic", "今日课程")) + listOf("volunteer", "mail", "bus", "study", "parcel", "card").map {
        DashboardCard(it, services.getValue(it).title)
    } + DashboardCard("bath", "洗浴热水", visible = false)
    internal fun restore(saved: String): CampusHubState {
        val pinned = saved.substringBefore('|').split(',').distinct().mapNotNull(services::get)
        val ordered = saved.substringAfter('|', "").split(',').mapNotNull { token ->
            cards.find { it.key == token.removePrefix("-") }?.copy(visible = !token.startsWith('-'))
        }
        return state("", pinned, (ordered + cards).distinctBy { it.key })
    }
    internal fun state(query: String, pins: List<CampusService>, cards: List<DashboardCard>): CampusHubState {
        val matches = groups.mapNotNull { group ->
            val items = group.services.filter { "${group.title} ${it.title} ${it.subtitle} ${it.key}".contains(query.trim(), true) }
            if (items.isEmpty()) null else group.copy(services = items)
        }
        val defaults = listOf("water", "bus", "mail", "volunteer").map(services::getValue)
        return CampusHubState(query, matches, pins, (pins + defaults).distinct(), cards)
    }
    internal fun find(key: String) = services[key]
}

class CampusHubViewModel(private val cache: NamespacedCacheStore) : ViewModel() {
    private val registry = CampusServiceRegistry
    private val key = "dashboard.v1"
    private val screen = MutableStateFlow(try {
        registry.restore(cache.read(StorageNamespace.PORTAL, key).orEmpty())
    } catch (_: Exception) { registry.restore("").copy(preferenceError = true) })
    val state = screen.asStateFlow()
    fun search(query: String) {
        val old = screen.value
        screen.value = registry.state(query, old.pinned, old.cards).copy(preferenceError = old.preferenceError)
    }
    fun togglePin(key: String) {
        val service = registry.find(key) ?: return
        val pins = screen.value.pinned
        save(if (service in pins) pins - service else pins + service, screen.value.cards)
    }
    fun toggleCard(key: String) = save(screen.value.pinned, screen.value.cards.map {
        if (it.key == key) it.copy(visible = !it.visible) else it
    })
    fun move(key: String, offset: Int) {
        val list = screen.value.cards.toMutableList()
        val index = list.indexOfFirst { it.key == key }
        if (index < 0 || index + offset !in list.indices) return
        list.add(index + offset, list.removeAt(index))
        save(screen.value.pinned, list)
    }
    private fun save(pins: List<CampusService>, cards: List<DashboardCard>) {
        val data = pins.joinToString(",") { it.key } + "|" + cards.joinToString(",") { if (it.visible) it.key else "-${it.key}" }
        screen.value = try {
            cache.write(StorageNamespace.PORTAL, key, data)
            registry.state(screen.value.query, pins, cards)
        } catch (_: Exception) { screen.value.copy(preferenceError = true) }
    }
}
