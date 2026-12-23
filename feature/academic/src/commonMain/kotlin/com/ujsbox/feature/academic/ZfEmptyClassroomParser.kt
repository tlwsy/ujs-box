package com.ujsbox.feature.academic

import com.ujsbox.core.common.DomainError
import com.ujsbox.schoolauth.CampusFailure
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*

internal data class ClassroomIndex(
    val campuses: List<ClassroomFilterOption> = emptyList(),
    val buildings: List<ClassroomFilterOption> = emptyList(),
    val categories: List<ClassroomFilterOption> = emptyList(),
    val defaultCampus: String = "",
    val term: AcademicTerm? = null,
)

internal data class ClassroomPage(val rooms: List<EmptyClassroomItem>, val totalPages: Int)

internal object ZfEmptyClassroomParser {
    private val select = Regex("""(?is)<select\b([^<>]*)>(.*?)</select\s*>""")
    private val option = Regex("""(?is)<option\b([^<>]*)>(.*?)(?=</option\s*>|<option\b|$)""")
    private val attribute = Regex("""([:\w-]+)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'<>]+)))?""")
    private val tags = Regex("<[^<>]*>")
    private val login = Regex("""(?i)(?:/cas/login|/xtgl/login|/login\.html|type\s*=\s*["']?password\b|统一身份认证登录|<title>\s*登录)""")
    private val digits = Regex("""\d+""")
    private val floorSuffix = Regex("""^(\d{1,2})\d{2}[a-zA-Z]?$""")
    private val spaces = Regex("""\s+""")

    private fun attrs(text: String) = attribute.findAll(text).associate {
        it.groupValues[1].lowercase() to (it.groups[2]?.value ?: it.groups[3]?.value ?: it.groupValues[4])
    }

    fun rejectLogin(body: String, url: String = "") {
        if (login.containsMatchIn(url.substringBefore('?')) ||
            body.trimStart().startsWith('<') && login.containsMatchIn(body)) {
            throw CampusFailure(DomainError.AuthExpired("教务会话已过期，请重新登录"))
        }
    }

    fun parseIndex(html: String): ClassroomIndex {
        rejectLogin(html)
        if (!html.trimStart().startsWith('<')) invalid()
        val options = mutableMapOf<String, List<ClassroomFilterOption>>()
        val defaults = mutableMapOf<String, String>()
        val keys = setOf("xqh_id", "lh", "cdlb_id", "xnm", "xqm")
        for (element in select.findAll(html)) {
            val attributes = attrs(element.groupValues[1])
            val key = listOfNotNull(attributes["id"], attributes["name"]).firstOrNull { it in keys } ?: continue
            options[key] = option.findAll(element.groupValues[2]).mapNotNull { match ->
                val fields = attrs(match.groupValues[1])
                val id = fields["value"]?.trim()?.takeIf { it.isNotBlank() && "disabled" !in fields } ?: return@mapNotNull null
                if ("selected" in fields) defaults[key] = id
                val name = tags.replace(match.groupValues[2], "").replace("&nbsp;", " ").replace("&amp;", "&").trim()
                ClassroomFilterOption(id, name.ifEmpty { id })
            }.distinctBy { it.id }.toList()
        }
        val year = defaults["xnm"]?.toIntOrNull()
        val semester = defaults["xqm"]
        val campuses = options["xqh_id"].orEmpty()
        return ClassroomIndex(
            campuses, options["lh"].orEmpty(), options["cdlb_id"].orEmpty(),
            defaults["xqh_id"] ?: campuses.firstOrNull()?.id.orEmpty(),
            if (year != null && year in 1900..9998 && (semester == "3" || semester == "12"))
                AcademicTerm.forSemester(year, semester) else null,
        )
    }

    fun mask(periods: List<Int>): String {
        require(periods.isNotEmpty() && periods.all { it in 1..11 })
        return periods.fold(0L) { acc, p -> acc or (1L shl (p - 1)) }.toString()
    }

    fun query(
        term: AcademicTerm, week: Int, weekday: Int, periods: List<Int>, campus: String, building: String,
        page: Int, nowMillis: Long, category: String = "",
    ): Map<String, String> {
        require(week in 1..30 && weekday in 1..7 && page in 1..10)
        return mapOf(
            "fwzt" to "cx", "xqh_id" to campus, "xnm" to term.academicYear.toString(), "xqm" to term.semesterCode,
            "cdlb_id" to category, "cdejlb_id" to "", "qszws" to "", "jszws" to "", "cdmc" to "", "lh" to building,
            "jyfs" to "0", "cdjylx" to "", "sffx" to "", "zcd" to (1L shl (week - 1)).toString(),
            "xqj" to weekday.toString(), "jcd" to mask(periods), "_search" to "false", "nd" to nowMillis.toString(),
            "queryModel.showCount" to "100", "queryModel.currentPage" to page.toString(),
            "queryModel.sortName" to "cdbh", "queryModel.sortOrder" to "asc", "time" to "0",
        )
    }

    private fun invalid(): Nothing = throw CampusFailure(DomainError.ParseFailure("无法识别空闲教室数据"))
    private fun JsonObject.field(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }

    fun parsePage(raw: String, index: ClassroomIndex, campus: String, lastPeriod: Int): ClassroomPage {
        rejectLogin(raw)
        val root = try {
            Json.parseToJsonElement(raw) as? JsonObject ?: invalid()
        } catch (_: SerializationException) { invalid() }
        val items = root["items"] as? JsonArray ?: invalid()
        val pages = root.field("totalPage")?.let { it.toIntOrNull()?.coerceAtLeast(1) ?: invalid() } ?: 1
        val rooms = items.map { row ->
            val obj = row as? JsonObject ?: invalid()
            val name = obj.field("cdmc") ?: invalid()
            val campusName = obj.field("xqmc")
            val campusId = obj.field("xqh_id") ?: index.campuses.find { it.name == campusName }?.id
                ?: campus.ifEmpty { campusName.orEmpty() }
            val building = obj.field("jxlmc") ?: UjsClassSchedule.buildingZone(name)
                ?: name.takeWhile { !it.isDigit() }.trim(' ', '-', '－').ifBlank { "其他教学楼" }
            EmptyClassroomItem(
                roomId = obj.field("cd_id") ?: obj.field("cdbh") ?: name, name = name,
                campusId = campusId, campusName = campusName ?: index.campuses.find { it.id == campusId }?.name.orEmpty(),
                buildingName = building, buildingId = obj.field("lh") ?: building.replace(spaces, ""),
                floor = obj.field("lc")?.toIntOrNull() ?: inferFloor(name),
                capacity = listOf("zws", "kszws1").firstNotNullOfOrNull { key ->
                    obj.field(key)?.toIntOrNull()?.takeIf { it > 0 }
                },
                roomType = obj.field("cdlbmc"), freeUntilPeriod = lastPeriod, nextOccupiedPeriod = null,
                freeUntilClockText = null, isRemainingDayFree = false, availabilitySummary = "仅确认所选时段空闲",
            )
        }
        return ClassroomPage(rooms, pages)
    }

    private fun inferFloor(name: String): Int? {
        val number = digits.findAll(name).singleOrNull() ?: return null
        if (name.take(number.range.first).endsWith("B", true) || "地下" in name) return null
        return floorSuffix.matchEntire(name.substring(number.range.first))?.groupValues?.get(1)
            ?.toIntOrNull()?.takeIf { it > 0 }
    }
}
