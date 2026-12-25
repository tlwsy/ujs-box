package com.ujsbox.feature.parcel

import com.ujsbox.core.network.IsolatedHttpClient
import com.ujsbox.core.network.NetworkNamespace
import com.ujsbox.core.network.SecureCookiesStorage
import com.ujsbox.core.storage.InMemorySecureStorage
import com.ujsbox.core.storage.StorageNamespace
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ParcelMtopClientTest {
    private val now = 1_800_000_000_000L

    private fun buildClient(
        handler: suspend MockRequestHandleScope.(io.ktor.client.request.HttpRequestData) -> io.ktor.client.request.HttpResponseData,
    ): Pair<DefaultParcelMtopClient, InMemorySecureStorage> {
        val storage = InMemorySecureStorage()
        val cookies = SecureCookiesStorage(
            secureStorage = storage,
            storageNamespace = StorageNamespace.PARCEL,
            key = "parcel_mtop_cookies",
            clockMillis = { now },
            sharedCookieDomains = setOf("taobao.com", "cainiao.com"),
            persistSessionCookiesTtlMillis = 7L * 24 * 3600 * 1000L,
        )
        val http = HttpClient(MockEngine { request -> handler(request) }) {
            followRedirects = false
            install(HttpCookies) { this.storage = cookies }
        }
        val transport = IsolatedHttpClient(NetworkNamespace.PARCEL, http, cookies)
        return DefaultParcelMtopClient(transport, cookies, { now }) to storage
    }

    @Test fun retriesOnceOnTokenBootstrapAndParsesIdentityCode() {
        runBlocking {
        var calls = 0
        val (client, _) = buildClient { request ->
            calls++
            if (calls == 1) {
                assertEquals(
                    ParcelMtopSigner.sign("", now, DefaultParcelMtopClient.APP_KEY, DefaultParcelMtopClient.IDENTITY_REQUEST_DATA),
                    request.url.parameters["sign"],
                )
                assertEquals("2.7.3", request.url.parameters["jsv"])
                assertEquals("ST", request.headers["miniappSrc"])
                assertEquals("XY", request.headers["productType"])
                respond(
                    content = """{"api":"mtop.cainiao.pickup.identity.getIdentityMessage","ret":["FAIL_SYS_TOKEN_EMPTY::令牌为空"],"data":{}}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(
                        HttpHeaders.ContentType to listOf("application/json"),
                        HttpHeaders.SetCookie to listOf(
                            "_m_h5_tk=freshToken999_1800003600000; Domain=.taobao.com; Path=/; Secure",
                            "_m_h5_tk_enc=encvalue; Domain=.taobao.com; Path=/; Secure",
                        ),
                    ),
                )
            } else {
                assertEquals(
                    ParcelMtopSigner.sign("freshToken999", now, DefaultParcelMtopClient.APP_KEY, DefaultParcelMtopClient.IDENTITY_REQUEST_DATA),
                    request.url.parameters["sign"],
                )
                respond(
                    content = """{"ret":["SUCCESS::调用成功"],"data":{"identityCode":"CNID998877665544","validTime":45}}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }
        }

        // Guest cookie2 alone is not an authenticated Taobao session; real auth markers like unb/sgcookie are required.
        assertFalse(client.importSessionCookies(listOf(ParcelSessionCookie("cookie2", "guest_only", ".taobao.com"))))

        // Only allowed taobao/cainiao domains are accepted; evil domains are ignored.
        val imported = client.importSessionCookies(
            listOf(
                ParcelSessionCookie("cookie2", "sess_abc", ".taobao.com"),
                ParcelSessionCookie("unb", "2200112233", ".taobao.com"),
                ParcelSessionCookie("evil", "1", "evil.example.com"),
            ),
        )
        assertTrue(imported)

        val result = assertIs<ParcelMtopResult.Success<NativeIdentityPayload>>(client.fetchIdentityCode())
        assertEquals(2, calls)
        assertEquals("CNID998877665544", result.value.code)
        assertEquals(45, result.value.refreshIntervalSeconds)
        assertEquals(now + 45_000L, result.value.expiresAtEpochMillis)
        assertFalse(result.toString().contains("CNID998877665544"))
        assertFalse(result.value.toString().contains("CNID998877665544"))
        }
    }

    @Test fun classifiesRiskControlAndSessionExpiryCleanly() {
        runBlocking {
        var mode = "risk"
        val (client, _) = buildClient { _ ->
            val body = if (mode == "risk") {
                """{"ret":["RGV587_ERROR::SM::哎哟喂,被挤爆啦,请稍后重试!"],"data":{}}"""
            } else {
                """{"ret":["FAIL_SYS_SESSION_EXPIRED::Session过期"],"data":{}}"""
            }
            respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        assertTrue(client.importSessionCookies(listOf(
            ParcelSessionCookie("cookie2", "sess", ".taobao.com"),
            ParcelSessionCookie("sgcookie", "sg_real", ".taobao.com"),
        )))

        assertIs<ParcelMtopResult.RiskControlRequired>(client.fetchIdentityCode())
        mode = "expired"
        assertIs<ParcelMtopResult.SessionExpired>(client.fetchIdentityCode())
        }
    }

    @Test fun parsesMultiStationParcelsIncludingJdAndFallsBackToMultisiteApi() {
        runBlocking {
        val seenApis = mutableListOf<String>()
        val (client, _) = buildClient { request ->
            val api = request.url.parameters["api"].orEmpty()
            seenApis += api
            if (api == "mtop.cainiao.pickup.plus.queryMultiStaPackages4Xy") {
                respond(
                    content = """{
                        "ret":["SUCCESS::调用成功"],
                        "data":{
                            "multiStationPackageList":[
                                {
                                    "stationInfo":{"stationName":"江苏大学西山菜鸟驿站","stationId":"733115"},
                                    "certainPkgList":[
                                        {
                                            "pkgType":"errandOrder",
                                            "errandOrder":{"authCode":"AD999"}
                                        },
                                        {
                                            "pkgType":"normal",
                                            "pickupCode":"3-2-1048",
                                            "waybillNo":"YT1234567890",
                                            "cpName":"圆通速递",
                                            "shelfNo":"3号货架2层",
                                            "staOrderCode":"ORD-YT-1",
                                            "collectionTime":1799990000000,
                                            "status":3
                                        },
                                        {
                                            "pkgType":"normal",
                                            "pickupCode":"",
                                            "waybillNo":"JDzk1735556667158",
                                            "upCode":"B",
                                            "staOrderCode":"ORD-JD-2",
                                            "collectionTime":1799980000000,
                                            "status":3
                                        },
                                        {
                                            "pkgType":"normal",
                                            "pickupCode":"9-9-9999",
                                            "waybillNo":"SF000001",
                                            "staOrderCode":"ORD-DONE",
                                            "outboundStatus":"OUT",
                                            "status":4
                                        }
                                    ]
                                }
                            ]
                        }
                    }""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            } else {
                respond(
                    content = """{"ret":["SUCCESS::调用成功"],"data":{"pkgList":[]}}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }
        }
        assertTrue(client.importSessionCookies(listOf(ParcelSessionCookie("unb", "123", ".taobao.com"))))

        val result = assertIs<ParcelMtopResult.Success<List<OfficialParcelItem>>>(client.fetchPendingParcels())
        assertEquals(listOf("mtop.cainiao.pickup.plus.queryMultiStaPackages4Xy"), seenApis)
        assertEquals(2, result.value.size)

        val yt = result.value[0]
        assertEquals("3-2-1048", yt.pickupCode)
        assertEquals("江苏大学西山菜鸟驿站", yt.stationName)
        assertEquals("圆通速递", yt.courier)
        assertEquals("3号货架2层", yt.shelfOrLocker)

        val jd = result.value[1]
        assertTrue(jd.pickupCode.contains("667158"))
        assertEquals("京东物流", jd.courier)
        assertEquals("B区", jd.shelfOrLocker)
        assertEquals("JDzk1735556667158", jd.waybillNo)
        }
    }

    @Test fun fallsBackToMultisiteEndpointWhenPrimaryFails() {
        runBlocking {
        val seenApis = mutableListOf<String>()
        val (client, _) = buildClient { request ->
            val api = request.url.parameters["api"].orEmpty()
            seenApis += api
            if (api == "mtop.cainiao.pickup.plus.queryMultiStaPackages4Xy") {
                respond("""{"ret":["FAIL_BIZ_DEPRECATED::deprecated"],"data":{}}""", HttpStatusCode.OK)
            } else {
                respond(
                    content = """{"ret":["SUCCESS::调用成功"],"data":{"pkgList":[{"pickupCode":"5-1-2088","stationName":"江苏大学东山驿站","waybillNo":"JD998877","collectionTime":1799995000000}]}}""",
                    status = HttpStatusCode.OK,
                )
            }
        }
        assertTrue(client.importSessionCookies(listOf(
            ParcelSessionCookie("cookie2", "abc", ".taobao.com"),
            ParcelSessionCookie("unb", "998877", ".taobao.com"),
        )))
        val result = assertIs<ParcelMtopResult.Success<List<OfficialParcelItem>>>(client.fetchPendingParcels())
        assertEquals(2, seenApis.size)
        assertEquals("5-1-2088", result.value.single().pickupCode)
        assertEquals("京东物流", result.value.single().courier)
        }
    }

    @Test fun parsesRealV52ComponentListAndSkipsSignedOrTrackingGroups() {
        runBlocking {
        val (client, _) = buildClient { _ ->
            respond(
                content = """{
                    "ret":["SUCCESS::调用成功"],
                    "data":{
                        "hitFiveVersionGray":true,
                        "componentList":[
                            {"componentCode":"tabInfo","data":{"tabs":[]}},
                            {
                                "componentCode":"stationPkgGroup",
                                "data":{
                                    "stationGroupList":[
                                        {
                                            "stationGroup":[
                                                {"componentCode":"packageTitle","data":{"stationName":"江苏大学西山菜鸟驿站","stationCode":"V100"}},
                                                {
                                                    "componentCode":"packageList",
                                                    "data":{
                                                        "packageList":[
                                                            {"pkgType":"normal","pickupCode":"12-3-4056","waybillNo":"JD9900112233","staOrderCode":"V52-1","collectionTime":1799990000000,"status":3}
                                                        ]
                                                    }
                                                },
                                                {
                                                    "componentCode":"groupList",
                                                    "data":{
                                                        "groupList":[
                                                            {
                                                                "packageList":[
                                                                    {"pkgType":"normal","pickupCode":"8-1-2022","waybillNo":"SF11223344","cpName":"顺丰速运","staOrderCode":"V52-2","collectionTime":1799985000000,"status":3}
                                                                ]
                                                            }
                                                        ]
                                                    }
                                                }
                                            ]
                                        }
                                    ]
                                }
                            },
                            {
                                "componentCode":"signedPkgGroup",
                                "data":{
                                    "signedPkgGroupList":[
                                        {"signedGroup":[{"componentCode":"signedPackage","data":{"packageList":[{"pickupCode":"9-9-0001","waybillNo":"YT9999"}]}}]}
                                    ]
                                }
                            },
                            {
                                "componentCode":"trackingPkgGroup",
                                "data":{
                                    "trackingPkgGroupList":[
                                        {"trackingGroup":[{"componentCode":"trackingPackage","data":{"packageList":[{"pickupCode":"9-9-0002","waybillNo":"YT8888"}]}}]}
                                    ]
                                }
                            }
                        ]
                    }
                }""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        assertTrue(client.importSessionCookies(listOf(ParcelSessionCookie("unb", "123", ".taobao.com"))))

        val result = assertIs<ParcelMtopResult.Success<List<OfficialParcelItem>>>(client.fetchPendingParcels())
        assertEquals(2, result.value.size)
        assertEquals("12-3-4056", result.value[0].pickupCode)
        assertEquals("江苏大学西山菜鸟驿站", result.value[0].stationName)
        assertEquals("京东物流", result.value[0].courier)
        assertEquals("8-1-2022", result.value[1].pickupCode)
        assertEquals("顺丰速运", result.value[1].courier)
        }
    }

    @Test fun parsesRealStaPkgAssemblesAndEmptyOfficialStatesWithoutStructureError() {
        runBlocking {
        var mode = "v4_items"
        val (client, _) = buildClient { _ ->
            val body = when (mode) {
                "v4_items" -> """{
                    "ret":["SUCCESS::调用成功"],
                    "data":{
                        "staPkgAssembles":[
                            {
                                "staInfo":{"stationName":"江苏大学东山驿站","stationId":"733115"},
                                "certainPkgList":[
                                    {"pkgType":"normal","pickupCode":"49573","waybillNo":"JDzk1735556667158","upCode":"JD","staOrderCode":"STA-1","collectionTime":1799990000000,"status":3}
                                ]
                            }
                        ]
                    }
                }"""
                "v4_empty" -> """{"ret":["SUCCESS::调用成功"],"data":{"staPkgAssembles":[],"noPkgInfoResp":{"matchReason":"SCHOOLNOPKG"}}}"""
                "v52_empty" -> """{"ret":["SUCCESS::调用成功"],"data":{"data":{"hitFiveVersionGray":true,"componentList":[{"componentCode":"noPackage","data":{}}]},"ext":{"traceId":"t1"}}}"""
                "v52_double_nested_empty" -> """{"ret":["SUCCESS::调用成功"],"data":{"data":{},"ext":{"traceId":"t2"}}}"""
                else -> """{
                    "ret":["SUCCESS::调用成功"],
                    "data":{
                        "stationMessageAndPackages":[
                            {
                                "stationMessage":{"stationName":"江苏大学北苑驿站"},
                                "waybillPickUpResp":{
                                    "certainPickupWaybills":[
                                        {"pickupCode":"2-4-8899","waybillNo":"YT778899","staOrderCode":"MS-1","collectionTime":1799990000000}
                                    ]
                                }
                            }
                        ]
                    }
                }"""
            }
            respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        assertTrue(client.importSessionCookies(listOf(ParcelSessionCookie("unb", "123", ".taobao.com"))))

        val v4Items = assertIs<ParcelMtopResult.Success<List<OfficialParcelItem>>>(client.fetchPendingParcels())
        assertEquals("49573", v4Items.value.single().pickupCode)
        assertEquals("江苏大学东山驿站", v4Items.value.single().stationName)
        assertEquals("京东物流", v4Items.value.single().courier)

        mode = "v4_empty"
        val v4Empty = assertIs<ParcelMtopResult.Success<List<OfficialParcelItem>>>(client.fetchPendingParcels())
        assertTrue(v4Empty.value.isEmpty())

        mode = "v52_empty"
        val v52Empty = assertIs<ParcelMtopResult.Success<List<OfficialParcelItem>>>(client.fetchPendingParcels())
        assertTrue(v52Empty.value.isEmpty())

        mode = "v52_double_nested_empty"
        val v52DoubleEmpty = assertIs<ParcelMtopResult.Success<List<OfficialParcelItem>>>(client.fetchPendingParcels())
        assertTrue(v52DoubleEmpty.value.isEmpty())

        mode = "multisite_real"
        val multisite = assertIs<ParcelMtopResult.Success<List<OfficialParcelItem>>>(client.fetchPendingParcels())
        assertEquals("2-4-8899", multisite.value.single().pickupCode)
        assertEquals("江苏大学北苑驿站", multisite.value.single().stationName)
        }
    }

    @Test fun parsesWaybillSearchInTransitAndStationArrivalAndExtractsWaybill() {
        assertEquals("JDVA12345678901", ParcelWaybillParser.extractWaybillNo("您的京东快递已发货，运单号：JDVA12345678901，联系电话13812345678"))
        assertEquals("SF1029384756123", ParcelWaybillParser.extractWaybillNo("顺丰 SF1029384756123 已揽收"))
        assertEquals("", ParcelWaybillParser.extractWaybillNo("13812345678"))

        runBlocking {
        var mode = "transit"
        val (client, _) = buildClient { request ->
            val api = request.url.parameters["api"].orEmpty()
            val body = when {
                api == "mtop.cainiao.pickup.clipboard.onesearch.multi" && mode == "clipboard_fallback" -> """{
                    "ret":["SUCCESS::调用成功"],
                    "data":{
                        "data":{
                            "waybillNo":"JD0274468459819",
                            "pickupCode":"3-4-5678",
                            "stationName":"江苏大学西山菜鸟驿站",
                            "cpCode":"JD",
                            "status":2300,
                            "outboundStatus":0
                        },
                        "ext":{}
                    }
                }"""
                api == "mtop.cainiao.pickup.clipboard.onesearch.multi" -> """{"ret":["SUCCESS::调用成功"],"data":{"data":{},"ext":{}}}"""
                mode == "transit" -> """{
                    "ret":["SUCCESS::调用成功"],
                    "data":{
                        "data":{
                            "trackPkg":true,
                            "logisticsTrajectoryResponse":{
                                "cpCode":"JD",
                                "mailNo":"JDVA12345678901",
                                "codeDesc":"运输中",
                                "trackInfoList":[
                                    {"actionCodeDesc":"派送中","formatTime":"12-23 14:20","description":"镇江市京口区派件员正在派送"},
                                    {"actionCodeDesc":"运输中","formatTime":"12-23 06:10","description":"快件已到达镇江分拨中心"}
                                ]
                            }
                        },
                        "ext":{}
                    }
                }"""
                mode == "station" -> """{
                    "ret":["SUCCESS::调用成功"],
                    "data":{
                        "data":{
                            "stationMessageAndPackages":[
                                {
                                    "stationMessage":{
                                        "stationName":"江苏大学西山菜鸟驿站",
                                        "stationAddress":"西山学生公寓南侧",
                                        "officeTime":"08:00-21:30"
                                    },
                                    "waybillPickUpResp":{
                                        "certainPickupWaybills":[
                                            {
                                                "pickupCode":"6-3-2041",
                                                "waybillNo":"SF1029384756123",
                                                "upCpCode":"SF",
                                                "shelfNo":"6号架",
                                                "staOrderCode":"WB-SF-1",
                                                "collectionTime":1799990000000,
                                                "status":2300,
                                                "outboundStatus":0
                                            }
                                        ]
                                    }
                                }
                            ]
                        },
                        "ext":{}
                    }
                }"""
                else -> """{"ret":["SUCCESS::调用成功"],"data":{"data":{},"ext":{}}}"""
            }
            respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        assertTrue(client.importSessionCookies(listOf(ParcelSessionCookie("unb", "123", ".taobao.com"))))

        val transit = assertIs<ParcelMtopResult.Success<WaybillSearchResult?>>(client.searchWaybill("运单号：JDVA12345678901"))
        val transitVal = requireNotNull(transit.value)
        assertEquals("JDVA12345678901", transitVal.waybillNo)
        assertEquals("京东物流", transitVal.courier)
        assertEquals("派送中", transitVal.statusLabel)
        assertTrue(transitVal.autoTrackOnArrival)
        assertEquals(2, transitVal.traces.size)
        assertFalse(transitVal.toString().contains("JDVA12345678901"))

        mode = "station"
        val arrived = assertIs<ParcelMtopResult.Success<WaybillSearchResult?>>(client.searchWaybill("SF1029384756123"))
        val arrivedVal = requireNotNull(arrived.value)
        assertEquals("顺丰速运", arrivedVal.courier)
        assertFalse(arrivedVal.isPickedUp)
        assertEquals("6-3-2041", arrivedVal.stationParcel?.pickupCode)
        assertEquals("江苏大学西山菜鸟驿站", arrivedVal.stationParcel?.stationName)
        assertEquals("08:00-21:30", arrivedVal.stationOfficeTime)

        mode = "clipboard_fallback"
        val viaClipboard = assertIs<ParcelMtopResult.Success<WaybillSearchResult?>>(client.searchWaybill("JD0274468459819"))
        val clipVal = requireNotNull(viaClipboard.value)
        assertEquals("3-4-5678", clipVal.stationParcel?.pickupCode)
        assertEquals("京东物流", clipVal.courier)

        mode = "empty"
        val missing = assertIs<ParcelMtopResult.Success<WaybillSearchResult?>>(client.searchWaybill("YT999999999999"))
        assertEquals(null, missing.value)
        }
    }

    @Test fun fallsBackToQueryAllTraceForJdStationHandoffMarkedAsSign() {
        runBlocking {
        val (client, _) = buildClient { request ->
            val api = request.url.parameters["api"].orEmpty()
            val body = when (api) {
                "mtop.taobao.logisticstracedetailservice.queryalltrace" -> """{
                    "ret":["SUCCESS::调用成功"],
                    "data":{
                        "result":[
                            {
                                "mailNo":"JD0274468459819",
                                "cp":{"cpName":"京东物流","cpCode":"JD"},
                                "packageStatus":{"newStatusCode":"SIGN","statusDesc":"已签收"},
                                "serviceProvider":{"type":"2","providerName":"江苏大学学府路菜鸟驿站","deliveryCode":""},
                                "fullTraceDetail":[
                                    {"time":"2026-12-22 10:00","action":"TMS_STATION_OUT","standerdDesc":"快件已离开【南京分拨中心】，正在发往镇江"},
                                    {"time":"2026-12-22 18:00","action":"TMS_STATION_IN","standerdDesc":"快件已到达【镇江分拨中心】"},
                                    {"time":"2026-12-23 02:00","action":"OTHER","standerdDesc":"开始长途运输"},
                                    {"time":"2026-12-23 13:40","action":"TIME_STATION","standerdDesc":"您的快件已由【江苏大学学府路菜鸟驿站】代收，请凭取件码 101-4-7005 取件"}
                                ]
                            }
                        ]
                    }
                }"""
                else -> """{"ret":["SUCCESS::调用成功"],"data":{"data":{"stationMessageAndPackages":[]},"ext":{}}}"""
            }
            respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        assertTrue(client.importSessionCookies(listOf(ParcelSessionCookie("unb", "123", ".taobao.com"))))

        val result = assertIs<ParcelMtopResult.Success<WaybillSearchResult?>>(client.searchWaybill("JD0274468459819"))
        val value = requireNotNull(result.value)
        assertFalse(value.isPickedUp)
        assertEquals("京东物流", value.courier)
        assertEquals("101-4-7005", value.stationParcel?.pickupCode)
        assertEquals("江苏大学学府路菜鸟驿站", value.stationParcel?.stationName)
        assertEquals(4, value.traces.size)
        assertTrue(value.traces.none { it.actionDesc.contains("TMS_") || it.actionDesc == "OTHER" || it.actionDesc.contains("TIME_STATION") })
        assertEquals("到达站点", value.traces[2].actionDesc)
        assertEquals("发出转运", value.traces[3].actionDesc)

        // Also verify campus 3-segment pickup codes like 101-4-7005 and 12-23-5679 in ParcelSmsParser
        assertEquals("101-4-7005", ParcelSmsParser.parse("【菜鸟驿站】您的包裹已到京江楼，请凭101-4-7005取件").single().pickupCode)
        assertEquals("12-23-5679", ParcelSmsParser.parse("【菜鸟驿站】取件码：12-23-5679").single().pickupCode)
        }
    }
}
