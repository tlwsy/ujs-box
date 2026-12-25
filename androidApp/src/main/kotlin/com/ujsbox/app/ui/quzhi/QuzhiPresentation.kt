package com.ujsbox.app.ui.quzhi

import android.Manifest
import android.os.Build
import com.ujsbox.feature.quzhi.WaterChannel
import com.ujsbox.feature.quzhi.WaterSessionSnapshot
import com.ujsbox.feature.quzhi.WaterStopTrigger

internal const val QUZHI_WATER_TAP_GUARD_MS = 1_000L
private const val MAX_LIVE_DISPLAY_SECONDS = 2 * 60 * 60L

internal fun requiredBlePermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

internal fun formatDuration(seconds: Long): String {
    val safe = seconds.coerceAtLeast(0L)
    val mins = safe / 60L
    val secs = safe % 60L
    return "${mins.toString().padStart(2, '0')}:${secs.toString().padStart(2, '0')}"
}

internal fun formatCharge(chargeFen: Long): String {
    val safe = chargeFen.coerceAtLeast(0L)
    val yuan = safe / 100L
    val fen = safe % 100L
    return "¥$yuan.${fen.toString().padStart(2, '0')}"
}

internal fun maskOrderId(orderId: String): String {
    val clean = orderId.trim()
    return if (clean.length > 4) "••••${clean.takeLast(4)}" else "••••"
}

internal fun formatDeviceTitle(session: WaterSessionSnapshot): String =
    session.deviceName.trim().ifBlank { "设备 ${session.deviceId}" }

internal fun channelLabel(channel: WaterChannel): String = when (channel) {
    WaterChannel.CLOUD_4G -> "4G 云端主通道"
    WaterChannel.BLE_FALLBACK -> "BLE 弱网兜底"
}

internal fun liveElapsedSeconds(session: WaterSessionSnapshot, nowMillis: Long): Long {
    val base = session.elapsedSeconds.coerceAtLeast(0L)
    if (session.startedAtEpochMillis <= 0L) return base
    val derived = ((nowMillis - session.startedAtEpochMillis) / 1_000L)
        .coerceIn(0L, MAX_LIVE_DISPLAY_SECONDS)
    return maxOf(base, derived)
}

internal fun stopTriggerLabel(trigger: WaterStopTrigger): String = when (trigger) {
    WaterStopTrigger.APP_BUTTON -> "App 按钮停水"
    WaterStopTrigger.DEVICE_PHYSICAL_BUTTON -> "机身物理按键停水"
    WaterStopTrigger.UNKNOWN -> "未知停水来源"
}
