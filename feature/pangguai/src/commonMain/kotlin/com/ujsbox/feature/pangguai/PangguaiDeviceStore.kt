package com.ujsbox.feature.pangguai

import com.ujsbox.core.storage.NamespacedCacheStore
import com.ujsbox.core.storage.SecureStorage
import com.ujsbox.core.storage.StorageNamespace
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private val pangguaiNamespace = StorageNamespace.PANGGUAI

@Serializable
internal class PangguaiAccount(val phone: String, val token: String)

// null means the device query has never succeeded; an empty list is a successful read.
@Serializable
internal data class PangguaiSnapshot(val devices: List<LaundryDeviceSummary>?, val balance: String?)

// Status and category can arrive in separate responses for the same device.
internal fun LaundryDeviceSummary.withCategoryFallback(previous: LaundryDeviceSummary?): LaundryDeviceSummary {
    if (previous == null) return this
    val code = categoryCode?.takeIf { it.isNotBlank() } ?: previous.categoryCode
    val label = when {
        categoryLabel.isBlank() -> previous.categoryLabel
        categoryLabel == WasherCategory.fromCode(code)?.label && previous.categoryLabel.isNotBlank() &&
            (previous.categoryCode == null || previous.categoryCode == code) -> previous.categoryLabel
        else -> categoryLabel
    }
    return if (label == categoryLabel && code == categoryCode) this else copy(categoryLabel = label, categoryCode = code)
}

/**
 * Persistence boundary for Pangguai account credentials, bound devices, cached snapshot,
 * and countdown reminder timers within [StorageNamespace.PANGGUAI].
 */
internal interface PangguaiDeviceStore {
    val saved: List<LaundryDeviceSummary>
    val recent: PangguaiSnapshot
    val timers: List<LaundryTimer>

    suspend fun readAccount(): PangguaiAccount?
    suspend fun writeAccount(account: PangguaiAccount)
    suspend fun deleteAccount()

    fun devices(): List<LaundryDeviceSummary>
    fun restore(now: Long): RestoreResult
    fun reset(): LaundryReminderPlan

    fun saveDevices(list: List<LaundryDeviceSummary>)
    fun pin(device: LaundryDeviceSummary)
    fun rememberCategory(device: LaundryDeviceSummary, detail: LaundryDeviceSummary)
    fun saveSnapshot(snapshot: PangguaiSnapshot, persist: Boolean)
    fun saveTimers(list: List<LaundryTimer>, now: Long): LaundryReminderPlan?
    fun syncTimers(now: Long): LaundryReminderPlan?

    fun mergeRefresh(
        history: SyncRead<List<LaundryDeviceSummary>>,
        details: Map<String, SyncRead<LaundryDeviceSummary>>,
        balance: SyncRead<String?>?,
        balanceFailed: Boolean,
        now: Long,
    ): RefreshMergeResult

    fun linkLocalToOnline(
        local: LaundryDeviceSummary,
        target: LaundryDeviceSummary,
        now: Long,
    ): LinkResult

    data class RestoreResult(val plan: LaundryReminderPlan, val offline: Boolean)
    data class RefreshMergeResult(val offline: Boolean, val plan: LaundryReminderPlan?)
    sealed interface LinkResult {
        data class Rejected(val message: String) : LinkResult
        data class Linked(val device: LaundryDeviceSummary, val plan: LaundryReminderPlan?) : LinkResult
    }
}

internal class DefaultPangguaiDeviceStore(
    private val secure: SecureStorage,
    private val cache: NamespacedCacheStore,
) : PangguaiDeviceStore {
    override var saved: List<LaundryDeviceSummary> = emptyList()
        private set
    override var recent: PangguaiSnapshot = PangguaiSnapshot(null, null)
        private set
    override var timers: List<LaundryTimer> = emptyList()
        private set

    override suspend fun readAccount(): PangguaiAccount? =
        secure.read(pangguaiNamespace, "account")?.let { Json.decodeFromString<PangguaiAccount>(it) }

    override suspend fun writeAccount(account: PangguaiAccount) {
        secure.write(pangguaiNamespace, "account", Json.encodeToString(account))
    }

    override suspend fun deleteAccount() {
        secure.delete(pangguaiNamespace, "account")
    }

    override fun devices(): List<LaundryDeviceSummary> =
        (saved + recent.devices.orEmpty()).distinctBy { it.deviceId }

    override fun restore(now: Long): PangguaiDeviceStore.RestoreResult {
        saved = cache.read(pangguaiNamespace, "bound_devices")
            ?.let { Json.decodeFromString<List<LaundryDeviceSummary>>(it) }
            .orEmpty()
            .map { it.copy(isSaved = true, isStale = !it.isLocalOnly) }
        val snapshot = cache.read(pangguaiNamespace, "snapshot")
            ?.let { Json.decodeFromString<PangguaiSnapshot>(it) }
        recent = PangguaiSnapshot(snapshot?.devices?.map { it.copy(isStale = true) }, snapshot?.balance)
        timers = cache.read(pangguaiNamespace, "reminders")
            ?.let { Json.decodeFromString<List<LaundryTimer>>(it) }
            .orEmpty()
            .filter { it.endMillis > now && saved.any { d -> d.deviceId == it.deviceId } }
        val plan = LaundryReminderPlan(true, timers.flatMap { it.alerts(now) })
        val offline = saved.any { !it.isLocalOnly } || snapshot != null
        return PangguaiDeviceStore.RestoreResult(plan = plan, offline = offline)
    }

    override fun reset(): LaundryReminderPlan {
        saved = emptyList()
        timers = emptyList()
        recent = PangguaiSnapshot(null, null)
        cache.clear(pangguaiNamespace)
        return LaundryReminderPlan(true, emptyList())
    }

    override fun saveDevices(list: List<LaundryDeviceSummary>) {
        if (list == saved) return
        cache.write(pangguaiNamespace, "bound_devices", Json.encodeToString(list))
        saved = list
    }

    override fun pin(device: LaundryDeviceSummary) {
        val pinned = device.withCategoryFallback(devices().firstOrNull { it.deviceId == device.deviceId })
        saveDevices(listOf(pinned.copy(isSaved = true)) + saved.filterNot { it.deviceId == device.deviceId })
    }

    override fun rememberCategory(device: LaundryDeviceSummary, detail: LaundryDeviceSummary) {
        // A poll can replace this row during catalog loading. Never pin it, revive stale
        // availability, or overwrite a newer sample with the catalog response.
        if (devices().none { it === device } || detail.deviceId != device.deviceId) return
        val category = detail.withCategoryFallback(device)
        if (category.categoryCode == device.categoryCode && category.categoryLabel == device.categoryLabel) return
        fun update(row: LaundryDeviceSummary) = if (row.deviceId != device.deviceId) row else
            row.copy(categoryCode = category.categoryCode, categoryLabel = category.categoryLabel)
        saveDevices(saved.map(::update))
        val history = recent.devices ?: return
        if (history.any { it.deviceId == device.deviceId }) {
            saveSnapshot(recent.copy(devices = history.map(::update)), persist = true)
        }
    }

    override fun saveSnapshot(snapshot: PangguaiSnapshot, persist: Boolean) {
        recent = snapshot
        if (persist) {
            cache.write(pangguaiNamespace, "snapshot", Json.encodeToString(recent))
        }
    }

    override fun saveTimers(list: List<LaundryTimer>, now: Long): LaundryReminderPlan? {
        val active = list.filter { it.endMillis > now }
        if (active == timers) return null
        cache.write(pangguaiNamespace, "reminders", Json.encodeToString(active))
        timers = active
        return LaundryReminderPlan(true, active.flatMap { it.alerts(now) })
    }

    override fun syncTimers(now: Long): LaundryReminderPlan? {
        val byId = saved.associateBy { it.deviceId }
        return saveTimers(
            timers.mapNotNull { timer ->
                val device = byId[timer.deviceId] ?: return@mapNotNull null
                // A fault invalidates device-based predictions, not a user's independent manual timer.
                if (!timer.manual && device.hasFault && !device.atTime(now).isStale) return@mapNotNull null
                timer.reconcile(device, now)
            },
            now,
        )
    }

    override fun mergeRefresh(
        history: SyncRead<List<LaundryDeviceSummary>>,
        details: Map<String, SyncRead<LaundryDeviceSummary>>,
        balance: SyncRead<String?>?,
        balanceFailed: Boolean,
        now: Long,
    ): PangguaiDeviceStore.RefreshMergeResult {
        val previous = devices().associateBy { it.deviceId }
        val current = history.value.orEmpty().associateBy { it.deviceId }
        val updated = saved.map { device ->
            if (device.isLocalOnly) return@map device
            val item = current[device.deviceId]
            val fresh = details[device.deviceId]?.value?.withCategoryFallback(item) ?: item
            if (fresh == null) device.copy(isStale = true)
            else fresh.withCategoryFallback(device).copy(
                isSaved = true,
                name = device.name,
                scanKey = device.scanKey ?: fresh.scanKey,
                locationLabel = fresh.locationLabel.ifBlank { device.locationLabel },
            )
        }
        val fallback = if (history.error != null) recent.devices?.map { it.copy(isStale = true) } else null
        val observed = history.value?.map { item ->
            val detail = details[item.deviceId]?.value
            val fresh = detail?.copy(
                name = item.name,
                scanKey = item.scanKey ?: detail.scanKey,
                locationLabel = detail.locationLabel.ifBlank { item.locationLabel },
            )?.withCategoryFallback(item) ?: item
            fresh.withCategoryFallback(previous[item.deviceId])
        }
        // A scan may precede the first online record. Join only on an unambiguous vendor
        // fingerprint, never by display name, room, category, list position or sticker number.
        val resolved = mutableMapOf<String, LaundryDeviceSummary>()
        val merged = updated.map { local ->
            if (!local.isLocalOnly || local.scanKey == null) return@map local
            val target = observed?.singleOrNull { it.scanKey == local.scanKey } ?: return@map local
            if (updated.any { it.deviceId == target.deviceId }) return@map local
            target.withCategoryFallback(local).copy(isSaved = true).also { resolved[local.deviceId] = it }
        }
        saveDevices(merged)
        var latestPlan: LaundryReminderPlan? = null
        if (resolved.isNotEmpty()) {
            saveTimers(
                timers.map { timer ->
                    val target = resolved[timer.deviceId] ?: return@map timer
                    timer.copy(deviceId = target.deviceId, name = target.name)
                },
                now,
            )?.let { latestPlan = it }
        }
        val nextSnapshot = PangguaiSnapshot(
            devices = observed ?: fallback,
            balance = if (balance == null || balance.error != null) recent.balance else balance.value,
        )
        saveSnapshot(nextSnapshot, persist = history.error == null || (balance != null && balance.error == null))
        val offline = fallback != null || saved.any { it.isStale } || (balanceFailed && recent.balance != null)
        syncTimers(now)?.let { latestPlan = it }
        return PangguaiDeviceStore.RefreshMergeResult(offline = offline, plan = latestPlan)
    }

    override fun linkLocalToOnline(
        local: LaundryDeviceSummary,
        target: LaundryDeviceSummary,
        now: Long,
    ): PangguaiDeviceStore.LinkResult {
        if (target.scanKey != null && target.scanKey != local.scanKey) {
            return PangguaiDeviceStore.LinkResult.Rejected("此设备已关联其他二维码，请核对设备。")
        }
        val active = timers.filter { it.endMillis > now }
        if (active.any { it.deviceId == local.deviceId } && active.any { it.deviceId == target.deviceId }) {
            return PangguaiDeviceStore.LinkResult.Rejected("两台设备都设置了提醒，请先取消其中一个。")
        }
        val linked = target.withCategoryFallback(devices().firstOrNull { it.deviceId == target.deviceId })
            .withCategoryFallback(local).copy(isSaved = true, scanKey = local.scanKey)
        saveDevices(listOf(linked) + saved.filterNot { it.deviceId == local.deviceId || it.deviceId == target.deviceId })
        var latestPlan = saveTimers(
            active.map { if (it.deviceId == local.deviceId) it.copy(deviceId = target.deviceId, name = target.name) else it },
            now,
        )
        syncTimers(now)?.let { latestPlan = it }
        return PangguaiDeviceStore.LinkResult.Linked(linked, latestPlan)
    }
}
