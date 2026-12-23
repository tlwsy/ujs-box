package com.ujsbox.feature.library

import kotlinx.serialization.Serializable

enum class LibraryAlertKind { CHECK_IN_DEADLINE, AWAY_RETURN_DEADLINE }

data class LibraryAlert(
    val key: String, val kind: LibraryAlertKind, val fireAtMillis: Long,
    val validUntilMillis: Long, val title: String, val body: String,
)

data class LibraryReminderPlan(val ready: Boolean = false, val alerts: List<LibraryAlert> = emptyList())

@Serializable
data class LibraryReminderSettings(val enabled: Boolean = true, val leadMinutesBeforeDeadline: Int = 10) {
    internal fun sanitized() = copy(leadMinutesBeforeDeadline = leadMinutesBeforeDeadline.coerceIn(5, 25))
}

internal object LibraryReminderPlanner {
    private val clear = LibraryReminderPlan(ready = true)

    fun plan(state: LibraryUiState, now: Long): LibraryReminderPlan {
        if (state is LibraryUiState.Loading) return LibraryReminderPlan()
        if (state !is LibraryUiState.Content || state.fromCache || !state.reminderSettings.enabled) return clear
        val reservation = state.currentReservation ?: return clear
        val deadline = reservation.deadlineEpochMillis?.takeIf { it > now } ?: return clear
        val kind = when (reservation.phase) {
            LibraryReservationPhase.PENDING_CHECKIN, LibraryReservationPhase.PRERESERVED -> LibraryAlertKind.CHECK_IN_DEADLINE
            LibraryReservationPhase.AWAY -> LibraryAlertKind.AWAY_RETURN_DEADLINE
            else -> return clear
        }
        val checkIn = kind == LibraryAlertKind.CHECK_IN_DEADLINE
        val lead = state.reminderSettings.sanitized().leadMinutesBeforeDeadline
        val alerts = listOf(lead, 5).distinct().mapNotNull { minutes ->
            val fire = deadline - minutes * 60_000L
            if (fire <= now) return@mapNotNull null
            LibraryAlert(
                "library.${kind.name}.$minutes", kind, fire, deadline,
                if (checkIn) "图书馆签到提醒" else "图书馆暂离返回提醒",
                if (checkIn) "距离签到截止还有 $minutes 分钟，请及时到馆刷闸机或扫码签到"
                else "距离暂离结束还有 $minutes 分钟，请及时返回座位并确认状态",
            )
        }
        return LibraryReminderPlan(true, alerts)
    }
}
