package com.ujsbox.app.ui

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.ujsbox.app.design.UjsBoxTheme
import com.ujsbox.app.ui.academic.grades.GradesPane
import com.ujsbox.app.ui.academic.timetable.ExamsPane
import com.ujsbox.feature.academic.AcademicUiEvent
import com.ujsbox.feature.academic.DisplayedGradeItem
import com.ujsbox.feature.academic.ExamItem
import com.ujsbox.feature.academic.GpaMetrics
import com.ujsbox.feature.academic.GradeEvaluationNotice
import com.ujsbox.feature.academic.GradeItem
import com.ujsbox.feature.academic.GradeReleaseItem
import com.ujsbox.feature.academic.GradeTermGroup
import com.ujsbox.feature.academic.GradeWatchPhase
import com.ujsbox.feature.academic.GradeWatchSettings
import com.ujsbox.feature.academic.GradeWatchStatus
import com.ujsbox.feature.academic.GradeWatchUiState
import com.ujsbox.feature.academic.GradesUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class GradeWatchAndExamUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun gradesPaneShowsSessionExpiredCardAndNewGradeHighlightBanner() {
        val sampleGrade = GradeItem(
            courseId = "MATH101",
            courseName = "高等数学",
            termLabel = "2026-2027 第一学期",
            credit = 4.0,
            scoreText = "92",
            gradePoint = 4.2,
            isPassed = true,
            recordKey = "MATH101|2026-3|正常考试|",
        )
        val watchState = GradeWatchUiState(
            settings = GradeWatchSettings(enabled = true),
            status = GradeWatchStatus(
                phase = GradeWatchPhase.SESSION_EXPIRED,
                baselineInitialized = true,
                unseenNewGradeKeys = listOf(sampleGrade.recordKey),
                recentNewGrades = listOf(
                    GradeReleaseItem(
                        recordKey = sampleGrade.recordKey,
                        courseId = sampleGrade.courseId,
                        courseName = sampleGrade.courseName,
                        termLabel = sampleGrade.termLabel,
                        credit = sampleGrade.credit,
                        scoreText = sampleGrade.scoreText,
                        gradePoint = sampleGrade.gradePoint,
                        isPassed = true,
                        detectedAtEpochMillis = 1_798_000_000_000L,
                    ),
                ),
            ),
            ready = true,
        )
        val gradesState = GradesUiState(
            groupedItems = listOf(
                GradeTermGroup(
                    groupKey = "2026-3",
                    termLabel = "2026-2027 第一学期",
                    summary = GpaMetrics(gpa = 4.2, totalCredits = 4.0, countedCourseCount = 1),
                    items = listOf(
                        DisplayedGradeItem(
                            item = sampleGrade,
                            recordKey = sampleGrade.recordKey,
                            effectiveIsOutsidePlanOther = false,
                            effectiveIsSchoolElective = false,
                            isEligibleForGpa = true,
                            isCountedInPolicy = true,
                            isSelectedForCustomGpa = false,
                            isNewlyReleased = true,
                        ),
                    ),
                ),
            ),
            totalCountInScope = 1,
            filteredCount = 1,
            totalAllGradesCount = 1,
            gradeWatch = watchState,
        )

        var reauthClicked = false
        val events = mutableListOf<AcademicUiEvent>()

        composeRule.setContent {
            UjsBoxTheme {
                GradesPane(
                    gradesState = gradesState,
                    isSearchOpen = false,
                    onOpenControls = {},
                    onOpenGradeWatch = {},
                    onOpenAuthSheet = { reauthClicked = true },
                    onEvent = { events += it },
                )
            }
        }

        composeRule.onNodeWithText("出分提醒已暂停 · 教务会话已失效").assertIsDisplayed()
        composeRule.onNodeWithText("新出分 1 门课程").assertIsDisplayed()

        composeRule.onNodeWithText("去重新登录").performClick()
        assertTrue(reauthClicked)

        composeRule.onNodeWithText("知道了").performClick()
        assertEquals(listOf(AcademicUiEvent.AcknowledgeNewGrades), events)

        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("高等数学"))
        composeRule.onNodeWithText("新出分").assertIsDisplayed()
    }

    @Test
    fun examsPaneDisplaysNextExamCountdownHeroAndSeatBadge() {
        val exams = listOf(
            ExamItem(
                examId = "EX-1",
                courseName = "数据结构",
                examTimeText = "2026-12-30 08:30-10:30",
                location = "三江楼 201",
                seatNumber = "15",
                termLabel = "2026-2027 第一学期",
            ),
        )
        // 2026-12-28 08:30:00 Asia/Shanghai
        val nowSec = 1_798_417_800L

        composeRule.setContent {
            UjsBoxTheme {
                ExamsPane(
                    exams = exams,
                    nowEpochSeconds = nowSec,
                    onRefresh = {},
                )
            }
        }

        composeRule.onNodeWithText("下一场考试倒计时").assertIsDisplayed()
        composeRule.onNodeWithText("座位 15").assertIsDisplayed()
    }

    @Test
    fun gradesPaneShowsSessionExpiredCardEvenWhenEvaluationBlockedAndEmpty() {
        val gradesState = GradesUiState(
            totalAllGradesCount = 0,
            evaluationNotice = GradeEvaluationNotice(
                affectedTerms = listOf("2026-2027学年1学期"),
                queryBlocked = true,
            ),
            gradeWatch = GradeWatchUiState(
                settings = GradeWatchSettings(enabled = true),
                status = GradeWatchStatus(phase = GradeWatchPhase.SESSION_EXPIRED),
                ready = true,
            ),
        )

        composeRule.setContent {
            UjsBoxTheme {
                GradesPane(
                    gradesState = gradesState,
                    isSearchOpen = false,
                    onOpenControls = {},
                    onOpenAuthSheet = {},
                    onEvent = {},
                )
            }
        }

        composeRule.onNodeWithText("出分提醒已暂停 · 教务会话已失效").assertIsDisplayed()
        composeRule.onNodeWithText("需先完成教学质量评价").assertIsDisplayed()
    }
}
