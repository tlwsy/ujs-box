package com.ujsbox.app.ui

import android.app.Application
import android.provider.Settings
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ujsbox.app.design.UjsBoxTheme
import com.ujsbox.app.ui.study.StudyScreen
import com.ujsbox.feature.academic.EmptyClassroomDebugPreset
import com.ujsbox.feature.academic.EmptyClassroomUiEvent
import com.ujsbox.feature.academic.EmptyClassroomUiState
import com.ujsbox.feature.academic.EmptyClassroomViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
class StudyScreenUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun disableSystemAnimations() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    @Test
    fun studyScreenRendersFiveStatesAndM4TimetableRecommendation() {
        val vm = EmptyClassroomViewModel()
        vm.onEvent(EmptyClassroomUiEvent.DebugSetState(EmptyClassroomDebugPreset.CONTENT))

        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                StudyScreen(
                    viewModel = vm,
                    canViewRecords = true,
                    onLogin = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Library entry is removed.
        composeRule.onAllNodesWithText("图书馆座位", substring = true).assertCountEquals(0)

        // Content state shows M4 recommendation card, source label, and fixture rooms.
        val initialContent = vm.state.value as? EmptyClassroomUiState.Content
        assertNotNull(initialContent?.recommendation)
        val rec = requireNotNull(initialContent?.recommendation)
        composeRule.onAllNodesWithText(rec.title, substring = false).onFirst().assertIsDisplayed()
        composeRule.onAllNodesWithText("三山楼", substring = true).onFirst().assertIsDisplayed()

        // Applying a non-matching search produces Empty while preserving recommendation card + gap button.
        vm.onEvent(EmptyClassroomUiEvent.UpdateSearchQuery("不存在的教室XYZ"))
        composeRule.waitForIdle()
        assertTrue(vm.state.value is EmptyClassroomUiState.Empty)
        composeRule.onAllNodesWithText(rec.title, substring = false).onFirst().assertIsDisplayed()
        if (rec.suggestedPeriods.isNotEmpty()) {
            composeRule.onNodeWithText("按空档查空教室").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            val afterApply = vm.state.value as? EmptyClassroomUiState.Content
            assertNotNull(afterApply)
            assertEquals("", afterApply?.filter?.searchQuery)
        }

        // Verify Empty preset keeps filter controls visible.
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
