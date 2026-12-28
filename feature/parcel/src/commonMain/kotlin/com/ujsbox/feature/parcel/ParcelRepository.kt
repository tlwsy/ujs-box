package com.ujsbox.feature.parcel

import com.ujsbox.core.storage.NamespacedCacheStore
import com.ujsbox.core.storage.StorageNamespace
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlin.uuid.Uuid

internal data class ParcelSnapshot(
    val records: List<ParcelRecord>,
    val hint: Boolean,
    val recentWaybills: List<String> = emptyList(),
    val reminderSettings: ParcelReminderSettings = ParcelReminderSettings(),
)
internal data class ParcelImport(val added: Int, val skipped: Int)

/** One instance per AppContainer. Main-thread mutations publish only after a successful write. */
class ParcelRepository internal constructor(
    private val read: (String) -> String?,
    private val write: (String, String) -> Unit,
) {
    constructor(cache: NamespacedCacheStore) : this(
        { key -> cache.read(StorageNamespace.PARCEL, key) },
        { key, value -> cache.write(StorageNamespace.PARCEL, key, value) },
    )

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val current = MutableStateFlow<ParcelSnapshot?>(null)
    internal val snapshot = current.asStateFlow()
    private val data get() = checkNotNull(current.value)

    fun signOutOfficial() {
        reload()
        setHint(false)
        clearOfficialParcels()
    }

    fun resetAfterWipe() {
        current.value = ParcelSnapshot(emptyList(), false)
    }

    internal fun reload() {
        val rawRecords = read("parcels.v1")?.let { json.decodeFromString<List<ParcelRecord>>(it) }.orEmpty()
        val records = rawRecords.map { record ->
            if (record.traces.isEmpty()) record else record.copy(
                traces = record.traces.map { node ->
                    val cleaned = DefaultParcelMtopClient.formatTraceActionLabel(node.actionDesc, node.detail)
                    if (cleaned == node.actionDesc) node else node.copy(actionDesc = cleaned)
                },
            )
        }
        val recent = read("recent_waybills.v1")
            ?.let { runCatching { json.decodeFromString<List<String>>(it) }.getOrDefault(emptyList()) }
            .orEmpty()
            .take(MAX_RECENT_WAYBILLS)
        val reminderSettings = read("reminder_settings.v1")
            ?.let { runCatching { json.decodeFromString<ParcelReminderSettings>(it) }.getOrNull() }
            ?.sanitized()
            ?: ParcelReminderSettings()
        current.value = ParcelSnapshot(records, read("official_session_hint.v1") == "true", recent, reminderSettings)
    }

    internal fun setOverdueReminderEnabled(enabled: Boolean) {
        val next = data.reminderSettings.copy(enabled = enabled).sanitized()
        if (data.reminderSettings == next) return
        write("reminder_settings.v1", json.encodeToString(next))
        current.value = data.copy(reminderSettings = next)
    }

    internal fun recordRecentWaybill(waybillNo: String) {
        val clean = waybillNo.trim().uppercase()
        if (clean.isEmpty()) return
        val updated = (listOf(clean) + data.recentWaybills.filterNot { it.equals(clean, ignoreCase = true) })
            .take(MAX_RECENT_WAYBILLS)
        if (data.recentWaybills == updated) return
        write("recent_waybills.v1", json.encodeToString(updated))
        current.value = data.copy(recentWaybills = updated)
    }

    internal fun removeRecentWaybill(waybillNo: String) {
        val updated = data.recentWaybills.filterNot { it.equals(waybillNo, ignoreCase = true) }
        if (data.recentWaybills == updated) return
        write("recent_waybills.v1", json.encodeToString(updated))
        current.value = data.copy(recentWaybills = updated)
    }

    internal fun clearRecentWaybills() {
        if (data.recentWaybills.isEmpty()) return
        write("recent_waybills.v1", "[]")
        current.value = data.copy(recentWaybills = emptyList())
    }

    internal fun setHint(hint: Boolean) {
        if (data.hint == hint) return
        write("official_session_hint.v1", hint.toString())
        current.value = data.copy(hint = hint)
    }

    private fun save(records: List<ParcelRecord>) {
        if (data.records == records) return
        write("parcels.v1", json.encodeToString(records))
        current.value = data.copy(records = records)
    }

    private fun key(code: String, station: String) =
        ParcelSmsParser.normalizeCode(code) to station.filterNot { it.isWhitespace() }.uppercase()

    internal fun add(drafts: List<ParsedParcelDraft>, source: ParcelRecordSource, note: String, now: Long): ParcelImport {
        val pending = data.records.filter { it.status == ParcelPickupStatus.PENDING }
            .mapTo(mutableSetOf()) { key(it.pickupCode, it.stationName) }
        val added = drafts.mapNotNull { draft ->
            val code = ParcelSmsParser.normalizeCode(draft.pickupCode)
            if (!pending.add(key(code, draft.stationName))) return@mapNotNull null
            ParcelRecord(
                id = Uuid.random().toString(),
                pickupCode = code,
                stationName = draft.stationName.trim(),
                courier = draft.courier.trim(),
                shelfOrLocker = draft.shelfOrLocker.trim(),
                note = note.trim(),
                arrivedAtEpochMillis = now,
                pickedUpAtEpochMillis = null,
                status = ParcelPickupStatus.PENDING,
                source = source,
                overdueLevel = ParcelOverdueLevel.NORMAL,
                waybillNo = draft.waybillNo.trim().uppercase(),
            )
        }
        save(added + data.records)
        return ParcelImport(added.size, drafts.size - added.size)
    }

    /**
     * Replaces synced official pending records while preserving manual/SMS/waybill-searched records,
     * upgrading matching IN_TRANSIT records automatically once they arrive at a station, and
     * respecting any synced item already marked picked up locally.
     */
    internal fun replaceOfficialParcels(items: List<OfficialParcelItem>) {
        val existing = data.records
        val officialWaybills = items.mapNotNull { it.waybillNo.takeIf(String::isNotBlank)?.uppercase() }.toSet()
        val localRecords = existing.filter { record ->
            if (record.source == ParcelRecordSource.OFFICIAL_SYNC) return@filter false
            // Upgrade an IN_TRANSIT waybill record once official sync sees it arrived at station.
            !(record.status == ParcelPickupStatus.IN_TRANSIT &&
                record.waybillNo.isNotBlank() &&
                record.waybillNo.uppercase() in officialWaybills)
        }
        val pickedOfficial = existing.filter {
            it.source == ParcelRecordSource.OFFICIAL_SYNC && it.status == ParcelPickupStatus.PICKED_UP
        }
        val pickedExternalIds = pickedOfficial.mapNotNull { it.externalId.takeIf(String::isNotBlank) }.toSet()
        val existingOfficialByExternalId = existing
            .filter { it.source == ParcelRecordSource.OFFICIAL_SYNC && it.externalId.isNotBlank() }
            .associateBy { it.externalId }
        val localPendingKeys = localRecords
            .filter { it.status == ParcelPickupStatus.PENDING }
            .mapTo(mutableSetOf()) { key(it.pickupCode, it.stationName) }
        val localPendingWaybills = localRecords
            .filter { it.status == ParcelPickupStatus.PENDING && it.waybillNo.isNotBlank() }
            .mapTo(mutableSetOf()) { it.waybillNo.uppercase() }

        val syncedPending = items.mapNotNull { item ->
            if (item.externalId in pickedExternalIds) return@mapNotNull null
            val dedupKey = key(item.pickupCode, item.stationName)
            if (dedupKey.first.isNotEmpty() && dedupKey in localPendingKeys) return@mapNotNull null
            if (item.waybillNo.isNotBlank() && item.waybillNo.uppercase() in localPendingWaybills) return@mapNotNull null
            val previous = existingOfficialByExternalId[item.externalId]
            val note = previous?.note?.takeIf { it.isNotBlank() }
                ?: if (item.pickupCode.startsWith("身份码出库")) "菜鸟入库 · 凭身份码出库" else ""
            ParcelRecord(
                id = previous?.id ?: Uuid.random().toString(),
                pickupCode = item.pickupCode,
                stationName = item.stationName,
                courier = item.courier,
                shelfOrLocker = item.shelfOrLocker,
                note = note,
                arrivedAtEpochMillis = item.arrivedAtEpochMillis,
                pickedUpAtEpochMillis = null,
                status = ParcelPickupStatus.PENDING,
                source = ParcelRecordSource.OFFICIAL_SYNC,
                overdueLevel = ParcelOverdueLevel.NORMAL,
                waybillNo = item.waybillNo,
                externalId = item.externalId,
            )
        }
        save(syncedPending + localRecords + pickedOfficial)
    }

    /**
     * Upserts a waybill lookup result directly into the unified parcel list:
     * - Arrived at station -> PENDING with pickup code (upgrades any matching IN_TRANSIT entry).
     * - In transit -> IN_TRANSIT with latest status + full trajectory (never downgrades a PENDING entry).
     * - Already picked up -> upgrades any matching local PENDING/IN_TRANSIT entry to PICKED_UP.
     */
    internal fun upsertFromWaybillSearch(result: WaybillSearchResult, now: Long) {
        val wbUpper = result.waybillNo.trim().uppercase()
        val existing = data.records
        val matchIdx = existing.indexOfFirst {
            it.waybillNo.isNotBlank() && it.waybillNo.equals(wbUpper, ignoreCase = true)
        }
        val stationParcel = result.stationParcel

        if (stationParcel != null && !result.isPickedUp) {
            val dupKey = key(stationParcel.pickupCode, stationParcel.stationName)
            val keyIdx = if (matchIdx >= 0) matchIdx else existing.indexOfFirst {
                it.status == ParcelPickupStatus.PENDING && key(it.pickupCode, it.stationName) == dupKey
            }
            val previous = if (keyIdx >= 0) existing[keyIdx] else null
            val updatedRecord = ParcelRecord(
                id = previous?.id ?: Uuid.random().toString(),
                pickupCode = stationParcel.pickupCode,
                stationName = stationParcel.stationName,
                courier = stationParcel.courier,
                shelfOrLocker = stationParcel.shelfOrLocker,
                note = previous?.note?.takeIf { it.isNotBlank() } ?: "",
                arrivedAtEpochMillis = stationParcel.arrivedAtEpochMillis,
                pickedUpAtEpochMillis = null,
                status = ParcelPickupStatus.PENDING,
                source = if (previous?.source == ParcelRecordSource.OFFICIAL_SYNC) {
                    ParcelRecordSource.OFFICIAL_SYNC
                } else {
                    ParcelRecordSource.WAYBILL_SEARCH
                },
                overdueLevel = ParcelOverdueLevel.NORMAL,
                waybillNo = result.waybillNo,
                externalId = stationParcel.externalId,
                transitStatusLabel = result.statusLabel,
                traces = result.traces.ifEmpty { previous?.traces.orEmpty() },
                autoTrackOnArrival = result.autoTrackOnArrival,
                stationOfficeTime = result.stationOfficeTime.ifBlank { previous?.stationOfficeTime.orEmpty() },
                stationAddress = result.stationAddress.ifBlank { previous?.stationAddress.orEmpty() },
            )
            val nextList = if (keyIdx >= 0) {
                listOf(updatedRecord) + existing.filterIndexed { i, _ -> i != keyIdx }
            } else {
                listOf(updatedRecord) + existing
            }
            save(nextList)
            return
        }

        if (result.isPickedUp) {
            if (matchIdx >= 0) {
                val previous = existing[matchIdx]
                val nextCode = if (previous.pickupCode.isBlank() || previous.pickupCode.startsWith("已到站")) {
                    "${result.statusLabel} · 尾号${result.waybillNo.takeLast(4)}"
                } else {
                    previous.pickupCode
                }
                val updated = previous.copy(
                    pickupCode = nextCode,
                    stationName = previous.stationName.ifBlank { result.stationAddress.ifBlank { "已取快递" } },
                    status = ParcelPickupStatus.PICKED_UP,
                    pickedUpAtEpochMillis = previous.pickedUpAtEpochMillis ?: now,
                    transitStatusLabel = result.statusLabel,
                    traces = result.traces.ifEmpty { previous.traces },
                )
                save(existing.mapIndexed { i, r -> if (i == matchIdx) updated else r })
            } else {
                val signedRecord = ParcelRecord(
                    id = Uuid.random().toString(),
                    pickupCode = "${result.statusLabel} · 尾号${result.waybillNo.takeLast(4)}",
                    stationName = result.stationAddress.ifBlank { "已取快递" },
                    courier = result.courier,
                    shelfOrLocker = "",
                    note = "",
                    arrivedAtEpochMillis = now,
                    pickedUpAtEpochMillis = now,
                    status = ParcelPickupStatus.PICKED_UP,
                    source = ParcelRecordSource.WAYBILL_SEARCH,
                    overdueLevel = ParcelOverdueLevel.NORMAL,
                    waybillNo = result.waybillNo,
                    transitStatusLabel = result.statusLabel,
                    traces = result.traces,
                )
                save(listOf(signedRecord) + existing)
            }
            return
        }

        // In-transit parcel: keep PENDING if already arrived locally, otherwise upsert IN_TRANSIT.
        val previous = if (matchIdx >= 0) existing[matchIdx] else null
        if (previous != null && previous.status == ParcelPickupStatus.PENDING) {
            val refreshed = previous.copy(
                traces = result.traces.ifEmpty { previous.traces },
                transitStatusLabel = result.statusLabel.ifBlank { previous.transitStatusLabel },
            )
            save(existing.mapIndexed { i, r -> if (i == matchIdx) refreshed else r })
            return
        }
        val inTransitRecord = ParcelRecord(
            id = previous?.id ?: Uuid.random().toString(),
            pickupCode = "",
            stationName = "",
            courier = result.courier,
            shelfOrLocker = "",
            note = previous?.note.orEmpty(),
            arrivedAtEpochMillis = now,
            pickedUpAtEpochMillis = null,
            status = ParcelPickupStatus.IN_TRANSIT,
            source = ParcelRecordSource.WAYBILL_SEARCH,
            overdueLevel = ParcelOverdueLevel.NORMAL,
            waybillNo = result.waybillNo,
            externalId = previous?.externalId.orEmpty(),
            transitStatusLabel = result.statusLabel,
            traces = result.traces,
            autoTrackOnArrival = result.autoTrackOnArrival,
        )
        val nextList = if (matchIdx >= 0) {
            listOf(inTransitRecord) + existing.filterIndexed { i, _ -> i != matchIdx }
        } else {
            listOf(inTransitRecord) + existing
        }
        save(nextList)
    }

    /** Clears synced official records on logout while preserving manual and SMS-imported records. */
    internal fun clearOfficialParcels() {
        save(data.records.filter { it.source != ParcelRecordSource.OFFICIAL_SYNC })
    }

    internal fun update(event: ParcelUiEvent.UpdateParcel) {
        save(data.records.map {
            if (it.id != event.id) it else it.copy(
                pickupCode = ParcelSmsParser.normalizeCode(event.pickupCode),
                stationName = event.stationName.trim(),
                courier = event.courier.trim(),
                shelfOrLocker = event.shelfOrLocker.trim(),
                note = event.note.trim(),
            )
        })
    }

    internal fun setPickedUp(id: String, time: Long?) {
        val status = if (time == null) ParcelPickupStatus.PENDING else ParcelPickupStatus.PICKED_UP
        save(data.records.map {
            if (it.id != id || it.status == status) it else it.copy(status = status, pickedUpAtEpochMillis = time)
        })
    }

    internal fun delete(id: String) = save(data.records.filterNot { it.id == id })
    internal fun clearPickedUp() = save(data.records.filter { it.status != ParcelPickupStatus.PICKED_UP })

    private companion object {
        const val MAX_RECENT_WAYBILLS = 8
    }
}
