package com.ujsbox.feature.library

import com.ujsbox.core.common.DomainError
import kotlin.test.*

class TraceintParserTest {
    private fun parse(body: String) = TraceintParser.overview("""{"data":{"userAuth":$body}}""", 1000L)

    @Test fun nestedOverviewAndPersonalReservation() {
        val result = parse("""{"reserve":{
            "libs":[{"lib_id":"2","lib_name":"东厅","is_open":"1","lib_floor":3,
              "lib_rt":{"seats_total":80,"seats_used":21,"seats_booking":5,"seats_has":52,"seats_leave":2}}],
            "current":{"lib_id":2,"seat_key":"private","seat_name":"A01","status":"暂离","deadline":"09:30"}
        }}""")
        val hall = result.summary.halls.single()
        assertEquals(52, hall.seatsAvailable)
        assertEquals(2, hall.seatsLeave)
        assertEquals("3", hall.floor)
        assertEquals("东厅 · A01 · 暂离", result.reservation?.summary)
        assertEquals("09:30", result.reservation?.deadlineText)
        assertFalse(result.toString().contains("private"))
    }

    @Test fun camelCaseFallbackAndBoundedCounts() {
        val result = parse("""{"libs":[
            {"libId":1,"libName":"甲","isOpen":true,"libRt":{"seatsTotal":12,"seatsUsed":5,"seatsBooking":2}},
            {"libId":2,"libName":"乙","isOpen":true,"seatsTotal":10,"seatsUsed":9,"seatsBooking":8},
            {"libId":3,"libName":"丙","isOpen":false}],
            "preReserve":[{"libId":1,"seatName":"A","timeText":"08:00"}],"expiresAtEpochMillis":5500}""")
        assertEquals(listOf(5, 0, 0), result.summary.halls.map { it.seatsAvailable })
        assertEquals("08:00", result.reservation?.timeText)
        assertTrue(result.sessionInfo.isExpiringSoon)
        assertEquals(5500L, result.sessionInfo.expiresAtEpochMillis)
        assertTrue(parse("""{"libs":[]}""").summary.halls.isEmpty())
        assertNull(parse("""{"libs":[]}""").reservation)
    }

    @Test fun authenticationFailureAndMalformedResponsesAreDistinct() {
        fun error(raw: String) = assertFailsWith<LibraryFailure> { TraceintParser.overview(raw, 1) }.error
        for (item in listOf("""{"extensions":{"code":"UNAUTHENTICATED"}}""", """{"code":40001}""",
            """{"message":"expired"}""", """{"message":"会话已过期"}""", """{"code":401}""")) {
            assertIs<DomainError.AuthExpired>(error("""{"errors":[$item]}"""))
        }
        for (raw in listOf("""{"data":{}}""", """{"data":{"userAuth":null}}""",
            """{"data":{"userAuth":{"libs":[],"expiresAtEpochMillis":1}}}""")) {
            assertIs<DomainError.AuthExpired>(error(raw))
        }
        for (raw in listOf("<html>", "[", "{}", """{"data":{"userAuth":{"libs":[{}]}}}""",
            """{"errors":[{"message":"sensitive details"}]}""")) {
            assertIs<DomainError.ParseFailure>(error(raw))
            assertFalse(error(raw).toString().contains("sensitive"))
        }
    }

    private fun grid(json: String) = TraceintParser.layout(
        """{"data":{"userAuth":{"reserve":{"libLayout":$json}}}}""", 1, "mine")

    @Test fun gridGeometryKindsStatusesAndFeatures() {
        val layout = grid("""{"rows":2,"cols":5,"seats":[
            {"type":"seat","key":"a","x":1,"y":1,"status":"free","power":1,"nearWindow":true},
            {"type":"seat","key":"b","x":2,"y":1,"status":"used"},
            {"type":"seat","key":"c","x":3,"y":1,"status":"leave"},
            {"type":"seat","key":"d","x":4,"y":1,"status":"booked"},
            {"type":"seat","key":"e","x":5,"y":1,"status":"unexpected"},
            {"type":"seat","key":"mine","x":1,"y":2,"status":"occupied"},
            {"type":"aisle","x":2,"y":2},{"type":"desk","x":3,"y":2},
            {"type":"wall","x":4,"y":2},{"type":"column","x":5,"y":2}]}""")
        val first = layout.seats.first()
        assertEquals(0, first.x)
        assertTrue(first.hasPower && first.nearWindow)
        assertEquals(LibrarySeatStatus.entries.toList(), layout.seats.take(6).map { it.seatStatus })
        assertEquals(LibraryCellKind.entries.toList(), layout.seats.map { it.cellKind }.distinct())
    }

    @Test fun invalidLayoutsFailClosed() {
        val seat = """{"type":"seat","key":"a","x":0,"y":0}"""
        for (bad in listOf("{}", """{"rows":1,"cols":1,"seats":[]}""",
            """{"rows":1,"cols":2,"seats":[$seat,$seat]}""",
            """{"rows":1,"cols":1,"seats":[{"type":"seat","key":"x","x":0,"y":2}]}""",
            """{"rows":1,"cols":1,"seats":[{"type":"aisle","x":0,"y":0}]}""")) {
            assertIs<DomainError.ParseFailure>(assertFailsWith<LibraryFailure> { grid(bad) }.error)
        }
    }

    @Test fun rejectInsecureEndpointsAndRedactUntrustedInput() {
        for (url in listOf("http://fixture.invalid", "https://u:p@fixture.invalid", "https://fixture.invalid/?q=x")) {
            assertFailsWith<IllegalArgumentException> { LibraryEndpointConfig(url) }
        }
        assertFalse(LibraryUiEvent.ImportSessionCredential("private input").toString().contains("private input"))
    }
}
