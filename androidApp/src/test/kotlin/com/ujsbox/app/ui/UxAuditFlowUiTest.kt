package com.ujsbox.app.ui

import android.app.Application
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ujsbox.app.design.UjsBoxTheme
import com.ujsbox.app.design.formatCacheFreshness
import com.ujsbox.app.design.toReadableMessage
import com.ujsbox.app.ui.card.BillsTabContent
import com.ujsbox.app.ui.card.CardScreen
import com.ujsbox.app.ui.card.ElectricityTabContent
import com.ujsbox.app.ui.dashboard.DashboardIssue
import com.ujsbox.app.ui.settings.NotificationCenterSheet
import com.ujsbox.core.common.DomainError
import com.ujsbox.feature.academic.AcademicTab
import com.ujsbox.feature.academic.AcademicPreset
import com.ujsbox.feature.academic.AcademicUiEvent
import com.ujsbox.feature.academic.AcademicUiState
import com.ujsbox.feature.academic.AcademicViewModel
import com.ujsbox.feature.academic.CourseReminderSettings
import com.ujsbox.feature.card.CardPreset
import com.ujsbox.feature.card.CardSection
import com.ujsbox.feature.card.CardSummary
import com.ujsbox.feature.card.CardUiEvent
import com.ujsbox.feature.card.CardUiState
import com.ujsbox.feature.card.CardViewModel
import com.ujsbox.feature.card.DormBinding
import com.ujsbox.feature.card.DormOption
import com.ujsbox.feature.card.ElectricityUiState
import com.ujsbox.feature.parcel.ParcelTab
import com.ujsbox.feature.parcel.ParcelUiState
import com.ujsbox.feature.parcel.ParcelViewModel
import com.ujsbox.feature.portal.AppAppearanceMode
import com.ujsbox.feature.portal.AppUxPreferencesViewModel
import com.ujsbox.feature.portal.CampusActionTarget
import com.ujsbox.feature.portal.PortalPreset
import com.ujsbox.feature.portal.PortalUiEvent
import com.ujsbox.feature.portal.PortalUiState
import com.ujsbox.feature.portal.PortalViewModel
import com.ujsbox.shared.AppContainer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * End-to-end UX audit verification for Issue #19:
 * - First-run onboarding card & skippable account guide on signed-out TodayDashboard
 * - Global direct-to-feature search ("电费" -> Card electricity, "成绩" -> Grades)
 * - Unified Account Center & Settings (Appearance, Notifications/DND, Data & Cache, About)
 * - Human-readable error copy (no raw HTTP status codes) and AuthExpired re-login recovery
 * - Offline cache freshness formatting
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class UxAuditFlowUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var container: AppContainer

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        container = TestUiFixtures.createInMemoryContainer()
    }

    @After
    fun tearDown() {
        container.close()
    }

    private fun createModels(): RootModels {
        val academicVm = AcademicViewModel(null).apply {
            onEvent(AcademicUiEvent.DebugSetState(AcademicPreset.CONTENT))
        }
        return RootModels.forContainer(
            container = container,
            overrides = mapOf(AcademicViewModel::class.java to academicVm),
        )
    }

    @Test
    fun firstRunOnboardingExplainsAccountBoundariesAndIsSkippable() {
        val models = createModels()
        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                UjsBoxRootScreen(models = models)
            }
        }
        composeRule.waitForIdle()

        // First-run card explains campus CAS vs independent lifestyle accounts and offers immediate actions.
        composeRule.onNodeWithText("开始使用 UJS Box").assertIsDisplayed()
        composeRule.onNodeWithText("1. 先绑统一身份认证").assertIsDisplayed()
        composeRule.onNodeWithText("2. 生活服务按需单独登录").assertIsDisplayed()
        composeRule.onNodeWithText("扫一扫").assertIsDisplayed()

        // Open full guide sheet and skip onboarding.
        composeRule.onNodeWithText("账号说明").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("账号绑定指南").assertIsDisplayed()
        composeRule.onNodeWithText("跳过引导").performClick()
        composeRule.waitForIdle()

        val uxPrefs = models.viewModel<AppUxPreferencesViewModel>()
        assertTrue(uxPrefs.state.value.onboardingDismissed)
        // Signed-out Today screen still provides clear next steps rather than blank cards.
        composeRule.onNodeWithText("登录校内账号").assertIsDisplayed()
        composeRule.onNodeWithText("新手引导").assertIsDisplayed()
    }

    @Test
    fun globalSearchNavigatesDirectlyToFeatureDestination() {
        val models = createModels()
        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                UjsBoxRootScreen(models = models)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("服务").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("搜索校园服务或功能（如电费、付款码、成绩）").performTextInput("电费")
        composeRule.waitForIdle()

        composeRule.onNodeWithText("直达功能").assertIsDisplayed()
        composeRule.onNodeWithText("宿舍电费与充值").assertIsDisplayed()
        composeRule.onNodeWithText("宿舍电费与充值").performClick()
        composeRule.waitForIdle()

        // Navigated into Card page (signed out prompts login, with electricity section requested).
        composeRule.onAllNodesWithText("校园卡", substring = true).onFirst().assertIsDisplayed()
    }

    @Test
    fun meTabDisplaysUnifiedAccountCenterAndCompleteSettings() {
        val models = createModels()
        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                UjsBoxRootScreen(models = models)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("我的").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("账号中心").assertIsDisplayed()
        composeRule.onNodeWithText("校园一卡通").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("趣智饮水").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("洗浴热水").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("胖乖生活").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("驿站取件").performScrollTo().assertIsDisplayed()

        // Open Appearance settings and switch to Dark mode.
        composeRule.onNodeWithText("外观主题").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("深色").performClick()
        composeRule.waitForIdle()
        assertEquals(
            AppAppearanceMode.DARK,
            models.viewModel<AppUxPreferencesViewModel>().state.value.appearanceMode,
        )
    }

    @Test
    fun humanReadableErrorsHideRawCodesAndFormatFreshnessSafely() {
        val serverBusy = DomainError.HttpFailure(503, "Service Unavailable").toReadableMessage()
        assertFalse(serverBusy.contains("503"))
        assertTrue(serverBusy.contains("繁忙"))

        val authFail = DomainError.HttpFailure(401, "Unauthorized").toReadableMessage()
        assertFalse(authFail.contains("401"))
        assertTrue(authFail.contains("重新登录"))

        assertNull(formatCacheFreshness(null))
        assertNull(formatCacheFreshness(0L))
        val now = 1_770_000_000_000L
        val sameDay = formatCacheFreshness(now, now)
        assertNotNull(sameDay)
        assertTrue(sameDay!!.startsWith("同步于 "))
        val previousDay = formatCacheFreshness(now - 2 * 24 * 3_600_000L, now)
        assertNotNull(previousDay)
        assertTrue(previousDay!!.contains("/"))
    }

    @Test
    fun notificationCenterDisablesEveningDigestWhenTogglingTimetableReminderOff() {
        val academicVm = AcademicViewModel(null).apply {
            onEvent(AcademicUiEvent.DebugSetState(AcademicPreset.CONTENT))
            onEvent(
                AcademicUiEvent.UpdateReminderSettings(
                    CourseReminderSettings(enabled = false, eveningDigestEnabled = true),
                ),
            )
        }
        val models = RootModels.forContainer(
            container = container,
            overrides = mapOf(AcademicViewModel::class.java to academicVm),
        )
        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                NotificationCenterSheet(
                    uxPrefs = models.viewModel(),
                    academic = academicVm,
                    card = models.viewModel(),
                    laundry = models.viewModel(),
                    parcel = models.viewModel(),
                    onOpenTimetable = {},
                    onOpenGrades = {},
                    onOpenNative = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Index 0 = DND switch, Index 1 = Timetable reminder switch (currently ON via eveningDigestEnabled).
        val timetableSwitch = composeRule.onAllNodes(isToggleable())[1]
        timetableSwitch.assertIsOn()
        timetableSwitch.performClick()
        composeRule.waitForIdle()

        val updated = (academicVm.state.value as AcademicUiState.Content).reminderSettings
        assertFalse(updated.enabled)
        assertFalse(updated.eveningDigestEnabled)
        timetableSwitch.assertIsOff()
    }

    @Test
    fun cardBillsAuthExpiredOffersDirectRelogin() {
        val sampleCard = CardSummary("c1", "校园卡", "测*", "****1234", 5000, 5000, 0, 0, false)
        val billsAuthState = CardUiState.Content(
            cards = listOf(sampleCard),
            selectedCard = sampleCard,
            billsError = DomainError.AuthExpired("校园卡会话已失效"),
        )
        var billsLoginClicks = 0
        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                BillsTabContent(
                    state = billsAuthState,
                    onEvent = {},
                    onLogin = { billsLoginClicks++ },
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("重新登录").assertIsDisplayed().performClick()
        assertEquals(1, billsLoginClicks)
    }

    @Test
    fun cardElectricityAuthExpiredOffersDirectRelogin() {
        val dorm = DormBinding(DormOption("a", "本部"), DormOption("b", "一区"), DormOption("c", "1 栋"), DormOption("d", "101"))
        val elecAuthState = ElectricityUiState(
            boundDorm = dorm,
            error = DomainError.AuthExpired("电费会话已过期"),
        )
        var elecLoginClicks = 0
        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                ElectricityTabContent(
                    electricity = elecAuthState,
                    isFromCache = false,
                    isRefreshing = false,
                    rechargeNotice = null,
                    onEvent = {},
                    onOpenAlertSettings = {},
                    onLogin = { elecLoginClicks++ },
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("重新登录").assertIsDisplayed().performClick()
        assertEquals(1, elecLoginClicks)
    }

    @Test
    fun cardScreenOpenPaymentCodeOnEntryConsumesAndOpensModalWhenLiveContentReady() {
        val cardVm = CardViewModel().apply {
            onEvent(CardUiEvent.DebugSetState(CardPreset.CONTENT))
        }
        var consumedCount = 0
        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                CardScreen(
                    viewModel = cardVm,
                    onLogin = {},
                    openPaymentCodeOnEntry = true,
                    onPaymentCodeEntryConsumed = { consumedCount++ },
                )
            }
        }
        composeRule.waitForIdle()
        assertEquals(1, consumedCount)
        composeRule.onNodeWithText("校园卡付款码").assertIsDisplayed()
    }

    @Test
    fun dashboardIssueUsesRefinedHttpCopyAndShowsAuthExpiredCaption() {
        val currentError = mutableStateOf<DomainError>(DomainError.HttpFailure(401, "Unauthorized"))
        var loginClicks = 0
        val retryFlags = mutableListOf<Boolean>()

        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                Column {
                    DashboardIssue(
                        error = currentError.value,
                        onLogin = { loginClicks++ },
                        retry = { ignore -> retryFlags += ignore },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // 401/403 should use refined toReadableMessage() copy instead of generic fallback.
        composeRule.onNodeWithText("当前登录状态可能已失效，请重新登录后重试。").assertIsDisplayed()
        composeRule.onNodeWithText("重试").assertIsDisplayed().performClick()
        assertEquals(listOf(false), retryFlags)

        composeRule.runOnIdle { currentError.value = DomainError.HttpFailure(403, "Forbidden") }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("当前登录状态可能已失效，请重新登录后重试。").assertIsDisplayed()

        // 5xx should use server-busy copy.
        composeRule.runOnIdle { currentError.value = DomainError.HttpFailure(503, "Service Unavailable") }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("学校或服务方系统当前繁忙，请稍后重试。").assertIsDisplayed()
        composeRule.onNodeWithText("重试").performClick()
        assertEquals(listOf(false, false), retryFlags)

        // Other HTTP status codes use the standard toReadableMessage() copy.
        composeRule.runOnIdle { currentError.value = DomainError.HttpFailure(404, "Not Found") }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("服务暂时不可用，请稍后重试。").assertIsDisplayed()

        // AuthExpired renders both the caption and the re-login action button (no Retry button).
        composeRule.runOnIdle { currentError.value = DomainError.AuthExpired("会话已过期") }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("校内登录已过期").assertIsDisplayed()
        composeRule.onNodeWithText("重新登录").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("重试").assertDoesNotExist()
        assertEquals(1, loginClicks)

        // VpnConflict keeps both retry and ignore actions.
        composeRule.runOnIdle { currentError.value = DomainError.VpnConflict("vpn", canIgnore = true) }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("请检查校园网、VPN 或代理设置。").assertIsDisplayed()
        composeRule.onNodeWithText("忽略并继续尝试").assertIsDisplayed().performClick()
        assertEquals(listOf(false, false, true), retryFlags)
    }

    @Test
    fun campusRecordErrorUsesRefinedHttpCopyForMailAndVolunteer() {
        val currentError = mutableStateOf<DomainError>(DomainError.HttpFailure(401, "Unauthorized"))
        var loginClicks = 0
        val retryFlags = mutableListOf<Boolean>()

        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                CampusRecordError(
                    error = currentError.value,
                    onLogin = { loginClicks++ },
                    refresh = { ignore -> retryFlags += ignore },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("当前登录状态可能已失效，请重新登录后重试。").assertIsDisplayed()
        composeRule.onNodeWithText("重试").assertIsDisplayed().performClick()
        assertEquals(listOf(false), retryFlags)

        composeRule.runOnIdle { currentError.value = DomainError.HttpFailure(503, "Service Unavailable") }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("学校或服务方系统当前繁忙，请稍后重试。").assertIsDisplayed()

        composeRule.runOnIdle { currentError.value = DomainError.AuthExpired("expired") }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("去登录").assertIsDisplayed().performClick()
        assertEquals(1, loginClicks)
    }

    @Test
    fun rootNavigationQuickActionsAndPaycodeCleanUpPriorPageAndPendingFlags() {
        val cardVm = CardViewModel().apply {
            onEvent(CardUiEvent.DebugSetState(CardPreset.CONTENT))
        }
        val models = RootModels.forContainer(
            container = container,
            overrides = mapOf(CardViewModel::class.java to cardVm),
        )
        val portalVm = models.viewModel<PortalViewModel>()
        val parcelVm = models.viewModel<ParcelViewModel>()
        val nav = RootNavigation(models)

        // Leave WEB page via openCardPaymentCode: prior Portal launch plan and transient flags are cleaned up.
        nav.openPortalService("jwxt", canViewRecords = true)
        portalVm.onEvent(PortalUiEvent.DebugSetState(PortalPreset.LOADING))
        nav.openUnifiedScanner()
        assertEquals(ServicePage.WEB, nav.page)
        assertTrue(portalVm.state.value is PortalUiState.Loading)
        assertTrue(nav.showUnifiedScanner)

        nav.openCardPaymentCode(canViewRecords = true)
        assertEquals(ServicePage.CARD, nav.page)
        assertTrue(nav.pendingCardPaymentCode)
        assertFalse(nav.showUnifiedScanner)
        assertTrue(portalVm.state.value is PortalUiState.Content)
        assertEquals(CardSection.OVERVIEW, (cardVm.state.value as CardUiState.Content).section)

        // Switching to CARD_ELECTRICITY clears pendingCardPaymentCode and transient scanner state.
        nav.openUnifiedScanner()
        nav.openQuickAction(CampusActionTarget.CARD_ELECTRICITY, canViewRecords = true)
        assertEquals(ServicePage.CARD, nav.page)
        assertFalse(nav.pendingCardPaymentCode)
        assertFalse(nav.showUnifiedScanner)
        assertEquals(CardSection.ELECTRICITY, (cardVm.state.value as CardUiState.Content).section)

        // Switching to CARD_BILLS after paycode clears pendingCardPaymentCode as well.
        nav.openCardPaymentCode(canViewRecords = true)
        assertTrue(nav.pendingCardPaymentCode)
        nav.openQuickAction(CampusActionTarget.CARD_BILLS, canViewRecords = true)
        assertEquals(ServicePage.CARD, nav.page)
        assertFalse(nav.pendingCardPaymentCode)
        assertEquals(CardSection.BILLS, (cardVm.state.value as CardUiState.Content).section)

        // Navigating from CARD with pendingCardPaymentCode to another native page clears pendingCardPaymentCode.
        nav.openCardPaymentCode(canViewRecords = true)
        assertTrue(nav.pendingCardPaymentCode)
        nav.openQuickAction(CampusActionTarget.WATER_CONTROL, canViewRecords = true)
        assertEquals(ServicePage.WATER, nav.page)
        assertFalse(nav.pendingCardPaymentCode)

        // Leaving WEB via openQuickAction(PARCEL_IDENTITY_CODE) cleans up WEB state and selects the identity tab.
        nav.openPortalService("jwxt", canViewRecords = true)
        portalVm.onEvent(PortalUiEvent.DebugSetState(PortalPreset.LOADING))
        nav.openQuickAction(CampusActionTarget.PARCEL_IDENTITY_CODE, canViewRecords = true)
        assertEquals(ServicePage.PARCEL, nav.page)
        assertTrue(portalVm.state.value is PortalUiState.Content)
        assertEquals(ParcelTab.IDENTITY_CODE, (parcelVm.state.value as ParcelUiState.Content).activeTab)

        // Leaving WEB via openQuickAction(CARD_ELECTRICITY) cleans up WEB state before opening CARD.
        nav.openPortalService("jwxt", canViewRecords = true)
        portalVm.onEvent(PortalUiEvent.DebugSetState(PortalPreset.LOADING))
        nav.openQuickAction(CampusActionTarget.CARD_ELECTRICITY, canViewRecords = true)
        assertEquals(ServicePage.CARD, nav.page)
        assertFalse(nav.pendingCardPaymentCode)
        assertTrue(portalVm.state.value is PortalUiState.Content)

        // Leaving STUDY via openAcademic closes the ServicePage overlay and navigates to the Academic tab.
        nav.openNative("study", canViewRecords = true)
        assertEquals(ServicePage.STUDY, nav.page)
        nav.openAcademic(AcademicTab.TIMETABLE, canViewRecords = true)
        assertNull(nav.page)
        assertEquals(ACADEMIC_TAB_ID, nav.selectedId)

        // Switching from LAUNDRY (with pending scan flag) to WATER via openNative clears requestedScanner.
        nav.scan(ServicePage.LAUNDRY, canViewRecords = true)
        assertEquals(ServicePage.LAUNDRY, nav.requestedScanner)
        nav.openNative("water", canViewRecords = true)
        assertEquals(ServicePage.WATER, nav.page)
        assertNull(nav.requestedScanner)

        // scan() itself cleans up prior WEB state and pendingCardPaymentCode.
        nav.openCardPaymentCode(canViewRecords = true)
        assertTrue(nav.pendingCardPaymentCode)
        nav.scan(ServicePage.LAUNDRY, canViewRecords = true)
        assertEquals(ServicePage.LAUNDRY, nav.page)
        assertEquals(ServicePage.LAUNDRY, nav.requestedScanner)
        assertFalse(nav.pendingCardPaymentCode)
    }
}
