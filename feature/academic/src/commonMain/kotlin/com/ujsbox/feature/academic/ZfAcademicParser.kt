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

internal data class DiscoveredAcademicMenu(
    val timetableCode: String? = null, val timetableIndexPath: String? = null,
    val gradesCode: String? = null, val gradesIndexPath: String? = null,
    val examsCode: String? = null, val examsIndexPath: String? = null,
    val auditCode: String? = null, val auditIndexPath: String? = null,
    val classroomCode: String? = null, val classroomIndexPath: String? = null,
)

internal object ZfAcademicParser {
    const val MAX_EVALUATION_TERMS = 16
    private const val INCOMPLETE_EVALUATION = "未(?:完全|完成(?:教学(?:质量)?)?)评价"
    private val incompleteEvaluation = Regex(INCOMPLETE_EVALUATION)
    private val blockedQuery = Regex("未开放查询|不能查询成绩|无法查询成绩")
    private val evaluationTerm = Regex("""((?:19|20)\d{2})[-–~](?:19|20)\d{2}(?:学年)?第?([123一二三])学期""")
    private val termNotice = Regex("""[【\[](${evaluationTerm.pattern})$INCOMPLETE_EVALUATION[】\]]""")
    private val htmlTags = Regex("""<[^<>]*>""")
    private val hiddenMarkup = Regex("""(?is)<!--.*?-->|<(script|style)\b[^>]*>.*?</\1\s*>""")
    private val errorBlock = Regex("""(?i)<[^<>]*\b(?:class|id|role)\s*=\s*["'][^"']*(?:error|danger|alert)[^"']*["']""")

    fun parseGradeEvaluationNotice(rawBody: String): GradeEvaluationNotice? {
        if ('未' !in rawBody && !rawBody.contains("\\u672a", ignoreCase = true)) return null
        val json = if (rawBody.trimStart().startsWith('{')) {
            try { Json.parseToJsonElement(rawBody) as? JsonObject }
            catch (_: SerializationException) { null } // A blocked response may contain malformed JSON.
        } else null
        // Course names and comments in grade rows are never evaluation warnings.
        val body = json?.filterKeys { it != "items" }?.values?.joinToString(" ") {
            (it as? JsonPrimitive)?.content ?: it.toString()
        } ?: rawBody
        val html = body.replace("&amp;", "&").replace("&nbsp;", " ").replace("&lt;", "<")
            .replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
            .replace(hiddenMarkup, "")
        val text = html.replace(htmlTags, "").filterNot { it.isWhitespace() }
        if (!incompleteEvaluation.containsMatchIn(text)) return null
        // Only allow bounded year/semester labels. Never copy arbitrary bracket contents into state.
        val terms = termNotice.findAll(text).map { it.groupValues[1] }.distinct().take(MAX_EVALUATION_TERMS).toList()
        val jsonError = json != null && ("items" !in json || "error" in json || json["success"] == JsonPrimitive(false))
        return GradeEvaluationNotice(
            affectedTerms = terms,
            queryBlocked = blockedQuery.containsMatchIn(text) || jsonError || errorBlock.containsMatchIn(html),
        )
    }

    fun evaluationTermLabel(label: String): String? {
        val (year, semester) = evaluationTerm.matchEntire(label.filterNot { it.isWhitespace() })?.destructured ?: return null
        return GradeGpaCalculator.formatTermLabel(year.toInt(), GradeGpaCalculator.normalizeSemesterCode("", semester), label)
    }

    private val menuCode = Regex("""[A-Z][0-9]{3,10}""")
    private val menuPath = Regex("""/?(kbcx|cjcx|kwgl|xsxy|cdjy)/([a-zA-Z0-9_]+)\.html""")
    private val clickMenu = Regex("""\bclickMenu\s*\(\s*(['"])(${menuCode.pattern})\1\s*,\s*(['"])([^'"<>\s]+)\3\s*[,)]""")
    private val menuTag = Regex("""<[a-zA-Z][^<>]*>""")
    private val attribute = Regex("""\s+([\w:-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')""")
    private val inputTag = Regex("""<input\b[^<>]*>""", RegexOption.IGNORE_CASE)
    private val auditHiddenFields = listOf(
        "xh_id", "cjlrxn", "cjlrxq", "bkcjlrxn", "bkcjlrxq",
        "xscjcxkz", "cjcxkzzt", "cjztkz", "cjzt", "fromXh_id",
    )

    fun parseMenuGnmkdm(menuHtml: String): DiscoveredAcademicMenu {
        data class Link(val code: String, val path: String, val preferred: Boolean)
        val chosen = mutableMapOf<String, Link>()
        fun consider(code: String, rawPath: String) {
            if (!menuCode.matches(code)) return
            val path = rawPath.substringBefore('?')
            val (section, action) = menuPath.matchEntire(path)?.destructured ?: return
            val preferred = when (section) {
                "kbcx" -> listOf("xskbcx", "xsgrkb")
                "cjcx" -> listOf("cjcx", "xscj")
                "xsxy" -> listOf("xsxyqk")
                "cdjy" -> listOf("kxcd")
                else -> listOf("kscx", "xsksxx")
            }.any { action.contains(it, ignoreCase = true) }
            val current = chosen[section]
            if (current == null || (preferred && !current.preferred)) {
                chosen[section] = Link(code, "/${path.removePrefix("/")}", preferred)
            }
        }
        fun readCalls(text: String) {
            for (call in clickMenu.findAll(text)) consider(call.groupValues[2], call.groupValues[4])
        }
        readCalls(menuHtml)
        for (tag in menuTag.findAll(menuHtml)) {
            val attrs = attribute.findAll(tag.value).associate { match ->
                match.groupValues[1].lowercase() to (match.groups[2]?.value ?: match.groupValues[3]).replace("&amp;", "&")
            }
            for ((name, value) in attrs) {
                if (name in setOf("href", "onclick") && '&' in value) {
                    readCalls(value.replace("&quot;", "\"").replace("&#39;", "'"))
                }
                if (name !in setOf("href", "url", "data-url", "data-path", "data-href")) continue
                val queryCode = value.substringAfter('?', "").substringBefore('#').split('&')
                    .firstOrNull { it.startsWith("gnmkdm=") }?.removePrefix("gnmkdm=")
                val code = queryCode ?: attrs["data-gnmkdm"] ?: attrs["gnmkdm"] ?: continue
                consider(code, value)
            }
        }
        return DiscoveredAcademicMenu(
            chosen["kbcx"]?.code, chosen["kbcx"]?.path,
            chosen["cjcx"]?.code, chosen["cjcx"]?.path,
            chosen["kwgl"]?.code, chosen["kwgl"]?.path,
            chosen["xsxy"]?.code, chosen["xsxy"]?.path,
            chosen["cdjy"]?.code, chosen["cdjy"]?.path,
        )
    }

    private fun root(raw: String): JsonObject = try {
        Json.parseToJsonElement(raw) as? JsonObject ?: invalid()
    } catch (_: SerializationException) { invalid() }

    fun inspectTopLevelKeys(raw: String, keyLabel: (String) -> String = { it }): String {
        fun lengthLabel(type: String) = "$type(len=${raw.length})"
        if (raw.trimStart().startsWith('<')) return lengthLabel("HTML")
        val parsed = try { Json.parseToJsonElement(raw) }
            catch (_: SerializationException) { return lengthLabel("NON_JSON") }
        return when (parsed) {
            JsonNull -> "JSON_NULL"
            is JsonArray -> lengthLabel("JSON_ARRAY")
            is JsonObject -> parsed.keys.sorted().map(keyLabel).distinct().joinToString(",")
            is JsonPrimitive -> lengthLabel(if (parsed.isString) "JSON_STRING" else "NON_JSON")
        }
    }

    private fun rows(raw: String, key: String): List<JsonObject> = when (val rows = root(raw)[key]) {
        JsonNull -> emptyList()
        is JsonArray -> rows.map { it as? JsonObject ?: invalid() }
        else -> invalid()
    }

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
    internal fun timetableQuery(term: AcademicTerm) = query(term) + mapOf("kzlx" to "ck", "xsdm" to "")
    internal fun pageQuery(term: AcademicTerm, page: Int) = query(term) + mapOf(
        "_search" to "false", "queryModel.sortName" to "", "queryModel.sortOrder" to "asc", "time" to "0",
        "queryModel.currentPage" to page.toString(), "queryModel.showCount" to "100",
    )
    internal fun allGradesPageQuery(page: Int) = mapOf(
        "xnm" to "", "xqm" to "",
        "_search" to "false", "queryModel.sortName" to "", "queryModel.sortOrder" to "asc", "time" to "0",
        "queryModel.currentPage" to page.toString(), "queryModel.showCount" to "100",
    )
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
        val credit = (row["xf"] as? JsonPrimitive)?.contentOrNull?.trim()?.toDoubleOrNull()
            ?.takeIf { it.isFinite() && it >= 0.0 }
        CourseBlockSummary(row.text("kch_id").ifBlank { row.text("kch").ifBlank { title } }, title, row.text("cdmc"), day,
            first, count, row.text("xm"), label, weeks, credit)
    }

    fun parseGrades(rawJson: String, defaultTermLabel: String): List<GradeItem> {
        val rawItems = rows(rawJson, "items").map { row ->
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
            val courseId = row.text("kch").ifBlank { title }
            val xnmmc = row.text("xnmmc")
            val xqmmc = row.text("xqmmc")
            val xnmText = row.text("xnm")
            val xqmText = row.text("xqm")
            val academicYear = xnmText.toIntOrNull()
                ?: xnmmc.substringBefore('-').trim().toIntOrNull()
            val semesterCode = GradeGpaCalculator.normalizeSemesterCode(xqmText, xqmmc)
            val resolvedTermLabel = when {
                academicYear != null && semesterCode != null ->
                    GradeGpaCalculator.formatTermLabel(academicYear, semesterCode, defaultTermLabel)
                xnmmc.isNotBlank() && xqmmc.isNotBlank() -> "$xnmmc $xqmmc"
                else -> defaultTermLabel
            }
            val courseNature = row.text("kcxzmc")
            val courseCategory = row.text("kclbmc")
            val courseMark = row.text("kcbj")
            val examNature = row.text("ksxz")
            val isInvalidated = row.text("cjsfzf") in setOf("是", "1", "true", "TRUE")
            val isSchoolElective = GradeGpaCalculator.isSchoolElectiveNature(courseNature)
            val jxbId = row.text("jxb_id")
            val termKeyPart = if (academicYear != null && semesterCode != null) {
                "$academicYear-$semesterCode"
            } else {
                resolvedTermLabel
            }
            val baseKey = listOf(courseId, termKeyPart, examNature, jxbId.ifBlank { score }).joinToString("|")
            GradeItem(
                courseId = courseId,
                courseName = title,
                termLabel = resolvedTermLabel,
                credit = optionalNumber("xf") ?: 0.0,
                scoreText = score,
                gradePoint = optionalNumber("jd"),
                isPassed = passed,
                recordKey = baseKey,
                academicYear = academicYear,
                semesterCode = semesterCode,
                courseNature = courseNature,
                courseCategory = courseCategory,
                courseMark = courseMark,
                examNature = examNature,
                isOutsidePlanOther = false,
                isSchoolElective = isSchoolElective,
                isInvalidated = isInvalidated,
            )
        }
        return GradeGpaCalculator.ensureRecordKeys(rawItems)
    }

    /**
     * Parses hidden form inputs from `xsxy/xsxyqk_cxXsxyqkIndex.html` needed to query the
     * outside-plan "其他课程" (`xfyqjd_id=qtkcxfyq`) course list.
     */
    fun parseAcademicAuditOtherCourseParams(indexHtml: String): Map<String, String>? {
        val values = mutableMapOf<String, String>()
        for (tag in inputTag.findAll(indexHtml)) {
            val attrs = attribute.findAll(tag.value).associate { match ->
                match.groupValues[1].lowercase() to (match.groups[2]?.value ?: match.groupValues[3]).replace("&amp;", "&")
            }
            val key = attrs["id"]?.takeIf { it.isNotBlank() } ?: attrs["name"]?.takeIf { it.isNotBlank() } ?: continue
            if (key in auditHiddenFields) {
                values[key] = attrs["value"].orEmpty().trim()
            }
        }
        val hasQtkcMarker = indexHtml.contains("qtkcxfyq") || indexHtml.contains("xsxyqk")
        if (!hasQtkcMarker && values.isEmpty()) return null
        val params = linkedMapOf("xfyqjd_id" to "qtkcxfyq")
        for (field in auditHiddenFields) {
            if (field == "fromXh_id") {
                values[field]?.let { params[field] = it }
            } else {
                params[field] = values[field].orEmpty()
            }
        }
        return params
    }

    /**
     * Parses the JSON array (or `{items:[...]}`) returned by `xsxy/xsxyqk_cxJxzxjhxfyqKcxx.html`
     * for `xfyqjd_id=qtkcxfyq`, returning course IDs (`KCH` / `kch`) belonging to outside-plan
     * "其他课程".
     */
    fun parseAuditOtherCourseIds(rawJson: String): Set<String> {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty() || trimmed == "null") return emptySet()
        val parsed = try {
            Json.parseToJsonElement(trimmed)
        } catch (_: SerializationException) {
            invalid()
        }
        val array = when (parsed) {
            JsonNull -> return emptySet()
            is JsonArray -> parsed
            is JsonObject -> when (val items = parsed["items"]) {
                JsonNull -> return emptySet()
                is JsonArray -> items
                else -> invalid()
            }
            else -> invalid()
        }
        val ids = linkedSetOf<String>()
        for (element in array) {
            val obj = element as? JsonObject ?: invalid()
            val kch = obj.text("KCH").ifBlank { obj.text("kch") }
            if (kch.isNotBlank()) ids += kch
        }
        return ids
    }

    fun parseExams(rawJson: String, defaultTermLabel: String) = rows(rawJson, "items").map { row ->
        val title = row.required("kcmc")
        val time = row.text("kssj")
        ExamItem(row.text("kch").ifBlank { "$title@$time" }, title, time, row.text("cdmc").ifBlank { row.text("cdbh") },
            row.text("zwh"), row.term(defaultTermLabel))
    }
}
