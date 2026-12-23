package com.ujsbox.feature.library

internal object LibraryFixtures {
    fun overview(now: Long, preset: LibraryDebugPreset = LibraryDebugPreset.CONTENT): LibraryOverview {
        val halls = listOf(70, 48, 19, 0, 0).mapIndexed { i, available ->
            val open = i < 4
            LibraryHallSummary(i + 1, "示例阅览室 ${i + 1}", "${2 + i / 2}层", open, 100,
                100 - available, 0, available, 0, LibraryCrowdingEstimator.assess(open, 100, available))
        }
        val current = when (preset) {
            LibraryDebugPreset.RESERVED_PENDING_CHECKIN -> pending(halls.first(), "5", "06", now, LibraryReserveMode.TODAY)
            LibraryDebugPreset.CHECKED_IN -> LibraryReservationSummary(1, halls.first().name, "5", "06",
                "已签到", null, null, LibraryReservationPhase.CHECKED_IN)
            LibraryDebugPreset.AWAY -> away(halls.first(), "5", "06", now, LibraryAwayKind.REGULAR)
            else -> null
        }
        return LibraryOverview(LibraryCachedOverview(halls, now), current, LibrarySessionInfo(now + 3_600_000, false))
    }

    private fun pending(hall: LibraryHallSummary, key: String, name: String, now: Long, mode: LibraryReserveMode): LibraryReservationSummary {
        val pre = mode == LibraryReserveMode.PRERESERVE
        return LibraryReservationSummary(hall.libId, hall.name, key, name, if (pre) "已预选" else "待签到", null, null,
            if (pre) LibraryReservationPhase.PRERESERVED else LibraryReservationPhase.PENDING_CHECKIN,
            now + if (pre) 86_400_000L else 1_800_000L)
    }

    private fun away(hall: LibraryHallSummary, key: String?, name: String?, now: Long, kind: LibraryAwayKind) =
        LibraryReservationSummary(hall.libId, hall.name, key, name, "暂离", null, null, LibraryReservationPhase.AWAY,
            now + if (kind == LibraryAwayKind.MEAL) 3_600_000L else 1_800_000L, kind)

    fun submit(data: LibraryOverview, event: LibraryUiEvent, now: Long): LibraryOverview {
        val current = data.reservation
        val next = when (event) {
            is LibraryUiEvent.ReserveSeat -> {
                val hall = data.summary.halls.first { it.libId == event.libId }
                val cell = layout(hall.libId, null).seats.find { it.key == event.seatKey }
                if (cell?.seatStatus != LibrarySeatStatus.AVAILABLE) {
                    throw LibraryActionFailure(LibraryActionError.SeatAlreadyTaken("座位已被占用或不可选"))
                }
                pending(hall, cell.key, cell.name, now, event.mode)
            }
            is LibraryUiEvent.HoldSeatAway -> {
                requireNotNull(current)
                away(data.summary.halls.first { it.libId == current.libId }, current.seatKey, current.seatName, now, event.awayKind)
            }
            LibraryUiEvent.ReleaseSeat, LibraryUiEvent.CancelReservation -> null
            else -> error("Unsupported preview action")
        }
        val halls = data.summary.halls.map { hall ->
            val before = current?.takeIf { it.libId == hall.libId }
            val after = next?.takeIf { it.libId == hall.libId }
            val delta = (if (before == null) 0 else 1) - (if (after == null) 0 else 1)
            val free = (hall.seatsAvailable + delta).coerceIn(0, hall.seatsTotal)
            hall.copy(seatsAvailable = free, seatsUsed = hall.seatsTotal - free,
                seatsLeave = if (after?.phase == LibraryReservationPhase.AWAY) 1 else 0,
                crowding = LibraryCrowdingEstimator.assess(hall.isOpen, hall.seatsTotal, free))
        }
        return data.copy(reservation = next, summary = LibraryCachedOverview(halls, now))
    }

    fun layout(id: Int, current: LibraryReservationSummary?) = LibrarySeatLayout(id, 3, 4, List(12) { i ->
        val aisle = i % 4 == 2
        LibrarySeatCell(i.toString(), if (aisle) "" else (i + 1).toString().padStart(2, '0'),
            i % 4, i / 4, if (aisle) LibraryCellKind.AISLE else LibraryCellKind.SEAT,
            when {
                aisle -> LibrarySeatStatus.UNAVAILABLE
                current?.libId == id && current.seatKey == i.toString() -> LibrarySeatStatus.MY_SEAT
                i == 1 -> LibrarySeatStatus.AWAY
                i == 4 -> LibrarySeatStatus.OCCUPIED
                i == 7 -> LibrarySeatStatus.BOOKED
                else -> LibrarySeatStatus.AVAILABLE
            }, !aisle && i % 2 == 0, !aisle && i % 4 == 0)
    })
}
