package com.ujsbox.feature.academic

import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.io.encoding.Base64

@Serializable enum class SharePrivacyMode { FULL, BUSY_ONLY }

@Serializable
data class SharedTimetableSlot(
    val weekday: Int, val firstPeriod: Int, val periodCount: Int, val weeks: List<Int>,
    val title: String? = null, val room: String? = null,
)

@Serializable
data class SharedTimetable(
    val id: String = "", val nickname: String, val termKey: String, val termLabel: String,
    val privacyMode: SharePrivacyMode, val slots: List<SharedTimetableSlot>,
)

sealed interface ShareDecodeResult {
    data class Success(val timetable: SharedTimetable) : ShareDecodeResult
    data class Failure(val message: String) : ShareDecodeResult
}

private const val MAX_SLOTS = 300
private val termPattern = Regex("[0-9]{4}-(3|12)")

private fun String.cleanShareText(limit: Int) = filterNot { it.isISOControl() }.trim().take(limit)
    .dropLastWhile { it.isHighSurrogate() }.trimEnd()

internal fun String.cleanNickname() = cleanShareText(24)

// The same allowlist applies to external codes and local records (including data from an older UI).
internal fun SharedTimetable.sanitized(): SharedTimetable {
    require(termPattern.matches(termKey) && slots.size <= MAX_SLOTS)
    val full = privacyMode == SharePrivacyMode.FULL
    return copy(nickname = nickname.cleanNickname().ifBlank { "同学" }, termLabel = termLabel.cleanShareText(40),
        slots = slots.map { slot ->
            require(slot.weekday in 1..7 && slot.firstPeriod in 1..11 && slot.periodCount in 1..(12 - slot.firstPeriod))
            require(slot.weeks.size in 1..30 && slot.weeks.all { it in 1..30 })
            slot.copy(weeks = slot.weeks.distinct().sorted(),
                title = if (full) slot.title?.cleanShareText(60) else null,
                room = if (full) slot.room?.cleanShareText(40) else null)
        })
}

object TimetableShareCodec {
    const val PREFIX = "UJSKB1:"
    private const val MAX_LENGTH = 16_384
    private val token = Regex("$PREFIX([A-Za-z0-9_-]+)")
    private val base64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
    private val json = Json { ignoreUnknownKeys = true }

    // Keep this schema separate from persisted models. In particular, IDs never cross the wire.
    @Serializable private data class Wire(
        val v: Int, val n: String, val k: String, val l: String, val p: SharePrivacyMode, val s: List<Slot>,
    )
    @Serializable private data class Slot(
        val d: Int, val f: Int, val c: Int, val w: Int, val t: String? = null, val r: String? = null,
    )

    /** Returns an empty string rather than a partial or non-importable code on size/term errors. */
    fun encode(
        nickname: String, term: AcademicTerm, termLabel: String, courses: List<CourseBlockSummary>,
        termConfig: TermCalendarConfig, overlay: TimetableOverlayStoreData = TimetableOverlayStoreData(),
        privacyMode: SharePrivacyMode = SharePrivacyMode.BUSY_ONLY,
    ): String {
        val key = UjsAcademicCalendar.termKeyFor(term)
        if (!termPattern.matches(key)) return ""
        val projection = TimetableMerger.Projection(courses, termConfig, overlay, emptyList(), TimetableDisplayPrefs(
            showExamOverlay = false, hideCancelledCourses = true, showNonCurrentWeekCourses = false,
        ))
        // Encode source weeks, not destination days. Only the recipient applies the local holiday calendar.
        val regular = projection.calendar.copy(holidaySwaps = emptyList())
        val anchor = strictDate(regular.firstMondayIso) ?: return ""
        val last = projection.lastTeachingWeek()
        val masks = linkedMapOf<Slot, Int>()
        val full = privacyMode == SharePrivacyMode.FULL
        fun collect(week: Int, header: WeekDayHeader) {
            for (item in projection.items(header)) {
                val course = item.course
                val slot = Slot(header.weekday, course.firstPeriod, course.periodCount, 0,
                    if (full) course.title.cleanShareText(60) else null,
                    if (full) course.room.cleanShareText(40) else null)
                masks[slot] = (masks[slot] ?: 0) or (1 shl (week - 1))
            }
        }
        for (week in 1..last) {
            for (day in UjsAcademicCalendar.weekDaysFor(regular, week, anchor)) collect(week, day)
            if (masks.size > MAX_SLOTS) return ""
        }
        // A later one-off must not extend every unbounded recurring class into vacation.
        for (iso in projection.specificDates.distinct()) {
            val date = LocalDate.parse(iso)
            val offset = anchor.daysUntil(date)
            if (offset in last * 7 until 30 * 7) {
                collect(offset / 7 + 1, UjsAcademicCalendar.dayHeader(regular, date, week = null))
            }
        }
        if (masks.size > MAX_SLOTS) return ""
        val wire = Wire(1, nickname.cleanNickname().ifBlank { "同学" }, key, termLabel.cleanShareText(40), privacyMode,
            masks.map { (slot, mask) -> slot.copy(w = mask) })
        val code = PREFIX + base64.encode(json.encodeToString(wire).encodeToByteArray())
        return code.takeIf { it.length <= MAX_LENGTH }.orEmpty()
    }

    fun decode(rawInput: String): ShareDecodeResult {
        if (rawInput.length > MAX_LENGTH) return ShareDecodeResult.Failure("课表分享码过长")
        val match = token.find(rawInput) ?: return ShareDecodeResult.Failure("未找到有效的课表分享码")
        return try {
            // ASCII token length is already bounded by the input; reject malformed UTF-8, not just malformed JSON.
            val bytes = base64.decode(match.groupValues[1])
            require(bytes.size <= MAX_LENGTH)
            val wire = json.decodeFromString<Wire>(bytes.decodeToString(throwOnInvalidSequence = true))
            require(wire.v == 1 && wire.s.size <= MAX_SLOTS)
            val slots = wire.s.map { slot ->
                require(slot.w in 1 until (1 shl 30))
                val weeks = (1..30).filter { slot.w and (1 shl (it - 1)) != 0 }
                SharedTimetableSlot(slot.d, slot.f, slot.c, weeks, slot.t, slot.r)
            }
            val result = SharedTimetable("", wire.n, wire.k, wire.l, wire.p, slots).sanitized()
            ShareDecodeResult.Success(result)
        } catch (_: Exception) {
            ShareDecodeResult.Failure("课表分享码无效或版本不受支持")
        }
    }
}
