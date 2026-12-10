package com.ujsbox.feature.academic

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlin.time.Clock

@Serializable
data class CourseBlockSummary(val courseId: String, val title: String, val room: String, val weekday: Int,
    val firstPeriod: Int, val periodCount: Int, val teacher: String = "", val weeksLabel: String = "",
    val weeks: List<Int> = emptyList())

enum class AcademicTab { TIMETABLE, GRADES, EXAMS }

@Serializable
data class AcademicTerm(val academicYear: Int, val semesterCode: String, val displayLabel: String) {
    companion object {
        fun forSemester(year: Int, code: String): AcademicTerm {
            require(year in 1900..9998 && code in setOf("3", "12")) { "Invalid academic term" }
            val name = if (code == "3") "第一学期" else "第二学期"
            return AcademicTerm(year, code, "$year-${year + 1} $name")
        }
        internal fun current(): AcademicTerm {
            val today = Clock.System.now().toLocalDateTime(TimeZone.of("Asia/Shanghai"))
            val month = today.month.ordinal + 1
            return forSemester(if (month < 9) today.year - 1 else today.year, if (month in 2..8) "12" else "3")
        }
    }
}

@Serializable
data class GradeItem(val courseId: String, val courseName: String, val termLabel: String, val credit: Double,
    val scoreText: String, val gradePoint: Double?, val isPassed: Boolean)

@Serializable
data class ExamItem(val examId: String, val courseName: String, val examTimeText: String, val location: String,
    val seatNumber: String, val termLabel: String)

@Serializable
data class AcademicSnapshot(val term: AcademicTerm, val courses: List<CourseBlockSummary>, val grades: List<GradeItem>,
    val exams: List<ExamItem>, val updatedAtEpochMillis: Long)
