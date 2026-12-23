package com.ujsbox.feature.academic

import kotlinx.datetime.LocalDate
import kotlinx.datetime.number
import kotlinx.serialization.Serializable

@Serializable
data class CourseBlockSummary(val courseId: String, val title: String, val room: String, val weekday: Int,
    val firstPeriod: Int, val periodCount: Int, val teacher: String = "", val weeksLabel: String = "",
    val weeks: List<Int> = emptyList(), val credit: Double? = null)

enum class AcademicTab { TIMETABLE, GRADES, EXAMS }

@Serializable
data class AcademicTerm(val academicYear: Int, val semesterCode: String, val displayLabel: String) {
    companion object {
        fun forSemester(year: Int, code: String): AcademicTerm {
            require(year in 1900..9998 && code in setOf("3", "12")) { "Invalid academic term" }
            val name = if (code == "3") "第一学期" else "第二学期"
            return AcademicTerm(year, code, "$year-${year + 1} $name")
        }
        internal fun current(today: LocalDate = UjsAcademicCalendar.currentShanghaiDate()): AcademicTerm {
            val fall = forSemester(today.year, "3")
            val start = UjsAcademicCalendar.defaultConfigFor(fall).firstMondayIso
            if (today >= LocalDate.parse(start)) return fall
            return forSemester(today.year - 1, if (today.month.number == 1) "3" else "12")
        }
    }
}

@Serializable
data class GradeItem(
    val courseId: String,
    val courseName: String,
    val termLabel: String,
    val credit: Double,
    val scoreText: String,
    val gradePoint: Double?,
    val isPassed: Boolean,
    val recordKey: String = "",
    val academicYear: Int? = null,
    val semesterCode: String? = null,
    val courseNature: String = "",
    val courseCategory: String = "",
    val courseMark: String = "",
    val examNature: String = "",
    val isOutsidePlanOther: Boolean = false,
    val isSchoolElective: Boolean = false,
    val isInvalidated: Boolean = false,
)

@Serializable
enum class AuditClassificationSource {
    ACADEMIC_AUDIT_SYNCED,
    FALLBACK_KEYWORD_ONLY,
}

@Serializable
data class GradeEvaluationNotice(
    val affectedTerms: List<String> = emptyList(),
    val queryBlocked: Boolean = false,
    val preservedCachedGrades: Boolean = false,
)

@Serializable
data class GradeBookSnapshot(
    val grades: List<GradeItem>,
    val auditSource: AuditClassificationSource = AuditClassificationSource.FALLBACK_KEYWORD_ONLY,
    val outsidePlanCourseKeys: Set<String> = emptySet(),
    val updatedAtEpochMillis: Long = 0L,
    val evaluationNotice: GradeEvaluationNotice? = null,
)

@Serializable
data class ExamItem(val examId: String, val courseName: String, val examTimeText: String, val location: String,
    val seatNumber: String, val termLabel: String)

@Serializable
data class AcademicSnapshot(val term: AcademicTerm, val courses: List<CourseBlockSummary>, val grades: List<GradeItem>,
    val exams: List<ExamItem>, val updatedAtEpochMillis: Long)
