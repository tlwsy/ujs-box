package com.ujsbox.feature.quzhi

internal fun String.asciiDigits(size: Int) = length == size && all { it in '0'..'9' }

object BathCodePolicy {
    fun validPrefix(prefix: String): Boolean = prefix.asciiDigits(5) && prefix.windowed(3).none {
        val delta = it[1] - it[0]
        delta in -1..1 && it[2] - it[1] == delta
    }

    internal fun prefixKey(phone: String, projectId: String) = "prefix.$phone.$projectId"

    internal fun resolve(random: String?, enabled: Boolean, prefix: String?, synced: Long): BathCode {
        val validPrefix = prefix?.takeIf { it.asciiDigits(5) }
        val status = when {
            random.isNullOrBlank() -> BathCodeStatus.UNSET
            !random.asciiDigits(8) && !random.asciiDigits(3) -> BathCodeStatus.INVALID
            !enabled -> BathCodeStatus.DISABLED
            random.length == 3 && validPrefix == null -> BathCodeStatus.NEEDS_PREFIX
            else -> BathCodeStatus.ENABLED
        }
        val full = if (status != BathCodeStatus.ENABLED) null
            else if (random!!.length == 8) random else validPrefix + random
        return BathCode(status, full, random.takeIf { status == BathCodeStatus.NEEDS_PREFIX }, lastSyncedEpochMillis = synced)
    }
}

internal fun BathDashboard.headline(): BathHeadlineSnapshot {
    val logs = listOf(logistics.ledger, dryer.ledger).filter { it.balanceFen != null }
    return BathHeadlineSnapshot(
        available = logistics.account == BathAccountStatus.SIGNED_IN || dryer.account == BathAccountStatus.SIGNED_IN,
        logisticsBalanceFen = logistics.ledger.balanceFen,
        campusBalanceFen = dryer.ledger.balanceFen,
        isLowBalance = alerts.alertsEnabled && logs.any { it.balanceFen!! <= alerts.lowBalanceThresholdFen },
        isFromCache = logs.any { it.isFromCache },
        lastSyncedEpochMillis = logs.mapNotNull { it.lastSyncedEpochMillis }.minOrNull(),
    )
}
