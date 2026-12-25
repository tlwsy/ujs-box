package com.ujsbox.feature.parcel

import com.ujsbox.core.common.MaintenanceNotice
import com.ujsbox.core.common.ModuleAvailability
import com.ujsbox.core.common.ModuleId
import com.ujsbox.core.common.RemoteConfigStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ParcelReminderAndWidgetTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    @AfterTest
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun reminderPlannerBuildsDeterministicAlertsForPendingOnly() {
        val baseTime = 1_700_000_000_000L
        val hour = 3_600_000L
        val records = listOf(
            ParcelRecord(
                id = "p-fresh",
                pickupCode = "101-4-7005",
                stationName = "江苏大学京江楼菜鸟驿站",
                courier = "京东快递",
                shelfOrLocker = "101架",
                note = "",
                arrivedAtEpochMillis = baseTime,
                pickedUpAtEpochMillis = null,
                status = ParcelPickupStatus.PENDING,
                source = ParcelRecordSource.SMS_PASTE,
                overdueLevel = ParcelOverdueLevel.NORMAL,
            ),
            ParcelRecord(
                id = "p-picked",
                pickupCode = "12-23-5679",
                stationName = "江苏大学西山菜鸟驿站",
                courier = "顺丰速运",
                shelfOrLocker = "",
                note = "",
                arrivedAtEpochMillis = baseTime,
                pickedUpAtEpochMillis = baseTime + hour,
                status = ParcelPickupStatus.PICKED_UP,
                source = ParcelRecordSource.MANUAL,
                overdueLevel = ParcelOverdueLevel.NORMAL,
            ),
            ParcelRecord(
                id = "p-transit",
                pickupCode = "",
                stationName = "",
                courier = "中通快递",
                shelfOrLocker = "",
                note = "",
                arrivedAtEpochMillis = baseTime,
                pickedUpAtEpochMillis = null,
                status = ParcelPickupStatus.IN_TRANSIT,
                source = ParcelRecordSource.WAYBILL_SEARCH,
                overdueLevel = ParcelOverdueLevel.NORMAL,
                waybillNo = "ZT1234567890",
            ),
        )

        val disabled = ParcelReminderPlanner.buildPlan(records, ParcelReminderSettings(enabled = false), baseTime + hour)
        assertTrue(disabled.ready)
        assertTrue(disabled.alerts.isEmpty())

        val enabled = ParcelReminderPlanner.buildPlan(records, ParcelReminderSettings(enabled = true), baseTime + hour)
        assertTrue(enabled.ready)
        assertEquals(listOf("soon:p-fresh", "overdue:p-fresh", "urgent:p-fresh"), enabled.alerts.map { it.key })
        assertEquals(baseTime + 48 * hour, enabled.alerts[0].fireAtMillis)
        assertEquals(baseTime + 72 * hour, enabled.alerts[1].fireAtMillis)
        assertEquals(baseTime + 96 * hour, enabled.alerts[2].fireAtMillis)
        assertTrue(enabled.alerts.all { it.deepLink == "ujsbox://parcel" })

        val encoded = ParcelReminderPlanCodec.encode(enabled)
        assertEquals(enabled, ParcelReminderPlanCodec.decode(encoded))
    }

    @Test
    fun widgetSnapshotCodecExcludesSecretsAndTracksPendingAndInTransit() {
        val now = 1_700_500_000_000L
        val hour = 3_600_000L
        val records = listOf(
            ParcelRecord(
                id = "p-overdue",
                pickupCode = "101-4-7005",
                stationName = "京江楼菜鸟驿站",
                courier = "京东快递",
                shelfOrLocker = "4层",
                note = "SECRET-NOTE-NOT-IN-WIDGET",
                arrivedAtEpochMillis = now - 80 * hour,
                pickedUpAtEpochMillis = null,
                status = ParcelPickupStatus.PENDING,
                source = ParcelRecordSource.OFFICIAL_SYNC,
                overdueLevel = ParcelOverdueLevel.OVERDUE,
                waybillNo = "JD0274468459819",
            ),
            ParcelRecord(
                id = "p-transit",
                pickupCode = "",
                stationName = "",
                courier = "顺丰速运",
                shelfOrLocker = "",
                note = "",
                arrivedAtEpochMillis = now - 2 * hour,
                pickedUpAtEpochMillis = null,
                status = ParcelPickupStatus.IN_TRANSIT,
                source = ParcelRecordSource.WAYBILL_SEARCH,
                overdueLevel = ParcelOverdueLevel.NORMAL,
                waybillNo = "SF1234567890123",
                transitStatusLabel = "派送中",
            ),
        )

        val snapshot = ParcelWidgetSnapshotBuilder.build(records, isMaintenance = false, nowEpochMillis = now)
        assertEquals(1, snapshot.pendingCount)
        assertEquals(1, snapshot.inTransitCount)
        assertEquals(1, snapshot.overdueCount)
        assertEquals(0, snapshot.soonCount)
        assertEquals("101-4-7005", snapshot.pendingItems.single().pickupCode)
        assertEquals("派送中", snapshot.inTransitItems.single().transitStatusLabel)

        val encoded = ParcelWidgetSnapshotCodec.encode(snapshot)
        assertFalse(encoded.contains("SECRET-NOTE-NOT-IN-WIDGET"))
        assertFalse(encoded.contains("JD0274468459819"))
        assertEquals(snapshot, ParcelWidgetSnapshotCodec.decode(encoded))
    }

    @Test
    fun viewModelPublishesWidgetSnapshotReminderPlanAndInTransitHeadline() {
        val store = mutableMapOf<String, String>()
        val repo = ParcelRepository(read = { store[it] }, write = { k, v -> store[k] = v })
        val config = RemoteConfigStore()
        val clock = 1_700_000_000_000L
        val vm = ParcelViewModel(ParcelModuleEntry(config), repo, { clock }, scope)

        val initialSnapshot = assertNotNull(vm.widgetSnapshot.value)
        assertEquals(0, initialSnapshot.pendingCount)
        assertTrue(vm.reminderPlan.value.ready)
        assertTrue(vm.reminderPlan.value.alerts.isEmpty())

        vm.onEvent(ParcelUiEvent.ImportFromText("【菜鸟驿站】您的京东快递已到江苏大学京江楼菜鸟驿站，取件码 101-4-7005，运单号 JD0274468459819"))

        assertEquals(1, vm.widgetSnapshot.value?.pendingCount)
        assertEquals("101-4-7005", vm.widgetSnapshot.value?.pendingItems?.firstOrNull()?.pickupCode)
        assertEquals("JD0274468459819", (vm.state.value as ParcelUiState.Content).pendingParcels.single().waybillNo)
        assertTrue(vm.reminderPlan.value.alerts.isEmpty())

        vm.onEvent(ParcelUiEvent.SetOverdueReminderEnabled(true))
        assertTrue((vm.state.value as ParcelUiState.Content).overdueReminderEnabled)
        assertEquals(3, vm.reminderPlan.value.alerts.size)

        val id = (vm.state.value as ParcelUiState.Content).pendingParcels.single().id
        vm.onEvent(ParcelUiEvent.MarkPickedUp(id))
        assertEquals(0, vm.widgetSnapshot.value?.pendingCount)
        assertTrue(vm.reminderPlan.value.alerts.isEmpty())

        config.setModuleAvailabilityOverride(
            ModuleId.PARCEL,
            ModuleAvailability.Maintenance(MaintenanceNotice("维护中", "稍后再试", null)),
        )
        assertTrue(vm.widgetSnapshot.value?.isMaintenance == true)
        assertTrue(vm.reminderPlan.value.alerts.isEmpty())
    }
}
