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
            ParcelUiState.Maintenance(MaintenanceNotice(marker, marker, marker)),
            ParcelUiState.Error(DomainError.Unknown(marker)))
        (events + values).forEach { assertFalse(marker in it.toString()) }
    }
}
