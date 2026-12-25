package com.ujsbox.feature.parcel

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock

private const val HOUR_MS = 3_600_000L
private const val DAY_MS = 24L * HOUR_MS

internal val parcelPlanJson = Json {
    encodeDefaults = true
    explicitNulls = false
    ignoreUnknownKeys = true
}

internal inline fun <reified T> decodeParcelJson(rawJson: String): T? = try {
    parcelPlanJson.decodeFromString<T>(rawJson)
} catch (_: IllegalArgumentException) {
    null
}

@Serializable
data class ParcelReminderSettings(
    val enabled: Boolean = false,
    val soonThresholdHours: Int = 48,
    val overdueThresholdHours: Int = 72,
) {
    internal fun sanitized(): ParcelReminderSettings {
        val soon = soonThresholdHours.coerceIn(12, 72)
        val overdue = overdueThresholdHours.coerceIn(soon + 12, 168)
        return copy(soonThresholdHours = soon, overdueThresholdHours = overdue)
    }
}

@Serializable
data class ParcelAlert(
    val key: String,
    val fireAtMillis: Long,
    val validUntilMillis: Long,
    val title: String,
    val body: String,
    val deepLink: String = "ujsbox://parcel",
) {
    override fun toString() = "ParcelAlert(key=$key, fireAtMillis=$fireAtMillis)"
}

@Serializable
data class ParcelReminderPlan(
    val ready: Boolean,
    val alerts: List<ParcelAlert>,
) {
    override fun toString() = "ParcelReminderPlan(ready=$ready, count=${alerts.size})"
}

object ParcelReminderPlanCodec {
    fun encode(plan: ParcelReminderPlan): String = parcelPlanJson.encodeToString(plan)

    fun decode(rawJson: String): ParcelReminderPlan? = decodeParcelJson<ParcelReminderPlan>(rawJson)
}

/**
 * Pure deterministic local reminder planner for pending parcel retention warnings (48h / 72h / 96h).
 * Never emits credentials, cookies, or dynamic identity codes.
 */
object ParcelReminderPlanner {
    const val MAX_ALERTS: Int = 32

    fun buildPlan(
        records: List<ParcelRecord>,
        settings: ParcelReminderSettings,
        nowEpochMillis: Long = Clock.System.now().toEpochMilliseconds(),
        maxAlerts: Int = MAX_ALERTS,
    ): ParcelReminderPlan {
        val limit = maxAlerts.coerceIn(0, MAX_ALERTS)
        if (limit == 0 || !settings.enabled) {
            return ParcelReminderPlan(ready = true, alerts = emptyList())
        }
        val safe = settings.sanitized()
        val soonOffsetMs = safe.soonThresholdHours * HOUR_MS
        val overdueOffsetMs = safe.overdueThresholdHours * HOUR_MS
        val urgentOffsetMs = (safe.overdueThresholdHours + 24) * HOUR_MS

        val alerts = mutableListOf<ParcelAlert>()
        val pending = records
            .filter { it.status == ParcelPickupStatus.PENDING }
            .sortedBy { it.arrivedAtEpochMillis }

        for (record in pending) {
            val arrived = record.arrivedAtEpochMillis
            if (arrived <= 0L) continue
            val stationLabel = record.stationName.ifBlank { "校园驿站" }
            val codeMeta = buildString {
                if (record.pickupCode.isNotBlank()) {
                    append("取件码 ")
                    append(record.pickupCode)
                }
                if (record.courier.isNotBlank()) {
                    if (isNotEmpty()) append(" · ")
                    append(record.courier)
                }
                if (record.shelfOrLocker.isNotBlank()) {
                    if (isNotEmpty()) append(" · ")
                    append(record.shelfOrLocker)
                }
            }.ifBlank { "轻触查看取件码或出示身份码" }

            val soonAt = arrived + soonOffsetMs
            if (soonAt > nowEpochMillis) {
                alerts += ParcelAlert(
                    key = "soon:${record.id}",
                    fireAtMillis = soonAt,
                    validUntilMillis = arrived + overdueOffsetMs,
                    title = "包裹即将满 ${safe.soonThresholdHours} 小时 · $stationLabel",
                    body = "$codeMeta，记得抽空去驿站取件。",
                )
            }

            val overdueAt = arrived + overdueOffsetMs
            if (overdueAt > nowEpochMillis) {
                alerts += ParcelAlert(
                    key = "overdue:${record.id}",
                    fireAtMillis = overdueAt,
                    validUntilMillis = arrived + urgentOffsetMs,
                    title = "包裹滞留预警（已超 ${safe.overdueThresholdHours} 小时）· $stationLabel",
                    body = "$codeMeta，请尽快取件避免滞留费或退回。",
                )
            }

            val urgentAt = arrived + urgentOffsetMs
            if (urgentAt > nowEpochMillis) {
                alerts += ParcelAlert(
                    key = "urgent:${record.id}",
                    fireAtMillis = urgentAt,
                    validUntilMillis = urgentAt + 3L * DAY_MS,
                    title = "包裹超时退回提醒 · $stationLabel",
                    body = "$codeMeta，已存放多日，请尽快前往驿站领取。",
                )
            }
        }

        alerts.sortWith(compareBy({ it.fireAtMillis }, { it.key }))
        return ParcelReminderPlan(ready = true, alerts = alerts.take(limit))
    }
}
