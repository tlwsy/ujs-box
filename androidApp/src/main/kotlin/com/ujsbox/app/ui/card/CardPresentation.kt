package com.ujsbox.app.ui.card

import com.ujsbox.app.design.UjsDynamicCodeState
import com.ujsbox.feature.card.BillDirectionFilter
import com.ujsbox.feature.card.CardSection
import com.ujsbox.feature.card.PaymentCodeUiState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

internal val cardZone = ZoneId.of("Asia/Shanghai")
internal val cardSyncFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.CHINA)
internal val dormStepLabels = listOf("选择校区", "选择区域", "选择楼栋", "选择房间")

internal fun PaymentCodeUiState.toDynamicCodeState(): UjsDynamicCodeState = when (this) {
    PaymentCodeUiState.Hidden -> UjsDynamicCodeState.Hidden
    PaymentCodeUiState.Loading -> UjsDynamicCodeState.Loading("正在获取实时付款码…")
    is PaymentCodeUiState.Ready -> UjsDynamicCodeState.Ready(
        codeValue = codeValue,
        subtitle = methodName,
        remainingSeconds = remainingSeconds,
        totalSeconds = totalSeconds,
    )
    is PaymentCodeUiState.Expired -> UjsDynamicCodeState.Expired(reason)
    is PaymentCodeUiState.Error -> UjsDynamicCodeState.Error(error)
}

internal fun CardSection.label(): String = when (this) {
    CardSection.OVERVIEW -> "概览"
    CardSection.BILLS -> "账单"
    CardSection.ELECTRICITY -> "电费"
}

internal fun BillDirectionFilter.label(): String = when (this) {
    BillDirectionFilter.ALL -> "全部"
    BillDirectionFilter.EXPENSE -> "支出"
    BillDirectionFilter.INCOME -> "收入"
}

internal fun formatYuanFromFen(fen: Long): String {
    val negative = fen < 0
    val absFen = abs(fen)
    val yuan = absFen / 100
    val cents = (absFen % 100).toString().padStart(2, '0')
    return if (negative) "-$yuan.$cents" else "$yuan.$cents"
}

internal fun formatBillAmount(amountFen: Long?, direction: BillDirectionFilter): String {
    if (amountFen == null) return "—"
    val prefix = when (direction) {
        BillDirectionFilter.INCOME -> "+"
        BillDirectionFilter.EXPENSE -> "−"
        BillDirectionFilter.ALL -> ""
    }
    return "$prefix¥${formatYuanFromFen(abs(amountFen))}"
}

internal fun formatKwh(kwh: Double): String {
    val rounded = (kwh * 10.0).roundToLong() / 10.0
    return if (rounded == rounded.toLong().toDouble()) "${rounded.toLong()}" else String.format(Locale.US, "%.1f", rounded)
}

internal fun formatDays(days: Double): String {
    val rounded = (days * 10.0).roundToLong() / 10.0
    return if (rounded >= 10.0 || rounded == rounded.toLong().toDouble()) "${rounded.roundToLong()}" else String.format(Locale.US, "%.1f", rounded)
}

internal fun formatEpochTime(epochMillis: Long): String = runCatching {
    Instant.ofEpochMilli(epochMillis).atZone(cardZone).format(cardSyncFormatter)
}.getOrDefault("")
