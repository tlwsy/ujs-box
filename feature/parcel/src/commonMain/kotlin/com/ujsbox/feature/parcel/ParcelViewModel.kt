package com.ujsbox.feature.parcel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ujsbox.core.common.DomainError
import com.ujsbox.core.common.ModuleAvailability
import com.ujsbox.feature.parcel.ParcelIdentityDisplayMode.H5_FALLBACK
import com.ujsbox.feature.parcel.ParcelIdentityDisplayMode.NATIVE
import com.ujsbox.feature.parcel.ParcelNativeIdentityPhase.LOADING
import com.ujsbox.feature.parcel.ParcelNativeIdentityPhase.LOGIN_REQUIRED
import com.ujsbox.feature.parcel.ParcelUiState.Content
import com.ujsbox.feature.parcel.ParcelWebSessionPhase.IDLE
import com.ujsbox.feature.parcel.ParcelWebSessionPhase.READY
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlin.time.Clock

private const val SOON_MS = 48L * 3_600_000
private const val OVERDUE_MS = 72L * 3_600_000
private const val LOGOUT_CONFIRMATION_TIMEOUT_MS = 4_000L

private class ParcelLogoutReceipt(val token: Long) {
    var nativeCleared = false
    var webCleared = false
}

class ParcelViewModel internal constructor(
    private val entry: ParcelModuleEntry,
    private val repository: ParcelRepository,
    private val nativeGateway: ParcelNativeGateway,
    private val nowEpochMillis: () -> Long,
    testScope: CoroutineScope?,
) : ViewModel() {
    internal constructor(
        entry: ParcelModuleEntry,
        repository: ParcelRepository,
        nowEpochMillis: () -> Long,
        testScope: CoroutineScope?,
    ) : this(entry, repository, NoOpParcelNativeGateway, nowEpochMillis, testScope)

    constructor(
        entry: ParcelModuleEntry,
        repository: ParcelRepository,
        nativeGateway: ParcelNativeGateway = NoOpParcelNativeGateway,
    ) : this(entry, repository, nativeGateway, { Clock.System.now().toEpochMilliseconds() }, null)

    private val scope = testScope ?: viewModelScope
    private val screen = MutableStateFlow<ParcelUiState>(ParcelUiState.Loading)
    private val summary = MutableStateFlow(ParcelHeadlineSnapshot(0, 0, null, false))
    private val reminders = MutableStateFlow(ParcelReminderPlan(ready = false, alerts = emptyList()))
    private val widget = MutableStateFlow<ParcelWidgetSnapshot?>(null)
    val state: StateFlow<ParcelUiState> = screen.asStateFlow()
    val headline: StateFlow<ParcelHeadlineSnapshot> = summary.asStateFlow()
    val reminderPlan: StateFlow<ParcelReminderPlan> = reminders.asStateFlow()
    val widgetSnapshot: StateFlow<ParcelWidgetSnapshot?> = widget.asStateFlow()

    private val identity = ParcelIdentityCoordinator(scope, screen, repository, nativeGateway, nowEpochMillis)
    private val officialSync = ParcelOfficialSyncCoordinator(scope, screen, repository, nativeGateway, nowEpochMillis)
    private val waybillSearch = ParcelWaybillSearchCoordinator(
        scope, screen, repository, nativeGateway, nowEpochMillis, identity::stop,
    )

    private var nextDeadline: Job? = null
    private val sessionMutex = Mutex()
    private var clearSessionJob: Job? = null
    private var cookieImportJob: Job? = null
    private var bootstrapJob: Job? = null

    private var logoutToken = 0L
    private var logoutReceipt: ParcelLogoutReceipt? = null

    // The native clear operation outlives Content when maintenance or a read error interrupts it.
    private var pendingLogoutToken: Long? = null
    private var deferredLogoutError: String? = null
    private var bootstrappedNativeSession = false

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
            identity.stop()
            officialSync.cancelSync()
            waybillSearch.cancelSearch()
            officialSync.invalidateSilentResult()
            waybillSearch.invalidateSilentResult(clearQuery = false)
            val notice = availability.notice
            screen.value = ParcelUiState.Maintenance(
                notice.copy(
                    title = notice.title.ifBlank { "驿站取件维护中" },
                    message = notice.message.ifBlank { "请稍后重试，或使用官方取件页面。" },
                    originalServiceUrl = notice.originalServiceUrl?.takeIf(ParcelWebPolicy::isAllowedNavigationUrl)
                        ?: ParcelWebPolicy.TAOBAO_IDENTITY_URL,
                ),
            )
            summary.value = ParcelHeadlineSnapshot(0, 0, null, true)
            reminders.value = ParcelReminderPlan(ready = true, alerts = emptyList())
            widget.value = ParcelWidgetSnapshotBuilder.build(emptyList(), isMaintenance = true, nowEpochMillis = nowEpochMillis())
            return
        }
        try {
            repository.reload()
            val content = screen.value as? Content ?: Content(
                identityDisplayMode = if (nativeGateway === NoOpParcelNativeGateway) H5_FALLBACK else NATIVE,
                nativeIdentityPhase = LOGIN_REQUIRED,
                logoutRequestToken = logoutToken,
                isLoggingOutOfficialSession = pendingLogoutToken != null,
                inlineError = deferredLogoutError,
            )
            render(content, checkNotNull(repository.snapshot.value))
            if (pendingLogoutToken == null) deferredLogoutError = null
            bootstrapNativeSessionIfNeeded()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            identity.stop()
            screen.value = ParcelUiState.Error(
                if (e is SerializationException) DomainError.ParseFailure("本地取件记录格式异常，无法读取")
                else DomainError.Unknown("无法读取本地取件记录，请重试"),
            )
            summary.value = ParcelHeadlineSnapshot(0, 0, null, false)
        }
    }

    private fun bootstrapNativeSessionIfNeeded() {
        if (bootstrappedNativeSession || nativeGateway === NoOpParcelNativeGateway) return
        if (pendingLogoutToken != null) return
        bootstrappedNativeSession = true
        bootstrapJob?.cancel()
        bootstrapJob = scope.launch {
            clearSessionJob?.join()
            val hasSession = try {
                sessionMutex.withLock { nativeGateway.hasSession() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            ensureActive()
            val current = screen.value as? Content ?: return@launch
            if (current.isLoggingOutOfficialSession) return@launch
            if (!hasSession) {
                screen.value = current.copy(
                    hasNativeSession = false,
                    identityDisplayMode = NATIVE,
                    nativeIdentityPhase = LOGIN_REQUIRED,
                    nativeIdentityMessage = "登录淘宝账号后即可原生展示动态身份码，并自动同步待取包裹",
                )
                return@launch
            }
            screen.value = current.copy(
                hasNativeSession = true,
                identityDisplayMode = NATIVE,
            )
            if (identity.foregroundActive && current.activeTab == ParcelTab.IDENTITY_CODE) {
                identity.fetch(silent = false)
            }
            if (current.waybillSearch.query.isNotBlank() &&
                (current.waybillSearch.phase == ParcelWaybillSearchPhase.LOGIN_REQUIRED ||
                    current.waybillSearch.phase == ParcelWaybillSearchPhase.RISK_CONTROL)
            ) {
                waybillSearch.search(current.waybillSearch.query)
            }
            officialSync.sync(silent = true)
        }
    }

    private fun render(content: Content, snapshot: ParcelSnapshot) {
        val now = nowEpochMillis()
        val pending = snapshot.records.filter { it.status == ParcelPickupStatus.PENDING }
        val inTransit = snapshot.records.filter { it.status == ParcelPickupStatus.IN_TRANSIT }
            .sortedByDescending { it.arrivedAtEpochMillis }
        val picked = snapshot.records.filter { it.status == ParcelPickupStatus.PICKED_UP }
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
            inTransitParcels = inTransit,
            pickedUpParcels = picked.sortedByDescending { it.pickedUpAtEpochMillis },
            stationGroups = active.groupBy { it.stationName }.map { ParcelStationGroup(it.key, it.value) },
            pendingCount = active.size,
            inTransitCount = inTransit.size,
            overdueCount = overdue,
            overdueReminderEnabled = snapshot.reminderSettings.enabled,
            hasOfficialSessionHint = snapshot.hint,
            waybillSearch = content.waybillSearch.copy(recentWaybills = snapshot.recentWaybills),
        )
        summary.value = ParcelHeadlineSnapshot(
            pendingCount = active.size,
            overdueCount = overdue,
            latestParcel = active.firstOrNull(),
            isMaintenance = false,
            inTransitCount = inTransit.size,
            latestInTransit = inTransit.firstOrNull(),
        )
        reminders.value = ParcelReminderPlanner.buildPlan(
            records = snapshot.records,
            settings = snapshot.reminderSettings,
            nowEpochMillis = now,
        )
        widget.value = ParcelWidgetSnapshotBuilder.build(
            records = snapshot.records,
            isMaintenance = false,
            nowEpochMillis = now,
        )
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
                val wasActive = identity.foregroundActive
                identity.foregroundActive = event.active
                val content = screen.value as? Content ?: return
                if (!event.active) {
                    identity.stop()
                    screen.value = content.withoutIdentity()
                } else if (!wasActive && content.activeTab == ParcelTab.IDENTITY_CODE &&
                    content.identityDisplayMode == NATIVE && content.hasNativeSession &&
                    !content.isLoggingOutOfficialSession
                ) {
                    identity.fetch(silent = false)
                }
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
                is ParcelUiEvent.SelectTab -> {
                    if (event.tab != ParcelTab.IDENTITY_CODE) {
                        identity.stop()
                    }
                    val updated = current.copy(
                        activeTab = event.tab,
                        nativeIdentity = if (event.tab == ParcelTab.IDENTITY_CODE) current.nativeIdentity else NativeIdentityCodeState(),
                        scanCodeVisible = identity.computeScanVisibility(
                            activeTab = event.tab,
                            displayMode = current.identityDisplayMode,
                            nativePhase = current.nativeIdentityPhase,
                            nativeCode = if (event.tab == ParcelTab.IDENTITY_CODE) current.nativeIdentity else NativeIdentityCodeState(),
                            webPhase = current.identityWebPhase,
                            webVisible = current.scanCodeVisible,
                        ),
                    )
                    screen.value = updated
                    if (event.tab == ParcelTab.IDENTITY_CODE && identity.foregroundActive &&
                        updated.identityDisplayMode == NATIVE && updated.hasNativeSession
                    ) {
                        identity.fetch(silent = false)
                    }
                }
                is ParcelUiEvent.SelectIdentitySource -> if (current.identitySource != event.source) {
                    screen.value = current.copy(
                        identitySource = event.source,
                        identityWebPhase = IDLE,
                        identityWebMessage = null,
                        scanCodeVisible = if (current.identityDisplayMode == H5_FALLBACK) false else current.scanCodeVisible,
                    )
                }
                is ParcelUiEvent.SelectIdentityDisplayMode -> {
                    if (current.identityDisplayMode == event.mode) return
                    if (event.mode == NATIVE && nativeGateway !== NoOpParcelNativeGateway) {
                        screen.value = current.copy(identityDisplayMode = NATIVE, scanCodeVisible = false)
                        if (identity.foregroundActive && current.activeTab == ParcelTab.IDENTITY_CODE) {
                            identity.fetch(silent = false)
                        }
                    } else {
                        identity.stop()
                        screen.value = current.copy(
                            identityDisplayMode = H5_FALLBACK,
                            nativeIdentity = NativeIdentityCodeState(),
                            scanCodeVisible = false,
                        )
                    }
                }
                is ParcelUiEvent.SyncOfficialSessionCookies -> handleCookieSync(event.cookies)
                is ParcelUiEvent.ReportSilentIdentityResult -> identity.handleSilentResult(event)
                is ParcelUiEvent.ReportSilentParcelsResult -> officialSync.handleSilentResult(event)
                is ParcelUiEvent.UpdateWaybillQuery -> {
                    val trimmed = event.query.take(128)
                    val shouldResetPhase = trimmed.isBlank() &&
                        current.waybillSearch.phase != ParcelWaybillSearchPhase.SEARCHING
                    screen.value = current.copy(
                        waybillSearch = current.waybillSearch.copy(
                            query = trimmed,
                            phase = if (shouldResetPhase) ParcelWaybillSearchPhase.IDLE else current.waybillSearch.phase,
                            message = if (shouldResetPhase) null else current.waybillSearch.message,
                            result = if (shouldResetPhase) null else current.waybillSearch.result,
                        ),
                    )
                }
                is ParcelUiEvent.SearchWaybill -> waybillSearch.search(event.waybillNo ?: current.waybillSearch.query)
                is ParcelUiEvent.ReportSilentWaybillResult -> waybillSearch.handleSilentResult(event)
                ParcelUiEvent.ClearWaybillSearch -> {
                    waybillSearch.cancelSearch()
                    waybillSearch.invalidateSilentResult(clearQuery = true)
                    screen.value = current.copy(
                        waybillSearch = current.waybillSearch.copy(
                            query = "",
                            phase = ParcelWaybillSearchPhase.IDLE,
                            message = null,
                            result = null,
                        ),
                    )
                }
                is ParcelUiEvent.RemoveRecentWaybill -> repository.removeRecentWaybill(event.waybillNo)
                ParcelUiEvent.SaveSearchedStationParcel -> saveSearchedStationParcel(current)
                ParcelUiEvent.RefreshNativeIdentity -> {
                    if (current.identityDisplayMode == NATIVE) {
                        identity.fetch(silent = false)
                    }
                }
                ParcelUiEvent.ToggleNativeCodeExpanded -> {
                    if (current.identityDisplayMode == NATIVE && current.nativeIdentity.isRenderable) {
                        screen.value = current.copy(
                            nativeIdentity = current.nativeIdentity.copy(
                                isExpanded = !current.nativeIdentity.isExpanded,
                            ),
                        )
                    }
                }
                ParcelUiEvent.SyncOfficialParcels -> officialSync.sync(silent = false)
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
                    if (!identity.foregroundActive) return
                    val nextScanVisible = if (current.identityDisplayMode == H5_FALLBACK) {
                        event.phase == READY && current.scanCodeVisible
                    } else {
                        current.scanCodeVisible
                    }
                    screen.value = current.copy(
                        identityWebPhase = event.phase,
                        identityWebMessage = event.message,
                        scanCodeVisible = nextScanVisible,
                    )
                    if (event.phase == READY) repository.setHint(true)
                }
                is ParcelUiEvent.ReportOfficialParcelsPhase -> {
                    screen.value = current.copy(officialParcelsPhase = event.phase, officialParcelsMessage = event.message)
                    if (event.phase == READY) repository.setHint(true)
                }
                is ParcelUiEvent.ReportScanCodeVisibility -> {
                    if (current.identityDisplayMode != H5_FALLBACK) return
                    screen.value = current.copy(
                        scanCodeVisible = identity.foregroundActive && event.visible &&
                            current.activeTab == ParcelTab.IDENTITY_CODE && current.identityWebPhase == READY,
                    )
                }
                ParcelUiEvent.RequestLogoutOfficialSession -> {
                    identity.stop()
                    bootstrapJob?.cancel()
                    officialSync.cancelSync()
                    waybillSearch.cancelSearch()
                    cookieImportJob?.cancel()
                    officialSync.invalidateSilentResult()
                    waybillSearch.invalidateSilentResult(clearQuery = true)
                    pendingLogoutToken = ++logoutToken
                    // A collector can complete web logout and reauthorize as soon as we publish.
                    val receipt = ParcelLogoutReceipt(logoutToken)
                    logoutReceipt = receipt
                    clearNativeSession(receipt)
                    screen.value = current.withoutIdentity().copy(
                        logoutRequestToken = logoutToken,
                        isLoggingOutOfficialSession = true,
                        identityDisplayMode = if (nativeGateway === NoOpParcelNativeGateway) H5_FALLBACK else NATIVE,
                        nativeIdentityPhase = LOGIN_REQUIRED,
                        nativeIdentityMessage = null,
                        officialSyncPhase = ParcelOfficialSyncPhase.IDLE,
                        officialSyncMessage = null,
                        hasNativeSession = false,
                        silentIdentityExtractionToken = 0L,
                        silentParcelsExtractionToken = 0L,
                        silentWaybillExtractionToken = 0L,
                        silentWaybillQuery = "",
                        waybillSearch = WaybillSearchState(recentWaybills = current.waybillSearch.recentWaybills),
                        officialParcelsPhase = IDLE,
                        officialParcelsMessage = null,
                        inlineNotice = null,
                        inlineError = null,
                    )
                }
                ParcelUiEvent.DismissNotice -> feedback()
                is ParcelUiEvent.SetOverdueReminderEnabled -> {
                    repository.setOverdueReminderEnabled(event.enabled)
                    feedback(
                        notice = if (event.enabled) "已开启 48/72 小时包裹滞留本地提醒"
                        else "已关闭包裹滞留本地提醒",
                    )
                }
                ParcelUiEvent.Refresh, is ParcelUiEvent.SetIdentityForegroundActive,
                is ParcelUiEvent.CompleteLogoutOfficialSession -> Unit
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            feedback(error = "本地数据保存失败，请重试")
        }
    }

    /** Called after web completion. A timeout only stops waiting, never the secure-store operation. */
    suspend fun confirmOfficialLogout(token: Long): Boolean = withContext(scope.coroutineContext.minusKey(Job)) {
        val receipt = logoutReceipt?.takeIf { it.token == token && it.webCleared }
        if (receipt == null) return@withContext false
        withTimeoutOrNull(LOGOUT_CONFIRMATION_TIMEOUT_MS) {
            clearSessionJob?.join()
            val current = screen.value as? Content
            val signedOut = current != null && !current.hasNativeSession && !current.hasOfficialSessionHint
            logoutReceipt === receipt && receipt.nativeCleared && signedOut
        } == true
    }

    private fun clearNativeSession(receipt: ParcelLogoutReceipt) {
        val token = receipt.token
        // Web logout can finish before this coroutine even acquires the session lock.
        // Keep repeated logouts ordered, and let subsequent imports wait for the last clear.
        val previousClear = clearSessionJob
        clearSessionJob = scope.launch {
            previousClear?.join()
            try {
                sessionMutex.withLock { nativeGateway.clearSession() }
                ensureActive()
                receipt.nativeCleared = true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ensureActive()
                if (token != logoutToken) return@launch
                val error = "本地登录会话清理失败，请重试"
                if (pendingLogoutToken == token || screen.value !is Content) {
                    deferredLogoutError = error
                } else {
                    feedback(error = error)
                }
            }
        }
    }

    private fun handleCookieSync(cookies: List<ParcelSessionCookie>) {
        if (nativeGateway === NoOpParcelNativeGateway || cookies.isEmpty()) return
        // Reauthorization supersedes the old confirmation, even while it waits for native clear.
        logoutReceipt = null
        cookieImportJob?.cancel()
        cookieImportJob = scope.launch {
            clearSessionJob?.join()
            val imported = try {
                sessionMutex.withLock { nativeGateway.importSessionCookies(cookies) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            ensureActive()
            val current = screen.value as? Content ?: return@launch
            if (!imported || current.isLoggingOutOfficialSession) return@launch
            screen.value = current.copy(
                hasNativeSession = true,
                identityDisplayMode = NATIVE,
                inlineError = null,
                inlineNotice = "淘宝授权成功，正在获取动态身份码与待取包裹…",
            )
            if (identity.foregroundActive && current.activeTab == ParcelTab.IDENTITY_CODE) {
                identity.fetch(silent = false)
            }
            if (current.waybillSearch.query.isNotBlank() &&
                (current.waybillSearch.phase == ParcelWaybillSearchPhase.LOGIN_REQUIRED ||
                    current.waybillSearch.phase == ParcelWaybillSearchPhase.RISK_CONTROL)
            ) {
                waybillSearch.search(current.waybillSearch.query)
            }
            officialSync.sync(silent = true)
        }
    }

    private fun saveSearchedStationParcel(current: Content) {
        val stationParcel = current.waybillSearch.result?.stationParcel ?: return
        val draft = ParsedParcelDraft(
            pickupCode = stationParcel.pickupCode,
            stationName = stationParcel.stationName,
            courier = stationParcel.courier,
            shelfOrLocker = stationParcel.shelfOrLocker,
        )
        val note = if (stationParcel.waybillNo.isNotBlank()) "运单号 ${stationParcel.waybillNo}" else ""
        val imported = repository.add(listOf(draft), ParcelRecordSource.MANUAL, note, stationParcel.arrivedAtEpochMillis)
        if (imported.added > 0) {
            feedback(notice = "已将该驿站待取包裹加入「取件码」列表")
        } else {
            feedback(notice = "该取件码已在「取件码」列表中")
        }
    }

    private fun Content.withoutIdentity() = copy(
        identityWebPhase = IDLE,
        identityWebMessage = null,
        nativeIdentity = NativeIdentityCodeState(),
        nativeIdentityPhase = if (nativeIdentityPhase == ParcelNativeIdentityPhase.READY ||
            nativeIdentityPhase == LOADING
        ) ParcelNativeIdentityPhase.IDLE else nativeIdentityPhase,
        scanCodeVisible = false,
    )

    private fun completeLogout(event: ParcelUiEvent.CompleteLogoutOfficialSession) {
        if (pendingLogoutToken != event.token) return
        pendingLogoutToken = null
        val failure = if (!event.success) {
            event.message ?: "退出登录失败，请重试"
        } else try {
            repository.setHint(false)
            repository.clearOfficialParcels()
            deferredLogoutError
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            "官方网页已退出，本地登录提示未能更新"
        }
        logoutReceipt?.takeIf { it.token == event.token }?.webCleared = event.success && failure == null
        val content = screen.value as? Content
        if (content == null) {
            deferredLogoutError = failure
        } else {
            deferredLogoutError = null
            screen.value = content.copy(
                isLoggingOutOfficialSession = false,
                hasOfficialSessionHint = !event.success && content.hasOfficialSessionHint,
                hasNativeSession = false,
                identityDisplayMode = if (nativeGateway === NoOpParcelNativeGateway) H5_FALLBACK else NATIVE,
                nativeIdentityPhase = LOGIN_REQUIRED,
                nativeIdentity = NativeIdentityCodeState(),
                inlineError = failure,
                inlineNotice = if (failure == null) "已退出淘宝官方登录" else null,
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

    override fun onCleared() {
        identity.stop()
        officialSync.cancelSync()
        waybillSearch.cancelSearch()
        cookieImportJob?.cancel()
        clearSessionJob?.cancel()
        bootstrapJob?.cancel()
        nextDeadline?.cancel()
        super.onCleared()
    }
}
