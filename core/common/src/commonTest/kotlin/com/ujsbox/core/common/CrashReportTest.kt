package com.ujsbox.core.common

import io.ktor.http.Url
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class CrashReportTest {
    private val report = CrashReport.sanitized(
        "fixture", 1_700_000_000_000, "Android", "1.2", "15", "uncaught_exception",
        "IllegalStateException", "SIGABRT", "at com.ujsbox.Test.main(Test.kt:5)", "Pangguai quote_ok",
    )

    @Test fun stripsSecretsControlsAndQueriesWhileKeepingStackStructure() {
        for (key in listOf(
            "Cookie", "accessToken", "password", "passwd", "Authorization", "ticket", "JSESSIONID",
            "CASTGC", "pwd", "captcha", "student_id", "username", "biz_content", "out_trade_no",
            "alipay_sdk", "sign", "sign_type", "prepayParam", "NQT", "tok\u0000en",
        )) {
            assertEquals("[REDACTED]", CrashReportSanitizer.sanitizeLine("$key=fixture-private"))
        }
        val frames = "0 UJSBox 0x0000000104a2b3c0 0X1234567890123 + 42\n" + report.stackTrace
        val input = "SIGABRT\r\n\t$frames\nhttps://user:secret@example.org/path?a=secret#private 1234567890"
        assertEquals("SIGABRT\n$frames\nhttps://example.org/path [REDACTED]",
            CrashReportSanitizer.sanitizeMultiline(input))
        assertEquals("", CrashReportSanitizer.sanitizeMultiline("abc", -1))
        assertEquals("a", CrashReportSanitizer.sanitizeMultiline("a🧺b", 2))
        assertEquals("a\nb", CrashReportSanitizer.sanitizeMultiline("a\nb\nc", 3))
        assertEquals("[RE", CrashReportSanitizer.sanitizeMultiline("abc token=fixture-private", 3))
        assertEquals("[REDACTED]", CrashReportSanitizer.sanitizeMultiline("pass\rword=fixture-private"))
    }

    @Test fun sanitizesAllTextFieldsAndRechecksLegacyDataAtEachBoundary() {
        val secret = "cookie=fixture-private"
        val dirty = CrashReport(secret, 42, secret, secret, secret, secret, secret, secret, secret, secret, true)
        val safe = CrashReport.sanitized(secret, 42, secret, secret, secret, secret, secret, secret, secret, secret, true)
        assertFalse("fixture-private" in safe.toString())
        with(CrashReportFormatter) {
            val encoded = encodeJson(listOf(report, dirty))
            assertFalse("fixture-private" in encoded)
            assertEquals(listOf(report, safe), decodeJson(encoded))
            assertEquals(listOf(safe), decodeJson(kotlinx.serialization.json.Json.encodeToString(listOf(dirty))))
            assertTrue(decodeJson(encoded.dropLast(1)).isEmpty())
            assertTrue(decodeJson("garbage").isEmpty())
            assertFalse("fixture-private" in formatMarkdown(dirty))
            assertFalse("fixture-private" in buildGitHubIssueUrl(dirty))
            val text = formatMarkdown(report)
            for (item in listOf(report.platform, report.stackTrace, report.summary, report.breadcrumbs, "提交前")) {
                assertContains(text, item)
            }
        }
    }

    @Test fun issueLinkFitsItsEncodedBudgetEvenForMultibyteTextAndInvalidRepo() {
        val large = "错误🧺&?+#".repeat(2000)
        val dirty = report.copy(title = large, summary = large, stackTrace = large, breadcrumbs = large)
        val raw = CrashReportFormatter.buildGitHubIssueUrl(dirty, "attacker/other?body=bad")
        assertTrue(raw.length <= 3800)
        val link = Url(raw)
        assertEquals("github.com", link.host)
        assertEquals("/tlwsy/ujs-box/issues/new", link.encodedPath)
        assertEquals(setOf("title", "body"), link.parameters.names())
        assertTrue(link.parameters["title"]!!.startsWith("[Crash][Android] 错误🧺&?+#"))
        val body = link.parameters["body"]!!
        assertFalse('\uFFFD' in body)
        assertContains(body, "Stack trace")
        assertContains(body, "Breadcrumbs")
        assertContains(body, "提交前")
        val custom = Url(CrashReportFormatter.buildGitHubIssueUrl(report, "owner/project"))
        assertEquals("/owner/project/issues/new", custom.encodedPath)
        assertContains(custom.parameters["body"]!!, report.stackTrace)
    }

    @Test fun boundedReportsKeepLastBreadcrumbsWithoutTruncatingAwaySecretMarkers() {
        val raw = "token=" + "fixture-private".repeat(700) + "\n" + "wash\n".repeat(100) + "last event"
        val dirty = report.copy(breadcrumbs = raw)
        val encoded = CrashReportFormatter.encodeJson(listOf(dirty))
        assertFalse("fixture-private" in encoded)
        val body = Url(CrashReportFormatter.buildGitHubIssueUrl(dirty)).parameters["body"]!!
        assertTrue(body.endsWith("last event"))
    }

    @Test fun concurrentSinkReceivesEachCommittedEntryOnce() = runBlocking {
        val store = DiagnosticLogStore(5)
        val lines = MutableStateFlow(emptyList<String>())
        store.setBreadcrumbSink { line -> lines.update { it + line.substringAfterLast(' ') } }
        val jobs = List(8) { worker ->
            launch(Dispatchers.Default) {
                repeat(25) { store.record("Test", "$worker-$it") }
            }
        }
        jobs.forEach { it.join() }
        assertEquals(200, lines.value.size)
        assertEquals(200, lines.value.distinct().size)
    }

    @Test fun sinkSeesOnlyCommittedSanitizedEntriesAndCanDetachOrFail() {
        val store = DiagnosticLogStore(2)
        val lines = mutableListOf<String>()
        store.setBreadcrumbSink { lines.add(it) }
        store.record("Pangguai", "sign_type=fixture-private")
        store.record("token=fixture-private", "quote_start")
        assertEquals(store.exportText(), lines.joinToString("\n"))
        assertEquals(store.formatEntryLine(store.entries.value.first()), lines.first())
        assertFalse("fixture-private" in lines.toString())
        store.setBreadcrumbSink(null)
        store.record("Pangguai", "quote_ok")
        assertEquals(2, lines.size)
        store.setBreadcrumbSink { error("sink unavailable") }
        store.record("Pangguai", "sync_result")
        assertEquals("sync_result", store.entries.value.last().message)
    }
}
