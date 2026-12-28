package com.ujsbox.app.ui

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ujsbox.app.MainActivity
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsBoxTheme
import com.ujsbox.core.common.MaintenanceNotice
import com.ujsbox.core.common.ModuleAvailability
import com.ujsbox.core.common.ModuleId
import com.ujsbox.feature.academic.AcademicPreset
import com.ujsbox.feature.academic.AcademicUiEvent
import com.ujsbox.feature.academic.AcademicViewModel
import com.ujsbox.feature.bus.BusViewModel
import com.ujsbox.feature.card.CardViewModel
import com.ujsbox.feature.mail.MailViewModel
import com.ujsbox.schoolauth.CampusAuthViewModel
import com.ujsbox.shared.AppContainer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Smoke test verifying every root tab (Today / Academic / Services / Me) opens cleanly
 * and renders its key elements.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class RootTabsSmokeTest {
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

    private fun createModels(
        onResolve: ((Class<out androidx.lifecycle.ViewModel>) -> Unit)? = null,
    ): RootModels {
        val academicVm = AcademicViewModel(null).apply {
            onEvent(AcademicUiEvent.DebugSetState(AcademicPreset.CONTENT))
        }
        return RootModels.forContainer(
            container = container,
            overrides = mapOf(AcademicViewModel::class.java to academicVm),
            onResolve = onResolve,
        )
    }

    private fun mountRoot(
        initialRouteHost: String? = null,
        tabs: List<RootTab> = rootTabs,
        models: RootModels = createModels(),
    ) {
        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                UjsBoxRootScreen(
                    models = models,
                    tabs = tabs,
                    initialRouteHost = initialRouteHost,
                )
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun todayTabSmokeOpensWithKeyElements() {
        mountRoot()
        composeRule.onNodeWithContentDescription("扫一扫").assertIsDisplayed()
        composeRule.onAllNodesWithText("今日").onFirst().assertIsDisplayed()
        composeRule.onNodeWithText("课表").assertIsDisplayed()
        composeRule.onNodeWithText("服务").assertIsDisplayed()
        composeRule.onNodeWithText("我的").assertIsDisplayed()
    }

    @Test
    fun academicTabSmokeOpensAndDisplaysTimetable() {
        mountRoot()
        composeRule.onNodeWithText("课表").performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("成绩").onFirst().assertIsDisplayed()
    }

    @Test
    fun servicesTabSmokeOpensAndDisplaysServiceDirectory() {
        mountRoot()
        composeRule.onNodeWithText("服务").performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("搜索校园服务", substring = true).onFirst().assertIsDisplayed()
    }

    @Test
    fun meTabSmokeOpensAndDisplaysAccountSection() {
        mountRoot()
        composeRule.onNodeWithText("我的").performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("统一身份认证", substring = true).onFirst().assertIsDisplayed()
    }

    @Test
    fun extraTabNeedsOnlyOneRegistration() {
        val extra = RootTab("sample", R.string.tab_portal, R.drawable.ic_apps) { Text("新增入口") }
        mountRoot(tabs = rootTabs + extra)
        composeRule.onNodeWithText("门户").performClick()
        composeRule.onNodeWithText("新增入口").assertIsDisplayed()
    }

    @Test
    fun privateServiceDeepLinkRequiresLoginAndReturnsToServices() {
        mountRoot("mail")
        composeRule.onNodeWithText("去登录").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("返回").performClick()
        composeRule.onNodeWithText("搜索校园服务", substring = true).assertIsDisplayed()
    }

    @Test
    fun manifestResolvesEverySupportedDeepLinkToMainActivity() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val hosts = rootTabs.flatMap { it.aliases + it.id } +
            ServicePage.entries.mapNotNull { it.key } + listOf("life", "scan")
        for (host in hosts) {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("ujsbox://$host"))
                .addCategory(Intent.CATEGORY_BROWSABLE)
            val activity = checkNotNull(
                context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo,
            ) { "No activity for ${intent.data}" }
            assertEquals(host, MainActivity::class.java.name, activity.name)
            assertTrue(host, activity.exported)
        }
    }

    @Test
    fun resolveAllExistingLinksAndIgnoreUnknownHosts() {
        val hosts = rootTabs.flatMap { it.aliases + it.id }
        assertEquals(hosts.size, hosts.distinct().size)
        mapOf(
            "today" to "today", "academic" to "academic", "schedule" to "academic",
            "services" to "services", "portal" to "services", "me" to "me",
        ).forEach { (host, id) ->
            val route = checkNotNull(resolveRootRoute(host))
            assertEquals(id, route.tab.id)
            assertNull(route.page)
        }
        mapOf(
            "mail" to ServicePage.MAIL, "volunteer" to ServicePage.VOLUNTEER,
            "life" to ServicePage.WATER, "water" to ServicePage.WATER,
            "bath" to ServicePage.BATH,
            "laundry" to ServicePage.LAUNDRY, "parcel" to ServicePage.PARCEL, "card" to ServicePage.CARD,
            "bus" to ServicePage.BUS, "study" to ServicePage.STUDY,
        ).forEach { (host, page) ->
            val route = checkNotNull(resolveRootRoute(host))
            assertEquals("services", route.tab.id)
            assertEquals(page, route.page)
        }
        assertNull(resolveRootRoute("web"))
        assertNull(resolveRootRoute("unknown"))
    }

    @Test
    fun maintenanceFollowsServiceAvailabilityAcrossNavigation() {
        container.remoteConfigStore.setModuleAvailabilityOverride(
            ModuleId.PANGGUAI,
            ModuleAvailability.Maintenance(MaintenanceNotice("洗衣服务维护中", "请稍后再试", "https://h5.qiekj.com")),
        )
        mountRoot("laundry")
        composeRule.onNodeWithText("前往原版服务").assertIsDisplayed()
        composeRule.onNodeWithText("饮水").performClick()
        composeRule.onNodeWithText("洗衣服务维护中").assertDoesNotExist()
        composeRule.onNodeWithText("洗衣").performClick()
        composeRule.onNodeWithText("洗衣服务维护中").assertIsDisplayed()
        composeRule.runOnIdle { container.remoteConfigStore.setModuleAvailabilityOverride(ModuleId.PANGGUAI, null) }
        composeRule.onNodeWithText("洗衣服务维护中").assertDoesNotExist()
    }

    @Test
    fun restoredAndDeepLinkedPagesDoNotReopenScanner() {
        val models = createModels()
        val nav = RootNavigation(models)
        nav.scan(ServicePage.LAUNDRY)
        assertEquals(ServicePage.LAUNDRY, nav.requestedScanner)
        val saver = RootNavigation.saver(models)
        val saved = with(saver) { androidx.compose.runtime.saveable.SaverScope { true }.save(nav) }
        val restored = checkNotNull(saver.restore(checkNotNull(saved)))
        assertEquals(ServicePage.LAUNDRY, restored.page)
        assertNull(restored.requestedScanner)
        nav.openRoute(checkNotNull(resolveRootRoute("life")), canViewRecords = false)
        assertEquals(ServicePage.WATER, nav.page)
        assertNull(nav.requestedScanner)
    }

    @Test
    fun rootModelsResolvesViewModelsOnDemandAndCachesPerType() {
        val resolved = linkedSetOf<Class<out androidx.lifecycle.ViewModel>>()
        val models = createModels(onResolve = { resolved += it })
        val standalone = RootTab("sample", R.string.tab_portal, R.drawable.ic_apps) {
            Text("按需解析示例")
        }
        mountRoot(tabs = listOf(standalone), models = models)

        composeRule.onNodeWithText("按需解析示例").assertIsDisplayed()
        assertTrue(CampusAuthViewModel::class.java in resolved)
        assertFalse(BusViewModel::class.java in resolved)
        assertFalse(MailViewModel::class.java in resolved)
        assertFalse(CardViewModel::class.java in resolved)

        val firstBus = models.viewModel<BusViewModel>()
        val secondBus = models.viewModel<BusViewModel>()
        assertSame(firstBus, secondBus)
    }
}
