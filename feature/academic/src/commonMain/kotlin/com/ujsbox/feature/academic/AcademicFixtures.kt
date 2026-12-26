package com.ujsbox.feature.academic

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

internal object AcademicFixtures {
    internal fun snapshot(
        term: AcademicTerm, calendar: TermCalendarConfig, today: LocalDate, book: GradeBookSnapshot,
    ): AcademicSnapshot {
        val week = UjsAcademicCalendar.recommendedWeek(calendar, today)
        val days = UjsAcademicCalendar.weekDaysFor(calendar, week, today)
        val date = (days.firstOrNull { it.isToday } ?: days.first()).dateIso
        val exam = ExamItem("demo", "示例考试", "$date(14:00-16:00)", "主楼 101", "08", term.displayLabel)
        val next = ExamItem("demo-next", "大学物理", "${today.plus(1, DateTimeUnit.DAY)} 09:00-11:00",
            "三山楼 305", "12", term.displayLabel)
        return AcademicSnapshot(term, sampleCourses(), book.grades, listOf(exam, next), 0L)
    }

    private fun sampleCourses() = listOf(
        CourseBlockSummary("math", "高等数学(上)", "三江楼 201", 1, 1, 2, credit = 4.0),
        CourseBlockSummary("physics", "大学物理（理论）", "三山楼 305", 1, 3, 2, credit = 3.5),
        CourseBlockSummary("lab", "医学基础实验", "北固校区 101", 1, 7, 2, credit = 1.5),
        CourseBlockSummary("ethics", "思想道德与法治", "讲堂群 102", 2, 3, 2,
            weeksLabel = "1-19周(单)", weeks = (1..19 step 2).toList(), credit = 2.0),
        CourseBlockSummary("history", "中国近现代史纲要", "京江楼 301", 2, 3, 2,
            weeksLabel = "2-20周(双)", weeks = (2..20 step 2).toList(), credit = 2.0),
        CourseBlockSummary("english", "大学英语 II", "主楼 206", 3, 5, 2, credit = 3.0),
        CourseBlockSummary("seminar", "形势与政策", "主楼 301", 3, 6, 1, credit = 1.0),
    )

    internal fun gradeBook(): GradeBookSnapshot {
        val items = GradeGpaCalculator.ensureRecordKeys(
            listOf(
                GradeItem(
                    courseId = "06610001", courseName = "高等数学(上)", termLabel = "2024-2025 第一学期",
                    credit = 5.0, scoreText = "88", gradePoint = 3.8, isPassed = true,
                    academicYear = 2024, semesterCode = "3", courseNature = "必修课",
                    courseCategory = "通识教育必修", courseMark = "主修", examNature = "正常考试",
                ),
                GradeItem(
                    courseId = "06610010", courseName = "大学体育(1)", termLabel = "2024-2025 第一学期",
                    credit = 1.0, scoreText = "91", gradePoint = 4.1, isPassed = true,
                    academicYear = 2024, semesterCode = "3", courseNature = "选修课",
                    courseCategory = "通识教育选修", courseMark = "主修", examNature = "正常考试",
                ),
                GradeItem(
                    courseId = "09900001", courseName = "前专业导论（计划外）", termLabel = "2024-2025 第一学期",
                    credit = 2.0, scoreText = "72", gradePoint = 2.2, isPassed = true,
                    academicYear = 2024, semesterCode = "3", courseNature = "必修课",
                    courseCategory = "专业基础必修", courseMark = "主修", examNature = "正常考试",
                    isOutsidePlanOther = true,
                ),
                GradeItem(
                    courseId = "06610002", courseName = "线性代数", termLabel = "2024-2025 第二学期",
                    credit = 3.0, scoreText = "55", gradePoint = 0.0, isPassed = false,
                    academicYear = 2024, semesterCode = "12", courseNature = "必修课",
                    courseCategory = "通识教育必修", courseMark = "主修", examNature = "正常考试",
                ),
                GradeItem(
                    courseId = "08590002", courseName = "创新创业导论", termLabel = "2024-2025 第二学期",
                    credit = 1.0, scoreText = "95", gradePoint = 4.5, isPassed = true,
                    academicYear = 2024, semesterCode = "12", courseNature = "校选修课",
                    courseCategory = "通识教育选修", courseMark = "主修", examNature = "正常考试",
                    isSchoolElective = true,
                ),
                GradeItem(
                    courseId = "38661001", courseName = "军事技能训练", termLabel = "2024-2025 第二学期",
                    credit = 2.0, scoreText = "通过", gradePoint = null, isPassed = true,
                    academicYear = 2024, semesterCode = "12", courseNature = "必修课",
                    courseCategory = "实验实践环节", courseMark = "主修", examNature = "正常考试",
                ),
                GradeItem(
                    courseId = "06610002", courseName = "线性代数", termLabel = "2025-2026 第一学期",
                    credit = 3.0, scoreText = "86", gradePoint = 3.6, isPassed = true,
                    academicYear = 2025, semesterCode = "3", courseNature = "必修课",
                    courseCategory = "通识教育必修", courseMark = "主修", examNature = "重修",
                ),
                GradeItem(
                    courseId = "25630001", courseName = "工程力学", termLabel = "2025-2026 第一学期",
                    credit = 4.0, scoreText = "92", gradePoint = 4.2, isPassed = true,
                    academicYear = 2025, semesterCode = "3", courseNature = "必修课",
                    courseCategory = "专业基础必修", courseMark = "主修", examNature = "正常考试",
                ),
            ),
        )
        return GradeBookSnapshot(
            grades = items,
            auditSource = AuditClassificationSource.ACADEMIC_AUDIT_SYNCED,
            outsidePlanCourseKeys = setOf("09900001"),
            updatedAtEpochMillis = 0L,
        )
    }
}
