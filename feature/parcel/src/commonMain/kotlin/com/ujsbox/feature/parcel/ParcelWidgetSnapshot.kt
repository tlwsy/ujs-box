package com.ujsbox.feature.parcel

import kotlinx.serialization.Required
import kotlinx.serialization.Serializable
import kotlin.time.Clock

private const val WIDGET_SOON_MS = 48L * 3_600_000L
private const val WIDGET_OVERDUE_MS = 72L * 3_600_000L
private const val MAX_WIDGET_PENDING = 6
private const val MAX_WIDGET_IN_TRANSIT = 3

/**
 * Display-only parcel projection for desktop/lockscreen widgets.
 * Deliberately excludes cookies, tokens, dynamic identity code values, and raw SMS text.
 */
@Serializable
data class ParcelWidgetItem(
    val id: String,
    val pickupCode: String,
    val stationName: String,
    val courier: String,
    val shelfOrLocker: String,
    val arrivedAtEpochMillis: Long,
    val isInTransit: Boolean = false,
    val transitStatusLabel: String = "",
) {
    override fun toString() = "ParcelWidgetItem(isInTransit=$isInTransit)"
}

@Serializable
data class ParcelWidgetSnapshot(
    @Required val schemaVersion: Int = 1,
    val generatedAtEpochMillis: Long,
    val pendingCount: Int,
    val inTransitCount: Int,
    val soonCount: Int,
    val overdueCount: Int,
    val isMaintenance: Boolean = false,
    val pendingItems: List<ParcelWidgetItem> = emptyList(),
    val inTransitItems: List<ParcelWidgetItem> = emptyList(),
) {
    override fun toString() =
        "ParcelWidgetSnapshot(pending=$pendingCount, inTransit=$inTransitCount, overdue=$overdueCount, maintenance=$isMaintenance)"
}

object ParcelWidgetSnapshotBuilder {
    fun build(
        records: List<ParcelRecord>,
        isMaintenance: Boolean = false,
        nowEpochMillis: Long = Clock.System.now().toEpochMilliseconds(),
    ): ParcelWidgetSnapshot {
        if (isMaintenance) {
            return ParcelWidgetSnapshot(
                generatedAtEpochMillis = nowEpochMillis,
                pendingCount = 0,
                inTransitCount = 0,
                soonCount = 0,
                overdueCount = 0,
                isMaintenance = true,
            )
        }
        val pending = records
            .filter { it.status == ParcelPickupStatus.PENDING }
            .sortedWith(
                compareByDescending<ParcelRecord> { nowEpochMillis - it.arrivedAtEpochMillis >= WIDGET_OVERDUE_MS }
                    .thenByDescending { nowEpochMillis - it.arrivedAtEpochMillis >= WIDGET_SOON_MS }
                    .thenByDescending { it.arrivedAtEpochMillis },
            )
        val inTransit = records
            .filter { it.status == ParcelPickupStatus.IN_TRANSIT }
            .sortedByDescending { it.arrivedAtEpochMillis }

        var soonCount = 0
        var overdueCount = 0
        for (record in pending) {
            val age = nowEpochMillis - record.arrivedAtEpochMillis
            when {
                age >= WIDGET_OVERDUE_MS -> overdueCount += 1
                age >= WIDGET_SOON_MS -> soonCount += 1
            }
        }

        val pendingItems = pending.take(MAX_WIDGET_PENDING).map { record ->
            ParcelWidgetItem(
                id = record.id,
                pickupCode = record.pickupCode,
                stationName = record.stationName,
                courier = record.courier,
                shelfOrLocker = record.shelfOrLocker,
                arrivedAtEpochMillis = record.arrivedAtEpochMillis,
                isInTransit = false,
                transitStatusLabel = "",
            )
        }
        val inTransitItems = inTransit.take(MAX_WIDGET_IN_TRANSIT).map { record ->
            ParcelWidgetItem(
                id = record.id,
                pickupCode = record.waybillNo.takeLast(6),
                stationName = record.stationName,
                courier = record.courier,
                shelfOrLocker = "",
                arrivedAtEpochMillis = record.arrivedAtEpochMillis,
                isInTransit = true,
                transitStatusLabel = record.transitStatusLabel.ifBlank { "在途" },
            )
        }

        return ParcelWidgetSnapshot(
            generatedAtEpochMillis = nowEpochMillis,
            pendingCount = pending.size,
            inTransitCount = inTransit.size,
            soonCount = soonCount,
            overdueCount = overdueCount,
            isMaintenance = false,
            pendingItems = pendingItems,
            inTransitItems = inTransitItems,
        )
    }
}

object ParcelWidgetSnapshotCodec {
    fun encode(snapshot: ParcelWidgetSnapshot): String = parcelPlanJson.encodeToString(snapshot)

    fun decode(rawJson: String): ParcelWidgetSnapshot? =
        decodeParcelJson<ParcelWidgetSnapshot>(rawJson)?.takeIf { it.schemaVersion == 1 }
}
