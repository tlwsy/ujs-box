package com.ujsbox.feature.library

import com.ujsbox.feature.library.LibraryUiEvent.*
import kotlin.test.*

class LibraryReminderTest {
    private fun LibraryViewModel.content() = assertIs<LibraryUiState.Content>(state.value)
    private fun LibraryViewModel.clearPlan() = assertEquals(LibraryReminderPlan(true), reminderPlan.value)

    @Test fun deterministicPlanExcludesPrivateDataAndElapsedAlerts() {
        val vm = LibraryViewModel()
        assertFalse(vm.reminderPlan.value.ready)
        vm.onEvent(DebugSetState(LibraryDebugPreset.RESERVED_PENDING_CHECKIN))
        val data = vm.content()
        val current = requireNotNull(data.currentReservation).copy(libName = "private-hall", seatName = "private-seat")
        val limit = requireNotNull(current.deadlineEpochMillis)
        fun plan(minutes: Int, state: LibraryUiState = data.copy(currentReservation = current)) =
            LibraryReminderPlanner.plan(state, limit - minutes * 60_000L)
        val alerts = plan(11).alerts
        assertEquals(listOf(limit - 600_000, limit - 300_000), alerts.map { it.fireAtMillis })
        assertTrue(alerts.all { it.validUntilMillis == limit && it.kind == LibraryAlertKind.CHECK_IN_DEADLINE })
        assertTrue(alerts.none { "private" in it.toString() })
        assertEquals(2, alerts.distinctBy { it.key }.size)
        assertEquals(alerts.last(), plan(10).alerts.single())
        for (minutes in listOf(5, 0, -1)) assertEquals(LibraryReminderPlan(true), plan(minutes))
        for (invalid in listOf(data.copy(fromCache = true), data.copy(currentReservation = null),
            data.copy(currentReservation = current.copy(deadlineEpochMillis = null)),
            data.copy(currentReservation = current.copy(phase = LibraryReservationPhase.UNKNOWN)),
            data.copy(reminderSettings = LibraryReminderSettings(false)), LibraryUiState.AuthRequired(true, null))) {
            assertEquals(LibraryReminderPlan(true), plan(20, invalid))
        }
    }

    @Test fun interactiveSeatMapFavoritesAndPrereservation() {
        val vm = LibraryViewModel()
        vm.onEvent(DebugSetState(LibraryDebugPreset.SEAT_MAP))
        vm.onEvent(ToggleFavoriteSeat(1, "2"))
        assertTrue(vm.content().favoriteSeats.isEmpty())
        vm.onEvent(ToggleFavoriteSeat(1, "0"))
        assertTrue(vm.content().favoriteSeats.single().hasPower)
        vm.onEvent(ReserveSeat(1, "0"))
        assertIs<LibraryMutationState.Succeeded>(vm.content().mutationState)
        assertTrue(requireNotNull(vm.content().currentReservation).canCancel)
        val map = assertIs<LibrarySeatMapUiState.Content>(vm.content().seatMapState)
        assertEquals(LibrarySeatStatus.MY_SEAT, map.layout.seats.first().seatStatus)
        vm.onEvent(ReserveSeat(1, "3"))
        assertIs<LibraryActionError.AlreadyHasReservation>(assertIs<LibraryMutationState.Failed>(vm.content().mutationState).error)
        vm.onEvent(DismissMutationFeedback)
        assertEquals(LibraryMutationState.Idle, vm.content().mutationState)
        vm.onEvent(CancelReservation)
        assertNull(vm.content().currentReservation)
        vm.clearPlan()
        vm.onEvent(CloseHallSeatMap)
        vm.onEvent(QuickReserveFavoriteSeat(1, "0", LibraryReserveMode.PRERESERVE))
        assertEquals(LibraryReservationPhase.PRERESERVED, vm.content().currentReservation?.phase)
        assertEquals(2, vm.reminderPlan.value.alerts.size)
        vm.onEvent(ToggleFavoriteSeat(1, "0"))
        assertTrue(vm.content().favoriteSeats.isEmpty())
        vm.onEvent(UpdateReminderSettings(true, -3))
        assertEquals(5, vm.content().reminderSettings.leadMinutesBeforeDeadline)
        assertEquals(1, vm.reminderPlan.value.alerts.size)
        vm.onEvent(UpdateReminderSettings(false, 1000))
        assertEquals(25, vm.content().reminderSettings.leadMinutesBeforeDeadline)
        vm.clearPlan()
    }

    @Test fun fixtureCheckInAwayAndReset() {
        val vm = LibraryViewModel()
        fun preset(value: LibraryDebugPreset) = vm.onEvent(DebugSetState(value))
        preset(LibraryDebugPreset.RESERVED_PENDING_CHECKIN)
        assertEquals(2, vm.reminderPlan.value.alerts.size)
        preset(LibraryDebugPreset.CHECKED_IN)
        vm.clearPlan()
        for (kind in LibraryAwayKind.entries) {
            preset(LibraryDebugPreset.CHECKED_IN)
            vm.onEvent(HoldSeatAway(kind))
            assertEquals(kind, vm.content().currentReservation?.awayKind)
            vm.onEvent(RefreshReminderPlan)
            assertEquals(List(2) { LibraryAlertKind.AWAY_RETURN_DEADLINE }, vm.reminderPlan.value.alerts.map { it.kind })
            vm.onEvent(ReleaseSeat)
            assertNull(vm.content().currentReservation)
            vm.clearPlan()
        }
        for (preset in listOf(LibraryDebugPreset.MAINTENANCE, LibraryDebugPreset.AUTH_EXPIRED)) {
            preset(LibraryDebugPreset.AWAY)
            assertTrue(vm.reminderPlan.value.alerts.isNotEmpty())
            preset(preset)
            vm.clearPlan()
        }
        preset(LibraryDebugPreset.AWAY)
        vm.onEvent(ClearSession)
        vm.clearPlan()
    }
}
