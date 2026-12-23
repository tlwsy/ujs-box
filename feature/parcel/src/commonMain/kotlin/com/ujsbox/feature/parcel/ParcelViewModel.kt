package com.ujsbox.feature.parcel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ujsbox.core.common.DomainError
import com.ujsbox.core.common.ModuleAvailability
import com.ujsbox.feature.parcel.ParcelUiState.Content
import com.ujsbox.feature.parcel.ParcelWebSessionPhase.IDLE
import com.ujsbox.feature.parcel.ParcelWebSessionPhase.READY
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import kotlin.time.Clock

private const val SOON_MS = 48L * 3_600_000
private const val OVERDUE_MS = 72L * 3_600_000

class ParcelViewModel internal constructor(
    private val entry: ParcelModuleEntry,
    private val repository: ParcelRepository,
    private val nowEpochMillis: () -> Long,
    testScope: CoroutineScope?,
) : ViewModel() {
    constructor(entry: ParcelModuleEntry, repository: ParcelRepository) :
        this(entry, repository, { Clock.System.now().toEpochMilliseconds() }, null)

    private val scope = testScope ?: viewModelScope
    private val screen = MutableStateFlow<ParcelUiState>(ParcelUiState.Loading)
    private val summary = MutableStateFlow(ParcelHeadlineSnapshot(0, 0, null, false))
    val state: StateFlow<ParcelUiState> = screen.asStateFlow()
    val headline: StateFlow<ParcelHeadlineSnapshot> = summary.asStateFlow()
    private var nextDeadline: Job? = null
    private var logoutToken = 0L
    // The native clear operation outlives Content when maintenance or a read error interrupts it.
    private var pendingLogoutToken: Long? = null
    private var deferredLogoutError: String? = null
    // Existing M1 shells manage foreground visibility themselves until they opt into this event.
    private var identityForegroundActive = true

    init {
        scope.launch { entry.availability.collect { refresh() } }
        scope.launch {
            repository.snapshot.collect { snapshot ->
                val content = screen.value as? Content
                if (snapshot != null && content != null && entry.availability.value == ModuleAvailability.Active) {
                    render(content, snapshot)
                }
            }
        }
    }

    fun previewSmsImport(rawText: String): List<ParsedParcelDraft> = ParcelSmsParser.parse(rawText)

    private fun refresh() {
        nextDeadline?.cancel()
        val availability = entry.availability.value
        if (availability is ModuleAvailability.Maintenance) {
            val notice = availability.notice
            screen.value = ParcelUiState.Maintenance(notice.copy(
                title = notice.title.ifBlank { "驿站取件维护中" },
                message = notice.message.ifBlank { "请稍后重试，或使用官方取件页面。" },
                originalServiceUrl = notice.originalServiceUrl?.takeIf(ParcelWebPolicy::isAllowedNavigationUrl)
                    ?: ParcelWebPolicy.TAOBAO_IDENTITY_URL,
            ))
            summary.value = ParcelHeadlineSnapshot(0, 0, null, true)
            return
        }
        try {
            repository.reload()
            val content = screen.value as? Content ?: Content(
                logoutRequestToken = logoutToken,
                isLoggingOutOfficialSession = pendingLogoutToken != null,
                inlineError = deferredLogoutError,
            )
            render(content, checkNotNull(repository.snapshot.value))
            deferredLogoutError = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            screen.value = ParcelUiState.Error(
                if (e is SerializationException) DomainError.ParseFailure("本地取件记录格式异常，无法读取")
                else DomainError.Unknown("无法读取本地取件记录，请重试")
            )
            summary.value = ParcelHeadlineSnapshot(0, 0, null, false)
        }
    }

    private fun render(content: Content, snapshot: ParcelSnapshot) {
        val now = nowEpochMillis()
        val (pending, picked) = snapshot.records.partition { it.status == ParcelPickupStatus.PENDING }
        var next = Long.MAX_VALUE
        val active = pending.map { record ->
            val age = now - record.arrivedAtEpochMillis
            val level = when {
                age >= OVERDUE_MS -> ParcelOverdueLevel.OVERDUE
                age >= SOON_MS -> {
                    next = minOf(next, OVERDUE_MS - age)
                    ParcelOverdueLevel.SOON
                }
                else -> {
                    next = minOf(next, SOON_MS - age)
                    ParcelOverdueLevel.NORMAL
                }
            }
            record.copy(overdueLevel = level)
        }.sortedByDescending { it.arrivedAtEpochMillis }
        val overdue = active.count { it.overdueLevel == ParcelOverdueLevel.OVERDUE }
        screen.value = content.copy(
            pendingParcels = active,
            pickedUpParcels = picked.sortedByDescending { it.pickedUpAtEpochMillis },
            stationGroups = active.groupBy { it.stationName }.map { ParcelStationGroup(it.key, it.value) },
            pendingCount = active.size, overdueCount = overdue, hasOfficialSessionHint = snapshot.hint,
        )
        summary.value = ParcelHeadlineSnapshot(active.size, overdue, active.firstOrNull(), false)
        nextDeadline?.cancel()
        if (next != Long.MAX_VALUE) nextDeadline = scope.launch {
            delay(next.coerceAtLeast(1))
            val latest = screen.value as? Content ?: return@launch
            repository.snapshot.value?.let { render(latest, it) }
        }
    }

    /** Both shells dispatch on the main thread. Web messages must be fixed local UI copy. */
    fun onEvent(event: ParcelUiEvent) {
        when (event) {
            ParcelUiEvent.Refresh -> return refresh()
            is ParcelUiEvent.SetIdentityForegroundActive -> {
                identityForegroundActive = event.active
                val content = screen.value as? Content ?: return
                if (!event.active) screen.value = content.withoutIdentity()
                return
            }
            is ParcelUiEvent.CompleteLogoutOfficialSession -> return completeLogout(event)
            else -> Unit
        }
        if (entry.availability.value != ModuleAvailability.Active) return
        val current = screen.value as? Content ?: return
        if (current.isLoggingOutOfficialSession) return
        try {
            when (event) {
                is ParcelUiEvent.SelectTab -> screen.value = current.copy(
                    activeTab = event.tab,
                    scanCodeVisible = current.scanCodeVisible && event.tab == ParcelTab.IDENTITY_CODE,
                )
                is ParcelUiEvent.SelectIdentitySource -> if (current.identitySource != event.source) {
                    screen.value = current.copy(identitySource = event.source, identityWebPhase = IDLE,
                        identityWebMessage = null, scanCodeVisible = false)
                }
                is ParcelUiEvent.ImportFromText -> add(previewSmsImport(event.rawText), ParcelRecordSource.SMS_PASTE, "")
                is ParcelUiEvent.AddManualParcel -> add(
                    listOf(ParsedParcelDraft(event.pickupCode, event.stationName, event.courier, event.shelfOrLocker)),
                    ParcelRecordSource.MANUAL, event.note,
                )
                is ParcelUiEvent.UpdateParcel -> {
                    if (ParcelSmsParser.normalizeCode(event.pickupCode).isBlank()) return feedback(error = "请输入取件码")
                    repository.update(event)
                    feedback("已更新取件记录")
                }
                is ParcelUiEvent.MarkPickedUp -> repository.setPickedUp(event.id, nowEpochMillis())
                is ParcelUiEvent.RestorePending -> repository.setPickedUp(event.id, null)
                is ParcelUiEvent.DeleteParcel -> repository.delete(event.id)
                ParcelUiEvent.ClearPickedUp -> repository.clearPickedUp()
                ParcelUiEvent.ToggleShowPickedUp -> screen.value = current.copy(showPickedUp = !current.showPickedUp)
                is ParcelUiEvent.ReportIdentityWebPhase -> {
                    if (!identityForegroundActive) return
                    screen.value = current.copy(identityWebPhase = event.phase, identityWebMessage = event.message,
                        scanCodeVisible = event.phase == READY && current.scanCodeVisible)
                    if (event.phase == READY) repository.setHint(true)
                }
                is ParcelUiEvent.ReportOfficialParcelsPhase -> {
                    screen.value = current.copy(officialParcelsPhase = event.phase, officialParcelsMessage = event.message)
                    if (event.phase == READY) repository.setHint(true)
                }
                is ParcelUiEvent.ReportScanCodeVisibility -> screen.value = current.copy(
                    scanCodeVisible = identityForegroundActive && event.visible &&
                        current.activeTab == ParcelTab.IDENTITY_CODE && current.identityWebPhase == READY,
                )
                ParcelUiEvent.RequestLogoutOfficialSession -> {
                    pendingLogoutToken = ++logoutToken
                    screen.value = current.withoutIdentity().copy(
                        logoutRequestToken = logoutToken, isLoggingOutOfficialSession = true,
                        officialParcelsPhase = IDLE, officialParcelsMessage = null,
                        inlineNotice = null, inlineError = null,
                    )
                }
                ParcelUiEvent.DismissNotice -> feedback()
                ParcelUiEvent.Refresh, is ParcelUiEvent.SetIdentityForegroundActive,
                is ParcelUiEvent.CompleteLogoutOfficialSession -> Unit // handled before the availability gate
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            feedback(error = "本地数据保存失败，请重试")
        }
    }

    private fun Content.withoutIdentity() = copy(
        identityWebPhase = IDLE, identityWebMessage = null, scanCodeVisible = false,
    )

    private fun completeLogout(event: ParcelUiEvent.CompleteLogoutOfficialSession) {
        if (pendingLogoutToken != event.token) return
        pendingLogoutToken = null
        val failure = if (!event.success) {
            event.message ?: "退出登录失败，请重试"
        } else try {
            repository.setHint(false)
            null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            "官方网页已退出，本地登录提示未能更新"
        }
        val content = screen.value as? Content
        if (content == null) {
            deferredLogoutError = failure
        } else {
            screen.value = content.copy(
                isLoggingOutOfficialSession = false, hasOfficialSessionHint = !event.success && content.hasOfficialSessionHint,
                inlineError = failure, inlineNotice = if (failure == null) "已退出官方登录" else null,
            )
        }
    }

    private fun add(drafts: List<ParsedParcelDraft>, source: ParcelRecordSource, note: String) {
        if (drafts.isEmpty()) return feedback(error = "未识别到取件码，请检查内容或手动添加")
        if (drafts.any { ParcelSmsParser.normalizeCode(it.pickupCode).isBlank() }) return feedback(error = "请输入取件码")
        val result = repository.add(drafts, source, note, nowEpochMillis())
        val skipped = if (result.skipped == 0) "" else "，已跳过 ${result.skipped} 条重复记录"
        feedback("已添加 ${result.added} 条取件记录$skipped")
    }

    private fun feedback(notice: String? = null, error: String? = null) {
        val content = screen.value as? Content ?: return
        screen.value = content.copy(inlineNotice = notice, inlineError = error)
    }
}
