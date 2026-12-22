package com.ujsbox.app.ui

import android.app.Application
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsBoxTheme
import com.ujsbox.app.design.UjsEmptyStateView
import com.ujsbox.app.design.UjsErrorStateView
import com.ujsbox.app.design.UjsLoadingSkeleton
import com.ujsbox.app.design.UjsMaintenanceStateView
import com.ujsbox.app.design.UjsVpnConflictStateView
import com.ujsbox.app.ui.academic.timetable.AcademicScreen
import com.ujsbox.core.common.DomainError
import com.ujsbox.core.common.MaintenanceNotice
import com.ujsbox.feature.academic.AcademicTab
import com.ujsbox.feature.academic.AcademicPreset
import com.ujsbox.feature.academic.AcademicUiEvent
import com.ujsbox.feature.academic.AcademicViewModel
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class StateViewsScreenshotTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun disableSystemAnimations() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    private fun renderInTheme(content: @androidx.compose.runtime.Composable () -> Unit) {
        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                Surface(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        content()
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun loadingStateMatchesBaseline() {
        renderInTheme {
            UjsLoadingSkeleton(itemCount = 3)
        }
        composeRule.onNodeWithContentDescription("正在加载").assertIsDisplayed()
        ComposeScreenshotVerifier.assertMatchesSnapshot(composeRule.onRoot(), "state_loading")
    }

    @Test
    fun emptyStateMatchesBaseline() {
        renderInTheme {
            UjsEmptyStateView(
                iconRes = R.drawable.ic_calendar_today,
                title = "本周无课",
                description = "当前教学周没有安排课程，可以切换周次或手动添加事项。",
                actionLabel = "刷新课表",
                onAction = {},
            )
        }
        composeRule.onNodeWithText("本周无课").assertIsDisplayed()
        composeRule.onNodeWithText("刷新课表").assertIsDisplayed()
        ComposeScreenshotVerifier.assertMatchesSnapshot(composeRule.onRoot(), "state_empty")
    }

    @Test
    fun errorStateMatchesBaseline() {
        renderInTheme {
            UjsErrorStateView(
                error = DomainError.NetworkUnavailable,
                onRetry = {},
            )
        }
        composeRule.onNodeWithText("网络未连接").assertIsDisplayed()
        composeRule.onNodeWithText("重试").assertIsDisplayed()
        ComposeScreenshotVerifier.assertMatchesSnapshot(composeRule.onRoot(), "state_error")
    }

    @Test
    fun contentStateMatchesBaseline() {
        val vm = AcademicViewModel(null)
        vm.onEvent(AcademicUiEvent.DebugSetState(AcademicPreset.CONTENT))
        // The sample timetable follows the current week. Grades use a fixed sample book.
        vm.onEvent(AcademicUiEvent.SelectTab(AcademicTab.GRADES))
        renderInTheme {
            AcademicScreen(
                viewModel = vm,
                hasLocalCampusScope = true,
                onOpenAuthSheet = {},
            )
        }
        composeRule.onNodeWithText("成绩概览").assertIsDisplayed()
        ComposeScreenshotVerifier.assertMatchesSnapshot(composeRule.onRoot(), "state_content")
    }

    @Test
    fun vpnConflictStateMatchesBaseline() {
        renderInTheme {
            UjsVpnConflictStateView(
                error = DomainError.VpnConflict("校园网或 VPN 可能冲突", canIgnore = true),
                onRetry = {},
                onIgnoreAndContinue = {},
            )
        }
        composeRule.onNodeWithText("疑似 VPN 或网络环境冲突").assertIsDisplayed()
        composeRule.onNodeWithText("重试").assertIsDisplayed()
        composeRule.onNodeWithText("忽略并继续尝试").assertIsDisplayed()
        ComposeScreenshotVerifier.assertMatchesSnapshot(composeRule.onRoot(), "state_vpn_conflict")
    }

    @Test
    fun maintenanceStateMatchesBaseline() {
        renderInTheme {
            UjsMaintenanceStateView(
                notice = MaintenanceNotice(
                    title = "洗衣服务维护中",
                    message = "第三方接口临时升级，请先通过官方小程序办理。",
                    originalServiceUrl = "https://h5.qiekj.com",
                ),
            )
        }
        composeRule.onNodeWithText("洗衣服务维护中").assertIsDisplayed()
        composeRule.onNodeWithText("前往原版服务").assertIsDisplayed()
        ComposeScreenshotVerifier.assertMatchesSnapshot(composeRule.onRoot(), "state_maintenance")
    }
}
