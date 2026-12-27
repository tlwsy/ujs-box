package com.ujsbox.shared

import com.ujsbox.feature.pangguai.PangguaiQrParser
import com.ujsbox.feature.quzhi.QuzhiQrParser
import io.ktor.http.encodeURLParameter
import kotlin.io.encoding.Base64
import kotlin.test.*

class ScanRouterTest {
    private val router = defaultScanRouter()

    @Test fun timetableAndVendorRoutesRedactTheirContents() {
        val wire = """{"v":1,"n":"private-name","k":"2026-3","l":"term","p":"BUSY_ONLY","s":[]}"""
        val share = "UJSKB1:" + Base64.UrlSafe.encode(wire.encodeToByteArray()).trimEnd('=')
        val timetable = assertIs<ScanRoute.TimetableShare>(router.route("  $share\n"))
        assertEquals(share, timetable.rawContent)
        assertEquals("private-name", timetable.timetable.nickname)
        assertText("javascript:$share")
        assertFalse("private-name" in timetable.toString() || share in timetable.toString())

        val nqt = "abc12345-6789-4abc-8def-0123456789ab"
        val sticker = "https://h5.qiekj.com/skip?NQT=$nqt"
        assertFalse(nqt in assertIs<ScanRoute.Pangguai>(router.route(sticker)).toString())
        assertIs<ScanRoute.Pangguai>(router.route("https://qiekj.com/goods/12345"))
        assertIs<ScanRoute.Pangguai>(router.route("http://app.qiekj.com/?goodsId=12345"))
        for (raw in listOf("aabbccddeeff", "AA:BB:CC:DD:EE:FF", "aa-bb-cc-dd-ee-ff",
            "KLCXKJ-Water,M,aabbccddeeff", "https://v3-api.china-qzxy.cn/d?mac=aa%3Abb%3Acc%3Add%3Aee%3Aff")) {
            val route = assertIs<ScanRoute.QuzhiWater>(router.route(raw))
            assertEquals("AABBCCDDEEFF", route.macAddress)
            assertFalse(route.macAddress in route.toString() || raw in route.toString())
        }
        for (raw in listOf("12:34:56:78:90:12", "12-34-56-78-90-12", "KLCXKJ-Water,M,123456789012",
            "https://china-qzxy.cn/?sn=123456789012")) assertIs<ScanRoute.QuzhiWater>(router.route(raw))
        for (raw in listOf("qzhq:private", "趣智后勤,private", "江苏大学洗浴，private",
            "https://china-qzxy.cn/bath/private", "https://qzhqapi.china-qzxy.cn/private?mac=aabbccddeeff")) {
            assertFalse("private" in assertIs<ScanRoute.QuzhiBath>(router.route(raw)).toString())
        }
    }

    @Test fun dedicatedScannersStillAcceptNumbersButUnifiedScanRejectsAmbiguousCodes() {
        assertEquals("123456789012", PangguaiQrParser.extractGoodsId("123456789012"))
        assertEquals("123456789012", QuzhiQrParser.extractMac("123456789012"))
        for (raw in listOf("1234", "13800000000", "123456789012", "12345678901234567890",
            "KLCXKJ-Water,N,123456789012", "UJSKB1:invalid", "", "private text")) assertText(raw)
        for (raw in listOf("https://qiekj.com.evil.invalid/?goodsId=1234", "https://fakeqiekj.com/device/4567",
            "https://h5.qiekj.com/skip?NQT=invalid", "https://qiekj.com/?goodsId=1&id=2",
            "https://china-qzxy.cn.evil.invalid/bath/x", "https://fakechina-qzxy.cn/?mac=abcdef123456",
            "https://china-qzxy.cn/?mac=abcdef123456&sn=abcdef123457", "https://china-qzxy.cn/?mac=%zz",
            "https://qiekj.com/?goodsId=%zz")) assertIs<ScanRoute.Unknown>(router.route(raw))
    }

    @Test fun canonicalHandoffsDiscardUntrustedParameters() {
        val b = "0123456789_1"
        val universal = "https://www.mobike.com/download/app.html?b=$b"
        for (target in listOf("http://www.mobike.com/download/app.html", "https://mobike.com/download/app.html",
            "https://bike.meituan.com/mtbike/download/zh/index.html", "http://bike.meituan.com/mtbike/lock_qrcode/zh/index.html")) {
            val route = assertIs<ScanRoute.ExternalAppHandoff>(router.route("$target?b=$b&url=private"))
            assertEquals(universal, route.universalUrl)
            assertEquals(listOf(
                "imeituan://www.meituan.com/bike/browser?noresult=1&_knbopeninapp=1&launchMode=1&url=${universal.encodeURLParameter()}",
                "imeituan://www.meituan.com/scanQRCode",
            ), route.appLaunchUris)
            assertEquals("com.sankuai.meituan", route.androidPackage)
            assertFalse(b in route.toString())
        }
    }

    @Test fun forgedOrAmbiguousLinksNeverHandoff() {
        val target = "https://www.mobike.com/download/app.html"
        for (query in listOf("", "b", "b=", "b=12345", "b=123456789012345678901", "b=123456_", "b=123456_123456789",
            "b=123456&b=123456", "b=123456&b", "b=123456&%62", "b=123456&%62=789012", "b=123456%26x=1", "b=123456#",
            "b=123456#extra", "b=123456&x=" + "a".repeat(2048))) assertIs<ScanRoute.Unknown>(router.route("$target?$query"))
        for (origin in listOf("https://www.mobike.com.evil.invalid", "https://mobike.com:8443", "https://bike.meituan.com",
            "https://x@mobike.com", "https://mobike.com@evil.invalid", "https://mobike.com/..", "ftp://mobike.com")) {
            assertIs<ScanRoute.Unknown>(router.route("$origin/download/app.html?b=123456"))
        }
    }

    @Test fun onlyLiteralHttpAuthoritiesCanBeOpened() {
        for (raw in listOf("https://example.org:8443/path?q=private#anchor", "http://127.0.0.1/", "https://[::1]/",
            "https://example.org/".padEnd(2048, 'a'))) {
            val route = assertIs<ScanRoute.Unknown>(router.route(" $raw "))
            assertEquals(UnknownQrKind.HTTP_URL, route.kind)
            assertEquals(raw, route.safeUrl)
            assertFalse(raw in route.toString() || "private" in route.toString())
        }
        for (raw in listOf("javascript:alert(1)", "file:///tmp", "intent://a", "data:text/plain,b", "alipays://a",
            "imeituan://www.meituan.com/scanQRCode", "weixin://a", "https://", "http:///host",
            "https://?q=host", "http://:80", "https://@example.org", "https://user:pass@example.org",
            "https://user@qiekj.com/device/1234", "https://user@china-qzxy.cn/bath/12", "http://host\\@foo",
            "https://host/path with space", "https://host/\u0000path", "https://host/\u0085path", "http://.bad",
            "http://x..com", "http://[:::]", "http://256.1.1.1", "http://bad:99999", "https://host/".padEnd(2049, 'x'))) {
            assertText(raw)
        }
    }

    @Test fun customParsersRunInOrderWithBoundedTrimmedInput() {
        val seen = mutableListOf<String>()
        val custom = ScanRouter(listOf(
            ScanParser { seen.add(it); null },
            ScanParser { ScanRoute.QuzhiBath(it) },
            ScanParser { fail("first match must win") },
        ))
        assertEquals(ScanRoute.QuzhiBath("fixture"), custom.route(" fixture "))
        val oversized = assertIs<ScanRoute.Unknown>(custom.route("https://example.org/" + "a".repeat(20_000)))
        assertEquals(UnknownQrKind.TEXT, oversized.kind)
        assertNull(oversized.safeUrl)
        assertTrue(oversized.rawContent.length <= 16_384)
        assertEquals(listOf("fixture"), seen)
    }

    private fun assertText(raw: String) {
        val route = assertIs<ScanRoute.Unknown>(router.route(raw))
        assertEquals(UnknownQrKind.TEXT, route.kind, raw)
        assertNull(route.safeUrl)
        assertFalse("private" in route.toString())
    }
}
