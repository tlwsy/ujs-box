package com.ujsbox.app.ui

import android.app.Application
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.app.design.UjsBoxTheme
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.ui.dashboard.DashboardEditorContent
import com.ujsbox.app.ui.dashboard.TodayDashboardScreen
import com.ujsbox.core.storage.NamespacedCacheStore
import com.ujsbox.core.storage.db.UjsBoxCache
import com.ujsbox.feature.academic.AcademicPreset
import com.ujsbox.feature.academic.AcademicUiEvent
import com.ujsbox.feature.academic.AcademicViewModel
import com.ujsbox.feature.bus.BusViewModel
import com.ujsbox.feature.card.CardViewModel
import com.ujsbox.feature.academic.EmptyClassroomViewModel
import com.ujsbox.feature.mail.MailViewModel
import com.ujsbox.feature.pangguai.PangguaiViewModel
import com.ujsbox.feature.parcel.ParcelViewModel
import com.ujsbox.feature.portal.CampusHubViewModel
import com.ujsbox.feature.portal.DashboardCardDensity
import com.ujsbox.feature.quzhi.BathViewModel
import com.ujsbox.feature.quzhi.QuzhiViewModel
import com.ujsbox.feature.quzhi.WaterPreset
import com.ujsbox.feature.quzhi.WaterSessionUiEvent
import com.ujsbox.feature.volunteer.VolunteerViewModel
import com.ujsbox.shared.AppContainer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class DashboardCustomizationUiTest {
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

    private fun createCache(): Pair<JdbcSqliteDriver, NamespacedCacheStore> {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        UjsBoxCache.Schema.create(driver)
        return driver to NamespacedCacheStore(driver)
    }

    @Test
    fun editModeMatchesSnapshotBaseline() {
        val (driver, cache) = createCache()
        try {
            val hub = CampusHubViewModel(cache)
            hub.toggleCard("mail")
            val snapshotPrefs = hub.state.value
            composeRule.setContent {
                UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                    Surface(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background),
                        color = MaterialTheme.colorScheme.background,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(UjsSpacing.lg),
                        ) {
                            DashboardEditorContent(
                                prefs = snapshotPrefs,
                                onAddShortcut = {},
                                onRemoveShortcut = {},
                                onMoveShortcut = { _, _ -> },
                                onToggleCard = {},
                                onMoveCard = { _, _ -> },
                                onSetCardDensity = { _, _ -> },
                                onReset = {},
                                onDone = {},
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithText("自定义今日页").assertIsDisplayed()
            composeRule.onNodeWithText("快捷入口").assertIsDisplayed()
            composeRule.onNodeWithText("今日卡片").assertIsDisplayed()
            ComposeScreenshotVerifier.assertMatchesSnapshot(composeRule.onRoot(), "dashboard_edit_mode")
        } finally {
            cache.close()
            driver.close()
        }
    }

    @Test
    fun todayDashboardEditModePersistsShortcutsCardsAndDensityAcrossRestart() {
        val (driver, cache) = createCache()
        try {
            val hub = CampusHubViewModel(cache)
            val academicVm = AcademicViewModel(null).apply {
                onEvent(AcademicUiEvent.DebugSetState(AcademicPreset.CONTENT))
            }
            val models = RootModels.forContainer(
                container = container,
                overrides = mapOf(
                    CampusHubViewModel::class.java to hub,
                    AcademicViewModel::class.java to academicVm,
                ),
            )
            composeRule.setContent {
                UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                    TodayDashboardScreen(
                        hub = hub,
                        signedIn = true,
                        offline = false,
                        academic = academicVm,
                        study = models.viewModel<EmptyClassroomViewModel>(),
                        volunteer = models.viewModel<VolunteerViewModel>(),
                        mail = models.viewModel<MailViewModel>(),
                        water = models.viewModel<QuzhiViewModel>(),
                        bath = models.viewModel<BathViewModel>(),
                        laundry = models.viewModel<PangguaiViewModel>(),
                        bus = models.viewModel<BusViewModel>(),
                        parcel = models.viewModel<ParcelViewModel>(),
                        card = models.viewModel<CardViewModel>(),
                        onLogin = {},
                        onReconnect = {},
                        onAcademic = {},
                        onOpen = {},
                        onNative = {},
                    )
                }
            }
            composeRule.waitForIdle()

            // Enter edit mode directly from Today dashboard header.
            composeRule.onNodeWithContentDescription("自定义今日页").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("自定义今日页").assertIsDisplayed()

            // Customize shortcuts: remove water, add card via picker sheet.
            composeRule.onNodeWithContentDescription("移除快捷入口趣智饮水").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("添加快捷入口").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("管理快捷入口").assertIsDisplayed()
            composeRule.onNodeWithContentDescription("未添加校园卡").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("确定").performClick()
            composeRule.waitForIdle()

            // Reorder shortcut (move card up before volunteer) via drag handle accessibility action.
            val shortcutDragHandle = composeRule.onNodeWithContentDescription("拖动排序快捷入口校园卡")
            val shortcutActions = shortcutDragHandle.fetchSemanticsNode().config[SemanticsActions.CustomActions]
            val moveShortcutUp = shortcutActions.first { it.label == "上移快捷入口校园卡" }
            composeRule.runOnIdle { assertTrue(moveShortcutUp.action()) }
            composeRule.waitForIdle()

            // Switch academic card density to full-day list.
            composeRule.onNodeWithText("全天列表").performScrollTo().performClick()
            composeRule.waitForIdle()

            // Reorder volunteer card up using accessibility custom action on drag handle.
            val dragHandle = composeRule.onNodeWithContentDescription("拖动排序卡片志愿服务")
            val customActions = dragHandle.fetchSemanticsNode().config[SemanticsActions.CustomActions]
            val moveUp = customActions.first { it.label == "上移卡片志愿服务" }
            composeRule.runOnIdle { assertTrue(moveUp.action()) }
            composeRule.waitForIdle()

            // Toggle bus card hidden (select the card row under "今日卡片", not the shortcut row).
            composeRule.onAllNodesWithText("实时公交").onLast().performScrollTo().performClick()
            composeRule.waitForIdle()

            // Exit edit mode.
            composeRule.onNodeWithText("完成").performScrollTo().performClick()
            composeRule.waitForIdle()

            // Simulate app restart with a fresh CampusHubViewModel reading from the same NamespacedCacheStore.
            val restored = CampusHubViewModel(cache).state.value
            assertEquals(listOf("bus", "mail", "card", "volunteer"), restored.shortcuts.map { it.key })
            assertEquals(restored.shortcuts, restored.pinned)
            assertEquals("volunteer", restored.cards.first().key)
            assertFalse(restored.cards.single { it.key == "bus" }.visible)
            assertEquals(DashboardCardDensity.DETAILED, restored.cards.single { it.key == "academic" }.density)
        } finally {
            cache.close()
            driver.close()
        }
    }

    @Test
    fun activeWaterOrderRemainsPinnedEvenWhenEditingAndAllCardsHidden() {
        val (driver, cache) = createCache()
        try {
            val hub = CampusHubViewModel(cache)
            hub.state.value.cards.forEach { card -> hub.setCardVisible(card.key, false) }
            val models = RootModels.forContainer(
                container = container,
                overrides = mapOf(CampusHubViewModel::class.java to hub),
            )
            val waterVm = models.viewModel<QuzhiViewModel>().apply {
                onEvent(WaterSessionUiEvent.DebugSetState(WaterPreset.RECONCILING))
            }
            composeRule.setContent {
                UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                    TodayDashboardScreen(
                        hub = hub,
                        signedIn = false,
                        offline = false,
                        academic = models.viewModel<AcademicViewModel>(),
                        study = models.viewModel<EmptyClassroomViewModel>(),
                        volunteer = models.viewModel<VolunteerViewModel>(),
                        mail = models.viewModel<MailViewModel>(),
                        water = waterVm,
                        bath = models.viewModel<BathViewModel>(),
                        laundry = models.viewModel<PangguaiViewModel>(),
                        bus = models.viewModel<BusViewModel>(),
                        parcel = models.viewModel<ParcelViewModel>(),
                        card = models.viewModel<CardViewModel>(),
                        onLogin = {},
                        onReconnect = {},
                        onAcademic = {},
                        onOpen = {},
                        onNative = {},
                        initialEditing = true,
                    )
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithText("趣智饮水 · 订单未结算，请核对").assertIsDisplayed()
            composeRule.onNodeWithText("自定义今日页").assertIsDisplayed()

            // Exit edit mode: active water card stays pinned, and hidden cards show empty state with edit entry.
            composeRule.onNodeWithText("完成").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("趣智饮水 · 订单未结算，请核对").assertIsDisplayed()
            composeRule.onNodeWithText("今日卡片已隐藏").assertIsDisplayed()
        } finally {
            cache.close()
            driver.close()
        }
    }
}
