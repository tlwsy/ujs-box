package com.ujsbox.feature.parcel

import com.ujsbox.core.storage.NamespacedCacheStore
import com.ujsbox.core.storage.StorageNamespace
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlin.uuid.Uuid

internal data class ParcelSnapshot(val records: List<ParcelRecord>, val hint: Boolean)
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

    private val current = MutableStateFlow<ParcelSnapshot?>(null)
    internal val snapshot = current.asStateFlow()
    private val data get() = checkNotNull(current.value)

    internal fun reload() {
        val records = read("parcels.v1")?.let { Json.decodeFromString<List<ParcelRecord>>(it) }.orEmpty()
        current.value = ParcelSnapshot(records, read("official_session_hint.v1") == "true")
    }

    internal fun setHint(hint: Boolean) {
        if (data.hint == hint) return
        write("official_session_hint.v1", hint.toString())
        current.value = data.copy(hint = hint)
    }

    private fun save(records: List<ParcelRecord>) {
        if (data.records == records) return
        write("parcels.v1", Json.encodeToString(records))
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
                Uuid.random().toString(), code, draft.stationName.trim(), draft.courier.trim(),
                draft.shelfOrLocker.trim(), note.trim(), now, null, ParcelPickupStatus.PENDING, source,
                ParcelOverdueLevel.NORMAL,
            )
        }
        save(added + data.records)
        return ParcelImport(added.size, drafts.size - added.size)
    }

    internal fun update(event: ParcelUiEvent.UpdateParcel) {
        save(data.records.map {
            if (it.id != event.id) it else it.copy(
                pickupCode = ParcelSmsParser.normalizeCode(event.pickupCode), stationName = event.stationName.trim(),
                courier = event.courier.trim(), shelfOrLocker = event.shelfOrLocker.trim(), note = event.note.trim(),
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
    internal fun clearPickedUp() = save(data.records.filter { it.status == ParcelPickupStatus.PENDING })
}
