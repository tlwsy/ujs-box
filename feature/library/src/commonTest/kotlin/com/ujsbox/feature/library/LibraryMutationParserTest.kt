package com.ujsbox.feature.library

import com.ujsbox.core.common.DomainError
import kotlin.test.*
import kotlin.time.Instant

class LibraryMutationParserTest {
    private fun parse(current: String, pre: Boolean = false): LibraryReservationSummary {
        val slot = if (pre) "prereserve" else "current"
        return requireNotNull(TraceintParser.overview(
            """{"data":{"userAuth":{"reserve":{"libs":[],"$slot":{"lib_id":1,$current}}}}}""", 0,
        ).reservation)
    }

    @Test fun phasesDeadlinesAndAllowedActions() {
        val pending = parse(""""status":"待签到","deadline":"2026-12-23 13:45:00"""")
        val epoch = Instant.parse("2026-12-23T05:45:00Z").toEpochMilliseconds()
        assertEquals(epoch, pending.deadlineEpochMillis)
        assertEquals(LibraryReservationPhase.PENDING_CHECKIN, pending.phase)
        assertTrue(pending.canCancel && !pending.canHoldAway && !pending.canRelease)
        val pre = parse(""""status":"已预约","deadline":"2026-12-23T13:45:00+08:00"""", true)
        assertEquals(epoch, pre.deadlineEpochMillis)
        assertTrue(pre.canCancel)
        assertEquals(LibraryReservationPhase.PRERESERVED, pre.phase)
        val away = parse(""""status":"用餐暂离","deadlineEpochMillis":$epoch""")
        assertEquals(epoch, away.deadlineEpochMillis)
        assertEquals(LibraryAwayKind.MEAL, away.awayKind)
        assertTrue(away.canRelease && !away.canHoldAway && !away.canCancel)
        val checked = parse(""""status":"CHECKED_IN","deadline":"09:30"""")
        assertNull(checked.deadlineEpochMillis)
        assertTrue(checked.canRelease && checked.canHoldAway && !checked.canCancel)
        val unknown = parse(""""status":"new","deadline":"2026-02-31 16:01:01"""")
        assertNull(unknown.deadlineEpochMillis)
        assertFalse(unknown.canRelease || unknown.canCancel || unknown.canHoldAway)
        assertTrue("[REDACTED]" in away.toString())
    }

    @Test fun graphqlAndNestedFailuresAreSanitized() {
        val cases = mapOf(
            "座位已被占用" to LibraryActionError.SeatAlreadyTaken::class,
            "HALL_CLOSED" to LibraryActionError.HallClosed::class,
            "不在用餐暂离时段" to LibraryActionError.OutsideBookingWindow::class,
            "已有生效预约" to LibraryActionError.AlreadyHasReservation::class,
            "暂离次数已达上限" to LibraryActionError.AwayLimitReached::class,
            "暂离间隔不足20分钟" to LibraryActionError.AwayLimitReached::class,
            "BLACKLIST_RESTRICTED" to LibraryActionError.BlacklistRestricted::class,
            "UNAUTHENTICATED" to LibraryActionError.SessionExpired::class,
            "unknown" to LibraryActionError.NetworkOrServer::class,
        )
        for ((message, type) in cases) {
            for (raw in listOf(
                """{"errors":[{"message":"private $message"}],"data":{"userAuth":{"reserve":{"release":true}}}}""",
                """{"data":{"userAuth":{"reserve":{"release":{"success":false,"message":"private $message"}}}}}""",
            )) {
                val error = assertFailsWith<LibraryActionFailure> { TraceintParser.mutation(raw, "reserve", "release") }.reason
                assertEquals(type, error::class)
                assertFalse("private" in error.toString())
            }
        }
        assertIs<LibraryActionError.SessionExpired>(DomainError.AuthExpired("授权失效").actionError())
        assertIs<LibraryActionError.NetworkOrServer>(DomainError.Timeout.actionError())
        assertFailsWith<LibraryFailure> { TraceintParser.mutation("{}", "reserve", "cancel") }
        for (value in listOf("false", "null", "{}", """{"success":false,"status":"ok"}""")) {
            assertFailsWith<LibraryActionFailure> {
                TraceintParser.mutation("""{"data":{"userAuth":{"reserve":{"cancel":$value}}}}""", "reserve", "cancel")
            }
        }
    }
}
