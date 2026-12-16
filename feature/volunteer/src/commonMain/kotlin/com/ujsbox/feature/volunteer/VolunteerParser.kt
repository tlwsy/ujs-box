package com.ujsbox.feature.volunteer

import com.ujsbox.core.common.DomainError
import com.ujsbox.schoolauth.CampusFailure
import kotlinx.serialization.json.*

internal object VolunteerDurationParser {
    private val duration = Regex("""([0-9]+(?:\.[0-9]+)?|\.[0-9]+)\s*(h|hrs?|hours?|小时|时|m|min|分钟|分)?""", RegexOption.IGNORE_CASE)
    private val minuteUnits = setOf("m", "min", "分钟", "分")

    /** Round once per record, half up. No binary floating point even at half-centi boundaries. */
    fun parse(raw: String?): Int? {
        val match = duration.matchEntire(raw?.trim() ?: return null) ?: return null
        val number = match.groupValues[1]
        val whole = number.substringBefore('.').ifEmpty { "0" }.toIntOrNull()?.toLong() ?: return null
        val decimal = number.substringAfter('.', "").take(3).padEnd(3, '0').toInt()
        val centi = if (match.groupValues[2].lowercase() in minuteUnits) {
            // One centi-hour is exactly 600 thousandths of a minute.
            (whole * 1000 + decimal + 300) / 600
        } else (whole * 1000 + decimal + 5) / 10
        return centi.takeIf { it <= Int.MAX_VALUE }?.toInt()
    }
}

internal fun malformedVolunteerData(): Nothing =
    throw CampusFailure(DomainError.ParseFailure("志愿服务记录格式异常，请稍后重试"))

internal fun volunteerLoginRequired(): Nothing =
    throw CampusFailure(DomainError.AuthExpired("校内登录已失效，请重新认证"))

internal data class VolunteerPage(val totalSize: Int, val rows: List<VolunteerActivity>)

/** One parser per complete read. The documented rows do not have a unique server ID. */
internal class VolunteerResponseParser {
    private val occurrences = mutableMapOf<Int, Int>()

    fun parse(body: String, expectedPage: Int): VolunteerPage {
        // Some eHall gateways return an HTML login form at the data URL with HTTP 200.
        if (body.trimStart().startsWith('<') &&
            (body.contains("/cas/login", ignoreCase = true) || passwordField.containsMatchIn(body))) {
            volunteerLoginRequired()
        }
        val root = try {
            Json.parseToJsonElement(body) as? JsonObject ?: malformedVolunteerData()
        } catch (e: IllegalArgumentException) {
            malformedVolunteerData()
        }
        val code = root.text("code")
        if (code != "0") {
            val message = root.text("message") + root.text("msg")
            if (code == "401" || listOf("未登录", "重新登录", "登录超时", "登录失效", "会话过期").any { it in message }) {
                volunteerLoginRequired()
            }
            malformedVolunteerData()
        }
        val data = root["datas"] as? JsonObject ?: malformedVolunteerData()
        val page = data["cyhdxxcxbg"] as? JsonObject ?: malformedVolunteerData()
        val total = page.text("totalSize").toIntOrNull()?.takeIf { it >= 0 } ?: malformedVolunteerData()
        if ("pageNumber" in page && page.text("pageNumber").toIntOrNull() != expectedPage) malformedVolunteerData()
        val rows = page["rows"] as? JsonArray ?: malformedVolunteerData()
        return VolunteerPage(total, rows.map { activity(it as? JsonObject ?: malformedVolunteerData()) })
    }

    private fun activity(row: JsonObject): VolunteerActivity {
        if ("HDMC" !in row && "SC" !in row) malformedVolunteerData()
        val title = row.text("HDMC").ifBlank { "未命名活动" }
        val start = row.text("KSRQ")
        val end = row.text("JSRQ")
        val level = row.text("JBDM_DISPLAY").ifBlank { "未分级" }
        val raw = (row["SC"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val duration = VolunteerDurationParser.parse(raw)
        val date = academicDate(start) ?: academicDate(end)
        val year = date?.let { (year, month) ->
            val first = if (month >= 9) year else year - 1
            "$first-${first + 1} 学年"
        } ?: UNDATED
        val term = when (date?.second) {
            null -> UNDATED
            in 2..8 -> "春季学期"
            else -> "秋季学期"
        }
        // Keep identical activities, including ones split over a page boundary.
        val key = listOf(title, start, end, level).hashCode()
        val ordinal = occurrences.getOrElse(key) { 0 } + 1
        occurrences[key] = ordinal
        return VolunteerActivity(
            id = "$key:$ordinal", title = title, startDate = start, endDate = end, levelLabel = level,
            rawDuration = raw, durationCentiHours = duration ?: 0,
            hourStatus = if (duration == null) VolunteerHourStatus.UNPARSED else VolunteerHourStatus.RECOGNIZED,
            academicYearLabel = year, termLabel = term,
        )
    }

    private fun JsonObject.text(name: String) = (get(name) as? JsonPrimitive)?.contentOrNull.orEmpty().trim()

    private fun academicDate(text: String): Pair<Int, Int>? {
        val date = text.substringBefore(' ').substringBefore('T').split('-', '/')
        if (date.size != 3) return null
        val year = date[0].toIntOrNull()?.takeIf { it in 1000..9999 } ?: return null
        val month = date[1].toIntOrNull()?.takeIf { it in 1..12 } ?: return null
        val days = when (month) {
            2 -> if (year % 400 == 0 || year % 4 == 0 && year % 100 != 0) 29 else 28
            4, 6, 9, 11 -> 30
            else -> 31
        }
        if ((date[2].toIntOrNull() ?: return null) !in 1..days) return null
        return year to month
    }
}

private const val UNDATED = "日期未标注"
private val passwordField = Regex("""<input\b[^>]*\btype\s*=\s*['"]?password\b""", RegexOption.IGNORE_CASE)

internal object VolunteerSummaryCalculator {
    fun calculate(activities: List<VolunteerActivity>, target: Int, synced: Long, fromCache: Boolean): VolunteerSummary {
        val total = activities.sumOf { it.durationCentiHours.toLong() }
        if (total !in 0L..Int.MAX_VALUE.toLong() || target <= 0) malformedVolunteerData()
        fun groups(label: (VolunteerActivity) -> String) = activities.groupBy(label).map { (key, rows) ->
            VolunteerGroupSubtotal(key, rows.size, rows.sumOf { it.durationCentiHours })
        }
        return VolunteerSummary(
            totalCentiHours = total.toInt(), activityCount = activities.size,
            unparsedCount = activities.count { it.hourStatus == VolunteerHourStatus.UNPARSED },
            targetCentiHours = target, byAcademicYear = groups { it.academicYearLabel },
            byLevel = groups { it.levelLabel }, byTerm = groups {
                if (it.termLabel == UNDATED) UNDATED else "${it.academicYearLabel} ${it.termLabel}"
            },
            lastSyncedAtMillis = synced, fromCache = fromCache,
        )
    }
}
