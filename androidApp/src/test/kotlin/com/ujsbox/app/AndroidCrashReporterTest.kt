package com.ujsbox.app

import com.ujsbox.core.common.DiagnosticLogStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.io.path.createTempDirectory

class AndroidCrashReporterTest {
    @Test
    fun capturesSanitizedUncaughtCrashWithBreadcrumbsAndDistinctIdsAcrossReload() {
        val dir = createTempDirectory("ujsbox-crash-test").toFile()
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        try {
            val store = DiagnosticLogStore()
            val reporter = AndroidCrashReporter(
                directory = dir,
                appVersion = "0.1.0 (1)",
                osVersion = "15 (API 35)",
            )
            reporter.attachBreadcrumbSink(store)
            store.record("Pangguai", "checkout stage=cashier_launch")
            store.record("Auth", "token=supersecret123456789")

            val first = reporter.recordUncaughtThrowable(
                threadName = "main",
                throwable = IllegalStateException("payment failed lat=32.198000 lng=119.512000 biz_content=secret phone=13800138000"),
                nowMillis = 1_700_000_000_000L,
            )
            val second = reporter.recordUncaughtThrowable(
                threadName = "worker",
                throwable = IllegalArgumentException("unlabelled-secret-payload"),
                nowMillis = 1_700_000_030_000L,
            )

            assertEquals("IllegalStateException", first.title)
            assertFalse(first.acknowledged)
            assertFalse(first.id.contains("[REDACTED]"))
            assertFalse(second.id.contains("[REDACTED]"))
            assertNotEquals(first.id, second.id)
            assertTrue(first.breadcrumbs.contains("checkout stage=cashier_launch"))
            assertFalse(first.breadcrumbs.contains("supersecret123456789"))
            // Free-form exception messages (coordinates / unlabelled secrets) must never enter summary or stack trace.
            assertFalse(first.summary.contains("32.198000"))
            assertFalse(first.summary.contains("13800138000"))
            assertFalse(first.stackTrace.contains("32.198000"))
            assertFalse(first.stackTrace.contains("biz_content"))
            assertFalse(second.summary.contains("unlabelled-secret-payload"))
            assertFalse(second.stackTrace.contains("unlabelled-secret-payload"))

            val reloaded = AndroidCrashReporter(
                directory = dir,
                appVersion = "0.1.0 (1)",
                osVersion = "15 (API 35)",
            )
            reloaded.install()
            assertEquals(2, reloaded.reports.value.size)

            val pending = reloaded.unacknowledgedCrash.value
            assertNotNull(pending)
            assertEquals(second.id, pending!!.id)

            val issueUrl = reloaded.githubIssueUrl(pending)
            assertTrue(issueUrl.startsWith("https://github.com/tlwsy/ujs-box/issues/new?"))
            assertTrue(issueUrl.length <= 3800)
            assertFalse(issueUrl.contains("unlabelled-secret-payload"))

            // Acknowledging one crash must only acknowledge that specific report.
            reloaded.acknowledge(second.id)
            assertEquals(first.id, reloaded.unacknowledgedCrash.value?.id)
            reloaded.acknowledge(first.id)
            assertNull(reloaded.unacknowledgedCrash.value)
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previousHandler)
            dir.deleteRecursively()
        }
    }

    @Test
    fun ingestsHistoricalExitReasonsAndDeduplicatesRecentUncaughtCrash() {
        val dir = createTempDirectory("ujsbox-exit-test").toFile()
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        try {
            val baseTime = 1_700_000_100_000L
            val writer = AndroidCrashReporter(
                directory = dir,
                appVersion = "0.1.0 (1)",
                osVersion = "15 (API 35)",
            )
            writer.recordUncaughtThrowable("main", RuntimeException("boom"), nowMillis = baseTime)

            val reader = AndroidCrashReporter(
                directory = dir,
                appVersion = "0.1.0 (1)",
                osVersion = "15 (API 35)",
                exitReasonsProvider = {
                    listOf(
                        // Within 10s of uncaught crash -> should be deduplicated
                        HistoricalExitSnapshot(baseTime + 2_000L, "Process Crash", "dup", ""),
                        // Distinct native crash -> should be ingested
                        HistoricalExitSnapshot(baseTime + 60_000L, "Native Crash (SIG11)", "native sigsegv", "native_exit reason=5 signal=11"),
                    )
                },
            )
            reader.install()

            assertEquals(2, reader.reports.value.size)
            assertEquals("app_exit_info", reader.reports.value.first().source)
            assertEquals("Native Crash (SIG11)", reader.reports.value.first().title)
            assertFalse(reader.reports.value.first().id.contains("[REDACTED]"))
            assertNotEquals(reader.reports.value[0].id, reader.reports.value[1].id)
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previousHandler)
            dir.deleteRecursively()
        }
    }
}
