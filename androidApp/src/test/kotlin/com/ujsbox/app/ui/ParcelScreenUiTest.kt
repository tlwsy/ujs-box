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
import com.ujsbox.core.common.MaintenanceNotice
import com.ujsbox.core.common.ModuleAvailability
import com.ujsbox.core.common.ModuleId
import com.ujsbox.feature.parcel.ParcelUiEvent
import com.ujsbox.shared.AppContainer
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class ParcelScreenUiTest {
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

    @Test
    fun parcelScreenSwitchesTabsImportsPickupCodeAndHandlesMaintenance() {
        val viewModel = container.makeParcelViewModel()
        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                ParcelScreen(viewModel = viewModel)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("淘宝身份码").assertIsDisplayed()
        composeRule.onNodeWithText("菜鸟身份码").assertIsDisplayed()

        composeRule.onNodeWithText("取件码").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("暂无本机待取件").assertIsDisplayed()

        composeRule.runOnIdle {
            viewModel.onEvent(
                ParcelUiEvent.ImportFromText("【菜鸟驿站】您的京东快递已到江苏大学西山菜鸟驿站，取件码 3-2-1048"),
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("3-2-1048").assertIsDisplayed()
        composeRule.onAllNodesWithText("西山菜鸟驿站", substring = true).onFirst().assertIsDisplayed()

        composeRule.onNodeWithText("标记已取").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("暂无本机待取件").assertIsDisplayed()
        composeRule.onNodeWithText("已取历史 (1)").assertIsDisplayed()

        composeRule.runOnIdle {
            viewModel.onEvent(ParcelUiEvent.SetIdentityForegroundActive(false))
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            container.remoteConfigStore.setModuleAvailabilityOverride(
                ModuleId.PARCEL,
                ModuleAvailability.Maintenance(
                    MaintenanceNotice("驿站取件维护中", "临时维护，请稍后再试", null),
                ),
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("驿站取件维护中").assertIsDisplayed()
        composeRule.onNodeWithText("在隔离网页中打开官方页面").assertIsDisplayed()
    }
}
