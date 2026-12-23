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
import com.ujsbox.feature.academic.EmptyClassroomDebugPreset
import com.ujsbox.feature.academic.EmptyClassroomUiEvent
import com.ujsbox.feature.academic.EmptyClassroomViewModel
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
class StudyScreenUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun disableSystemAnimations() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    @Test
    fun studyScreenRendersFiveStatesAndLibraryPreview() {
        val vm = EmptyClassroomViewModel()
        val libraryVm = LibraryViewModel()
        vm.onEvent(EmptyClassroomUiEvent.DebugSetState(EmptyClassroomDebugPreset.CONTENT))
        libraryVm.onEvent(LibraryUiEvent.DebugSetState(LibraryDebugPreset.AUTH_REQUIRED))

        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                StudyScreen(
                    viewModel = vm,
                    libraryViewModel = libraryVm,
                    canViewRecords = true,
                    onLogin = {},
                    onOpenLibraryPortal = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Content state shows source label, disclaimer, and fixture rooms.
        composeRule.onAllNodesWithText("正方教务排课数据", substring = true).onFirst().assertIsDisplayed()
        composeRule.onAllNodesWithText("三山楼", substring = true).onFirst().assertIsDisplayed()

        // Switch to Library Seats preview tab and back.
        composeRule.onNodeWithText("图书馆座位").performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("我去图书馆", substring = true).onFirst().assertIsDisplayed()
        composeRule.onNodeWithText("打开校内图书馆").assertIsDisplayed()

        composeRule.onNodeWithText("空闲教室").performClick()
        composeRule.waitForIdle()

        // Verify Empty state keeps filter controls visible.
        vm.onEvent(EmptyClassroomUiEvent.DebugSetState(EmptyClassroomDebugPreset.EMPTY))
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("今天", substring = false).onFirst().assertIsDisplayed()

        // Verify Error state renders retry action.
        vm.onEvent(EmptyClassroomUiEvent.DebugSetState(EmptyClassroomDebugPreset.ERROR))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("重试").assertIsDisplayed()

        // Verify VpnConflict state renders both retry and ignore actions.
        vm.onEvent(EmptyClassroomUiEvent.DebugSetState(EmptyClassroomDebugPreset.VPN_CONFLICT))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("疑似 VPN 或网络环境冲突").assertIsDisplayed()
        composeRule.onNodeWithText("重试").assertIsDisplayed()
        composeRule.onNodeWithText("忽略并继续尝试").assertIsDisplayed()
    }
}
