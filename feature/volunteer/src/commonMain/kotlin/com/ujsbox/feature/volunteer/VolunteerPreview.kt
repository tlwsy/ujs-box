package com.ujsbox.feature.volunteer

import androidx.lifecycle.viewModelScope
import com.ujsbox.core.common.DomainError
import com.ujsbox.schoolauth.CampusAuthSessionState
import com.ujsbox.schoolauth.CampusFailure
import com.ujsbox.schoolauth.CampusNetworkMode
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.time.Clock

enum class VolunteerPreset { CONTENT, EMPTY, LOADING, ERROR, VPN_CONFLICT, OFFLINE }

/** Owns a separate view model for the debug panel; it has no client, account or storage handles. */
class VolunteerPreview internal constructor(dispatcher: CoroutineDispatcher) {
    constructor() : this(Dispatchers.Main.immediate)
    private val source = SampleVolunteerRepository()
    val viewModel = VolunteerViewModel(source, dispatcher)
    fun select(preset: VolunteerPreset) = source.select(preset)
    fun close() = viewModel.viewModelScope.cancel()
}

private class SampleVolunteerRepository : VolunteerRepository {
    private val samples = VolunteerResponseParser().parse("""{"code":"0","datas":{"cyhdxxcxbg":{"totalSize":4,"rows":[
        {"HDMC":"校园迎新引导","KSRQ":"2026-09-05","JSRQ":"2026-09-06","JBDM_DISPLAY":"校级","SC":"12h"},
        {"HDMC":"图书馆整理书架","KSRQ":"2026-04-23","JBDM_DISPLAY":"院级","SC":"90分钟"},
        {"HDMC":"校园环保志愿活动","KSRQ":"2025-11-02","JBDM_DISPLAY":"院级","SC":"3.5 小时"},
        {"HDMC":"社区服务","SC":"待确认"}
    ]}}}""", 1).rows
    private var goal = 4000
    private var preset = VolunteerPreset.CONTENT
    private val states = MutableStateFlow(context())
    private fun context() = VolunteerSession(preset.name, CampusAuthSessionState.Authenticated, CampusNetworkMode.AUTO)
    fun select(value: VolunteerPreset) {
        preset = value
        states.value = context()
    }
    override fun currentSession() = states.value
    override suspend fun sessions() = states
    override suspend fun updateGoal(session: VolunteerSession, target: Int) { goal = target }
    private fun snapshot(cached: Boolean): VolunteerSnapshot {
        val rows = if (preset == VolunteerPreset.EMPTY) emptyList() else samples
        return VolunteerSnapshot(rows, VolunteerSummaryCalculator.calculate(rows, goal, Clock.System.now().toEpochMilliseconds(), cached))
    }
    override suspend fun restore(session: VolunteerSession, signedOut: Boolean) =
        if (preset == VolunteerPreset.OFFLINE) snapshot(true) else null
    override suspend fun refresh(session: VolunteerSession, ignore: Boolean): VolunteerSnapshot {
        when (preset) {
            VolunteerPreset.LOADING -> awaitCancellation()
            VolunteerPreset.ERROR, VolunteerPreset.OFFLINE -> throw CampusFailure(DomainError.NetworkUnavailable)
            VolunteerPreset.VPN_CONFLICT -> if (!ignore) throw CampusFailure(DomainError.VpnConflict("请检查网络连接", true))
            else -> Unit
        }
        return snapshot(false)
    }
}
