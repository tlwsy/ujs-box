package com.ujsbox.core.common

import kotlinx.coroutines.*
import kotlin.test.*

class DiagnosticLogTest {
    @Test fun urlComponents() {
        assertEquals("http://jwxt.ujs.edu.cn/kbcx/", sanitizeUrlForLog("http://user:secret@jwxt.ujs.edu.cn:80/kbcx/?ticket=ST-example#fragment"))
        for (raw in listOf("", "/relative", "https:///oops", "https://a:99999/", "file:///secret", "https://a/b c")) {
            assertEquals("[INVALID_URL]", sanitizeUrlForLog(raw))
        }
    }
    @Test fun scrubBeforeStateAndExport() {
        val store = DiagnosticLogStore()
        for (secret in listOf("Cookie: fixture-value", "Set-Cookie: x=fixture-value", "CASTGC=fixture-value", "JSESSIONID=fixture-value",
            "password=fixture-value", "Authorization: Bearer fixture-value", "route=fixture-value", "a\nfixture-value")) {
            store.record("Auth", secret)
            assertEquals("[REDACTED]", store.entries.value.last().message)
        }
        store.record("ticket=fixture-value", "GET http://jwxt.ujs.edu.cn/kbcx/?ticket=ST-example#fragment status=200 12345678901", DiagnosticLogLevel.WARN)
        assertEquals("GET http://jwxt.ujs.edu.cn/kbcx/ status=200 [REDACTED]", store.entries.value.last().message)
        val text = store.exportText()
        assertTrue("[WARN] [REDACTED] GET" in text)
        assertTrue(listOf("fixture-value", "ST-example", "fragment", "12345678901").none { it in text })
    }
    @Test fun boundedConcurrentRecordsAndClear() = runBlocking {
        val store = DiagnosticLogStore(12)
        coroutineScope { repeat(8) { launch(Dispatchers.Default) { repeat(50) { store.record("Test", "ok") } } } }
        val ids = store.entries.value.map { it.id }
        assertEquals(12, ids.distinct().size)
        assertEquals(ids.sorted(), ids)
        store.clear()
        assertEquals("", store.exportText())
        store.record("Test", "again")
        assertTrue(store.entries.value.single().id > ids.last())
    }
}
