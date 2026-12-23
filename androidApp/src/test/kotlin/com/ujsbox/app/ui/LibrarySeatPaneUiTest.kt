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
import com.ujsbox.feature.library.LibraryDebugPreset
import com.ujsbox.feature.library.LibraryUiEvent
import com.ujsbox.feature.library.LibraryUiState
import com.ujsbox.feature.library.LibraryViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
    fun libraryPaneRendersAllM2AndM3StatesAndInteractiveLifecycle() {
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

        // Explicitly verify AuthRequired & AuthExpired without credential paste fields.
        vm.onEvent(LibraryUiEvent.DebugSetState(LibraryDebugPreset.AUTH_REQUIRED))
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("我去图书馆", substring = true).onFirst().assertIsDisplayed()
        composeRule.onNodeWithText("打开校内图书馆").assertIsDisplayed()

        vm.onEvent(LibraryUiEvent.DebugSetState(LibraryDebugPreset.AUTH_EXPIRED))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("图书馆座位授权已过期").assertIsDisplayed()

        // Maintenance fallback view.
        vm.onEvent(LibraryUiEvent.DebugSetState(LibraryDebugPreset.MAINTENANCE))
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("维护", substring = true).onFirst().assertIsDisplayed()

        // Empty & Error states.
        vm.onEvent(LibraryUiEvent.DebugSetState(LibraryDebugPreset.EMPTY))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("重新查询").assertIsDisplayed()

        vm.onEvent(LibraryUiEvent.DebugSetState(LibraryDebugPreset.ERROR))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("重试").assertIsDisplayed()

        // M3 Pending check-in preset renders cancel action, and auth expiry dismisses an open confirmation dialog.
        vm.onEvent(LibraryUiEvent.DebugSetState(LibraryDebugPreset.RESERVED_PENDING_CHECKIN))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("待签到").assertIsDisplayed()
        composeRule.onNodeWithText("取消预约").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("确认取消预约").assertIsDisplayed()

        vm.onEvent(LibraryUiEvent.DebugSetState(LibraryDebugPreset.AUTH_EXPIRED))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("确认取消预约").assertDoesNotExist()
        composeRule.onNodeWithText("图书馆座位授权已过期").assertIsDisplayed()

        // M3 Checked-in & Away presets render expected lifecycle actions.
        vm.onEvent(LibraryUiEvent.DebugSetState(LibraryDebugPreset.CHECKED_IN))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("普通暂离 (30分)").assertIsDisplayed()
        composeRule.onNodeWithText("用餐暂离 (60分)").assertIsDisplayed()
        composeRule.onNodeWithText("退座释放").assertIsDisplayed()

        vm.onEvent(LibraryUiEvent.DebugSetState(LibraryDebugPreset.AWAY))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("退座释放").assertIsDisplayed()

        // Seat map: verify cancel does not reserve, and confirm creates pending check-in reservation.
        vm.onEvent(LibraryUiEvent.DebugSetState(LibraryDebugPreset.SEAT_MAP))
        composeRule.waitForIdle()
        assertNull((vm.state.value as LibraryUiState.Content).currentReservation)
        vm.onEvent(LibraryUiEvent.SelectSeat("0"))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("预约此座").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("确认预约座位").assertIsDisplayed()
        composeRule.onNodeWithText("取消").performClick()
        composeRule.waitForIdle()
        assertNull((vm.state.value as LibraryUiState.Content).currentReservation)

        composeRule.onNodeWithText("预约此座").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("确认当日选座").performClick()
        composeRule.waitForIdle()
        val afterReserve = vm.state.value as LibraryUiState.Content
        assertNotNull(afterReserve.currentReservation)
        assertEquals(com.ujsbox.feature.library.LibraryReservationPhase.PENDING_CHECKIN, afterReserve.currentReservation?.phase)
        vm.onEvent(LibraryUiEvent.CloseHallSeatMap)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("待签到").assertIsDisplayed()
    }
}
