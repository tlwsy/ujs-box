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
import com.ujsbox.app.PangguaiAlarms
import com.ujsbox.app.design.UjsBoxTheme
import com.ujsbox.app.ui.academic.grades.GradesPane
import com.ujsbox.app.ui.academic.timetable.AcademicScreen
import com.ujsbox.app.ui.pangguai.PangguaiLaundryPane
import com.ujsbox.core.common.RemoteConfigStore
import com.ujsbox.feature.academic.AcademicPreset
import com.ujsbox.feature.academic.AcademicUiEvent
import com.ujsbox.feature.academic.AcademicViewModel
import com.ujsbox.feature.academic.AuditClassificationSource
import com.ujsbox.feature.academic.GpaAttemptPolicy
import com.ujsbox.feature.academic.GradeEvaluationNotice
import com.ujsbox.feature.academic.GradeFilterPreset
import com.ujsbox.feature.academic.GradeGpaCalculator
import com.ujsbox.feature.academic.GradeItem
import com.ujsbox.feature.academic.GradeSortMode
import com.ujsbox.feature.academic.GradesScope
import com.ujsbox.feature.academic.GradesUiState
import com.ujsbox.feature.pangguai.PangguaiModuleEntry
import com.ujsbox.feature.pangguai.PangguaiPreset
import com.ujsbox.feature.pangguai.PangguaiUiEvent
import com.ujsbox.feature.pangguai.PangguaiViewModel
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Main-path UI interaction tests for Academic (timetable -> grades -> timetable)
 * and Pangguai (content devices -> maintenance degradation -> error retry).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class MainPathsUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun disableSystemAnimations() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    @Test
    fun academicMainPathSwitchesBetweenTimetableAndGradesAndHandlesVpnConflict() {
        val vm = AcademicViewModel(null)
        vm.onEvent(AcademicUiEvent.DebugSetState(AcademicPreset.CONTENT))

        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                AcademicScreen(
                    viewModel = vm,
                    hasLocalCampusScope = true,
                    onOpenAuthSheet = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Timetable main view shows sample course and tab switcher.
        composeRule.onAllNodesWithText("高等数学", substring = true).onFirst().assertIsDisplayed()

        // Switch to Grades tab and verify GPA & course grades render.
        composeRule.onNodeWithText("成绩").performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("绩点", substring = true).onFirst().assertIsDisplayed()
        composeRule.onNodeWithText("成绩概览").assertIsDisplayed()

        // Switch back to Timetable tab.
        composeRule.onNodeWithText("课表").performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("高等数学", substring = true).onFirst().assertIsDisplayed()

        // Verify VpnConflict renders both retry and ignore actions.
        vm.onEvent(AcademicUiEvent.DebugSetState(AcademicPreset.VPN_CONFLICT))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("疑似 VPN 或网络环境冲突").assertIsDisplayed()
        composeRule.onNodeWithText("重试").assertIsDisplayed()
        composeRule.onNodeWithText("忽略并继续尝试").assertIsDisplayed()
    }

    @Test
    fun pangguaiMainPathRendersDevicesMaintenanceAndErrorStates() {
        val alarms = PangguaiAlarms(ApplicationProvider.getApplicationContext<Application>())
        val config = RemoteConfigStore()
        val vm = PangguaiViewModel(PangguaiModuleEntry(config))
        vm.onEvent(PangguaiUiEvent.DebugSetState(PangguaiPreset.EMPTY))

        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                PangguaiLaundryPane(
                    viewModel = vm,
                    scanOnEntry = false,
                    reminderAlarms = alarms,
                    onScanConsumed = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("还没有胖乖设备").assertIsDisplayed()
        composeRule.onNodeWithText("加载示例设备").performClick()
        composeRule.onNodeWithText("洗衣机").assertIsDisplayed()
        composeRule.onNodeWithText("设置提醒").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("刷新").performClick()
        composeRule.onNodeWithText("还没有胖乖设备").assertIsDisplayed()

        // Maintenance degradation displays fallback entry.
        vm.onEvent(PangguaiUiEvent.DebugSetState(PangguaiPreset.MAINTENANCE))
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("维护", substring = true).onFirst().assertIsDisplayed()

        // Error state displays readable error message and retry button.
        vm.onEvent(PangguaiUiEvent.DebugSetState(PangguaiPreset.ERROR))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("重试").performClick()
        composeRule.onNodeWithText("刷新设备列表").assertIsDisplayed()
    }

    @Test
    fun gradesEvaluationNoticeShowsBannerWithPreservedGradesAndPortalAction() {
        var portalClicks = 0
        var refreshClicks = 0
        val sampleGrade = GradeItem(
            courseId = "06610001",
            courseName = "高等数学(上)",
            termLabel = "2025-2026 第一学期",
            credit = 5.0,
            scoreText = "90",
            gradePoint = 4.0,
            isPassed = true,
            academicYear = 2025,
            semesterCode = "3",
        )
        val preservedState = GradeGpaCalculator.projectState(
            allGradesRaw = listOf(sampleGrade),
            auditSource = AuditClassificationSource.ACADEMIC_AUDIT_SYNCED,
            selectedScope = GradesScope.All,
            attemptPolicy = GpaAttemptPolicy.FIRST_ATTEMPT,
            filterPreset = GradeFilterPreset.ALL,
            sortMode = GradeSortMode.TERM_DESC,
            searchQuery = "",
            isCustomGpaMode = false,
            customSelectedKeys = emptySet(),
            evaluationNotice = GradeEvaluationNotice(
                affectedTerms = listOf("2026-2027学年1学期"),
                queryBlocked = true,
                preservedCachedGrades = true,
            ),
        )

        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                GradesPane(
                    gradesState = preservedState,
                    isSearchOpen = false,
                    onOpenControls = {},
                    onOpenAuthSheet = {},
                    onOpenEvaluationPortal = { portalClicks++ },
                    onEvent = { if (it == AcademicUiEvent.RefreshGrades) refreshClicks++ },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("2026-2027学年1学期 尚未完成教学质量评价").assertIsDisplayed()
        composeRule.onNodeWithText("已为你保留本地已有成绩", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("高等数学(上)").assertIsDisplayed()
        composeRule.onNodeWithText("前往教务评教").performClick()
        composeRule.onNodeWithText("刷新成绩").performClick()
        assertEquals(1, portalClicks)
        assertEquals(1, refreshClicks)
    }

    @Test
    fun gradesEvaluationNoticeEmptyStatePromptsEvaluationInsteadOfGenericEmpty() {
        var portalClicks = 0
        var refreshClicks = 0
        val blockedEmptyState = GradesUiState(
            evaluationNotice = GradeEvaluationNotice(
                affectedTerms = listOf("2026-2027学年1学期"),
                queryBlocked = true,
                preservedCachedGrades = false,
            ),
        )

        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                GradesPane(
                    gradesState = blockedEmptyState,
                    isSearchOpen = false,
                    onOpenControls = {},
                    onOpenAuthSheet = {},
                    onOpenEvaluationPortal = { portalClicks++ },
                    onEvent = { if (it == AcademicUiEvent.RefreshGrades) refreshClicks++ },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("需先完成教学质量评价").assertIsDisplayed()
        composeRule.onNodeWithText("2026-2027学年1学期", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("前往教务系统评教").performClick()
        composeRule.onNodeWithText("已完成，重新查询").performClick()
        assertEquals(1, portalClicks)
        assertEquals(1, refreshClicks)
    }
}
