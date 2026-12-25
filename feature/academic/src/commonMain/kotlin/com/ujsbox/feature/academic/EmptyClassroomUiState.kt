package com.ujsbox.feature.academic

import com.ujsbox.core.common.DomainError

sealed interface EmptyClassroomUiState {
    data object Loading : EmptyClassroomUiState

    data class Empty(
        val title: String,
        val message: String,
        val filter: EmptyClassroomFilterState,
        val updatedAtEpochMillis: Long? = null,
        val fromCache: Boolean = false,
        val recommendation: StudyRecommendation? = null,
    ) : EmptyClassroomUiState

    data class Error(
        val error: DomainError,
        val message: String,
        val canRetry: Boolean = true,
        val filter: EmptyClassroomFilterState? = null,
    ) : EmptyClassroomUiState

    data class VpnConflict(
        val error: DomainError.VpnConflict,
        val filter: EmptyClassroomFilterState? = null,
    ) : EmptyClassroomUiState

    data class Content(
        val filter: EmptyClassroomFilterState,
        val rooms: List<EmptyClassroomItem>,
        val totalMatchedCount: Int,
        val allFetchedCount: Int,
        val dataSourceLabel: String = "正方教务排课数据",
        val disclaimerText: String = "调课、考试或临时活动借用可能未反映在排课中，请以现场为准",
        val updatedAtEpochMillis: Long?,
        val fromCache: Boolean,
        val isRefreshing: Boolean,
        val availabilityProbed: Boolean,
        val inlineWarning: String?,
        val recommendation: StudyRecommendation? = null,
    ) : EmptyClassroomUiState
}
