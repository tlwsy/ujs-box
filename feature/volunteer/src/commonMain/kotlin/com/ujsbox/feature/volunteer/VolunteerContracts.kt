package com.ujsbox.feature.volunteer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ujsbox.core.common.DomainError
import com.ujsbox.core.storage.SecureStorage
import com.ujsbox.schoolauth.CampusSessionClient
import com.ujsbox.schoolauth.CAMPUS_SESSION_EXPIRED_NOTICE
import com.ujsbox.schoolauth.CampusAuthSessionState
import com.ujsbox.schoolauth.CampusFailure
import com.ujsbox.schoolauth.VpnConflictException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class VolunteerUiState(
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val error: DomainError? = null,
    val summary: VolunteerSummary? = null,
    val activities: List<VolunteerActivity> = emptyList(),
    val query: String = "",
    val year: String = "",
    val level: String = "",
    val selected: VolunteerActivity? = null,
) {
    // Search affects the detail subtotal, never the dashboard or the set of available filters.
    val filteredSubtotal: VolunteerGroupSubtotal get() =
        VolunteerGroupSubtotal("当前筛选", activities.size, activities.sumOf { it.durationCentiHours })
    override fun toString() = "VolunteerUiState(loading=$loading, refreshing=$refreshing, count=${activities.size})"
}

internal sealed interface VolunteerUiEvent {
    data class Refresh(val ignore: Boolean) : VolunteerUiEvent
    data class Search(val query: String) : VolunteerUiEvent
    data class SelectYear(val year: String) : VolunteerUiEvent
    data class SelectLevel(val level: String) : VolunteerUiEvent
    data class SelectActivity(val id: String) : VolunteerUiEvent
    data class UpdateGoal(val hours: String) : VolunteerUiEvent
}

class VolunteerViewModel internal constructor(
    private val repository: VolunteerRepository,
    dispatcher: CoroutineDispatcher,
) : ViewModel(CoroutineScope(SupervisorJob() + dispatcher)) {
    constructor(client: CampusSessionClient, storage: SecureStorage) :
        this(DefaultVolunteerRepository(client, storage), Dispatchers.Main.immediate)

    private val screen = MutableStateFlow(VolunteerUiState())
    val state: StateFlow<VolunteerUiState> = screen.asStateFlow()
    private val badge = MutableStateFlow(VolunteerHeadlineSnapshot())
    val headline: StateFlow<VolunteerHeadlineSnapshot> = badge.asStateFlow()

    private var session: VolunteerSession? = null
    private var request: Job? = null
    private var all = emptyList<VolunteerActivity>()
    private val goalLock = Mutex()
    private var updatedGoal: Int? = null
    private val invalidGoal = DomainError.ParseFailure("请输入大于零的目标时长")

    init {
        viewModelScope.launch {
            val sessions = try { repository.sessions() }
            catch (cancel: CancellationException) { throw cancel }
            catch (e: Exception) { fail(e); return@launch }
            sessions.collect { next ->
                val signedOut = session?.active == true && !next.active
                session = next
                all = emptyList()
                updatedGoal = null
                badge.value = VolunteerHeadlineSnapshot()
                screen.value = VolunteerUiState(loading = next.active, error = when (next.auth) {
                    CampusAuthSessionState.Expired -> DomainError.AuthExpired(CAMPUS_SESSION_EXPIRED_NOTICE)
                    else -> null
                })
                load(next, ignore = false, signedOut = signedOut)
            }
        }
    }

    fun refresh(ignore: Boolean) = onEvent(VolunteerUiEvent.Refresh(ignore))
    fun search(query: String) = onEvent(VolunteerUiEvent.Search(query))
    fun selectYear(year: String) = onEvent(VolunteerUiEvent.SelectYear(year))
    fun selectLevel(level: String) = onEvent(VolunteerUiEvent.SelectLevel(level))
    fun selectActivity(id: String) = onEvent(VolunteerUiEvent.SelectActivity(id))
    fun updateGoal(hours: String) = onEvent(VolunteerUiEvent.UpdateGoal(hours))

    private fun onEvent(event: VolunteerUiEvent) {
        val owner = session ?: return
        if (!current(owner)) return
        if (!owner.active && (!owner.offline || event is VolunteerUiEvent.UpdateGoal || event is VolunteerUiEvent.Refresh)) {
            screen.value = screen.value.copy(error = DomainError.AuthExpired(if (owner.auth == CampusAuthSessionState.Expired)
                CAMPUS_SESSION_EXPIRED_NOTICE else "请重新连接校园账号"))
            return
        }
        val ui = screen.value
        when (event) {
            is VolunteerUiEvent.Refresh -> load(owner, event.ignore)
            is VolunteerUiEvent.Search -> filter(ui.copy(query = event.query))
            is VolunteerUiEvent.SelectYear -> filter(ui.copy(year = event.year))
            is VolunteerUiEvent.SelectLevel -> filter(ui.copy(level = event.level))
            is VolunteerUiEvent.SelectActivity -> screen.value = ui.copy(selected = ui.activities.find { it.id == event.id })
            is VolunteerUiEvent.UpdateGoal -> saveGoal(owner, event.hours)
        }
    }

    private fun current(owner: VolunteerSession) = session === owner && repository.currentSession() == owner

    private fun filter(ui: VolunteerUiState) {
        val keyword = ui.query.trim()
        val visible = all.filter {
            (ui.year.isEmpty() || it.academicYearLabel == ui.year) &&
                (ui.level.isEmpty() || it.levelLabel == ui.level) && it.title.contains(keyword, ignoreCase = true)
        }
        screen.value = ui.copy(activities = visible, selected = ui.selected?.let { old -> visible.find { it.id == old.id } })
    }

    private fun load(owner: VolunteerSession, ignore: Boolean, signedOut: Boolean = false) {
        request?.cancel()
        request = viewModelScope.launch {
            val empty = screen.value.summary == null
            if (owner.active) screen.value = screen.value.copy(loading = empty, refreshing = !empty, error = null)
            if (empty) {
                try {
                    val cached = repository.restore(owner, signedOut)
                    if (cached != null && current(owner)) present(cached)
                } catch (e: Exception) {
                    if (current(owner)) fail(e)
                }
            }
            if (!owner.active || !current(owner)) return@launch
            try {
                val fresh = repository.refresh(owner, ignore)
                if (current(owner)) present(fresh)
            } catch (e: Exception) {
                if (current(owner)) fail(e)
            }
        }
    }

    private fun present(data: VolunteerSnapshot) {
        all = data.activities
        val summary = updatedGoal?.let { data.summary.copy(targetCentiHours = it) } ?: data.summary
        badge.value = VolunteerHeadlineSnapshot(summary, all.maxByOrNull { it.endDate.ifEmpty { it.startDate } })
        filter(screen.value.copy(loading = false, refreshing = summary.fromCache && session?.active == true, error = null, summary = summary))
    }

    private fun saveGoal(owner: VolunteerSession, hours: String) {
        val target = VolunteerDurationParser.parse(hours)
        if (target == null || target <= 0) {
            screen.value = screen.value.copy(error = invalidGoal)
            return
        }
        viewModelScope.launch {
            goalLock.withLock {
                if (!current(owner)) return@withLock
                try {
                    repository.updateGoal(owner, target)
                    if (!current(owner)) return@withLock
                    updatedGoal = target
                    val ui = screen.value
                    val summary = ui.summary?.copy(targetCentiHours = target)
                    badge.value = badge.value.copy(summary = summary)
                    screen.value = ui.copy(summary = summary, error = ui.error?.takeUnless { it == invalidGoal })
                } catch (e: Exception) {
                    if (current(owner)) screen.value = screen.value.copy(error = errorOf(e))
                }
            }
        }
    }

    private fun fail(e: Exception) {
        val error = errorOf(e)
        val ui = screen.value
        val cached = ui.summary?.copy(fromCache = true)
        badge.value = badge.value.copy(summary = cached)
        screen.value = ui.copy(loading = false, refreshing = false, error = error, summary = cached)
    }

    private fun errorOf(e: Exception): DomainError = when (e) {
        is CancellationException -> throw e
        is CampusFailure -> e.error
        is VpnConflictException -> DomainError.VpnConflict("志愿服务暂不可达，请检查 VPN 或代理", e.canIgnore)
        else -> DomainError.Unknown("志愿服务或本机安全存储暂不可用")
    }
}
