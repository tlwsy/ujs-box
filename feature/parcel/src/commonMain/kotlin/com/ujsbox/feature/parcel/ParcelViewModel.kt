package com.ujsbox.feature.parcel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ujsbox.core.common.DomainError
import com.ujsbox.core.common.ModuleAvailability
import com.ujsbox.feature.parcel.ParcelIdentityDisplayMode.H5_FALLBACK
import com.ujsbox.feature.parcel.ParcelIdentityDisplayMode.NATIVE
import com.ujsbox.feature.parcel.ParcelNativeIdentityPhase.ERROR_FALLBACK
import com.ujsbox.feature.parcel.ParcelNativeIdentityPhase.EXPIRED
import com.ujsbox.feature.parcel.ParcelNativeIdentityPhase.LOADING
import com.ujsbox.feature.parcel.ParcelNativeIdentityPhase.LOGIN_REQUIRED
import com.ujsbox.feature.parcel.ParcelNativeIdentityPhase.RISK_CONTROL_FALLBACK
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
private const val PROACTIVE_REFRESH_THRESHOLD_SECONDS = 10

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

    private var nextDeadline: Job? = null
    private var nativeIdentityFetchJob: Job? = null
    private var nativeIdentityTickerJob: Job? = null
    private var officialSyncJob: Job? = null
    private var waybillSearchJob: Job? = null
    private var cookieImportJob: Job? = null
    private var bootstrapJob: Job? = null

    private var logoutToken = 0L
    private var silentIdentityToken = 0L
    private var pendingSilentIdentityToken: Long? = null
    private var silentParcelsToken = 0L
    private var pendingSilentParcelsToken: Long? = null
    private var pendingSilentParcelsIsManual = false
    private var silentWaybillToken = 0L
    private var pendingSilentWaybillToken: Long? = null
    private var pendingSilentWaybillQuery: String = ""

    // The native clear operation outlives Content when maintenance or a read error interrupts it.
    private var pendingLogoutToken: Long? = null
    private var deferredLogoutError: String? = null
    // Existing M1 shells manage foreground visibility themselves until they opt into this event.
    private var identityForegroundActive = true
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
            stopNativeIdentityWork()
            officialSyncJob?.cancel()
            waybillSearchJob?.cancel()
            pendingSilentParcelsToken = null
            pendingSilentWaybillToken = null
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
            deferredLogoutError = null
            bootstrapNativeSessionIfNeeded()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            stopNativeIdentityWork()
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
            val hasSession = runCatching { nativeGateway.hasSession() }.getOrDefault(false)
            val current = screen.value as? Content ?: return@launch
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
            if (identityForegroundActive && current.activeTab == ParcelTab.IDENTITY_CODE) {
                fetchNativeIdentity(silent = false)
            }
            if (current.waybillSearch.query.isNotBlank() &&
                (current.waybillSearch.phase == ParcelWaybillSearchPhase.LOGIN_REQUIRED ||
                    current.waybillSearch.phase == ParcelWaybillSearchPhase.RISK_CONTROL)
            ) {
                searchWaybillInternal(current.waybillSearch.query)
            }
            syncOfficialParcelsInternal(silent = true)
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
                val wasActive = identityForegroundActive
                identityForegroundActive = event.active
                val content = screen.value as? Content ?: return
                if (!event.active) {
                    stopNativeIdentityWork()
                    screen.value = content.withoutIdentity()
                } else if (!wasActive && content.activeTab == ParcelTab.IDENTITY_CODE &&
                    content.identityDisplayMode == NATIVE && content.hasNativeSession &&
                    !content.isLoggingOutOfficialSession
                ) {
                    fetchNativeIdentity(silent = false)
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
                        stopNativeIdentityWork()
                    }
                    val updated = current.copy(
                        activeTab = event.tab,
                        nativeIdentity = if (event.tab == ParcelTab.IDENTITY_CODE) current.nativeIdentity else NativeIdentityCodeState(),
                        scanCodeVisible = computeScanVisibility(
                            activeTab = event.tab,
                            displayMode = current.identityDisplayMode,
                            nativePhase = current.nativeIdentityPhase,
                            nativeCode = if (event.tab == ParcelTab.IDENTITY_CODE) current.nativeIdentity else NativeIdentityCodeState(),
                            webPhase = current.identityWebPhase,
                            webVisible = current.scanCodeVisible,
                        ),
                    )
                    screen.value = updated
                    if (event.tab == ParcelTab.IDENTITY_CODE && identityForegroundActive &&
                        updated.identityDisplayMode == NATIVE && updated.hasNativeSession
                    ) {
                        fetchNativeIdentity(silent = false)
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
                        if (identityForegroundActive && current.activeTab == ParcelTab.IDENTITY_CODE) {
                            fetchNativeIdentity(silent = false)
                        }
                    } else {
                        stopNativeIdentityWork()
                        screen.value = current.copy(
                            identityDisplayMode = H5_FALLBACK,
                            nativeIdentity = NativeIdentityCodeState(),
                            scanCodeVisible = false,
                        )
                    }
                }
                is ParcelUiEvent.SyncOfficialSessionCookies -> handleCookieSync(event.cookies)
                is ParcelUiEvent.ReportSilentIdentityResult -> handleSilentIdentityResult(event)
                is ParcelUiEvent.ReportSilentParcelsResult -> handleSilentParcelsResult(event)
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
                is ParcelUiEvent.SearchWaybill -> searchWaybillInternal(event.waybillNo ?: current.waybillSearch.query)
                is ParcelUiEvent.ReportSilentWaybillResult -> handleSilentWaybillResult(event)
                ParcelUiEvent.ClearWaybillSearch -> {
                    waybillSearchJob?.cancel()
                    pendingSilentWaybillToken = null
                    pendingSilentWaybillQuery = ""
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
                        fetchNativeIdentity(silent = false)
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
                ParcelUiEvent.SyncOfficialParcels -> syncOfficialParcelsInternal(silent = false)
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
                        scanCodeVisible = identityForegroundActive && event.visible &&
                            current.activeTab == ParcelTab.IDENTITY_CODE && current.identityWebPhase == READY,
                    )
                }
                ParcelUiEvent.RequestLogoutOfficialSession -> {
                    stopNativeIdentityWork()
                    bootstrapJob?.cancel()
                    officialSyncJob?.cancel()
                    waybillSearchJob?.cancel()
                    cookieImportJob?.cancel()
                    pendingSilentParcelsToken = null
                    pendingSilentWaybillToken = null
                    pendingSilentWaybillQuery = ""
                    pendingLogoutToken = ++logoutToken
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
                    scope.launch { runCatching { nativeGateway.clearSession() } }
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

    private fun handleCookieSync(cookies: List<ParcelSessionCookie>) {
        if (nativeGateway === NoOpParcelNativeGateway || cookies.isEmpty()) return
        cookieImportJob?.cancel()
        cookieImportJob = scope.launch {
            val imported = runCatching { nativeGateway.importSessionCookies(cookies) }.getOrDefault(false)
            val current = screen.value as? Content ?: return@launch
            if (!imported || current.isLoggingOutOfficialSession) return@launch
            screen.value = current.copy(
                hasNativeSession = true,
                identityDisplayMode = NATIVE,
                inlineError = null,
                inlineNotice = "淘宝授权成功，正在获取动态身份码与待取包裹…",
            )
            if (identityForegroundActive && current.activeTab == ParcelTab.IDENTITY_CODE) {
                fetchNativeIdentity(silent = false)
            }
            if (current.waybillSearch.query.isNotBlank() &&
                (current.waybillSearch.phase == ParcelWaybillSearchPhase.LOGIN_REQUIRED ||
                    current.waybillSearch.phase == ParcelWaybillSearchPhase.RISK_CONTROL)
            ) {
                searchWaybillInternal(current.waybillSearch.query)
            }
            syncOfficialParcelsInternal(silent = true)
        }
    }

    private fun fetchNativeIdentity(silent: Boolean) {
        if (nativeGateway === NoOpParcelNativeGateway) return
        if (!identityForegroundActive) return
        val before = screen.value as? Content ?: return
        if (before.isLoggingOutOfficialSession || before.identityDisplayMode != NATIVE ||
            before.activeTab != ParcelTab.IDENTITY_CODE
        ) {
            return
        }
        nativeIdentityFetchJob?.cancel()
        pendingSilentIdentityToken = null
        if (!silent) {
            nativeIdentityTickerJob?.cancel()
            screen.value = before.copy(
                nativeIdentityPhase = LOADING,
                nativeIdentityMessage = "正在获取淘宝动态身份码…",
                nativeIdentity = before.nativeIdentity.takeIf { it.isRenderable } ?: NativeIdentityCodeState(),
                scanCodeVisible = before.nativeIdentity.isRenderable && identityForegroundActive,
            )
        }
        nativeIdentityFetchJob = scope.launch {
            val result = try {
                nativeGateway.fetchIdentityCode()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ParcelMtopResult.TransientFailure("网络连接异常，正在通过隔离会话重试…")
            }
            val latest = screen.value as? Content ?: return@launch
            if (!identityForegroundActive || latest.isLoggingOutOfficialSession ||
                latest.activeTab != ParcelTab.IDENTITY_CODE || latest.identityDisplayMode != NATIVE
            ) {
                return@launch
            }
            when (result) {
                is ParcelMtopResult.Success -> applyNativeIdentitySuccess(latest, result.value)
                is ParcelMtopResult.SessionExpired -> {
                    nativeIdentityTickerJob?.cancel()
                    screen.value = latest.copy(
                        hasNativeSession = false,
                        nativeIdentityPhase = LOGIN_REQUIRED,
                        nativeIdentityMessage = result.reason,
                        nativeIdentity = NativeIdentityCodeState(),
                        scanCodeVisible = false,
                        inlineNotice = result.reason,
                    )
                }
                is ParcelMtopResult.RiskControlRequired -> {
                    // Attempt silent in-origin lib-mtop extraction first (handles x5sec/etSign transparently).
                    val nextToken = ++silentIdentityToken
                    pendingSilentIdentityToken = nextToken
                    screen.value = latest.copy(
                        nativeIdentityPhase = if (latest.nativeIdentity.isRenderable && silent) latest.nativeIdentityPhase else LOADING,
                        nativeIdentityMessage = "正在通过淘宝安全会话获取动态身份码…",
                        silentIdentityExtractionToken = nextToken,
                    )
                }
                is ParcelMtopResult.TransientFailure -> {
                    val keepLiveCode = silent && latest.nativeIdentity.isRenderable &&
                        nowEpochMillis() < latest.nativeIdentity.expiresAtEpochMillis
                    if (!keepLiveCode) {
                        val nextToken = ++silentIdentityToken
                        pendingSilentIdentityToken = nextToken
                        screen.value = latest.copy(
                            nativeIdentityPhase = LOADING,
                            nativeIdentityMessage = "正在通过隔离会话重试获取身份码…",
                            silentIdentityExtractionToken = nextToken,
                        )
                    }
                }
            }
        }
    }

    private fun handleSilentIdentityResult(event: ParcelUiEvent.ReportSilentIdentityResult) {
        if (pendingSilentIdentityToken != event.token) return
        pendingSilentIdentityToken = null
        val latest = screen.value as? Content ?: return
        if (!identityForegroundActive || latest.isLoggingOutOfficialSession ||
            latest.activeTab != ParcelTab.IDENTITY_CODE || latest.identityDisplayMode != NATIVE
        ) {
            return
        }
        val parsedResult: ParcelMtopResult<NativeIdentityPayload> = when {
            !event.rawMtopJson.isNullOrBlank() ->
                DefaultParcelMtopClient.parseRawIdentityJson(event.rawMtopJson, nowEpochMillis())
            event.failure == ParcelSilentExtractFailure.LOGIN_REQUIRED ->
                ParcelMtopResult.SessionExpired("淘宝登录会话已失效，请重新登录")
            event.failure == ParcelSilentExtractFailure.RISK_CONTROL ->
                ParcelMtopResult.RiskControlRequired("触发淘宝安全验证，请点击完成验证后自动恢复")
            else ->
                ParcelMtopResult.TransientFailure("网络连接异常，请检查网络或代理后重试")
        }
        when (parsedResult) {
            is ParcelMtopResult.Success -> applyNativeIdentitySuccess(latest, parsedResult.value)
            is ParcelMtopResult.SessionExpired -> {
                nativeIdentityTickerJob?.cancel()
                screen.value = latest.copy(
                    hasNativeSession = false,
                    nativeIdentityPhase = LOGIN_REQUIRED,
                    nativeIdentityMessage = parsedResult.reason,
                    nativeIdentity = NativeIdentityCodeState(),
                    scanCodeVisible = false,
                    inlineNotice = parsedResult.reason,
                )
            }
            is ParcelMtopResult.RiskControlRequired -> {
                nativeIdentityTickerJob?.cancel()
                screen.value = latest.copy(
                    nativeIdentityPhase = RISK_CONTROL_FALLBACK,
                    nativeIdentityMessage = parsedResult.reason,
                    nativeIdentity = NativeIdentityCodeState(),
                    scanCodeVisible = false,
                    inlineNotice = parsedResult.reason,
                )
            }
            is ParcelMtopResult.TransientFailure -> {
                nativeIdentityTickerJob?.cancel()
                screen.value = latest.copy(
                    nativeIdentityPhase = ERROR_FALLBACK,
                    nativeIdentityMessage = parsedResult.reason,
                    nativeIdentity = NativeIdentityCodeState(),
                    scanCodeVisible = false,
                    inlineError = parsedResult.reason,
                )
            }
        }
    }

    private fun applyNativeIdentitySuccess(latest: Content, payload: NativeIdentityPayload) {
        val now = nowEpochMillis()
        val remaining = ((payload.expiresAtEpochMillis - now) / 1_000L).toInt()
        if (remaining <= 0) {
            // Safety invariant: never render an expired identity code.
            nativeIdentityTickerJob?.cancel()
            screen.value = latest.copy(
                nativeIdentityPhase = EXPIRED,
                nativeIdentityMessage = "动态身份码已过期，请点击刷新获取新码",
                nativeIdentity = NativeIdentityCodeState(isExpired = true),
                scanCodeVisible = false,
            )
            return
        }
        val codeState = NativeIdentityCodeState(
            codeValue = payload.code,
            expiresAtEpochMillis = payload.expiresAtEpochMillis,
            remainingSeconds = remaining,
            refreshIntervalSeconds = payload.refreshIntervalSeconds,
            isExpired = false,
            isExpanded = latest.nativeIdentity.isExpanded,
            lastSyncedAtEpochMillis = payload.fetchedAtEpochMillis,
        )
        screen.value = latest.copy(
            hasNativeSession = true,
            identityDisplayMode = NATIVE,
            nativeIdentityPhase = ParcelNativeIdentityPhase.READY,
            nativeIdentityMessage = null,
            nativeIdentity = codeState,
            scanCodeVisible = true,
            inlineError = null,
        )
        runCatching { repository.setHint(true) }
        startNativeIdentityTicker(payload.expiresAtEpochMillis)
    }

    private fun startNativeIdentityTicker(expiresAtEpochMillis: Long) {
        nativeIdentityTickerJob?.cancel()
        nativeIdentityTickerJob = scope.launch {
            var proactiveRefreshDispatched = false
            while (true) {
                delay(1_000L)
                val latest = screen.value as? Content ?: return@launch
                if (!identityForegroundActive || latest.isLoggingOutOfficialSession ||
                    latest.identityDisplayMode != NATIVE || latest.activeTab != ParcelTab.IDENTITY_CODE
                ) {
                    return@launch
                }
                val remaining = ((expiresAtEpochMillis - nowEpochMillis()) / 1_000L).toInt()
                if (remaining <= 0) {
                    // Hard safety invariant: immediately erase expired code value from state.
                    screen.value = latest.copy(
                        nativeIdentityPhase = EXPIRED,
                        nativeIdentityMessage = "动态身份码已过期，正在获取新码…",
                        nativeIdentity = NativeIdentityCodeState(isExpired = true),
                        scanCodeVisible = false,
                    )
                    fetchNativeIdentity(silent = false)
                    return@launch
                }
                screen.value = latest.copy(
                    nativeIdentity = latest.nativeIdentity.copy(
                        remainingSeconds = remaining,
                        isExpired = false,
                    ),
                    scanCodeVisible = latest.nativeIdentity.codeValue.isNotBlank(),
                )
                if (!proactiveRefreshDispatched && remaining <= PROACTIVE_REFRESH_THRESHOLD_SECONDS) {
                    proactiveRefreshDispatched = true
                    fetchNativeIdentity(silent = true)
                }
            }
        }
    }

    private fun syncOfficialParcelsInternal(silent: Boolean) {
        if (nativeGateway === NoOpParcelNativeGateway) return
        val before = screen.value as? Content ?: return
        if (before.isLoggingOutOfficialSession) return
        officialSyncJob?.cancel()
        pendingSilentParcelsToken = null
        pendingSilentParcelsIsManual = !silent
        screen.value = before.copy(
            officialSyncPhase = ParcelOfficialSyncPhase.SYNCING,
            officialSyncMessage = "正在同步待取包裹（含京东入站）…",
        )
        officialSyncJob = scope.launch {
            val result = try {
                nativeGateway.fetchPendingParcels()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ParcelMtopResult.TransientFailure("同步官方包裹失败，正在通过隔离会话重试…")
            }
            val latest = screen.value as? Content ?: return@launch
            if (latest.isLoggingOutOfficialSession) return@launch
            when (result) {
                is ParcelMtopResult.Success -> applyOfficialParcelsSuccess(latest, result.value, silent)
                is ParcelMtopResult.SessionExpired -> {
                    screen.value = latest.copy(
                        hasNativeSession = false,
                        officialSyncPhase = ParcelOfficialSyncPhase.LOGIN_REQUIRED,
                        officialSyncMessage = result.reason,
                        inlineNotice = if (silent) latest.inlineNotice else result.reason,
                    )
                }
                is ParcelMtopResult.RiskControlRequired, is ParcelMtopResult.TransientFailure -> {
                    // Silently fall back to in-origin lib-mtop extraction so user never has to open a webpage.
                    val nextToken = ++silentParcelsToken
                    pendingSilentParcelsToken = nextToken
                    screen.value = latest.copy(
                        officialSyncPhase = ParcelOfficialSyncPhase.SYNCING,
                        officialSyncMessage = "正在提取官方待取包裹…",
                        silentParcelsExtractionToken = nextToken,
                    )
                }
            }
        }
    }

    private fun handleSilentParcelsResult(event: ParcelUiEvent.ReportSilentParcelsResult) {
        if (pendingSilentParcelsToken != event.token) return
        pendingSilentParcelsToken = null
        val silent = !pendingSilentParcelsIsManual
        val latest = screen.value as? Content ?: return
        if (latest.isLoggingOutOfficialSession) return

        val parsedResult: ParcelMtopResult<List<OfficialParcelItem>> = when {
            !event.rawMtopJson.isNullOrBlank() ->
                DefaultParcelMtopClient.parseRawParcelsJson(event.rawMtopJson, nowEpochMillis())
            event.failure == ParcelSilentExtractFailure.LOGIN_REQUIRED ->
                ParcelMtopResult.SessionExpired("淘宝登录会话已失效，请重新登录")
            event.failure == ParcelSilentExtractFailure.RISK_CONTROL ->
                ParcelMtopResult.RiskControlRequired("触发淘宝安全验证，请在身份码页完成验证后重试")
            else ->
                ParcelMtopResult.TransientFailure("同步官方待取包裹失败，请检查网络后重试")
        }
        when (parsedResult) {
            is ParcelMtopResult.Success -> applyOfficialParcelsSuccess(latest, parsedResult.value, silent)
            is ParcelMtopResult.SessionExpired -> {
                screen.value = latest.copy(
                    hasNativeSession = false,
                    officialSyncPhase = ParcelOfficialSyncPhase.LOGIN_REQUIRED,
                    officialSyncMessage = parsedResult.reason,
                    inlineNotice = if (silent) latest.inlineNotice else parsedResult.reason,
                )
            }
            is ParcelMtopResult.RiskControlRequired -> {
                screen.value = latest.copy(
                    officialSyncPhase = ParcelOfficialSyncPhase.ERROR,
                    officialSyncMessage = parsedResult.reason,
                    inlineNotice = if (silent) latest.inlineNotice else parsedResult.reason,
                )
            }
            is ParcelMtopResult.TransientFailure -> {
                screen.value = latest.copy(
                    officialSyncPhase = ParcelOfficialSyncPhase.ERROR,
                    officialSyncMessage = parsedResult.reason,
                    inlineError = if (silent) latest.inlineError else parsedResult.reason,
                )
            }
        }
    }

    private fun applyOfficialParcelsSuccess(
        latest: Content,
        items: List<OfficialParcelItem>,
        silent: Boolean,
    ) {
        try {
            repository.replaceOfficialParcels(items)
            repository.setHint(true)
            val refreshed = screen.value as? Content ?: return
            val now = nowEpochMillis()
            val count = items.size
            screen.value = refreshed.copy(
                hasNativeSession = true,
                officialSyncPhase = ParcelOfficialSyncPhase.READY,
                officialSyncMessage = if (count == 0) "已同步，当前驿站无待取包裹" else "已自动提取 $count 件官方待取包裹",
                lastOfficialSyncEpochMillis = now,
                inlineError = null,
                inlineNotice = if (silent) refreshed.inlineNotice else "已同步 $count 件官方待取包裹",
            )
            // Also refresh any tracked IN_TRANSIT waybills so arrived packages upgrade automatically.
            if (!silent && refreshed.inTransitParcels.isNotEmpty()) {
                refreshInTransitWaybillsAsync(refreshed.inTransitParcels.map { it.waybillNo })
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            screen.value = latest.copy(
                officialSyncPhase = ParcelOfficialSyncPhase.ERROR,
                officialSyncMessage = "同步结果保存失败，请重试",
            )
        }
    }

    private fun refreshInTransitWaybillsAsync(waybills: List<String>) {
        val unique = waybills.filter { it.isNotBlank() }.distinct().take(6)
        if (unique.isEmpty()) return
        scope.launch {
            for (wb in unique) {
                val res = runCatching { nativeGateway.searchWaybill(wb) }.getOrNull()
                if (res is ParcelMtopResult.Success && res.value != null) {
                    runCatching { repository.upsertFromWaybillSearch(res.value, nowEpochMillis()) }
                }
            }
        }
    }

    private fun searchWaybillInternal(rawInput: String) {
        val before = screen.value as? Content ?: return
        if (before.isLoggingOutOfficialSession) return
        val clean = ParcelWaybillParser.extractWaybillNo(rawInput)
        if (clean.isEmpty()) {
            screen.value = before.copy(
                activeTab = ParcelTab.PICKUP_CODES,
                waybillSearch = before.waybillSearch.copy(
                    query = rawInput.trim().take(128),
                    phase = ParcelWaybillSearchPhase.ERROR,
                    message = "未识别到有效运单号，请检查输入或粘贴完整快递单号",
                    result = null,
                ),
            )
            return
        }
        if (nativeGateway === NoOpParcelNativeGateway) {
            screen.value = before.copy(
                activeTab = ParcelTab.PICKUP_CODES,
                waybillSearch = before.waybillSearch.copy(
                    query = clean,
                    phase = ParcelWaybillSearchPhase.LOGIN_REQUIRED,
                    message = "登录淘宝账号后即可查询全网运单物流与驿站到站状态",
                    result = null,
                ),
            )
            return
        }
        waybillSearchJob?.cancel()
        pendingSilentWaybillToken = null
        pendingSilentWaybillQuery = clean
        if (before.activeTab != ParcelTab.PICKUP_CODES) {
            stopNativeIdentityWork()
        }
        runCatching { repository.recordRecentWaybill(clean) }
        val updated = screen.value as? Content ?: before
        screen.value = updated.copy(
            activeTab = ParcelTab.PICKUP_CODES,
            nativeIdentity = NativeIdentityCodeState(),
            scanCodeVisible = false,
            inlineError = null,
            waybillSearch = updated.waybillSearch.copy(
                query = clean,
                phase = ParcelWaybillSearchPhase.SEARCHING,
                message = "正在查询运单 $clean 的物流与到站状态…",
                result = null,
            ),
        )
        waybillSearchJob = scope.launch {
            val result = try {
                nativeGateway.searchWaybill(clean)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ParcelMtopResult.TransientFailure("运单查询网络异常，正在通过隔离会话重试…")
            }
            val latest = screen.value as? Content ?: return@launch
            if (latest.isLoggingOutOfficialSession) return@launch
            when (result) {
                is ParcelMtopResult.Success -> applyWaybillSearchSuccess(latest, clean, result.value)
                is ParcelMtopResult.SessionExpired -> {
                    screen.value = latest.copy(
                        hasNativeSession = false,
                        waybillSearch = latest.waybillSearch.copy(
                            query = clean,
                            phase = ParcelWaybillSearchPhase.LOGIN_REQUIRED,
                            message = result.reason,
                            result = null,
                        ),
                    )
                }
                is ParcelMtopResult.RiskControlRequired, is ParcelMtopResult.TransientFailure -> {
                    val nextToken = ++silentWaybillToken
                    pendingSilentWaybillToken = nextToken
                    pendingSilentWaybillQuery = clean
                    screen.value = latest.copy(
                        silentWaybillExtractionToken = nextToken,
                        silentWaybillQuery = clean,
                        waybillSearch = latest.waybillSearch.copy(
                            query = clean,
                            phase = ParcelWaybillSearchPhase.SEARCHING,
                            message = "正在通过淘宝安全会话查询运单物流…",
                        ),
                    )
                }
            }
        }
    }

    private fun handleSilentWaybillResult(event: ParcelUiEvent.ReportSilentWaybillResult) {
        if (pendingSilentWaybillToken != event.token) return
        pendingSilentWaybillToken = null
        val requestedQuery = pendingSilentWaybillQuery
        val latest = screen.value as? Content ?: return
        if (latest.isLoggingOutOfficialSession) return

        val parsed: ParcelMtopResult<WaybillSearchResult?> = when {
            !event.rawMtopJson.isNullOrBlank() ->
                DefaultParcelMtopClient.parseRawWaybillJson(event.rawMtopJson, requestedQuery, nowEpochMillis())
            event.failure == ParcelSilentExtractFailure.LOGIN_REQUIRED ->
                ParcelMtopResult.SessionExpired("淘宝登录会话已失效，请重新登录后再查运单")
            event.failure == ParcelSilentExtractFailure.RISK_CONTROL ->
                ParcelMtopResult.RiskControlRequired("触发淘宝安全验证，完成后自动恢复查单")
            else ->
                ParcelMtopResult.TransientFailure("查询运单失败，请检查网络后重试")
        }
        when (parsed) {
            is ParcelMtopResult.Success -> applyWaybillSearchSuccess(latest, requestedQuery, parsed.value)
            is ParcelMtopResult.SessionExpired -> {
                screen.value = latest.copy(
                    hasNativeSession = false,
                    waybillSearch = latest.waybillSearch.copy(
                        phase = ParcelWaybillSearchPhase.LOGIN_REQUIRED,
                        message = parsed.reason,
                        result = null,
                    ),
                )
            }
            is ParcelMtopResult.RiskControlRequired -> {
                screen.value = latest.copy(
                    waybillSearch = latest.waybillSearch.copy(
                        phase = ParcelWaybillSearchPhase.RISK_CONTROL,
                        message = parsed.reason,
                        result = null,
                    ),
                )
            }
            is ParcelMtopResult.TransientFailure -> {
                screen.value = latest.copy(
                    waybillSearch = latest.waybillSearch.copy(
                        phase = ParcelWaybillSearchPhase.ERROR,
                        message = parsed.reason,
                        result = null,
                    ),
                )
            }
        }
    }

    private fun applyWaybillSearchSuccess(
        latest: Content,
        requestedWaybill: String,
        result: WaybillSearchResult?,
    ) {
        if (result == null) {
            screen.value = latest.copy(
                hasNativeSession = true,
                waybillSearch = latest.waybillSearch.copy(
                    query = requestedWaybill,
                    phase = ParcelWaybillSearchPhase.NOT_FOUND,
                    message = "未查到运单 $requestedWaybill 的物流或驿站记录，可能暂未揽收或单号有误",
                    result = null,
                ),
            )
            return
        }
        runCatching { repository.upsertFromWaybillSearch(result, nowEpochMillis()) }
        val refreshed = screen.value as? Content ?: latest
        val notice = when {
            result.stationParcel != null && !result.isPickedUp ->
                "已到站并加入待取列表：${result.stationParcel.stationName} · ${result.stationParcel.pickupCode}"
            result.isPickedUp ->
                "运单 ${result.waybillNo} 状态：${result.statusLabel}"
            else ->
                "已加入在途快递：${result.courier} · ${result.statusLabel}"
        }
        screen.value = refreshed.copy(
            hasNativeSession = true,
            showPickedUp = refreshed.showPickedUp || result.isPickedUp,
            inlineError = null,
            inlineNotice = notice,
            waybillSearch = refreshed.waybillSearch.copy(
                query = "",
                phase = ParcelWaybillSearchPhase.IDLE,
                message = null,
                result = result,
            ),
        )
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

    private fun stopNativeIdentityWork() {
        nativeIdentityFetchJob?.cancel()
        nativeIdentityFetchJob = null
        nativeIdentityTickerJob?.cancel()
        nativeIdentityTickerJob = null
        pendingSilentIdentityToken = null
    }

    private fun computeScanVisibility(
        activeTab: ParcelTab,
        displayMode: ParcelIdentityDisplayMode,
        nativePhase: ParcelNativeIdentityPhase,
        nativeCode: NativeIdentityCodeState,
        webPhase: ParcelWebSessionPhase,
        webVisible: Boolean,
    ): Boolean {
        if (!identityForegroundActive || activeTab != ParcelTab.IDENTITY_CODE) return false
        return when (displayMode) {
            NATIVE -> nativePhase == ParcelNativeIdentityPhase.READY && nativeCode.isRenderable
            H5_FALLBACK -> webPhase == READY && webVisible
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
        stopNativeIdentityWork()
        officialSyncJob?.cancel()
        waybillSearchJob?.cancel()
        cookieImportJob?.cancel()
        bootstrapJob?.cancel()
        nextDeadline?.cancel()
        super.onCleared()
    }
}
