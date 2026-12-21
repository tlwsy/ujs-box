package com.ujsbox.feature.pangguai

import kotlinx.serialization.Serializable
import kotlin.math.abs

internal const val MINUTE_MS = 60_000L
private const val ADVANCE_MS = 3 * MINUTE_MS
private const val SOON_MS = 2_000L
private const val STALE_MS = 90_000L

private fun LaundryDeviceSummary.estimatedEnd() = estimatedEndMillis ?: remainingMinutes?.let {
    lastUpdatedMillis + it * MINUTE_MS
}

internal fun LaundryDeviceSummary.atTime(now: Long): LaundryDeviceSummary {
    if (isLocalOnly) return this
    val age = now - lastUpdatedMillis
    if (isStale || lastUpdatedMillis <= 0 || age !in 0L..STALE_MS) {
        return copy(isStale = true, statusKnown = false, available = false, remainingMinutes = null)
    }
    val end = estimatedEnd() ?: return this
    val minutes = ((end - now + MINUTE_MS - 1) / MINUTE_MS).toInt()
    // Reaching an estimate is not proof that the machine is free.
    return if (minutes > 0) copy(remainingMinutes = minutes) else copy(statusKnown = false, remainingMinutes = null)
}

/** Absolute deadlines survive process death. Only a fresh status may adjust a followed estimate. */
@Serializable
internal data class LaundryTimer(
    val deviceId: String,
    val name: String,
    val isPickup: Boolean,
    val manual: Boolean,
    val endMillis: Long,
    val advanceMillis: Long,
    val key: String,
    val released: Boolean = false,
    val awaitingStartUntilMillis: Long = 0L,
) {
    companion object {
        fun start(device: LaundryDeviceSummary, isPickup: Boolean, minutes: Int, now: Long): LaundryTimer? {
            val end = when {
                minutes in 1..240 -> now + minutes * MINUTE_MS
                minutes == 0 && device.atTime(now).canFollow -> device.estimatedEnd() ?: return null
                else -> return null
            }
            if (end <= now) return null
            return LaundryTimer(
                device.deviceId, device.name.take(48), isPickup, minutes != 0, end,
                advanceTime(end, now), sha256("${device.deviceId}:$now:$isPickup:$end").take(24),
            )
        }

        /** Starts an automatic post-payment countdown that reconciles against live telemetry once running. */
        fun startAutoAfterPayment(device: LaundryDeviceSummary, fallbackMinutes: Int, now: Long): LaundryTimer? {
            val fresh = device.atTime(now)
            val liveEnd = if (fresh.canFollow) device.estimatedEnd()?.takeIf { it > now } else null
            if (liveEnd != null) {
                return LaundryTimer(
                    device.deviceId, device.name.take(48), isPickup = true, manual = false, endMillis = liveEnd,
                    advanceMillis = advanceTime(liveEnd, now),
                    key = sha256("${device.deviceId}:$now:paid:$liveEnd").take(24),
                )
            }
            if (fallbackMinutes !in 1..240) return null
            val end = now + fallbackMinutes * MINUTE_MS
            return LaundryTimer(
                device.deviceId, device.name.take(48), isPickup = true, manual = false, endMillis = end,
                advanceMillis = advanceTime(end, now),
                key = sha256("${device.deviceId}:$now:paid:$end").take(24),
                awaitingStartUntilMillis = now + 2 * MINUTE_MS,
            )
        }

        private fun advanceTime(end: Long, now: Long) = (end - ADVANCE_MS).coerceAtLeast(now + SOON_MS)

    }

    fun reconcile(device: LaundryDeviceSummary, now: Long): LaundryTimer {
        if (manual || released || endMillis <= now || device.deviceId != deviceId) return this
        val fresh = device.atTime(now)
        if (!fresh.statusKnown || fresh.isStale) return this
        if (fresh.available) {
            // Immediately after payment the washer may still report available until cloud/device sync finishes.
            if (now < awaitingStartUntilMillis) return this
            // A fresh transition to free is not an order receipt. Do not send a second advance alert.
            return copy(endMillis = now + SOON_MS, released = true, awaitingStartUntilMillis = 0L)
        }
        val newEnd = device.estimatedEnd() ?: return this
        // Minute-rounded observations jitter. Don't keep moving alarms on every poll.
        if (abs(newEnd - endMillis) < MINUTE_MS || newEnd <= now) {
            return if (awaitingStartUntilMillis > 0L) copy(awaitingStartUntilMillis = 0L) else this
        }
        val lead = if (advanceMillis > now) advanceTime(newEnd, now) else advanceMillis
        return copy(endMillis = newEnd, advanceMillis = lead, awaitingStartUntilMillis = 0L)
    }

    fun ui(now: Long): LaundryTimerUi? {
        if (endMillis <= now || released) return null
        val seconds = (endMillis - now + 999) / 1_000
        val text = "${(seconds / 60).toString().padStart(2, '0')}:${(seconds % 60).toString().padStart(2, '0')}"
        return LaundryTimerUi(isPickup, manual, text)
    }

    fun alerts(now: Long): List<LaundryAlert> = buildList {
        if (endMillis <= now) return@buildList
        if (released) {
            if (isPickup || advanceMillis > now) {
                val action = if (isPickup) "请核对并及时取衣" else "请前往确认"
                add(LaundryAlert("$key-free", endMillis, "设备显示空闲", "$name · $action。", endMillis + MINUTE_MS))
            }
            return@buildList
        }
        if (advanceMillis in (now + 1) until endMillis) {
            val lead = ((endMillis - advanceMillis + MINUTE_MS - 1) / MINUTE_MS).coerceIn(1, 3)
            val title = if (isPickup) "准备取衣" else "准备排队"
            val action = if (isPickup) "请准备取衣" else "可前往洗衣房排队"
            add(LaundryAlert("$key-soon", advanceMillis, title, "$name 预计还有 $lead 分钟结束，$action。",
                minOf(endMillis, advanceMillis + MINUTE_MS)))
        }
        if (isPickup) {
            add(LaundryAlert("$key-end", endMillis, "预计洗衣时间已到", "$name · 请确认设备已结束运行后取衣。",
                endMillis + 15 * MINUTE_MS))
        }
    }
}
