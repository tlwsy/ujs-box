package com.ujsbox.feature.library

internal object LibraryFixtures {
    fun overview(now: Long): LibraryOverview {
        val halls = listOf(70, 48, 19, 0, 0).mapIndexed { i, available ->
            val open = i < 4
            LibraryHallSummary(i + 1, "示例阅览室 ${i + 1}", "${2 + i / 2}层", open, 100,
                100 - available, 0, available, 0, LibraryCrowdingEstimator.assess(open, 100, available))
        }
        return LibraryOverview(LibraryCachedOverview(halls, now),
            LibraryReservationSummary(1, halls.first().name, "5", "06", "已预约", "请于 10:00 前签到", null),
            LibrarySessionInfo(now + 3_600_000, false))
    }

    fun layout(id: Int) = LibrarySeatLayout(id, 3, 4, List(12) { i ->
        val aisle = i % 4 == 2
        LibrarySeatCell(i.toString(), if (aisle) "" else (i + 1).toString().padStart(2, '0'),
            i % 4, i / 4, if (aisle) LibraryCellKind.AISLE else LibraryCellKind.SEAT,
            when {
                aisle -> LibrarySeatStatus.UNAVAILABLE
                id == 1 && i == 5 -> LibrarySeatStatus.MY_SEAT
                i == 1 -> LibrarySeatStatus.AWAY
                i == 4 -> LibrarySeatStatus.OCCUPIED
                i == 7 -> LibrarySeatStatus.BOOKED
                else -> LibrarySeatStatus.AVAILABLE
            }, !aisle && i % 2 == 0, !aisle && i % 4 == 0)
    })
}
