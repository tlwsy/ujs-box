package com.ujsbox.feature.academic

import kotlin.io.encoding.Base64
import kotlin.test.*

class TimetableShareCodecTest {
    private val term = AcademicTerm.forSemester(2026, "3")
    private val config = UjsAcademicCalendar.defaultConfigFor(term).copy(totalWeeks = 5, holidaySwaps = listOf(
        HolidaySwapRule("2026-08-31", HolidaySwapKind.DAY_OFF),
    ))
    private val course = CourseBlockSummary("student-id", "数学", "三江楼", 1, 1, 2, "张老师", "原始周次", credit = 2.75)
    private val key = TimetableOverlayKeys.courseKey(course)
    private val overlay = TimetableOverlayStoreData(
        courseOverrides = listOf(CourseOverrideRule(key, 1, note = "秘密备注"), CourseOverrideRule(key, 2, isCancelled = true),
            CourseOverrideRule(key, 3, rescheduledWeekday = 3, rescheduledFirstPeriod = 7),
            CourseOverrideRule(key, 4, customRoom = "新教室")),
        customCourses = listOf(
            CustomCourseEntry("private-id", "写作", weekday = 2, firstPeriod = 3, weeks = listOf(1, 2), note = "私人笔记"),
            CustomCourseEntry("once", "单次", weekday = 1, firstPeriod = 5, specificDateIso = "2026-10-11"),
        ),
        customHolidaySwaps = listOf(HolidaySwapRule("2026-09-06", HolidaySwapKind.FOLLOW_WEEKDAY, 1, 1)),
    )
    private val base64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
    private fun wire(code: String) = base64.decode(code.removePrefix("UJSKB1:")).decodeToString()
    private fun code(raw: String) = "UJSKB1:" + base64.encode(raw.encodeToByteArray())
    private fun decode(code: String) = assertIs<ShareDecodeResult.Success>(TimetableShareCodec.decode(code)).timetable
    private val secrets = listOf("student-id", "张老师", "原始周次", "2.75", "秘密备注", "private-id", "私人笔记", "once")

    @Test fun fullModeReflectsSourceGridBeforeSwapsAndExtractsFirstChatToken() {
        val code = TimetableShareCodec.encode("  好\u007f\n友 ", term, term.displayLabel, listOf(course), config, overlay, SharePrivacyMode.FULL)
        assertTrue(code.matches(Regex("UJSKB1:[A-Za-z0-9_-]+")))
        val json = wire(code)
        val shared = decode("\n微信：试试我的课表 👉 $code。还有一个：UJSKB1:bad")
        for (secret in secrets) assertFalse(secret in json || secret in shared.toString())
        assertEquals("", shared.id)
        assertEquals("好友", shared.nickname)
        assertEquals("2026-3", shared.termKey)
        assertEquals(SharePrivacyMode.FULL, shared.privacyMode)
        assertEquals(listOf(
            SharedTimetableSlot(1, 1, 2, listOf(1, 5), "数学", "三江楼"),
            SharedTimetableSlot(2, 3, 2, listOf(1, 2), "写作", ""),
            SharedTimetableSlot(3, 7, 2, listOf(3), "数学", "三江楼"),
            SharedTimetableSlot(1, 1, 2, listOf(4), "数学", "新教室"),
            SharedTimetableSlot(7, 5, 2, listOf(6), "单次", ""),
        ), shared.slots)
    }

    @Test fun defaultModeOmitsLabelsBeforeGroupingAndDoesNotExtendRecurringCoursesForOneOffs() {
        val code = TimetableShareCodec.encode(" \n ", term, term.displayLabel, listOf(course, course), config, overlay)
        val json = wire(code)
        val shared = decode(code)
        assertEquals(SharePrivacyMode.BUSY_ONLY, shared.privacyMode)
        assertEquals("同学", shared.nickname)
        assertFalse("\"t\":" in json || "\"r\":" in json)
        for (secret in secrets + listOf("数学", "三江楼", "新教室", "写作", "单次")) {
            assertFalse(secret in json || secret in shared.toString())
        }
        assertEquals(listOf(SharedTimetableSlot(1, 1, 2, listOf(1, 4, 5)), SharedTimetableSlot(2, 3, 2, listOf(1, 2)),
            SharedTimetableSlot(3, 7, 2, listOf(3)), SharedTimetableSlot(7, 5, 2, listOf(6))), shared.slots)
    }

    private val slot = """{"d":1,"f":1,"c":1,"w":1}"""
    private fun payload(slots: String = slot) = """{"v":1,"n":"同学","k":"2026-3","l":"学期","p":"BUSY_ONLY","s":[$slots]}"""

    @Test fun invalidPayloadsAreBoundedAndDoNotThrow() {
        val valid = payload()
        for (input in listOf("", "UJSKB2:abc", "UJSKB1:@@", "UJSKB1:a", "UJSKB1:_w", code("bad json"),
            " ".repeat(16_384) + code(valid), code(valid.replace("\"v\":1", "\"v\":2")), code(valid.replace("BUSY_ONLY", "PUBLIC")),
            code(valid.replace("2026-3", "2026-1")), code(payload(List(301) { slot }.joinToString(","))))) {
            assertIs<ShareDecodeResult.Failure>(TimetableShareCodec.decode(input))
        }
        assertEquals(300, decode(code(payload(List(300) { slot }.joinToString(",")))).slots.size)
        for ((field, value) in listOf("d" to 0, "d" to 8, "f" to 0, "f" to 12, "c" to 0, "c" to 12,
            "w" to 0, "w" to -1, "w" to (1 shl 30), "c" to Int.MAX_VALUE)) {
            val raw = valid.replace("\"$field\":1", "\"$field\":$value")
            assertIs<ShareDecodeResult.Failure>(TimetableShareCodec.decode(code(raw)))
        }
        assertIs<ShareDecodeResult.Failure>(TimetableShareCodec.decode(code(payload("""{"d":7,"f":11,"c":2,"w":1}"""))))
    }

    @Test fun untrustedTextIsBoundedOrDiscardedEvenIfSmuggledInBusyOnly() {
        val long = "长".repeat(80)
        val raw = payload("""{"d":7,"f":11,"c":1,"w":536870912,"t":"\n$long","r":"\u007f$long"}""")
            .replace("同学", "\\r$long").replace("学期", "\\u0000$long")
        val busy = decode(code(raw))
        assertEquals(long.take(24), busy.nickname)
        assertEquals(long.take(40), busy.termLabel)
        assertEquals(SharedTimetableSlot(7, 11, 1, listOf(30)), busy.slots.single())
        val full = decode(code(raw.replace("BUSY_ONLY", "FULL"))).slots.single()
        assertEquals(long.take(60), full.title)
        assertEquals(long.take(40), full.room)
    }

    @Test fun storageRejectsBadSchemaDuplicateIdsAndOverCapacityAndStripsSmuggledFields() {
        val friend = decode(code(payload())).copy(id = "friend:af", slots = listOf(SharedTimetableSlot(1, 1, 2, listOf(1), "私密", "主楼")))
        val store = FriendTimetableStoreData(friends = listOf(friend))
        val json = timetableJson.encodeToString(store).replaceFirst("{", "{\"future\":1,")
        assertNull(timetableJson.decodeFromString<FriendTimetableStoreData>(json).sanitized().friends.single().slots.single().title)
        assertFailsWith<IllegalArgumentException> { store.copy(schemaVersion = 2).sanitized() }
        assertFailsWith<IllegalArgumentException> { store.copy(friends = listOf(friend, friend)).sanitized() }
        assertFailsWith<IllegalArgumentException> { store.copy(friends = List(5) { friend.copy(id = "friend:$it") }).sanitized() }
    }
}
