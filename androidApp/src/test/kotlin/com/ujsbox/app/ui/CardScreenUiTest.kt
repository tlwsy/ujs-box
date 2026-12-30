package com.ujsbox.app.ui

import android.app.Application
import android.provider.Settings
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.app.design.UjsBoxTheme
import com.ujsbox.app.ui.card.CARD_PROFILE_PREFIX
import com.ujsbox.app.ui.card.CardAuthDocumentTracker
import com.ujsbox.app.ui.card.CardIsolatedProfileHandle
import com.ujsbox.app.ui.card.CardLaunchGuardViewModel
import com.ujsbox.app.ui.card.CardProfileCleanupOutcome
import com.ujsbox.app.ui.card.CardProfileRuntime
import com.ujsbox.app.ui.card.CardProfileStoreGateway
import com.ujsbox.app.ui.card.CardRechargeInterceptDecision
import com.ujsbox.app.ui.card.CardRechargeRequestGate
import com.ujsbox.app.ui.card.CardRechargeWebDialog
import com.ujsbox.app.ui.card.CardScreen
import com.ujsbox.app.ui.card.CardWebAuthDialog
import com.ujsbox.app.ui.card.CardWebIsolationEngine
import com.ujsbox.app.ui.card.ProfileBackedCardWebIsolationEngine
import com.ujsbox.app.ui.card.buildCardSessionBootstrapHtml
import com.ujsbox.app.ui.card.isCardLoginLandingUrl
import com.ujsbox.app.ui.card.matchesCardPlanRoute
import com.ujsbox.app.ui.card.removeProfileCookiesBounded
import com.ujsbox.app.ui.card.teardownIsolatedCardWebView
import com.ujsbox.core.network.IsolatedHttpClient
import com.ujsbox.core.network.NetworkNamespace
import com.ujsbox.core.network.NetworkSignal
import com.ujsbox.core.network.PlatformNetworkSignalProvider
import com.ujsbox.core.network.SecureCookiesStorage
import com.ujsbox.core.storage.InMemorySecureStorage
import com.ujsbox.core.storage.NamespacedCacheStore
import com.ujsbox.core.storage.StorageNamespace
import com.ujsbox.core.storage.db.UjsBoxCache
import com.ujsbox.feature.card.CardPreset
import com.ujsbox.feature.card.CardRechargeKind
import com.ujsbox.feature.card.CardRechargeLaunchPlan
import com.ujsbox.feature.card.CardSection
import com.ujsbox.feature.card.CardUiEvent
import com.ujsbox.feature.card.CardUiState
import com.ujsbox.feature.card.CardViewModel
import com.ujsbox.feature.card.CardWebAuthPlan
import com.ujsbox.feature.card.CardRepository
import com.ujsbox.feature.card.PaymentCodeUiState
import com.ujsbox.feature.portal.CampusActionTarget
import com.ujsbox.schoolauth.CampusAuthRepository
import com.ujsbox.schoolauth.CampusAuthSessionState
import com.ujsbox.schoolauth.CampusFeatureCookies
import com.ujsbox.schoolauth.CampusHttpExecutor
import com.ujsbox.schoolauth.CampusNetworkMode
import com.ujsbox.schoolauth.DefaultCampusSessionClient
import com.ujsbox.schoolauth.StubCampusAuthRepository
import com.ujsbox.schoolauth.SyncedWebCookie
import com.ujsbox.schoolauth.VpnConflictProbe
import com.ujsbox.schoolauth.WrdWebVpnUrlRewriter
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.headersOf
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class CardScreenUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun disableSystemAnimations() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    @Test
    fun cardScreenCoversAllRequiredStatesAndSectionNavigation() {
        val vm = CardViewModel()
        vm.onEvent(CardUiEvent.DebugSetState(CardPreset.CONTENT))

        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                CardScreen(viewModel = vm, onLogin = {})
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("出示付款码").assertIsDisplayed()
        composeRule.onNodeWithText("官方充值").assertIsDisplayed()

        composeRule.onNodeWithText("账单").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("全部月份").assertIsDisplayed()

        composeRule.onNodeWithText("电费").performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("kWh", substring = true).onFirst().assertIsDisplayed()

        vm.onEvent(CardUiEvent.DebugSetState(CardPreset.LOW_BALANCE))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("余额已低于预警阈值", substring = true).assertIsDisplayed()

        vm.onEvent(CardUiEvent.DebugSetState(CardPreset.AUTH_REQUIRED))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("授权连接校园卡").assertIsDisplayed()
        composeRule.onNodeWithText("重试静默连接").assertIsDisplayed()

        vm.onEvent(CardUiEvent.DebugSetState(CardPreset.VPN_CONFLICT))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("重试").assertIsDisplayed()
        composeRule.onNodeWithText("忽略并继续尝试").assertIsDisplayed()

        vm.onEvent(CardUiEvent.DebugSetState(CardPreset.SIGNED_OUT))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("去登录").assertIsDisplayed()

        vm.onEvent(CardUiEvent.DebugSetState(CardPreset.EMPTY))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("未查询到校园卡").assertIsDisplayed()

        vm.onEvent(CardUiEvent.DebugSetState(CardPreset.ERROR))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("重试").assertIsDisplayed()
    }

    @Test
    fun realPaymentCodeSupportsReadyDisplayReopenBackgroundResumeAndAccountSwitch() {
        val fixture = createLiveCardFixture()
        val vm = fixture.viewModel
        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                CardScreen(viewModel = vm, onLogin = {})
            }
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            vm.state.value is CardUiState.Content
        }
        composeRule.waitForIdle()

        // 1. Open real payment code and assert Ready countdown renders.
        composeRule.onNodeWithText("出示付款码").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            (vm.state.value as? CardUiState.Content)?.paymentCode is PaymentCodeUiState.Ready
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("秒后自动刷新", substring = true).assertIsDisplayed()

        // 2. Close normally, then reopen — verifies normal close never locked foreground=false.
        composeRule.onNodeWithContentDescription("关闭").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("校园卡付款码").assertDoesNotExist()

        composeRule.onNodeWithText("出示付款码").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            (vm.state.value as? CardUiState.Content)?.paymentCode is PaymentCodeUiState.Ready
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("秒后自动刷新", substring = true).assertIsDisplayed()

        // 3. Backgrounding clears payload to Hidden while keeping modal mounted; resuming refreshes real Ready code.
        val countBeforeBackground = fixture.barcodeRequests
        composeRule.runOnIdle { vm.onEvent(CardUiEvent.SetPaymentCodeForeground(false)) }
        composeRule.waitForIdle()
        assertEquals(PaymentCodeUiState.Hidden, (vm.state.value as CardUiState.Content).paymentCode)
        composeRule.onNodeWithText("校园卡付款码").assertIsDisplayed()

        composeRule.runOnIdle { vm.onEvent(CardUiEvent.SetPaymentCodeForeground(true)) }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            fixture.barcodeRequests > countBeforeBackground &&
                (vm.state.value as? CardUiState.Content)?.paymentCode is PaymentCodeUiState.Ready
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("秒后自动刷新", substring = true).assertIsDisplayed()

        // 4. Account switch / sign-out closes modal immediately.
        composeRule.runOnIdle {
            fixture.authState.value = CampusAuthSessionState.SignedOut
            fixture.scope.value = null
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            vm.state.value is CardUiState.SignedOut
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("校园卡付款码").assertDoesNotExist()
        composeRule.onNodeWithText("去登录").assertIsDisplayed()

        fixture.close()
    }

    @Test
    fun rechargeGuardSurvivesRecreationPreservesOrderIdAndPreventsDuplicateLaunch() {
        val guard = CardLaunchGuardViewModel()
        val plan = CardRechargeLaunchPlan(
            kind = CardRechargeKind.CARD,
            title = "校园卡充值",
            targetUrl = "https://ykt.ujs.edu.cn/campus-card/cardRecharge/",
            originUrl = "https://ykt.ujs.edu.cn/",
            viaWebVpn = false,
            accessToken = "synthetic-token",
            allowedHosts = setOf("ykt.ujs.edu.cn"),
        )

        // First mount claims first-launch atomically, records checkout orderId, and begins WeChat handoff once.
        assertTrue(guard.tryStartRecharge(plan))
        assertFalse(guard.tryStartRecharge(plan))
        assertTrue(guard.markRechargeBootstrapped(plan))
        assertFalse(guard.markRechargeBootstrapped(plan))
        guard.recordCheckoutOrderId(plan, "ORD_ROTATION_42")
        assertTrue(guard.tryBeginWechatHandoff(plan))
        assertFalse(guard.tryBeginWechatHandoff(plan))

        var returnedOrderId: String? = null
        var finishCalls = 0
        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                // Simulates Activity recreation with the same Activity-scoped guard + active plan.
                CardRechargeWebDialog(
                    plan = plan,
                    guard = guard,
                    isPlanActive = { true },
                    onFinished = { orderId ->
                        finishCalls += 1
                        returnedOrderId = orderId
                    },
                    isolationEngine = FailClosedIsolationEngine,
                )
            }
        }
        composeRule.waitForIdle()

        // Recreated dialog auto-settles ONCE without re-opening or re-bootstrapping WebView or requiring a manual click.
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            finishCalls == 1
        }
        assertEquals(1, finishCalls)
        assertEquals("ORD_ROTATION_42", returnedOrderId)

        // Subsequent settle attempts on the same plan are ignored.
        val (didSettleAgain, orderAgain) = guard.settleRecharge(plan)
        assertFalse(didSettleAgain)
        assertNull(orderAgain)
    }

    @Test
    fun leavingCardRouteCancelsInFlightWebAuthEvenBeforePlanEmission() {
        val container = TestUiFixtures.createInMemoryContainer()
        val fixture = createLiveCardFixture(automaticAuth = false, delayWebPlanMs = 250L)
        val guard = CardLaunchGuardViewModel()
        val models = RootModels.forContainer(
            container = container,
            overrides = mapOf(
                CardViewModel::class.java to fixture.viewModel,
                CardLaunchGuardViewModel::class.java to guard,
            ),
        )

        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                CardScreen(viewModel = fixture.viewModel, onLogin = {}, launchGuard = guard)
            }
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            fixture.viewModel.state.value is CardUiState.CardAuthRequired
        }

        val nav = RootNavigation(models, page = ServicePage.CARD)
        // Start a genuinely in-flight StartWebAuth while webAuthPlan is still null, then immediately leave CARD.
        fixture.viewModel.onEvent(CardUiEvent.StartWebAuth)
        assertNull(fixture.viewModel.webAuthPlan.value)
        nav.closePage(canViewRecords = true)

        assertNull(nav.page)
        // Wait past the delayed exportCookiesForUrl window to confirm the in-flight StartWebAuth was cancelled.
        runBlocking { delay(350L) }
        ShadowLooper.idleMainLooper()
        assertNull(fixture.viewModel.webAuthPlan.value)

        fixture.close()
        container.close()
    }

    @Test
    fun leavingCardViaQuickActionCancelsInFlightWebAuthEvenBeforePlanEmission() {
        val container = TestUiFixtures.createInMemoryContainer()
        val fixture = createLiveCardFixture(automaticAuth = false, delayWebPlanMs = 250L)
        val guard = CardLaunchGuardViewModel()
        val models = RootModels.forContainer(
            container = container,
            overrides = mapOf(
                CardViewModel::class.java to fixture.viewModel,
                CardLaunchGuardViewModel::class.java to guard,
            ),
        )

        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                CardScreen(viewModel = fixture.viewModel, onLogin = {}, launchGuard = guard)
            }
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            fixture.viewModel.state.value is CardUiState.CardAuthRequired
        }

        val nav = RootNavigation(models, page = ServicePage.CARD)
        fixture.viewModel.onEvent(CardUiEvent.StartWebAuth)
        assertNull(fixture.viewModel.webAuthPlan.value)
        nav.openQuickAction(CampusActionTarget.WATER_CONTROL, canViewRecords = true)

        assertEquals(ServicePage.WATER, nav.page)
        assertFalse(nav.pendingCardPaymentCode)
        runBlocking { delay(350L) }
        ShadowLooper.idleMainLooper()
        assertNull(fixture.viewModel.webAuthPlan.value)

        fixture.close()
        container.close()
    }

    @Test
    fun quickActionsCloseActiveLivePaymentCodeAcrossCardSectionsAndOtherPages() {
        val container = TestUiFixtures.createInMemoryContainer()
        val fixture = createLiveCardFixture(automaticAuth = true)
        val guard = CardLaunchGuardViewModel()
        val models = RootModels.forContainer(
            container = container,
            overrides = mapOf(
                CardViewModel::class.java to fixture.viewModel,
                CardLaunchGuardViewModel::class.java to guard,
            ),
        )
        val vm = fixture.viewModel
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            vm.state.value is CardUiState.Content
        }

        val nav = RootNavigation(models, page = ServicePage.CARD)

        fun openLivePaymentCode() {
            vm.onEvent(CardUiEvent.OpenPaymentCode)
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                ShadowLooper.idleMainLooper()
                (vm.state.value as? CardUiState.Content)?.paymentCode is PaymentCodeUiState.Ready
            }
        }

        openLivePaymentCode()
        nav.openQuickAction(CampusActionTarget.CARD_ELECTRICITY, canViewRecords = true)
        assertEquals(ServicePage.CARD, nav.page)
        assertFalse(nav.pendingCardPaymentCode)
        assertEquals(CardSection.ELECTRICITY, (vm.state.value as CardUiState.Content).section)
        assertEquals(PaymentCodeUiState.Hidden, (vm.state.value as CardUiState.Content).paymentCode)

        openLivePaymentCode()
        nav.openQuickAction(CampusActionTarget.CARD_BILLS, canViewRecords = true)
        assertEquals(ServicePage.CARD, nav.page)
        assertFalse(nav.pendingCardPaymentCode)
        assertEquals(CardSection.BILLS, (vm.state.value as CardUiState.Content).section)
        assertEquals(PaymentCodeUiState.Hidden, (vm.state.value as CardUiState.Content).paymentCode)

        openLivePaymentCode()
        nav.openQuickAction(CampusActionTarget.WATER_CONTROL, canViewRecords = true)
        assertEquals(ServicePage.WATER, nav.page)
        assertFalse(nav.pendingCardPaymentCode)
        assertEquals(PaymentCodeUiState.Hidden, (vm.state.value as CardUiState.Content).paymentCode)

        fixture.close()
        container.close()
    }

    @Test
    fun isolatedProfileCleanupPreservesSharedDomainsNonRootPathsAndFailClosedWhenUnsupported() = runBlocking {
        assertTrue(matchesCardPlanRoute("https://ykt.ujs.edu.cn/plat/", viaWebVpn = false))
        assertFalse(matchesCardPlanRoute("https://webvpn.ujs.edu.cn/https/abc/plat/", viaWebVpn = false))
        assertTrue(matchesCardPlanRoute("https://webvpn.ujs.edu.cn/https/abc/plat/", viaWebVpn = true))
        assertFalse(matchesCardPlanRoute("https://ykt.ujs.edu.cn/plat/", viaWebVpn = true))

        assertTrue(isCardLoginLandingUrl("https://ykt.ujs.edu.cn/plat/?name=loginTransit", viaWebVpn = false))
        assertTrue(isCardLoginLandingUrl("https://ykt.ujs.edu.cn/plat/loginTransit?ticket=ST-1", viaWebVpn = false))
        assertTrue(isCardLoginLandingUrl("https://ykt.ujs.edu.cn/plat/shouyeUser", viaWebVpn = false))
        assertFalse(isCardLoginLandingUrl("https://ykt.ujs.edu.cn/plat/login", viaWebVpn = false))
        assertFalse(isCardLoginLandingUrl("https://ykt.ujs.edu.cn/plat/login/", viaWebVpn = false))
        assertFalse(isCardLoginLandingUrl("https://ykt.ujs.edu.cn/plat/login/sso", viaWebVpn = false))
        assertFalse(isCardLoginLandingUrl("https://pass.ujs.edu.cn/cas/login", viaWebVpn = false))

        val rewriter = WrdWebVpnUrlRewriter()
        assertTrue(isCardLoginLandingUrl(rewriter.rewrite("https://ykt.ujs.edu.cn/plat/loginTransit"), viaWebVpn = true))
        assertTrue(isCardLoginLandingUrl(rewriter.rewrite("https://ykt.ujs.edu.cn/plat/shouyeUser"), viaWebVpn = true))
        assertFalse(isCardLoginLandingUrl(rewriter.rewrite("https://ykt.ujs.edu.cn/plat/login"), viaWebVpn = true))
        assertFalse(isCardLoginLandingUrl(rewriter.rewrite("https://ykt.ujs.edu.cn/other/plat/shouyeUser"), viaWebVpn = true))
        assertFalse(isCardLoginLandingUrl(rewriter.rewrite("https://pass.ujs.edu.cn/plat/shouyeUser"), viaWebVpn = true))

        // SPA document tracker: strictly requires onPageCommitVisible for the current navigation generation.
        val vpnTracker = CardAuthDocumentTracker(viaWebVpn = true)
        val vpnPassLogin = rewriter.rewrite("https://pass.ujs.edu.cn/cas/login")
        val vpnCardTransit = rewriter.rewrite("https://ykt.ujs.edu.cn/plat/?name=loginTransit")
        val vpnCardHome = rewriter.rewrite("https://ykt.ujs.edu.cn/plat/shouyeUser")
        // 1. Uncommitted navigation finishing directly (no onPageCommitVisible) MUST NOT grant trust.
        vpnTracker.onPageStarted()
        vpnTracker.onHistoryUpdated(vpnCardHome)
        assertFalse(vpnTracker.canReadToken(vpnTracker.documentGeneration, vpnCardHome))
        vpnTracker.onPageFinished(vpnCardTransit)
        assertFalse(vpnTracker.committedCardDocument)
        assertFalse(vpnTracker.canReadToken(vpnTracker.documentGeneration, vpnCardTransit))
        // 2. Pre-finish history.replaceState on pass.ujs.edu.cn (after commit, before onPageFinished) MUST NOT grant trust.
        vpnTracker.onPageStarted()
        vpnTracker.onPageCommitVisible(vpnPassLogin)
        vpnTracker.onHistoryUpdated(vpnCardHome)
        vpnTracker.onPageFinished(vpnCardHome)
        assertFalse(vpnTracker.committedCardDocument)
        assertFalse(vpnTracker.canReadToken(vpnTracker.documentGeneration, vpnCardHome))
        // 3. Real Android WebView CAS 302 redirect callback order (shouldInterceptRequest only sees first pass URL;
        //    onPageStarted -> onPageCommitVisible -> onPageFinished see final ykt.ujs.edu.cn URL) MUST succeed cleanly.
        vpnTracker.onPageStarted()
        vpnTracker.onPageCommitVisible(vpnCardTransit)
        vpnTracker.onPageFinished(vpnCardTransit)
        val cardGen = vpnTracker.documentGeneration
        assertTrue(vpnTracker.committedCardDocument)
        assertTrue(vpnTracker.canReadToken(cardGen, vpnCardTransit))
        // 4. Same-upstream SPA history.replaceState (/plat/?name=loginTransit -> /plat/shouyeUser) stays readable.
        vpnTracker.onHistoryUpdated(vpnCardHome)
        assertEquals(cardGen, vpnTracker.documentGeneration)
        assertTrue(vpnTracker.canReadToken(cardGen, vpnCardHome))
        // 5. Late onPageFinished from old card navigation arriving while a newer navigation is in-flight
        //    MUST NOT grant trust AND MUST NOT consume/break the newer navigation before it commits.
        vpnTracker.onPageStarted() // newer navigation begins
        val newNavGen = vpnTracker.documentGeneration
        assertFalse(vpnTracker.committedCardDocument)
        vpnTracker.onPageFinished(vpnCardHome) // late finish from prior navigation before new nav commits
        assertFalse(vpnTracker.committedCardDocument)
        assertEquals(newNavGen, vpnTracker.documentGeneration)
        vpnTracker.onPageCommitVisible(vpnCardTransit) // newer navigation now commits on card upstream
        vpnTracker.onPageFinished(vpnCardTransit)
        assertTrue(vpnTracker.committedCardDocument)
        assertTrue(vpnTracker.canReadToken(newNavGen, vpnCardTransit))
        // 6. Cross-upstream history rewrite stops reading immediately, and late finish after reset cannot re-grant.
        vpnTracker.onHistoryUpdated(vpnPassLogin)
        assertFalse(vpnTracker.committedCardDocument)
        assertFalse(vpnTracker.canReadToken(newNavGen, vpnCardHome))
        vpnTracker.onReset()
        vpnTracker.onPageFinished(vpnCardHome)
        assertFalse(vpnTracker.committedCardDocument)

        val cardBootstrap = buildCardSessionBootstrapHtml(CardRechargeKind.CARD, "tok_card_1")
        assertTrue(cardBootstrap.contains("sessionStorage.setItem('access_token',\"tok_card_1\")"))
        assertFalse(cardBootstrap.contains("access_token_pay"))
        assertTrue(cardBootstrap.contains("location.reload()"))

        // Electricity pre-warm enforces redirect:'error', mode:'same-origin', cache:'no-store', no Basic creds, finally timeout, abort hook.
        val elecBootstrap = buildCardSessionBootstrapHtml(CardRechargeKind.ELECTRICITY, "tok_elec_1")
        assertTrue(elecBootstrap.contains("const t=\"tok_elec_1\""))
        assertTrue(elecBootstrap.contains("sessionStorage.setItem('access_token',t)"))
        assertTrue(elecBootstrap.contains("sessionStorage.setItem('access_token_pay',t)"))
        assertTrue(elecBootstrap.contains("sessionStorage.setItem('loginType_pay','1')"))
        assertTrue(elecBootstrap.contains("redirect:'error'"))
        assertTrue(elecBootstrap.contains("mode:'same-origin'"))
        assertTrue(elecBootstrap.contains("cache:'no-store'"))
        assertTrue(elecBootstrap.contains("finally{clearTimeout(id)"))
        assertTrue(elecBootstrap.contains("__ujsboxAbortBootstrap"))
        assertTrue(elecBootstrap.contains("pagehide"))
        assertFalse(elecBootstrap.contains("Authorization"))
        assertFalse(elecBootstrap.contains("Basic "))
        assertTrue(elecBootstrap.contains("caslogin_userxx"))
        assertTrue(elecBootstrap.contains("userInfo_pay"))
        assertTrue(elecBootstrap.contains("location.reload()"))

        // Recharge request gate: serves bootstrap once on exact main-frame target, revokes on deactivate, blocks late requests.
        val elecPlan = CardRechargeLaunchPlan(
            kind = CardRechargeKind.ELECTRICITY,
            title = "宿舍电费充值",
            targetUrl = "https://ykt.ujs.edu.cn/charge-app/?name=pays&id=408",
            originUrl = "https://ykt.ujs.edu.cn",
            viaWebVpn = false,
            accessToken = "tok_elec_1",
            allowedHosts = setOf("ykt.ujs.edu.cn"),
        )
        val gate = CardRechargeRequestGate(elecPlan)
        assertTrue(gate.armBootstrap())
        assertEquals(
            CardRechargeInterceptDecision.ALLOW_NETWORK,
            gate.evaluate(elecPlan.targetUrl, isMainFrame = false, isPlanStillActive = true),
        )
        assertEquals(
            CardRechargeInterceptDecision.SERVE_BOOTSTRAP,
            gate.evaluate(elecPlan.targetUrl, isMainFrame = true, isPlanStillActive = true),
        )
        assertFalse(gate.isBootstrapArmed())
        assertEquals(
            CardRechargeInterceptDecision.ALLOW_NETWORK,
            gate.evaluate(elecPlan.targetUrl, isMainFrame = true, isPlanStillActive = true),
        )
        // Late request when plan becomes inactive revokes pending bootstrap and blocks immediately.
        assertTrue(gate.armBootstrap())
        assertEquals(
            CardRechargeInterceptDecision.BLOCK_INACTIVE,
            gate.evaluate(elecPlan.targetUrl, isMainFrame = true, isPlanStillActive = false),
        )
        assertFalse(gate.isBootstrapArmed())
        // Explicit deactivate revokes pending bootstrap and rejects all subsequent requests.
        val gate2 = CardRechargeRequestGate(elecPlan)
        assertTrue(gate2.armBootstrap())
        gate2.deactivate()
        assertFalse(gate2.isBootstrapArmed())
        assertFalse(gate2.armBootstrap())
        assertEquals(
            CardRechargeInterceptDecision.BLOCK_INACTIVE,
            gate2.evaluate(elecPlan.targetUrl, isMainFrame = true, isPlanStillActive = true),
        )

        // Seed default profile with same-domain, non-root-path, and shared-gateway cookies belonging to other modules.
        val defaultCookieManager = CookieManager.getInstance()
        defaultCookieManager.setCookie("https://ykt.ujs.edu.cn/", "portal_ykt=keep_same_domain; Path=/; Secure")
        defaultCookieManager.setCookie("https://pass.ujs.edu.cn/cas", "CASTGC=keep_non_root; Path=/cas; Secure")
        defaultCookieManager.setCookie("https://webvpn.ujs.edu.cn/", "wengine_vpn_ticket=keep_gateway; Path=/; Secure")

        // Exercise ProfileBackedCardWebIsolationEngine: cold-start sweep deletes ONLY ujs_card_* profiles,
        // and IllegalStateException from deleteProfile still wipes cookies/storage and returns false explicitly.
        val activeProfiles = linkedSetOf("Default", "other_module", "${CARD_PROFILE_PREFIX}stale_prior_run")
        var throwOnDelete = false
        var profileCookiesCleared = false
        var profileStorageCleared = false
        val gateway = object : CardProfileStoreGateway {
            override fun isMultiProfileSupported() = true
            override fun allProfileNames() = activeProfiles.toList()
            override fun getOrCreateProfile(name: String): CardProfileRuntime {
                activeProfiles += name
                return object : CardProfileRuntime {
                    override val name = name
                    override fun attach(webView: WebView) = Unit
                    override suspend fun clearCookies(): Boolean {
                        profileCookiesCleared = true
                        return true
                    }
                    override suspend fun seedCookies(cookies: List<SyncedWebCookie>, fallbackUrl: String) = Unit
                    override fun clearWebStorage(): Boolean {
                        profileStorageCleared = true
                        return true
                    }
                }
            }
            override fun deleteProfile(name: String): Boolean {
                if (throwOnDelete) throw IllegalStateException("Profile is still loaded")
                return activeProfiles.remove(name)
            }
        }
        val engine = ProfileBackedCardWebIsolationEngine(gateway, wipeRetryDelayMs = 0L)
        assertEquals(1, engine.sweepStaleProfiles())
        assertTrue("Default" in activeProfiles)
        assertTrue("other_module" in activeProfiles)
        assertFalse("${CARD_PROFILE_PREFIX}stale_prior_run" in activeProfiles)

        // Normal lifecycle creates ephemeral profile and deletes it cleanly.
        val handle = checkNotNull(engine.createEphemeralProfile())
        assertTrue(handle.profileName in activeProfiles)
        assertEquals(
            CardProfileCleanupOutcome.FULLY_DELETED,
            teardownIsolatedCardWebView(webView = null, profile = handle, retryDelayMs = 0L),
        )
        assertFalse(handle.profileName in activeProfiles)

        // When deleteProfile throws IllegalStateException, cleanup wipes cookies & storage and reports WIPED_DEFERRED_DELETE,
        // and repeated calls never falsely return FULLY_DELETED while still loaded.
        val loadedHandle = checkNotNull(engine.createEphemeralProfile())
        throwOnDelete = true
        profileCookiesCleared = false
        profileStorageCleared = false
        assertEquals(CardProfileCleanupOutcome.WIPED_DEFERRED_DELETE, loadedHandle.clearAndDelete())
        assertTrue(profileCookiesCleared)
        assertTrue(profileStorageCleared)
        assertEquals(CardProfileCleanupOutcome.WIPED_DEFERRED_DELETE, loadedHandle.clearAndDelete())
        // On next cold-start sweep (once unloaded), leftover card profile is removed.
        throwOnDelete = false
        assertEquals(1, engine.sweepStaleProfiles())
        assertFalse(loadedHandle.profileName in activeProfiles)

        assertTrue(defaultCookieManager.getCookie("https://ykt.ujs.edu.cn/").orEmpty().contains("portal_ykt=keep_same_domain"))
        assertTrue(defaultCookieManager.getCookie("https://pass.ujs.edu.cn/cas").orEmpty().contains("CASTGC=keep_non_root"))
        assertTrue(defaultCookieManager.getCookie("https://webvpn.ujs.edu.cn/").orEmpty().contains("wengine_vpn_ticket=keep_gateway"))

        // When MULTI_PROFILE is unavailable, CardWebAuthDialog fails closed without touching default cookies.
        val authPlan = CardWebAuthPlan(
            loginUrl = "https://ykt.ujs.edu.cn/berserker-auth/cas/login/wisedu",
            viaWebVpn = false,
            syncedCookies = emptyList(),
        )
        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                CardWebAuthDialog(
                    plan = authPlan,
                    guard = CardLaunchGuardViewModel(),
                    isPlanActive = { true },
                    onComplete = {},
                    onCancel = {},
                    isolationEngine = FailClosedIsolationEngine,
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("不支持独立会话隔离", substring = true).assertIsDisplayed()
        assertTrue(defaultCookieManager.getCookie("https://pass.ujs.edu.cn/cas").orEmpty().contains("CASTGC=keep_non_root"))
    }

    @Test
    fun authRotationTerminatesOldPlanWithoutReopening() {
        val guard = CardLaunchGuardViewModel()
        val authPlan = CardWebAuthPlan(
            loginUrl = "https://ykt.ujs.edu.cn/berserker-auth/cas/login/wisedu",
            viaWebVpn = false,
            syncedCookies = emptyList(),
        )
        assertTrue(guard.tryStartAuth(authPlan))
        assertFalse(guard.tryStartAuth(authPlan))

        var profileCreations = 0
        var cancelCalls = 0
        val countingEngine = object : CardWebIsolationEngine {
            override fun createEphemeralProfile(): CardIsolatedProfileHandle {
                profileCreations += 1
                error("Recreated auth dialog must never create a second profile")
            }
        }
        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                CardWebAuthDialog(
                    plan = authPlan,
                    guard = guard,
                    isPlanActive = { true },
                    onComplete = {},
                    onCancel = { cancelCalls += 1 },
                    isolationEngine = countingEngine,
                )
            }
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            cancelCalls == 1
        }
        assertEquals(0, profileCreations)
        assertEquals(1, cancelCalls)
        assertTrue(guard.isAuthPlanSettled(authPlan))
    }

    @Test
    fun cancelMidSeedCookiesStillCleansProfileViaFinallyAndRecordsOutcome() {
        val seedStarted = CompletableDeferred<Unit>()
        val seedGate = CompletableDeferred<Unit>()
        var cleanupAttempts = 0
        val guard = CardLaunchGuardViewModel()
        val recordedOutcomes = mutableListOf<CardProfileCleanupOutcome>()
        val slowSeedEngine = object : CardWebIsolationEngine {
            override fun createEphemeralProfile() = object : CardIsolatedProfileHandle {
                override val profileName = "${CARD_PROFILE_PREFIX}mid_seed"
                override fun attach(webView: WebView) = Unit
                override suspend fun seedCookies(cookies: List<SyncedWebCookie>, fallbackUrl: String) {
                    seedStarted.complete(Unit)
                    seedGate.await()
                }
                override suspend fun clearAndDelete(): CardProfileCleanupOutcome {
                    cleanupAttempts += 1
                    // Return WIPE_FAILED to verify teardown retries once and production caller preserves real outcome.
                    return CardProfileCleanupOutcome.WIPE_FAILED
                }
            }
        }
        val showDialog = mutableStateOf(true)
        val secondPlan = CardWebAuthPlan(
            loginUrl = "https://ykt.ujs.edu.cn/berserker-auth/cas/login/wisedu",
            viaWebVpn = false,
            syncedCookies = emptyList(),
        )
        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                if (showDialog.value) {
                    CardWebAuthDialog(
                        plan = secondPlan,
                        guard = guard,
                        isPlanActive = { showDialog.value },
                        onComplete = {},
                        onCancel = {},
                        isolationEngine = slowSeedEngine,
                        onCleanupResult = { recordedOutcomes += it },
                    )
                }
            }
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            seedStarted.isCompleted
        }
        composeRule.runOnIdle {
            Snapshot.withMutableSnapshot { showDialog.value = false }
        }
        composeRule.waitForIdle()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.mainClock.advanceTimeBy(100L)
            ShadowLooper.idleMainLooper()
            recordedOutcomes.isNotEmpty()
        }
        assertEquals(2, cleanupAttempts)
        assertEquals(CardProfileCleanupOutcome.WIPE_FAILED, recordedOutcomes.single())
        assertEquals(CardProfileCleanupOutcome.WIPE_FAILED, guard.lastCleanupOutcome)
        assertEquals(1, guard.cleanupFailureCount)
    }

    @Test
    fun cleanupWipeExceptionsTimeoutsAndWebViewDestroyInFinally() = runBlocking {
        // 1. Cookie timeout/false & WebStorage exception trigger bounded retries and preserve WIPE_FAILED on repeat calls.
        val activeProfiles = linkedSetOf<String>()
        var cookieClearCalls = 0
        var storageClearCalls = 0
        var failCookies = true
        var throwStorage = true
        val flakyGateway = object : CardProfileStoreGateway {
            override fun isMultiProfileSupported() = true
            override fun allProfileNames() = activeProfiles.toList()
            override fun getOrCreateProfile(name: String): CardProfileRuntime {
                activeProfiles += name
                return object : CardProfileRuntime {
                    override val name = name
                    override fun attach(webView: WebView) = Unit
                    override suspend fun clearCookies(): Boolean {
                        cookieClearCalls += 1
                        return !failCookies
                    }
                    override suspend fun seedCookies(cookies: List<SyncedWebCookie>, fallbackUrl: String) = Unit
                    override fun clearWebStorage(): Boolean {
                        storageClearCalls += 1
                        if (throwStorage) throw RuntimeException("WebStorage wipe error")
                        return true
                    }
                }
            }
            override fun deleteProfile(name: String): Boolean = activeProfiles.remove(name)
        }
        val engine = ProfileBackedCardWebIsolationEngine(flakyGateway, wipeRetryDelayMs = 0L)
        val handle = checkNotNull(engine.createEphemeralProfile())

        // Teardown invokes clearAndDelete (2 internal attempts) + 1 teardown bounded retry (2 more internal attempts) = 4.
        assertEquals(
            CardProfileCleanupOutcome.WIPE_FAILED,
            teardownIsolatedCardWebView(webView = null, profile = handle, retryDelayMs = 0L),
        )
        assertEquals(4, cookieClearCalls)
        assertEquals(4, storageClearCalls)
        assertTrue(handle.profileName in activeProfiles)

        // Repeated call while still failing must NOT falsely return FULLY_DELETED.
        assertEquals(CardProfileCleanupOutcome.WIPE_FAILED, handle.clearAndDelete())

        // Once underlying cookie/storage recovers, a subsequent cleanup succeeds and deletes the profile.
        failCookies = false
        throwStorage = false
        assertEquals(CardProfileCleanupOutcome.FULLY_DELETED, handle.clearAndDelete())
        assertFalse(handle.profileName in activeProfiles)

        // 2. If stopLoading/loadUrl throws during teardown, webView.destroy() MUST still run in finally.
        var destroyed = false
        val throwingWebView = object : WebView(ApplicationProvider.getApplicationContext()) {
            override fun stopLoading() {
                throw IllegalStateException("stopLoading boom")
            }
            override fun loadUrl(url: String) {
                throw IllegalStateException("loadUrl boom")
            }
            override fun destroy() {
                destroyed = true
                super.destroy()
            }
        }
        assertEquals(
            CardProfileCleanupOutcome.FULLY_DELETED,
            teardownIsolatedCardWebView(webView = throwingWebView, profile = null, retryDelayMs = 0L),
        )
        assertTrue(destroyed)

        // 3. removeProfileCookiesBounded calls flush() and returns false on timeout or flush error.
        var flushCalls = 0
        val hangingCookieManager = object : CookieManager() {
            override fun setAcceptCookie(accept: Boolean) = Unit
            override fun acceptCookie(): Boolean = true
            override fun setAcceptThirdPartyCookies(webview: WebView?, accept: Boolean) = Unit
            override fun acceptThirdPartyCookies(webview: WebView?): Boolean = false
            override fun setCookie(url: String?, value: String?) = Unit
            override fun setCookie(url: String?, value: String?, callback: android.webkit.ValueCallback<Boolean>?) = Unit
            override fun getCookie(url: String?): String? = null
            @Deprecated("Deprecated in Java")
            override fun removeSessionCookie() = Unit
            override fun removeSessionCookies(callback: android.webkit.ValueCallback<Boolean>?) = Unit
            @Deprecated("Deprecated in Java")
            override fun removeAllCookie() = Unit
            override fun removeAllCookies(callback: android.webkit.ValueCallback<Boolean>?) {
                // Intentionally never invoke callback to exercise bounded timeout.
            }
            override fun hasCookies(): Boolean = false
            @Deprecated("Deprecated in Java")
            override fun removeExpiredCookie() = Unit
            override fun flush() {
                flushCalls += 1
            }
        }
        assertFalse(removeProfileCookiesBounded(hangingCookieManager, timeoutMs = 40L))
        assertEquals(0, flushCalls)

        var throwOnFlush = false
        val flushingCookieManager = object : CookieManager() {
            override fun setAcceptCookie(accept: Boolean) = Unit
            override fun acceptCookie(): Boolean = true
            override fun setAcceptThirdPartyCookies(webview: WebView?, accept: Boolean) = Unit
            override fun acceptThirdPartyCookies(webview: WebView?): Boolean = false
            override fun setCookie(url: String?, value: String?) = Unit
            override fun setCookie(url: String?, value: String?, callback: android.webkit.ValueCallback<Boolean>?) = Unit
            override fun getCookie(url: String?): String? = null
            @Deprecated("Deprecated in Java")
            override fun removeSessionCookie() = Unit
            override fun removeSessionCookies(callback: android.webkit.ValueCallback<Boolean>?) = Unit
            @Deprecated("Deprecated in Java")
            override fun removeAllCookie() = Unit
            override fun removeAllCookies(callback: android.webkit.ValueCallback<Boolean>?) {
                callback?.onReceiveValue(true)
            }
            override fun hasCookies(): Boolean = false
            @Deprecated("Deprecated in Java")
            override fun removeExpiredCookie() = Unit
            override fun flush() {
                flushCalls += 1
                if (throwOnFlush) throw IllegalStateException("flush boom")
            }
        }
        assertTrue(removeProfileCookiesBounded(flushingCookieManager, timeoutMs = 200L))
        assertEquals(1, flushCalls)
        throwOnFlush = true
        assertFalse(removeProfileCookiesBounded(flushingCookieManager, timeoutMs = 200L))
        assertEquals(2, flushCalls)
    }

    private object FailClosedIsolationEngine : CardWebIsolationEngine {
        override fun createEphemeralProfile(): CardIsolatedProfileHandle? = null
    }

    private class LiveCardFixture(
        val viewModel: CardViewModel,
        val scope: MutableStateFlow<String?>,
        val authState: MutableStateFlow<CampusAuthSessionState>,
        val cache: NamespacedCacheStore,
        val client: IsolatedHttpClient,
        val barcodeRequestsProvider: () -> Int,
    ) {
        val barcodeRequests: Int get() = barcodeRequestsProvider()
        fun close() {
            client.close()
            cache.close()
        }
    }

    private fun createLiveCardFixture(
        automaticAuth: Boolean = true,
        delayWebPlanMs: Long = 0L,
    ): LiveCardFixture {
        val jwt = listOf("""{"alg":"RS256"}""", """{"exp":4102444800}""", "fixture")
            .joinToString(".") { Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(it.encodeToByteArray()) }
        val secure = InMemorySecureStorage()
        val cache = NamespacedCacheStore(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjsBoxCache.Schema.create(it) })
        val scope = MutableStateFlow<String?>("student-1")
        val authState = MutableStateFlow<CampusAuthSessionState>(CampusAuthSessionState.Authenticated)
        val mode = MutableStateFlow(CampusNetworkMode.CAMPUS_DIRECT)
        val auth = object : CampusAuthRepository by StubCampusAuthRepository() {
            override val state = authState
            override val privateCacheScope = scope
            override val networkMode = mode
            override val sessionRoute get() = mode.value
        }
        val parent = SecureCookiesStorage(secure, StorageNamespace.SCHOOL_AUTH)
        val jar = CampusFeatureCookies(parent, StorageNamespace.CARD, auth)
        val signals = object : PlatformNetworkSignalProvider {
            override fun currentSignal() = NetworkSignal(false, false, false)
        }
        var barcodeCalls = 0
        val rewriter = WrdWebVpnUrlRewriter()
        val engine = MockEngine { req ->
            val target = req.url.toString()
            val original = rewriter.restore(target)?.let(::Url) ?: req.url
            val path = original.encodedPath
            if (path.endsWith("/wisedu")) {
                if (automaticAuth) {
                    return@MockEngine respond(
                        "",
                        HttpStatusCode.Found,
                        headersOf(HttpHeaders.Location, "https://ykt.ujs.edu.cn/plat/?access_token=$jwt"),
                    )
                }
                if (delayWebPlanMs > 0L) delay(delayWebPlanMs)
                return@MockEngine respond("<html>SPA</html>")
            }
            val body = when (path.substringAfterLast('/')) {
                "frontInfo" -> """"data":{"getEcardConfig":{"type":"0"},"getFrontConfig":{"recharge":"100","codeRefreshTime":45}}"""
                "queryCard" -> """"data":{"card":[{"account":"a","db_balance":4200,"unsettle_amount":0}]}"""
                "getCampusCards" -> """"data":{"card":[{"account":"a","cardname":"校园卡","sno":"20260001","name":"测试同学","accinfo":[{"type":"1","name":"电子账户","balance":1800}]}]}"""
                "turnover" -> """"data":{"pages":1,"records":[{"orderId":"o1","typeId":"1","toMerchant":"第一食堂","tranamt":1250,"cardBalance":4200,"effectdateStr":"2026-12-23 08:30"}]}"""
                "singleFeeitem" -> """"feeitem":{"price":"0.55","maxmoney":100,"retain_money":10}"""
                "codebarPayinfo" -> """"data":[{"id":"m1","account":"a","payacc":"p1","paytype":"1","name":"校园卡余额","status":"1"}]"""
                "batchGetBarCodeGet" -> {
                    barcodeCalls += 1
                    """"data":{"barcode":["28001234567890$barcodeCalls"],"expires":45}"""
                }
                else -> """"data":{}"""
            }
            respond("""{"code":200,$body}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val isolated = IsolatedHttpClient(
            NetworkNamespace.CARD,
            HttpClient(engine) {
                followRedirects = false
                install(HttpCookies) { storage = jar }
            },
            jar,
        )
        val baseSession = DefaultCampusSessionClient(
            CampusHttpExecutor(isolated, signals, VpnConflictProbe(), rewriter),
            jar,
            auth,
            rewriter,
        )
        val sessionClient = if (delayWebPlanMs > 0L) {
            object : com.ujsbox.schoolauth.CampusSessionClient by baseSession {
                override suspend fun exportCookiesForUrl(targetUrl: String): List<SyncedWebCookie> {
                    delay(delayWebPlanMs)
                    return baseSession.exportCookiesForUrl(targetUrl)
                }
            }
        } else {
            baseSession
        }
        val repository = CardRepository(sessionClient, isolated, secure, cache, signals)
        return LiveCardFixture(
            viewModel = CardViewModel(repository),
            scope = scope,
            authState = authState,
            cache = cache,
            client = isolated,
            barcodeRequestsProvider = { barcodeCalls },
        )
    }
}
