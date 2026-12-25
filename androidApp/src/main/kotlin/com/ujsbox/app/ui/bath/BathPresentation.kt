package com.ujsbox.app.ui.bath

import com.ujsbox.feature.quzhi.BathAccountStatus
import com.ujsbox.feature.quzhi.BathBalanceSource
import com.ujsbox.feature.quzhi.BathBillKind
import com.ujsbox.feature.quzhi.BathCode
import com.ujsbox.feature.quzhi.BathCodePolicy
import com.ujsbox.feature.quzhi.BathCodeStatus
import com.ujsbox.feature.quzhi.BathSource
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

private val bathCampusZone = ZoneId.of("Asia/Shanghai")
private val bathSyncFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.CHINA)

internal fun formatBathYuanFromFen(fen: Long?): String {
    if (fen == null) return "—"
    val absValue = if (fen == Long.MIN_VALUE) return "—" else abs(fen)
    val yuan = absValue / 100
    val cents = absValue % 100
    val sign = if (fen < 0) "-" else ""
    return "$sign¥$yuan.${cents.toString().padStart(2, '0')}"
}

internal fun formatBathSignedAmountFen(fen: Long?): String {
    if (fen == null || fen == Long.MIN_VALUE) return "—"
    val absValue = abs(fen)
    val yuan = absValue / 100
    val cents = absValue % 100
    val sign = when {
        fen > 0 -> "+"
        fen < 0 -> "-"
        else -> ""
    }
    return "${sign}¥$yuan.${cents.toString().padStart(2, '0')}"
}

internal fun formatBathCodeGrouped(code: String): String {
    val clean = code.trim()
    return if (clean.length == 8) "${clean.take(5)} ${clean.drop(5)}" else clean
}

internal fun formatBathSyncedTime(epochMillis: Long?): String? {
    if (epochMillis == null || epochMillis <= 0L) return null
    return runCatching {
        Instant.ofEpochMilli(epochMillis).atZone(bathCampusZone).format(bathSyncFormatter)
    }.getOrNull()
}

internal fun bathBalanceSourceLabel(source: BathBalanceSource?): String = when (source) {
    BathBalanceSource.WALLET -> "账户余额"
    BathBalanceSource.LAST_TRANSACTION -> "最近流水余额"
    null -> "账户余额"
}

internal fun bathSourceLabel(source: BathSource): String = when (source) {
    BathSource.LOGISTICS -> "趣智后勤"
    BathSource.CAMPUS -> "趣智校园"
}

internal fun bathBillKindLabel(kind: BathBillKind): String = when (kind) {
    BathBillKind.BATH -> "洗浴"
    BathBillKind.DRYER -> "吹风机"
    BathBillKind.WATER_HEATER -> "热水器"
    BathBillKind.RECHARGE -> "充值"
    BathBillKind.REFUND -> "退款"
    BathBillKind.OTHER -> "其他"
}

internal fun bathAccountStatusLabel(status: BathAccountStatus): String = when (status) {
    BathAccountStatus.SIGNED_IN -> "已登录"
    BathAccountStatus.SIGNED_OUT -> "未登录"
    BathAccountStatus.EXPIRED -> "登录已失效"
}

internal fun isFreshDisplayableBathCode(
    account: BathAccountStatus,
    code: BathCode,
    busy: Boolean,
): Boolean = account == BathAccountStatus.SIGNED_IN &&
    !busy &&
    code.status == BathCodeStatus.ENABLED &&
    !code.isFromCache &&
    !code.fullCode.isNullOrBlank()

internal fun validateBathPrefixInput(prefix: String, confirm: String? = null): String? {
    if (prefix.length < 5) return "请输入 5 位数字"
    if (!prefix.all { it in '0'..'9' }) return "仅支持 0–9 半角数字"
    if (confirm != null && prefix != confirm) return "两次输入的 5 位前缀不一致"
    if (!BathCodePolicy.validPrefix(prefix)) {
        return "不能包含 3 位连续相同、递增或递减数字（如 111、123、321）"
    }
    return null
}

internal fun formatBathBillTime(raw: String?): String {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return "时间未知"
    if (text.length == 14 && text.all { it in '0'..'9' }) {
        return "${text.substring(0, 4)}-${text.substring(4, 6)}-${text.substring(6, 8)} ${text.substring(8, 10)}:${text.substring(10, 12)}"
    }
    return text.take(16)
}
