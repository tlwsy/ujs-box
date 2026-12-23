package com.ujsbox.feature.parcel

import com.ujsbox.core.common.*
import com.ujsbox.feature.parcel.ParcelUiEvent.*
import com.ujsbox.feature.parcel.ParcelWebSessionPhase.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlin.test.*

class ParcelViewModelTest {
    private val data = mutableMapOf<String, String>()
    private var failWrite = false
    private var now = 1_800_000_000_000L
    private val config = RemoteConfigStore()
    private val entry = ParcelModuleEntry(config)
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private fun repository() = ParcelRepository(data::get) { key, payload ->
        if (failWrite) error("sensitive failure")
        data[key] = payload
    }
    private val shared = repository()
    private fun model(repo: ParcelRepository = shared) = ParcelViewModel(entry, repo, { now }, scope)
    private val vm = model()
    private val content get() = assertIs<ParcelUiState.Content>(vm.state.value)
    private fun add(code: String = "1234", station: String = "西山") =
        vm.onEvent(AddManualParcel(code, station, "中通", "4号柜", " 备注 "))

    @AfterTest fun cleanup() = scope.cancel()

    @Test fun previewAndImportPersistOnlyParsedFieldsAndSkipPendingDuplicates() {
        val text = "【中通快递】菜鸟驿站 取件码ab12、AB12、3-4-7788，其他无关内容"
        assertEquals(3, vm.previewSmsImport(text).size)
        assertTrue(data.isEmpty())
        vm.onEvent(ImportFromText(text))
        assertEquals(2, content.pendingCount)
        assertEquals(1, content.stationGroups.size)
        assertContains(content.inlineNotice.orEmpty(), "跳过 1")
        assertFalse(data.getValue("parcels.v1").contains("其他无关内容"))
        assertTrue(content.pendingParcels.all { it.source == ParcelRecordSource.SMS_PASTE })
        add(" -ab12- ", "菜鸟 驿站")
        assertEquals(2, content.pendingCount)
        add("AB12", "东山")
        assertEquals(2, content.stationGroups.size)
        val recreated = model(repository()).state.value as ParcelUiState.Content
        assertEquals(content.pendingParcels, recreated.pendingParcels)
        vm.onEvent(DismissNotice)
        assertNull(content.inlineNotice)
        vm.onEvent(ImportFromText("验证码123456"))
        assertNotNull(content.inlineError)
        assertFalse(ImportFromText(text).toString().contains(text))
        assertFalse(content.toString().contains("3-4-7788"))
    }

    @Test fun lifetimeAndHeadlineFollowRecordChangesAcrossScreens() {
        val dashboard = model()
        add()
        val first = content.pendingParcels.single()
        assertEquals("备注", first.note)
        assertEquals(first, dashboard.headline.value.latestParcel)
        now += 10
        add("4321")
        assertEquals("4321", dashboard.headline.value.latestParcel?.pickupCode)
        vm.onEvent(UpdateParcel(first.id, "5678", "三江", "申通", "5号柜", ""))
        assertEquals("5678", content.pendingParcels.last().pickupCode)
        vm.onEvent(MarkPickedUp(first.id))
        assertEquals(1, dashboard.headline.value.pendingCount)
        assertEquals(now, content.pickedUpParcels.single().pickedUpAtEpochMillis)
        vm.onEvent(ToggleShowPickedUp)
        assertTrue(content.showPickedUp)
        vm.onEvent(RestorePending(first.id))
        assertNull(content.pendingParcels.last().pickedUpAtEpochMillis)
        vm.onEvent(MarkPickedUp(first.id))
        add("5678", "三江")
        assertEquals(2, content.pendingCount)
        vm.onEvent(ClearPickedUp)
        assertTrue(content.pickedUpParcels.isEmpty())
        vm.onEvent(DeleteParcel(content.pendingParcels.first().id))
        assertEquals(1, content.pendingCount)
        assertEquals(1, model(repository()).headline.value.pendingCount)
    }

    @Test fun computesExactArrivalThresholdsAndDoesNotIncludeHistory() {
        add()
        val arrival = now
        fun verify(elapsed: Long, level: ParcelOverdueLevel) {
            now = arrival + elapsed
            vm.onEvent(Refresh)
            assertEquals(level, content.pendingParcels.single().overdueLevel)
            assertEquals(if (level == ParcelOverdueLevel.OVERDUE) 1 else 0, vm.headline.value.overdueCount)
        }
        verify(48 * 3600000L - 1, ParcelOverdueLevel.NORMAL)
        verify(48 * 3600000L, ParcelOverdueLevel.SOON)
        verify(72 * 3600000L - 1, ParcelOverdueLevel.SOON)
        verify(72 * 3600000L, ParcelOverdueLevel.OVERDUE)
        vm.onEvent(MarkPickedUp(content.pendingParcels.single().id))
        assertEquals(ParcelHeadlineSnapshot(0, 0, null, false), vm.headline.value)
        assertTrue(content.stationGroups.isEmpty())
    }

    @Test fun webVisibilityRequiresActiveReadySource() {
        vm.onEvent(SelectTab(ParcelTab.IDENTITY_CODE))
        vm.onEvent(ReportScanCodeVisibility(true))
        assertFalse(content.scanCodeVisible)
        vm.onEvent(ReportIdentityWebPhase(READY))
        vm.onEvent(ReportScanCodeVisibility(true))
        assertTrue(content.scanCodeVisible)
        vm.onEvent(SelectTab(ParcelTab.PICKUP_CODES))
        assertFalse(content.scanCodeVisible)
        vm.onEvent(SelectTab(ParcelTab.IDENTITY_CODE))
        vm.onEvent(SelectIdentitySource(ParcelIdentitySource.CAINIAO))
        assertEquals(IDLE, content.identityWebPhase)
        vm.onEvent(ReportIdentityWebPhase(CHALLENGE_REQUIRED))
        vm.onEvent(ReportOfficialParcelsPhase(LOGIN_REQUIRED, "请登录"))
        assertEquals(CHALLENGE_REQUIRED, content.identityWebPhase)
        assertEquals("请登录", content.officialParcelsMessage)
        assertEquals(mapOf("official_session_hint.v1" to "true"), data)
    }

    @Test fun onlyMatchingSuccessfulLogoutClearsHintAndKeepsLocalRecords() {
        add()
        vm.onEvent(ReportOfficialParcelsPhase(READY))
        assertTrue((model(repository()).state.value as ParcelUiState.Content).hasOfficialSessionHint)
        vm.onEvent(RequestLogoutOfficialSession)
        val token = content.logoutRequestToken
        vm.onEvent(RequestLogoutOfficialSession)
        vm.onEvent(CompleteLogoutOfficialSession(token - 1, true))
        assertTrue(content.isLoggingOutOfficialSession)
        vm.onEvent(CompleteLogoutOfficialSession(token, false))
        assertNotNull(content.inlineError)
        assertTrue(content.hasOfficialSessionHint)
        vm.onEvent(RequestLogoutOfficialSession)
        assertEquals(token + 1, content.logoutRequestToken)
        vm.onEvent(CompleteLogoutOfficialSession(token, true))
        assertTrue(content.isLoggingOutOfficialSession)
        vm.onEvent(CompleteLogoutOfficialSession(token + 1, true))
        assertFalse(content.isLoggingOutOfficialSession)
        assertFalse(content.hasOfficialSessionHint)
        assertEquals(IDLE, content.officialParcelsPhase)
        assertEquals("false", data["official_session_hint.v1"])
        assertEquals(1, content.pendingCount)
    }

    @Test fun maintenanceHidesRecordsRejectsMutationsAndSanitizesFallback() {
        add()
        assertEquals(ModuleCategory.THIRD_PARTY, entry.id.category)
        assertNull(config.applyJson("""{"modules":[{"key":"parcel","active":false,"originalServiceUrl":"https://invalid.test/"}]}"""))
        val notice = assertIs<ParcelUiState.Maintenance>(vm.state.value).notice
        assertTrue(notice.title.isNotBlank())
        assertEquals(ParcelWebPolicy.TAOBAO_IDENTITY_URL, notice.originalServiceUrl)
        assertEquals(ParcelHeadlineSnapshot(0, 0, null, true), vm.headline.value)
        add("2345")
        config.setModuleAvailabilityOverride(ModuleId.PARCEL, ModuleAvailability.Active)
        assertEquals(1, content.pendingCount)
        config.setModuleAvailabilityOverride(ModuleId.PARCEL, null)
        assertIs<ParcelUiState.Maintenance>(vm.state.value)
        assertNull(config.applyJson("""{"modules":[]}"""))
        assertEquals(1, content.pendingCount)
    }

    @Test fun failedWritesDoNotPublishAndCorruptJsonIsRecoverable() {
        add("--")
        assertNotNull(content.inlineError)
        failWrite = true
        add()
        assertFalse(content.inlineError.orEmpty().contains("sensitive failure"))
        assertEquals(0, content.pendingCount)
        data["parcels.v1"] = "corrupt"
        vm.onEvent(Refresh)
        assertIs<DomainError.ParseFailure>(assertIs<ParcelUiState.Error>(vm.state.value).error)
        data.clear()
        vm.onEvent(Refresh)
        assertEquals(0, content.pendingCount)
    }

    @Test fun hidingIdentityRejectsLateVisibilityAndRequiresAFreshReadyReport() {
        vm.onEvent(SelectTab(ParcelTab.IDENTITY_CODE))
        vm.onEvent(ReportIdentityWebPhase(READY))
        vm.onEvent(ReportScanCodeVisibility(true))
        assertTrue(content.scanCodeVisible)
        vm.onEvent(SetIdentityForegroundActive(false))
        vm.onEvent(ReportIdentityWebPhase(READY, "late"))
        vm.onEvent(ReportScanCodeVisibility(true))
        assertEquals(IDLE, content.identityWebPhase)
        assertNull(content.identityWebMessage)
        assertFalse(content.scanCodeVisible)
        vm.onEvent(SetIdentityForegroundActive(true))
        vm.onEvent(ReportScanCodeVisibility(true))
        assertFalse(content.scanCodeVisible)
        vm.onEvent(ReportIdentityWebPhase(READY))
        vm.onEvent(ReportScanCodeVisibility(true))
        assertTrue(content.scanCodeVisible)
    }

    @Test fun maintenanceAcceptsOnlyPendingLogoutCompletionAndPreservesLocalData() {
        add()
        vm.onEvent(ReportIdentityWebPhase(READY))
        vm.onEvent(ReportScanCodeVisibility(true))
        vm.onEvent(RequestLogoutOfficialSession)
        assertFalse(content.scanCodeVisible)
        assertEquals(IDLE, content.identityWebPhase)
        val token = content.logoutRequestToken
        val maintenance = ModuleAvailability.Maintenance(MaintenanceNotice("暂停", "", null))
        config.setModuleAvailabilityOverride(ModuleId.PARCEL, maintenance)
        vm.onEvent(SetIdentityForegroundActive(false))
        vm.onEvent(CompleteLogoutOfficialSession(token + 1, true))
        assertEquals("true", data["official_session_hint.v1"])
        vm.onEvent(CompleteLogoutOfficialSession(token, true))
        vm.onEvent(CompleteLogoutOfficialSession(token, false))
        assertEquals("false", data["official_session_hint.v1"])
        assertIs<ParcelUiState.Maintenance>(vm.state.value)
        assertNull(vm.headline.value.latestParcel)
        config.setModuleAvailabilityOverride(ModuleId.PARCEL, null)
        assertFalse(content.isLoggingOutOfficialSession)
        assertFalse(content.hasOfficialSessionHint)
        assertNull(content.inlineError)
        assertEquals(1, content.pendingCount)
        vm.onEvent(ReportIdentityWebPhase(READY))
        assertEquals(IDLE, content.identityWebPhase)
    }

    @Test fun pendingLogoutIsResumedAcrossMaintenanceAndASecondFailureCanBeRetried() {
        vm.onEvent(ReportOfficialParcelsPhase(READY))
        vm.onEvent(RequestLogoutOfficialSession)
        val token = content.logoutRequestToken
        val maintenance = ModuleAvailability.Maintenance(MaintenanceNotice("暂停", "", null))
        config.setModuleAvailabilityOverride(ModuleId.PARCEL, maintenance)
        config.setModuleAvailabilityOverride(ModuleId.PARCEL, null)
        assertTrue(content.isLoggingOutOfficialSession)
        assertEquals(token, content.logoutRequestToken)
        config.setModuleAvailabilityOverride(ModuleId.PARCEL, maintenance)
        vm.onEvent(CompleteLogoutOfficialSession(token, false))
        config.setModuleAvailabilityOverride(ModuleId.PARCEL, null)
        assertNotNull(content.inlineError)
        assertTrue(content.hasOfficialSessionHint)
        vm.onEvent(RequestLogoutOfficialSession)
        assertEquals(token + 1, content.logoutRequestToken)
        failWrite = true
        vm.onEvent(CompleteLogoutOfficialSession(token + 1, true))
        assertFalse(content.isLoggingOutOfficialSession)
        assertNotNull(content.inlineError)
        assertFalse(content.inlineError.orEmpty().contains("sensitive failure"))
    }

    @Test fun stateAndEventsDoNotPrintUserInputIdentifiersOrMessages() {
        val marker = "sensitive-example"
        add("1234", marker)
        val events = listOf(
            MarkPickedUp(marker), DeleteParcel(marker), RestorePending(marker),
            ReportIdentityWebPhase(ERROR, marker), ReportOfficialParcelsPhase(ERROR, marker),
            CompleteLogoutOfficialSession(1, false, marker), ImportFromText(marker),
            AddManualParcel(marker, marker, marker, marker, marker),
            UpdateParcel(marker, marker, marker, marker, marker, marker),
        )
        vm.onEvent(ReportIdentityWebPhase(ERROR, marker))
        val values = listOf(content, content.stationGroups.single(), vm.headline.value,
            NativeIdentityCodeState(codeValue = marker, remainingSeconds = 40),
            ParcelSessionCookie("cookie2", marker, ".taobao.com"),
            SyncOfficialSessionCookies(listOf(ParcelSessionCookie("cookie2", marker, ".taobao.com"))),
            ParcelUiState.Maintenance(MaintenanceNotice(marker, marker, marker)),
            ParcelUiState.Error(DomainError.Unknown(marker)))
        (events + values).forEach { assertFalse(marker in it.toString()) }
    }

    private class FakeParcelNativeGateway(
        var session: Boolean = false,
        var identityResult: () -> ParcelMtopResult<NativeIdentityPayload> = {
            ParcelMtopResult.SessionExpired("expired")
        },
        var parcelsResult: () -> ParcelMtopResult<List<OfficialParcelItem>> = {
            ParcelMtopResult.Success(emptyList())
        },
        var waybillResult: (String) -> ParcelMtopResult<WaybillSearchResult?> = {
            ParcelMtopResult.Success(null)
        },
    ) : ParcelNativeGateway {
        var clearedCount = 0
        override suspend fun hasSession(): Boolean = session
        override suspend fun importSessionCookies(cookies: List<ParcelSessionCookie>): Boolean {
            session = cookies.isNotEmpty()
            return session
        }
        override suspend fun clearSession() {
            clearedCount++
            session = false
        }
        override suspend fun fetchIdentityCode(): ParcelMtopResult<NativeIdentityPayload> = identityResult()
        override suspend fun fetchPendingParcels(): ParcelMtopResult<List<OfficialParcelItem>> = parcelsResult()
        override suspend fun searchWaybill(waybillNo: String): ParcelMtopResult<WaybillSearchResult?> = waybillResult(waybillNo)
    }

    @Test fun nativeIdentityFetchesRendersWipesOnBackgroundAndFallsBackOnRiskControl() {
        val gateway = FakeParcelNativeGateway(
            session = true,
            identityResult = {
                ParcelMtopResult.Success(
                    NativeIdentityPayload("CN-LIVE-123456", now, now + 60_000L, 60),
                )
            },
            parcelsResult = {
                ParcelMtopResult.Success(
                    listOf(
                        OfficialParcelItem("ord-jd-1", "2-1-8899", "JD12345678", "西山菜鸟驿站", "京东物流", "2号架", now - 49 * 3_600_000L),
                    ),
                )
            },
        )
        val nativeVm = ParcelViewModel(entry, repository(), gateway, { now }, scope)
        nativeVm.onEvent(SelectTab(ParcelTab.IDENTITY_CODE))
        val state1 = assertIs<ParcelUiState.Content>(nativeVm.state.value)
        assertEquals(ParcelIdentityDisplayMode.NATIVE, state1.identityDisplayMode)
        assertEquals(ParcelNativeIdentityPhase.READY, state1.nativeIdentityPhase)
        assertEquals("CN-LIVE-123456", state1.nativeIdentity.codeValue)
        assertTrue(state1.nativeIdentity.isRenderable)
        assertTrue(state1.scanCodeVisible)
        assertEquals(1, state1.pendingCount)
        assertEquals(ParcelRecordSource.OFFICIAL_SYNC, state1.pendingParcels.single().source)
        assertEquals(ParcelOverdueLevel.SOON, state1.pendingParcels.single().overdueLevel)
        assertFalse(state1.toString().contains("CN-LIVE-123456"))

        // Backgrounding MUST wipe live identity code immediately so snapshots never leak it.
        nativeVm.onEvent(SetIdentityForegroundActive(false))
        val bg = assertIs<ParcelUiState.Content>(nativeVm.state.value)
        assertEquals("", bg.nativeIdentity.codeValue)
        assertFalse(bg.scanCodeVisible)

        // Risk control on direct MTOP first triggers silent in-origin lib-mtop extraction;
        // if silent extraction also reports risk control, native UI shows explicit verification prompt.
        gateway.identityResult = { ParcelMtopResult.RiskControlRequired("检测到安全验证") }
        nativeVm.onEvent(SetIdentityForegroundActive(true))
        val silentReq = assertIs<ParcelUiState.Content>(nativeVm.state.value)
        assertEquals(ParcelIdentityDisplayMode.NATIVE, silentReq.identityDisplayMode)
        assertTrue(silentReq.silentIdentityExtractionToken > 0L)

        // When silent extraction succeeds, native barcode renders directly without any webpage!
        nativeVm.onEvent(
            ReportSilentIdentityResult(
                token = silentReq.silentIdentityExtractionToken,
                rawMtopJson = """{"ret":["SUCCESS::调用成功"],"data":{"identityCode":"CN-SILENT-8899","validTime":50}}""",
            ),
        )
        val recovered = assertIs<ParcelUiState.Content>(nativeVm.state.value)
        assertEquals(ParcelNativeIdentityPhase.READY, recovered.nativeIdentityPhase)
        assertEquals("CN-SILENT-8899", recovered.nativeIdentity.codeValue)
        assertTrue(recovered.scanCodeVisible)

        // If silent extraction ALSO reports risk control, show verification prompt (still native-only mode).
        nativeVm.onEvent(RefreshNativeIdentity)
        val req2 = assertIs<ParcelUiState.Content>(nativeVm.state.value)
        nativeVm.onEvent(ReportSilentIdentityResult(req2.silentIdentityExtractionToken, failure = ParcelSilentExtractFailure.RISK_CONTROL))
        val riskState = assertIs<ParcelUiState.Content>(nativeVm.state.value)
        assertEquals(ParcelIdentityDisplayMode.NATIVE, riskState.identityDisplayMode)
        assertEquals(ParcelNativeIdentityPhase.RISK_CONTROL_FALLBACK, riskState.nativeIdentityPhase)
        assertEquals("", riskState.nativeIdentity.codeValue)
        assertFalse(riskState.scanCodeVisible)
    }

    @Test fun silentParcelExtractionPopulatesNativeListWhenDirectMtopFails() {
        val gateway = FakeParcelNativeGateway(
            session = true,
            identityResult = {
                ParcelMtopResult.Success(NativeIdentityPayload("CN-LIVE-111", now, now + 60_000L, 60))
            },
            parcelsResult = { ParcelMtopResult.TransientFailure("direct blocked") },
        )
        val nativeVm = ParcelViewModel(entry, repository(), gateway, { now }, scope)
        val pending = assertIs<ParcelUiState.Content>(nativeVm.state.value)
        assertTrue(pending.silentParcelsExtractionToken > 0L)

        nativeVm.onEvent(
            ReportSilentParcelsResult(
                token = pending.silentParcelsExtractionToken,
                rawMtopJson = """{"ret":["SUCCESS::调用成功"],"data":{"multiStationPackageList":[{"stationInfo":{"stationName":"江苏大学西山驿站"},"certainPkgList":[{"pkgType":"normal","pickupCode":"7-1-3022","waybillNo":"JD887766","staOrderCode":"ORD-JD-7","collectionTime":$now,"status":3}]}]}}""",
            ),
        )
        val synced = assertIs<ParcelUiState.Content>(nativeVm.state.value)
        assertEquals(ParcelOfficialSyncPhase.READY, synced.officialSyncPhase)
        assertEquals(1, synced.pendingCount)
        assertEquals("7-1-3022", synced.pendingParcels.single().pickupCode)
        assertEquals("京东物流", synced.pendingParcels.single().courier)
    }

    @Test fun expiredNativeIdentityPayloadIsNeverRendered() {
        val gateway = FakeParcelNativeGateway(
            session = true,
            identityResult = {
                ParcelMtopResult.Success(
                    NativeIdentityPayload("STALE-CODE", now - 70_000L, now - 1_000L, 60),
                )
            },
        )
        val nativeVm = ParcelViewModel(entry, repository(), gateway, { now }, scope)
        nativeVm.onEvent(SelectTab(ParcelTab.IDENTITY_CODE))
        val state = assertIs<ParcelUiState.Content>(nativeVm.state.value)
        assertEquals(ParcelNativeIdentityPhase.EXPIRED, state.nativeIdentityPhase)
        assertEquals("", state.nativeIdentity.codeValue)
        assertFalse(state.nativeIdentity.isRenderable)
        assertFalse(state.scanCodeVisible)
    }

    @Test fun cookieSyncSwitchesToNativeAndLogoutClearsOfficialParcelsOnly() {
        val repo = repository()
        val gateway = FakeParcelNativeGateway(
            session = false,
            identityResult = {
                ParcelMtopResult.Success(NativeIdentityPayload("CN-FRESH-7788", now, now + 60_000L, 60))
            },
            parcelsResult = {
                ParcelMtopResult.Success(
                    listOf(OfficialParcelItem("ord-1", "6-3-1024", "YT1122", "东山驿站", "圆通速递", "6号架", now)),
                )
            },
        )
        val nativeVm = ParcelViewModel(entry, repo, gateway, { now }, scope)
        // Add a local manual record first. Native-only flow starts in NATIVE + LOGIN_REQUIRED.
        nativeVm.onEvent(AddManualParcel("1-1-0001", "三江驿站", "顺丰速运", "1号架", ""))
        val initial = assertIs<ParcelUiState.Content>(nativeVm.state.value)
        assertEquals(ParcelIdentityDisplayMode.NATIVE, initial.identityDisplayMode)
        assertEquals(ParcelNativeIdentityPhase.LOGIN_REQUIRED, initial.nativeIdentityPhase)

        // Importing Taobao cookies from isolated login modal immediately fetches native identity and parcels.
        nativeVm.onEvent(SelectTab(ParcelTab.IDENTITY_CODE))
        nativeVm.onEvent(SyncOfficialSessionCookies(listOf(ParcelSessionCookie("unb", "12345", ".taobao.com"))))
        val afterSync = assertIs<ParcelUiState.Content>(nativeVm.state.value)
        assertEquals(ParcelIdentityDisplayMode.NATIVE, afterSync.identityDisplayMode)
        assertEquals("CN-FRESH-7788", afterSync.nativeIdentity.codeValue)
        assertEquals(2, afterSync.pendingCount)

        // Logout clears gateway cookies and official synced parcels while preserving local manual records.
        nativeVm.onEvent(RequestLogoutOfficialSession)
        val token = (nativeVm.state.value as ParcelUiState.Content).logoutRequestToken
        nativeVm.onEvent(CompleteLogoutOfficialSession(token, true))
        val afterLogout = assertIs<ParcelUiState.Content>(nativeVm.state.value)
        assertEquals(1, gateway.clearedCount)
        assertFalse(afterLogout.hasNativeSession)
        assertEquals(ParcelIdentityDisplayMode.NATIVE, afterLogout.identityDisplayMode)
        assertEquals(ParcelNativeIdentityPhase.LOGIN_REQUIRED, afterLogout.nativeIdentityPhase)
        assertEquals(1, afterLogout.pendingCount)
        assertEquals("1-1-0001", afterLogout.pendingParcels.single().pickupCode)
    }

    @Test fun waybillSearchAutoAddsInTransitAndUpgradesToPendingOnArrival() {
        val repo = repository()
        var arrived = false
        val gateway = FakeParcelNativeGateway(
            session = true,
            waybillResult = { wb ->
                if (!arrived) {
                    ParcelMtopResult.Success(
                        WaybillSearchResult(
                            waybillNo = wb,
                            courier = "京东物流",
                            statusLabel = "派送中",
                            traces = listOf(WaybillTraceNode("派送中", "12-23 14:00", "正在派送至江苏大学")),
                        ),
                    )
                } else {
                    ParcelMtopResult.Success(
                        WaybillSearchResult(
                            waybillNo = wb,
                            courier = "京东物流",
                            statusLabel = "已到达驿站 · 待取件",
                            stationParcel = OfficialParcelItem(
                                externalId = "ord-jd-arrived",
                                pickupCode = "8-2-3044",
                                waybillNo = wb,
                                stationName = "江苏大学西山菜鸟驿站",
                                courier = "京东物流",
                                shelfOrLocker = "8号架",
                                arrivedAtEpochMillis = now,
                            ),
                        ),
                    )
                }
            },
        )
        val nativeVm = ParcelViewModel(entry, repo, gateway, { now }, scope)
        nativeVm.onEvent(SearchWaybill("JD0274468459819"))
        val inTransitState = assertIs<ParcelUiState.Content>(nativeVm.state.value)
        assertEquals(ParcelTab.PICKUP_CODES, inTransitState.activeTab)
        assertEquals(0, inTransitState.pendingCount)
        assertEquals(1, inTransitState.inTransitCount)
        assertEquals("JD0274468459819", inTransitState.inTransitParcels.single().waybillNo)
        assertEquals("派送中", inTransitState.inTransitParcels.single().transitStatusLabel)

        // When the same waybill arrives at the station, re-querying upgrades it in place to PENDING with pickup code.
        arrived = true
        nativeVm.onEvent(SearchWaybill("JD0274468459819"))
        val arrivedState = assertIs<ParcelUiState.Content>(nativeVm.state.value)
        assertEquals(0, arrivedState.inTransitCount)
        assertEquals(1, arrivedState.pendingCount)
        assertEquals("8-2-3044", arrivedState.pendingParcels.single().pickupCode)
        assertEquals(ParcelRecordSource.WAYBILL_SEARCH, arrivedState.pendingParcels.single().source)
    }
}
