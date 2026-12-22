package com.ujsbox.app.ui

import android.app.Application
import android.provider.Settings
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ujsbox.app.design.UjsBoxTheme
import com.ujsbox.feature.academic.AcademicPreset
import com.ujsbox.feature.academic.AcademicUiEvent
import com.ujsbox.feature.academic.AcademicViewModel
import com.ujsbox.shared.AppContainer
import org.junit.After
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

    private fun mountRoot(initialRouteHost: String? = null) {
        val academicVm = AcademicViewModel(null).apply {
            onEvent(AcademicUiEvent.DebugSetState(AcademicPreset.CONTENT))
        }
        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                UjsBoxRootScreen(
                    diagnosticLogStore = container.diagnosticLogStore,
                    remoteConfigStore = container.remoteConfigStore,
                    campusSessionClient = container.campusSessionClient,
                    campusAuthViewModel = container.makeCampusAuthViewModel(),
                    academicViewModel = academicVm,
                    hubViewModel = container.makeCampusHubViewModel(),
                    mailViewModel = container.makeMailViewModel(),
                    volunteerViewModel = container.makeVolunteerViewModel(),
                    portalViewModel = container.makePortalViewModel(),
                    pangguaiViewModel = container.makePangguaiViewModel(),
                    quzhiViewModel = container.makeQuzhiViewModel(),
                    busViewModel = container.makeBusViewModel(),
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
}
