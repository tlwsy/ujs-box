package com.ujsbox.feature.academic

import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.test.*

class GradeGpaCalculatorTest {

    private fun sampleGrades(): List<GradeItem> = GradeGpaCalculator.ensureRecordKeys(
        listOf(
            // Term 2024-2025 T1: Required core course
            GradeItem(
                courseId = "C001", courseName = "高等数学", termLabel = "2024-2025 第一学期",
                credit = 4.0, scoreText = "90", gradePoint = 4.0, isPassed = true,
                academicYear = 2024, semesterCode = "3", courseNature = "必修课",
                courseCategory = "通识教育必修", examNature = "正常考试",
            ),
            // Term 2024-2025 T1: Plan elective in 通识教育选修 (e.g. PE) - NOT a school elective!
            GradeItem(
                courseId = "C002", courseName = "大学体育", termLabel = "2024-2025 第一学期",
                credit = 1.0, scoreText = "80", gradePoint = 3.0, isPassed = true,
                academicYear = 2024, semesterCode = "3", courseNature = "选修课",
                courseCategory = "通识教育选修", examNature = "正常考试",
            ),
            // Term 2024-2025 T1: Outside-plan "其他课程" (even though kcxzmc says 必修课)
            GradeItem(
                courseId = "C003", courseName = "原专业基础课", termLabel = "2024-2025 第一学期",
                credit = 2.0, scoreText = "70", gradePoint = 2.0, isPassed = true,
                academicYear = 2024, semesterCode = "3", courseNature = "必修课",
                courseCategory = "专业基础必修", examNature = "正常考试",
                isOutsidePlanOther = true,
            ),
            // Term 2024-2025 T2: School elective (校选修课)
            GradeItem(
                courseId = "C004", courseName = "艺术鉴赏", termLabel = "2024-2025 第二学期",
                credit = 2.0, scoreText = "95", gradePoint = 4.5, isPassed = true,
                academicYear = 2024, semesterCode = "12", courseNature = "校选修课",
                courseCategory = "通识教育选修", examNature = "正常考试",
                isSchoolElective = true,
            ),
            // Term 2024-2025 T2: First attempt failed (0.0 gp)
            GradeItem(
                courseId = "C005", courseName = "线性代数", termLabel = "2024-2025 第二学期",
                credit = 3.0, scoreText = "50", gradePoint = 0.0, isPassed = false,
                academicYear = 2024, semesterCode = "12", courseNature = "必修课",
                courseCategory = "通识教育必修", examNature = "正常考试",
            ),
            // Term 2025-2026 T1: Retake of C005 (4.0 gp)
            GradeItem(
                courseId = "C005", courseName = "线性代数", termLabel = "2025-2026 第一学期",
                credit = 3.0, scoreText = "90", gradePoint = 4.0, isPassed = true,
                academicYear = 2025, semesterCode = "3", courseNature = "必修课",
                courseCategory = "通识教育必修", examNature = "重修",
            ),
            // Term 2025-2026 T1: Pass/fail without gradePoint
            GradeItem(
                courseId = "C006", courseName = "军事训练", termLabel = "2025-2026 第一学期",
                credit = 2.0, scoreText = "通过", gradePoint = null, isPassed = true,
                academicYear = 2025, semesterCode = "3", courseNature = "必修课",
                courseCategory = "实验实践环节", examNature = "正常考试",
            ),
            // Term 2025-2026 T1: Invalidated grade (cjsfzf=是)
            GradeItem(
                courseId = "C007", courseName = "作废记录", termLabel = "2025-2026 第一学期",
                credit = 2.0, scoreText = "85", gradePoint = 3.5, isPassed = true,
                academicYear = 2025, semesterCode = "3", courseNature = "必修课",
                courseCategory = "专业基础必修", examNature = "正常考试",
                isInvalidated = true,
            ),
        ),
    )

    private fun assertApprox(expected: Double, actual: Double?, eps: Double = 1e-6) {
        assertNotNull(actual)
        assertTrue(abs(expected - actual) < eps, "Expected $expected, got $actual")
    }

    @Test
    fun weightedAverageFollowsAttemptPolicyButEarnedCreditsCountPassedCoursesOnce() {
        val grades = sampleGrades()
        fun summary(policy: GpaAttemptPolicy) = GradeGpaCalculator.computeAutoSummary(
            grades, AuditClassificationSource.ACADEMIC_AUDIT_SYNCED, policy,
        )
        val first = summary(GpaAttemptPolicy.FIRST_ATTEMPT)
        val best = summary(GpaAttemptPolicy.HIGHEST_GRADE)
        val all = summary(GpaAttemptPolicy.ALL_ATTEMPTS)
        assertApprox(920.0 / 12, first.allCourses.weightedAverage)
        assertApprox(1040.0 / 12, best.allCourses.weightedAverage)
        assertApprox(1190.0 / 15, all.allCourses.weightedAverage)
        assertApprox(590.0 / 8, first.excludingOtherAndSchoolElective.weightedAverage)
        assertEquals(5, first.allCourses.numericCourseCount)
        assertEquals(6, all.allCourses.numericCourseCount)
        for (result in listOf(first, best, all)) assertEquals(14.0, result.earnedCredits)
    }

    @Test
    fun onlyValidNumericScoresContributeToBothSidesOfTheAverage() {
        val template = sampleGrades().first()
        val items = listOf("优", "--", "NaN", "Infinity", "-1", "101", "0", " 87.5 ").mapIndexed { index, score ->
            template.copy(recordKey = "r$index", scoreText = score, credit = if (score == "0") 1.0 else 2.0)
        }
        val keys = items.map { it.recordKey }.toSet()
        val all = GradeGpaCalculator.computeMetrics(items, keys)
        assertApprox(175.0 / 3, all.weightedAverage)
        assertEquals(2, all.numericCourseCount)
        assertEquals(8, all.countedCourseCount)
        assertNull(GradeGpaCalculator.computeMetrics(items, keys - "r6" - "r7").weightedAverage)
        assertNull(GradeGpaCalculator.computeMetrics(items, emptySet()).weightedAverage)
    }

    @Test
    fun earnedCreditsAreScopedAndDoNotDoubleCountSuccessesOrZeroCreditRows() {
        val valid = sampleGrades().first()
        val rows = listOf(valid, valid.copy(academicYear = 2025, examNature = "重修"),
            valid.copy(courseId = "b", credit = 0.0), valid.copy(courseId = "c", credit = Double.NaN),
            valid.copy(courseId = "d", isPassed = false), valid.copy(courseId = "e", isInvalidated = true))
        val summary = GradeGpaCalculator.computeAutoSummary(GradeGpaCalculator.ensureRecordKeys(rows),
            AuditClassificationSource.ACADEMIC_AUDIT_SYNCED, GpaAttemptPolicy.ALL_ATTEMPTS)
        assertEquals(4.0, summary.earnedCredits)
        assertEquals(12.0, summary.allCourses.totalCredits) // failed attempt still has a GPA
    }

    @Test
    fun computesThreeAutoGpasAcrossAttemptPoliciesAndPreservesPlanGeneralElectives() {
        val grades = sampleGrades()

        // FIRST_ATTEMPT (default): C001(4*4=16), C002(1*3=3), C003(2*2=4), C004(2*4.5=9), C005_first(3*0=0)
        // Excluded no-GPA: C006 (null jd) + C007 (invalidated) = 2
        val first = GradeGpaCalculator.computeAutoSummary(
            grades, AuditClassificationSource.ACADEMIC_AUDIT_SYNCED, GpaAttemptPolicy.FIRST_ATTEMPT,
        )
        assertApprox(32.0 / 12.0, first.allCourses.gpa)
        assertEquals(12.0, first.allCourses.totalCredits)
        assertEquals(5, first.allCourses.countedCourseCount)
        assertEquals(2, first.allCourses.excludedNoGpaCount)

        // Excluding other (removes C003): (16 + 3 + 9 + 0) / (4 + 1 + 2 + 3) = 28 / 10 = 2.8
        assertApprox(2.8, first.excludingOther.gpa)
        assertEquals(10.0, first.excludingOther.totalCredits)
        assertEquals(4, first.excludingOther.countedCourseCount)

        // Excluding other + school elective (removes C003 & C004, KEEPS C002 大学体育): (16 + 3 + 0) / (4 + 1 + 3) = 19 / 8 = 2.375
        assertApprox(2.375, first.excludingOtherAndSchoolElective.gpa)
        assertEquals(8.0, first.excludingOtherAndSchoolElective.totalCredits)
        assertEquals(3, first.excludingOtherAndSchoolElective.countedCourseCount)

        // HIGHEST_GRADE: C005 picks retake (3*4=12) instead of 0
        val highest = GradeGpaCalculator.computeAutoSummary(
            grades, AuditClassificationSource.ACADEMIC_AUDIT_SYNCED, GpaAttemptPolicy.HIGHEST_GRADE,
        )
        assertApprox(44.0 / 12.0, highest.allCourses.gpa)
        assertApprox(40.0 / 10.0, highest.excludingOther.gpa)
        assertApprox(31.0 / 8.0, highest.excludingOtherAndSchoolElective.gpa)

        // ALL_ATTEMPTS: counts both C005 attempts (total credits = 15, weighted = 44)
        val all = GradeGpaCalculator.computeAutoSummary(
            grades, AuditClassificationSource.ACADEMIC_AUDIT_SYNCED, GpaAttemptPolicy.ALL_ATTEMPTS,
        )
        assertApprox(44.0 / 15.0, all.allCourses.gpa)
        assertEquals(6, all.allCourses.countedCourseCount)
    }

    @Test
    fun buildsDynamicScopesAndProjectsScopedSummaryAndGroups() {
        val grades = sampleGrades()
        val scopes = GradeGpaCalculator.buildAvailableScopes(grades)
        assertEquals(
            listOf("本科全部", "2025-2026学年", "2025-2026 第一学期", "2024-2025学年", "2024-2025 第二学期", "2024-2025 第一学期"),
            scopes.map { it.label },
        )

        val t1State = GradeGpaCalculator.projectState(
            allGradesRaw = grades,
            auditSource = AuditClassificationSource.ACADEMIC_AUDIT_SYNCED,
            selectedScope = GradesScope.Term(2024, "3", "2024-2025 第一学期"),
            attemptPolicy = GpaAttemptPolicy.FIRST_ATTEMPT,
            filterPreset = GradeFilterPreset.ALL,
            sortMode = GradeSortMode.TERM_DESC,
            searchQuery = "",
            isCustomGpaMode = false,
            customSelectedKeys = emptySet(),
        )
        // T1 has C001(4*4=16), C002(1*3=3), C003(2*2=4) -> 23/7
        assertApprox(23.0 / 7.0, t1State.autoSummary.allCourses.gpa)
        assertApprox(19.0 / 5.0, t1State.autoSummary.excludingOther.gpa)
        assertEquals(1, t1State.groupedItems.size)
        assertEquals("2024-2025 第一学期", t1State.groupedItems.single().termLabel)
    }

    @Test
    fun supportsCustomGpaPresetsIndividualSelectionSearchAndSorting() {
        val grades = sampleGrades()
        val coreKeys = GradeGpaCalculator.buildCustomPresetKeys(
            grades,
            AuditClassificationSource.ACADEMIC_AUDIT_SYNCED,
            GpaAttemptPolicy.HIGHEST_GRADE,
            CustomGpaPreset.EXCLUDE_OTHER_AND_SCHOOL_ELECTIVE,
        )
        // Pick only C001 (4cr, 4.0) and C004 (2cr, 4.5) for standalone custom calculation
        val standaloneKeys = grades.filter { it.courseId in setOf("C001", "C004") }.map { it.recordKey }.toSet()
        val customState = GradeGpaCalculator.projectState(
            allGradesRaw = grades,
            auditSource = AuditClassificationSource.ACADEMIC_AUDIT_SYNCED,
            selectedScope = GradesScope.All,
            attemptPolicy = GpaAttemptPolicy.FIRST_ATTEMPT,
            filterPreset = GradeFilterPreset.ALL,
            sortMode = GradeSortMode.GRADE_POINT_DESC,
            searchQuery = "",
            isCustomGpaMode = true,
            customSelectedKeys = standaloneKeys,
        )
        // (16 + 9) / 6 = 25 / 6
        assertApprox(25.0 / 6.0, customState.customSummary.gpa)
        assertEquals(2, customState.customSummary.countedCourseCount)
        assertEquals(3, coreKeys.size)
        // Sorted descending by gradePoint -> C004 (4.5) first
        assertEquals("C004", customState.groupedItems.single().items.first().item.courseId)

        val searched = GradeGpaCalculator.projectState(
            allGradesRaw = grades,
            auditSource = AuditClassificationSource.ACADEMIC_AUDIT_SYNCED,
            selectedScope = GradesScope.All,
            attemptPolicy = GpaAttemptPolicy.FIRST_ATTEMPT,
            filterPreset = GradeFilterPreset.ONLY_OTHER,
            sortMode = GradeSortMode.TERM_DESC,
            searchQuery = "原专业",
            isCustomGpaMode = false,
            customSelectedKeys = emptySet(),
        )
        assertEquals(1, searched.filteredCount)
        assertEquals("C003", searched.groupedItems.single().items.single().item.courseId)
    }

    @Test
    fun legacyGradeItemJsonRemainsDeserializable() {
        val legacyJson = """{"courseId":"M1","courseName":"高等数学","termLabel":"2025-2026 第一学期","credit":4.0,"scoreText":"88","gradePoint":3.8,"isPassed":true}"""
        val decoded = Json.decodeFromString<GradeItem>(legacyJson)
        assertEquals("M1", decoded.courseId)
        assertEquals("", decoded.courseNature)
        assertFalse(decoded.isOutsidePlanOther)
        assertFalse(decoded.isSchoolElective)
        assertFalse(decoded.isInvalidated)
        val scopes = GradeGpaCalculator.buildAvailableScopes(listOf(decoded))
        assertTrue(scopes.any { it.scope == GradesScope.Term(2025, "3", "2025-2026 第一学期") })
    }
}
