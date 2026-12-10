package com.ujsbox.feature.academic

import com.ujsbox.core.common.DomainError
import com.ujsbox.schoolauth.CampusFailure
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*

private fun invalid(): Nothing = throw CampusFailure(DomainError.ParseFailure("无法识别教务数据格式"))

internal object ZfWeekSpecParser {
    private val range = Regex("""第?(\d{1,2})(?:[-~至](\d{1,2}))?周?(?:\(([单双])周?\))?""")
    fun parseWeeks(spec: String): List<Int> {
        val result = BooleanArray(31)
        for (part in spec.replace('（', '(').replace('）', ')').split(',', '，', '、')) {
            val match = range.matchEntire(part.filterNot(Char::isWhitespace)) ?: return emptyList()
            val (start, end, parity) = match.destructured
            val first = start.toInt()
            val last = end.toIntOrNull() ?: first
            if (first !in 1..30 || last !in first..30) return emptyList()
            for (week in first..last) if (parity.isEmpty() || (week % 2 == 1) == (parity == "单")) result[week] = true
        }
        return (1..30).filter { result[it] }
    }

}

internal object ZfPeriodRangeParser {
    private val range = Regex("""(\d{1,2})(?:\s*-\s*(\d{1,2}))?节?""")
    fun parsePeriods(spec: String): Pair<Int, Int> {
        val (start, end) = range.matchEntire(spec.trim())?.destructured ?: invalid()
        val first = start.toInt()
        val last = end.toIntOrNull() ?: first
        if (first !in 1..30 || last !in first..30) invalid()
        return first to last - first + 1
    }
}

internal object ZfAcademicParser {
    private fun root(raw: String): JsonObject = try {
        Json.parseToJsonElement(raw) as? JsonObject ?: invalid()
    } catch (_: SerializationException) { invalid() }
    private fun rows(raw: String, key: String): List<JsonObject> = (root(raw)[key] as? JsonArray ?: invalid())
        .map { it as? JsonObject ?: invalid() }
    private fun JsonObject.text(key: String): String = when (val value = get(key)) {
        null, JsonNull -> ""
        is JsonPrimitive -> value.content.trim()
        else -> invalid()
    }
    private fun JsonObject.required(key: String) = text(key).ifBlank { invalid() }
    private fun JsonObject.term(default: String): String {
        val year = text("xnmmc")
        val semester = text("xqmmc")
        return if (year.isBlank() || semester.isBlank()) default else "$year $semester"
    }
    internal fun query(term: AcademicTerm) = mapOf("xnm" to term.academicYear.toString(), "xqm" to term.semesterCode)
    internal fun pageQuery(term: AcademicTerm, page: Int) = query(term) + mapOf(
        "queryModel.currentPage" to page.toString(), "queryModel.showCount" to "100")
    internal fun pageCount(raw: String): Int = root(raw).text("totalPage").let {
        if (it.isBlank()) 1 else it.toIntOrNull()?.takeIf { count -> count in 0..100 } ?: invalid()
    }

    fun parseTimetable(rawJson: String) = rows(rawJson, "kbList").map { row ->
        val day = row.text("xqj").toIntOrNull() ?: row.text("xqjmc").let {
            it.toIntOrNull() ?: when (it.removePrefix("星期").removePrefix("周")) {
                "一" -> 1; "二" -> 2; "三" -> 3; "四" -> 4; "五" -> 5; "六" -> 6; "日", "天" -> 7; else -> invalid()
            }
        }
        if (day !in 1..7) invalid()
        val (first, count) = ZfPeriodRangeParser.parsePeriods(row.required("jcs"))
        val title = row.required("kcmc")
        val label = row.text("zcd")
        val weeks = ZfWeekSpecParser.parseWeeks(label)
        if (label.isNotEmpty() && weeks.isEmpty()) invalid()
        CourseBlockSummary(row.text("kch_id").ifBlank { row.text("kch").ifBlank { title } }, title, row.text("cdmc"), day,
            first, count, row.text("xm"), label, weeks)
    }
    fun parseGrades(rawJson: String, defaultTermLabel: String) = rows(rawJson, "items").map { row ->
        val title = row.required("kcmc")
        val score = row.text("cj")
        val passed = score.toDoubleOrNull()?.let { it >= 60 } ?: when (score) {
            "优", "良", "中", "优秀", "良好", "中等", "及格", "合格", "通过" -> true
            "" -> row.text("sfdk") in setOf("通过", "合格", "及格")
            else -> false
        }
        fun optionalNumber(key: String) = row.text(key).takeIf { it.isNotEmpty() && it != "--" }?.let {
            it.toDoubleOrNull()?.takeIf(Double::isFinite) ?: invalid()
        }
        GradeItem(row.text("kch").ifBlank { title }, title, row.term(defaultTermLabel), optionalNumber("xf") ?: 0.0,
            score, optionalNumber("jd"), passed)
    }
    fun parseExams(rawJson: String, defaultTermLabel: String) = rows(rawJson, "items").map { row ->
        val title = row.required("kcmc")
        val time = row.text("kssj")
        ExamItem(row.text("kch").ifBlank { "$title@$time" }, title, time, row.text("cdmc").ifBlank { row.text("cdbh") },
            row.text("zwh"), row.term(defaultTermLabel))
    }
}
