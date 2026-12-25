package com.ujsbox.app.ui

import android.app.Application
import android.provider.Settings
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ujsbox.app.design.UjsBoxTheme
import com.ujsbox.app.ui.bath.BathScreen
import com.ujsbox.feature.quzhi.BathPreset
import com.ujsbox.feature.quzhi.BathUiEvent
import com.ujsbox.feature.quzhi.BathViewModel
import com.ujsbox.shared.AppContainer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class BathScreenUiTest {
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

    private fun mount(preset: BathPreset, onOpenWater: () -> Unit = {}): BathViewModel {
        val vm = container.makeBathViewModel()
        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                BathScreen(viewModel = vm, onOpenQuzhiWater = onOpenWater)
            }
        }
        composeRule.runOnIdle {
            vm.onEvent(BathUiEvent.DebugSetState(preset))
        }
        composeRule.waitForIdle()
        return vm
    }

    @Test
    fun contentPresetDisplaysFreshBathCodeAndLedgerTab() {
        mount(BathPreset.CONTENT)
        composeRule.onNodeWithText("洗浴使用码").assertIsDisplayed()
        composeRule.onNodeWithText("吹风机使用码").assertIsDisplayed()
        composeRule.onNodeWithText("亮屏放大").assertIsDisplayed()

        composeRule.onNodeWithText("余额账单").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("账户余额与提醒").assertIsDisplayed()
        composeRule.onNodeWithText("趣智后勤洗浴账单").assertIsDisplayed()
    }

    @Test
    fun needsPrefixPresetShowsSuffixAndNeverOffersFullScreenCopyableCode() {
        mount(BathPreset.NEEDS_PREFIX)
        composeRule.onNodeWithText("补录已有前 5 位").assertIsDisplayed()
        composeRule.onNodeWithText("重设 5 位前缀").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithText("亮屏放大").fetchSemanticsNodes().size)
    }

    @Test
    fun expiredPresetClearsVisibleCodeAndPromptsRelogin() {
        mount(BathPreset.EXPIRED)
        composeRule.onNodeWithText("重新登录趣智后勤").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithText("复制 8 位码").fetchSemanticsNodes().size)
    }

    @Test
    fun offlinePresetDisplaysCacheNoticeWithoutCopyableCode() {
        mount(BathPreset.OFFLINE)
        composeRule.onAllNodesWithText("离线缓存", substring = true).onFirst().assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithText("复制 8 位码").fetchSemanticsNodes().size)
    }

    @Test
    fun emptyAndMaintenancePresetsRenderExpectedStates() {
        val vm = mount(BathPreset.EMPTY)
        composeRule.onNodeWithText("登录趣智后勤热水").assertIsDisplayed()

        composeRule.runOnIdle { vm.onEvent(BathUiEvent.DebugSetState(BathPreset.MAINTENANCE)) }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("维护", substring = true).onFirst().assertIsDisplayed()
    }
}
