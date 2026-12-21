package com.ujsbox.feature.pangguai

import io.ktor.http.Url
import kotlin.test.*
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class PangguaiHandoffTest {
    private val id = "12345678-1234-1234-1234-123456789aBC"
    private val prefix = "https://h5.qiekj.com/skip?"
    private val washer = "${prefix}NQT=$id"
    private val dryer = "${prefix}Company=demo&CommunicateType=1&Ver=1&NQT=$id"

    @Test fun launchOnlyWrapsTheOriginalStickerAndCanBeConsumedOnce() {
        for (code in listOf(washer, dryer)) {
            val action = assertNotNull(PangguaiQrParser.alipayHandoff(code, "washer"))
            assertFalse(action.toString().contains(id))
            val url = Url(assertNotNull(action.takeLaunchUri()))
            assertEquals("alipays", url.protocol.name)
            assertEquals("platformapi", url.host)
            assertEquals("/startapp", url.encodedPath)
            assertEquals(setOf("appId", "url"), url.parameters.names())
            assertEquals("20000067", url.parameters["appId"])
            assertEquals(listOf(code), url.parameters.getAll("url"))
            assertNull(action.takeLaunchUri())
        }
    }

    @Test fun arbitraryLinksAndExtraParametersNeverLeaveTheApp() {
        for (code in listOf(
            "1234", "alipays://platformapi/startapp?appId=1", washer.replace("https:", "http:"),
            washer.replace("h5.", "user@h5."), washer.replace(".com/", ".com.invalid/"),
            washer.replace("skip?", "skip/../skip?"), washer.replace(id, "not-a-uuid"),
            "$washer#fragment", "$washer&NQT=$id", "$washer&url=https://invalid.example",
            "$washer%26redirect%3Dother", "$washer&token=fixture", "$washer&goodsId=1234",
            dryer.replace("demo", "x%26url%3D"), dryer.replace("Ver=1", "Ver=1&Ver=2"),
        )) assertNull(PangguaiQrParser.alipayHandoff(code, "washer"))
    }

    @Test fun staleOrRevokedHandoffCannotBeReplayed() {
        val clock = TestTimeSource()
        val expired = PangguaiHandoff("washer", "fixture", clock.markNow())
        clock += 90.seconds
        assertNull(expired.takeLaunchUri())
        val cancelled = PangguaiHandoff("washer", "fixture")
        cancelled.revoke()
        assertNull(cancelled.takeLaunchUri())
    }
}
