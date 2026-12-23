package com.ujsbox.app.ui

import android.app.Application
import android.provider.Settings
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ujsbox.app.design.UjsBoxTheme
import com.ujsbox.feature.library.LibraryDebugPreset
import com.ujsbox.feature.library.LibraryUiEvent
import com.ujsbox.feature.library.LibraryViewModel
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class LibrarySeatPaneUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun disableSystemAnimations() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    @Test
    fun libraryPaneRendersAuthRequiredMaintenanceErrorEmptyContentAndSeatMap() {
        val vm = LibraryViewModel()

        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                LibrarySeatPane(
                    viewModel = vm,
                    onOpenLibraryPortal = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Fixture LoadInitial enters Content; explicitly test AuthRequired without credential paste fields.
        vm.onEvent(LibraryUiEvent.DebugSetState(LibraryDebugPreset.AUTH_REQUIRED))
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("我去图书馆", substring = true).onFirst().assertIsDisplayed()
        composeRule.onNodeWithText("打开校内图书馆").assertIsDisplayed()

        // Expired auth guidance.
        vm.onEvent(LibraryUiEvent.DebugSetState(LibraryDebugPreset.AUTH_EXPIRED))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("图书馆座位授权已过期").assertIsDisplayed()

        // Maintenance fallback view.
        vm.onEvent(LibraryUiEvent.DebugSetState(LibraryDebugPreset.MAINTENANCE))
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("维护", substring = true).onFirst().assertIsDisplayed()

        // Empty state.
        vm.onEvent(LibraryUiEvent.DebugSetState(LibraryDebugPreset.EMPTY))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("重新查询").assertIsDisplayed()

        // Error state.
        vm.onEvent(LibraryUiEvent.DebugSetState(LibraryDebugPreset.ERROR))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("重试").assertIsDisplayed()

        // Content state renders crowding hero, disclaimer, and hall cards.
        vm.onEvent(LibraryUiEvent.DebugSetState(LibraryDebugPreset.CONTENT))
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("可预约余量", substring = true).onFirst().assertIsDisplayed()
        composeRule.onAllNodesWithText("点此查看只读座位图", substring = true).onFirst().assertIsDisplayed()

        // Seat map sheet opens cleanly in read-only mode.
        vm.onEvent(LibraryUiEvent.DebugSetState(LibraryDebugPreset.SEAT_MAP))
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("只读座位图", substring = true).onFirst().assertIsDisplayed()
    }
}
