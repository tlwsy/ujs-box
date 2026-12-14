package com.ujsbox.feature.pangguai

import kotlin.test.*

class LaundryTimersTest {
    private val now = 1_900_000_000_000L
    private fun busy(minutes: Int) = LaundryDeviceSummary("washer", "洗衣房 1 号", false, minutes,
        statusKnown = true, lastUpdatedMillis = now)

    @Test fun queueWarnsOnceButPickupAlsoNotifiesAtEstimatedEnd() {
        val queue = assertNotNull(LaundryTimer.start(busy(8), false, 0, now))
        val pickup = assertNotNull(LaundryTimer.start(busy(8), true, 0, now))
        val warn = now + 5 * MINUTE_MS
        val end = now + 8 * MINUTE_MS
        assertEquals(listOf(warn), queue.alerts(now).map { it.fireAtMillis })
        assertEquals(listOf(warn, end), pickup.alerts(now).map { it.fireAtMillis })
        assertEquals(3, (pickup.alerts(now) + queue.alerts(now)).map { it.key }.toSet().size)
        assertTrue(pickup.alerts(now).last().title.contains("预计"))
        assertEquals("07:59", pickup.ui(now + 1_000)?.countdownText)
        assertEquals("00:01", pickup.ui(end - 1)?.countdownText)
        assertNull(pickup.ui(end))
        assertTrue(queue.alerts(warn).isEmpty())
        assertEquals(listOf(end), pickup.alerts(warn).map { it.fireAtMillis })
        assertTrue(pickup.alerts(end).isEmpty())
    }

    @Test fun liveDeadlinesUseSampleTimeAndNeverInventAnAvailableState() {
        val device = busy(2)
        val later = now + 70_000
        val timer = assertNotNull(LaundryTimer.start(device, true, 0, later))
        assertEquals(now + 2 * MINUTE_MS, timer.endMillis)
        assertTrue(timer.advanceMillis in later + 1..later + 3_000)
        assertEquals(1, device.atTime(later).remainingMinutes)
        assertFalse(device.atTime(timer.endMillis).available)
        assertFalse(device.atTime(timer.endMillis).canFollow)
        assertFalse(busy(1).atTime(now + MINUTE_MS).statusKnown)
        assertFalse(busy(10).atTime(now + 91_000).canFollow)
        assertNull(LaundryTimer.start(device.copy(isStale = true), false, 0, now))
        assertNull(LaundryTimer.start(device.copy(statusKnown = false), true, 0, now))
    }

    @Test fun aChangedEstimateReplacesPendingAlertsWithoutReplayingAnElapsedWarning() {
        val timer = assertNotNull(LaundryTimer.start(busy(9), true, 0, now))
        val t = now + 40_000
        val rounded = busy(9).copy(lastUpdatedMillis = t)
        assertEquals(timer, timer.reconcile(rounded, t))
        val later = timer.reconcile(busy(13).copy(lastUpdatedMillis = t), t)
        assertEquals(t + 13 * MINUTE_MS, later.endMillis)
        assertEquals(t + 10 * MINUTE_MS, later.advanceMillis)
        assertEquals(timer.key, later.key)
        val afterWarning = later.advanceMillis + 1
        val extended = later.reconcile(busy(5).copy(lastUpdatedMillis = afterWarning), afterWarning)
        assertEquals(1, extended.alerts(afterWarning).size)
        assertEquals(extended.endMillis, extended.alerts(afterWarning).single().fireAtMillis)
        assertEquals(extended, extended.reconcile(busy(20).copy(isStale = true), afterWarning))
    }

    @Test fun explicitManualEstimateSurvivesMissingStatusAndDoesNotImpersonateAnOrder() {
        val local = busy(10).copy(isLocalOnly = true, statusKnown = false, remainingMinutes = null)
        assertNull(LaundryTimer.start(local, true, 0, now))
        assertNull(LaundryTimer.start(local, true, -1, now))
        assertNull(LaundryTimer.start(local, true, 241, now))
        val timer = assertNotNull(LaundryTimer.start(local, true, 35, now))
        assertTrue(timer.manual)
        assertEquals(timer, timer.reconcile(busy(5), now))
        assertEquals("35:00", timer.ui(now)?.countdownText)
        assertEquals(2, timer.alerts(now).size)
    }

    @Test fun earlyFreeReplacesTheOldScheduleAndDoesNotClaimAnOrderWasCompleted() {
        val timer = assertNotNull(LaundryTimer.start(busy(10), true, 0, now))
        val free = busy(10).copy(available = true, remainingMinutes = null)
        val released = timer.reconcile(free, now)
        val alert = released.alerts(now).single()
        assertTrue(alert.fireAtMillis < timer.advanceMillis)
        assertContains(alert.title, "空闲")
        assertFalse(alert.title.contains("已完成"))
        assertNull(released.ui(now))
        assertEquals(released, released.reconcile(free, now + 100))
        val queue = assertNotNull(LaundryTimer.start(busy(10), false, 0, now))
        val afterWarn = queue.advanceMillis + 1
        assertTrue(queue.reconcile(free.copy(lastUpdatedMillis = afterWarn), afterWarn).alerts(afterWarn).isEmpty())
    }

    @Test fun onlyTheVendorSkipFormatCreatesLocalKeys() {
        val uuid = "12345678-1234-1234-1234-123456789aBC"
        val uri = "https://h5.qiekj.com/skip?NQT=$uuid"
        val key = assertNotNull(PangguaiQrParser.scanKey(uri))
        assertEquals(key, PangguaiQrParser.scanKey(uri.lowercase().replace("nqt", "NQT")))
        assertNull(PangguaiQrParser.extractGoodsId(uri))
        for (value in listOf(uri.replace("https:", "http:"), uri.replace("h5.", "user@h5."),
            uri.replace("h5.qiekj.com", "h5.qiekj.com.other.invalid"), uri + "&NQT=$uuid", uri + "&id=2345",
            uri.replace(uuid, "bad"), uri + "#fragment", uri.replace("/skip", "/other"))) {
            assertNull(PangguaiQrParser.scanKey(value))
            assertNull(PangguaiQrParser.extractGoodsId(value))
        }
    }

    @Test fun liveCountersRequireMatchingSamplesAndPlausibleDeadlines() {
        val samples = DeviceCountdowns()
        assertNull(samples.observe("a", 600, now))
        assertNull(samples.observe("b", 570, now + 30_000))
        assertEquals(570_000L, samples.observe("a", 570, now + 30_000))
        assertNull(samples.observe("a", 570, now + 60_000))
        assertNull(samples.observe("a", 0, now + 90_000))
        assertNull(samples.observe("a", 520, now + 120_000))
        assertNull(samples.observe("b", 540, now + 150_000))
        assertNull(samples.observe("c", 450_000, now))
        assertEquals(420_000L, samples.observe("c", 420_000, now + 30_000))
        val end = now + 450_000
        assertEquals(450_000L, DeviceCountdowns.untilEnd(end.toString(), now))
        assertEquals(450_000L, DeviceCountdowns.untilEnd((end / 1_000).toString(), now))
        for (value in listOf(null, "0", "1200", "-1", now.toString(), (now + 90_000_000).toString())) {
            assertNull(DeviceCountdowns.untilEnd(value, now))
        }
    }
}
