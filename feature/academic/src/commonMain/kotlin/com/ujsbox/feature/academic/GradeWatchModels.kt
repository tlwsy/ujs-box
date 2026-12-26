package com.ujsbox.feature.academic

import kotlinx.serialization.Serializable

@Serializable
enum class GradeWatchCadence { SMART, MINUTES_30, HOURS_1, HOURS_3, HOURS_6 }

@Serializable
data class GradeWatchSettings(
    val enabled: Boolean = false,
    val cadence: GradeWatchCadence = GradeWatchCadence.SMART,
    val showScoreInNotification: Boolean = false,
    val quietHoursEnabled: Boolean = true,
)

@Serializable
enum class GradeWatchPhase { DISABLED, ACTIVE, SESSION_EXPIRED, EVALUATION_BLOCKED, VPN_CONFLICT, ERROR }

@Serializable
data class GradeReleaseItem(
    val recordKey: String, val courseId: String, val courseName: String, val termLabel: String,
    val credit: Double, val scoreText: String, val gradePoint: Double?, val isPassed: Boolean,
    val isScoreUpdate: Boolean = false, val detectedAtEpochMillis: Long,
)

@Serializable
data class GradeWatchStatus(
    val phase: GradeWatchPhase = GradeWatchPhase.DISABLED,
    val baselineInitialized: Boolean = false,
    val lastCheckedAtEpochMillis: Long? = null,
    val lastSucceededAtEpochMillis: Long? = null,
    val nextRecommendedCheckAtEpochMillis: Long? = null,
    val effectiveIntervalMinutes: Int = 360,
    val isPeakSeason: Boolean = false,
    val lastErrorMessage: String? = null,
    val sessionExpiredNotified: Boolean = false,
    val unseenNewGradeKeys: List<String> = emptyList(),
    val recentNewGrades: List<GradeReleaseItem> = emptyList(),
)

data class GradeWatchUiState(
    val settings: GradeWatchSettings = GradeWatchSettings(),
    val status: GradeWatchStatus = GradeWatchStatus(),
    val focusedRecordKey: String? = null,
    val ready: Boolean = false,
) {
    val shouldRunBackgroundChecks: Boolean get() = settings.enabled &&
        status.phase != GradeWatchPhase.SESSION_EXPIRED && status.phase != GradeWatchPhase.DISABLED
    val recommendedIntervalMinutes: Int get() = status.effectiveIntervalMinutes.coerceIn(30, 360)
}

@Serializable
data class GradeAlertNotification(
    val id: String, val title: String, val body: String, val deepLink: String,
    val isSessionExpired: Boolean = false,
    val highlightedRecordKeys: List<String> = emptyList(),
)

enum class GradeWatchCheckSource { BACKGROUND, FOREGROUND_AUTO, MANUAL }

sealed interface GradeWatchCheckOutcome {
    val notification: GradeAlertNotification? get() = null

    data object Disabled : GradeWatchCheckOutcome
    data object SkippedQuietOrThrottled : GradeWatchCheckOutcome
    data object BaselineInitialized : GradeWatchCheckOutcome
    data object NoChanges : GradeWatchCheckOutcome
    data class NewGradesFound(
        val items: List<GradeReleaseItem>, override val notification: GradeAlertNotification,
    ) : GradeWatchCheckOutcome
    data class SessionExpired(
        val shouldNotifyUser: Boolean, override val notification: GradeAlertNotification?,
    ) : GradeWatchCheckOutcome
    data object EvaluationBlocked : GradeWatchCheckOutcome
    data object VpnConflict : GradeWatchCheckOutcome
    data class TransientFailure(val message: String) : GradeWatchCheckOutcome
}
