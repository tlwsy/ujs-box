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
data class CampusHubState(
    val query: String,
    val groups: List<CampusServiceGroup>,
    val shortcuts: List<CampusService>,
    val cards: List<DashboardCard>,
    val preferenceError: Boolean = false,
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

    internal fun state(query: String, shortcuts: List<CampusService>, cards: List<DashboardCard>): CampusHubState {
        val matches = groups.mapNotNull { group ->
            val items = group.services.filter { "${group.title} ${it.title} ${it.subtitle} ${it.key}".contains(query.trim(), true) }
            if (items.isEmpty()) null else group.copy(services = items)
        }
        return CampusHubState(query, matches, shortcuts, cards)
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
        val next = defaults.copy(query = old.query, groups = old.groups)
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
            screen.value = restored.copy(query = screen.value.query, groups = screen.value.groups)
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
