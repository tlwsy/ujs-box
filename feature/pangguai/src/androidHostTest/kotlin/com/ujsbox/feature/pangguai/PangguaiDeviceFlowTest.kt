package com.ujsbox.feature.pangguai

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.core.common.DiagnosticLogStore
import com.ujsbox.core.common.DomainError
import com.ujsbox.core.network.IsolatedHttpClient
import com.ujsbox.core.network.NetworkNamespace
import com.ujsbox.core.storage.InMemorySecureStorage
import com.ujsbox.core.storage.NamespacedCacheStore
import com.ujsbox.core.storage.StorageNamespace
import com.ujsbox.core.storage.db.UjsBoxCache
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.cookies.ConstantCookiesStorage
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.parseQueryString
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.*

class PangguaiDeviceFlowTest {
    private enum class ScanResult(val envelope: String) {
        NO_MATCH("""{"code":0,"data":null}"""),
        MATCH("""{"code":0,"data":{"id":"2345","goodsName":"washer"}}"""),
        ID_ONLY("""{"code":0,"data":{"id":2345,"categoryName":"洗衣机","shopId":"fixture-shop"}}"""),
        CODE_ONLY("""{"code":0,"data":{"id":2345,"categoryCode":"01"}}"""),
        INVALID_ID("""{"code":0,"data":{"id":"null"}}"""),
        MISMATCH("""{"code":0,"data":{"id":"2345","NQT":"00000000-0000-0000-0000-000000000000"}}"""),
        REJECTED("""{"code":1,"data":{"id":"2345","goodsName":"washer","available":true}}"""),
    }

    private val uuid = "abc12345-6789-4abc-8def-0123456789aB"
    private val shortQr = "https://h5.qiekj.com/skip?NQT=$uuid"
    private val longQr = "https://h5.qiekj.com/skip?Company=test&CommunicateType=1&Ver=1&NQT=$uuid"
    private val goodsQr = "https://h5.qiekj.com/scan?goodsId=2345"
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjsBoxCache.Schema.create(it) }
    private val cache = NamespacedCacheStore(driver)
    private val secure = InMemorySecureStorage()
    private var latestUsed = "[]"
    private val scanPath = "/goods/scan/v2"
    private var scanResult: ScanResult? = null
    private var detail = """{"goodsId":"2345"}"""
    private var detailEnvelope: String? = null
    private var detailStatus = HttpStatusCode.OK
    private var skus: (suspend () -> String)? = null
    private val engine = MockEngine { request ->
        val path = request.url.encodedPath
        assertEquals("https://userapi.qiekj.com$path", request.url.toString())
        assertNoRawQr(request.headers.entries().toString())
        val body = request.body.toByteArray().decodeToString()
        if (path != scanPath) assertNoRawQr(body)
        when (path) {
            "/user/reg" -> respond("""{"code":0,"data":{"token":"fixture-session"}}""")
            "/user/balance" -> respond("""{"code":0,"data":{"tokenCoin":250}}""")
            "/goods/latestUsed" -> respond("""{"code":0,"data":$latestUsed}""")
            "/goods/normal/skus" -> respond("""{"code":0,"data":${assertNotNull(skus).invoke()}}""")
            scanPath -> {
                val result = assertNotNull(scanResult, "Unexpected sticker lookup")
                assertEquals(HttpMethod.Post, request.method)
                assertEquals(ContentType.Application.FormUrlEncoded, request.body.contentType?.withoutParameters())
                assertEquals("fixture-session", request.headers["Authorization"])
                val fields = parseQueryString(body)
                assertEquals(setOf("NQT", "token"), fields.names())
                assertEquals(listOf(uuid), fields.getAll("NQT"))
                assertEquals(listOf("fixture-session"), fields.getAll("token"))
                respond(result.envelope)
            }
            "/goods/normal/details" -> {
                assertEquals("2345", parseQueryString(body)["goodsId"])
                respond(detailEnvelope ?: """{"code":0,"data":$detail}""", detailStatus)
            }
            else -> fail("Unexpected route: ${request.url.encodedPath}")
        }
    }
    private val http = HttpClient(engine)
    private val diagnostics = DiagnosticLogStore()
    private val api = QiekjApiClient(IsolatedHttpClient(NetworkNamespace.PANGGUAI, http, ConstantCookiesStorage()),
        null, diagnostics = diagnostics)
    private var repo = PangguaiRepository(api, secure, cache)
    private val devices get() = assertIs<PangguaiUiState.Content>(repo.state.value).devices

    @AfterTest fun close() {
        http.close()
        cache.close()
    }

    private suspend fun signIn() {
        repo.handle(PangguaiUiEvent.VerifySmsLogin("fixture-phone", "fixture-code"))
        assertIs<PangguaiAuthState.SignedIn>(repo.authState.value)
    }

    @Test fun signedHistoryKeepsAllDeviceIdsAndUsesConsistentChannelHeaders() = runBlocking {
        latestUsed = """[
            {"id":"2345","categoryCode":"00","categoryName":" "},
            {"goodsId":3456,"categoryCode":"01","categoryName":"滚筒"},
            {"goodsId":"4567","categoryCode":"01"},
            {"goodsId":"5678","categoryCode":"02"},
            {"goodsId":"6789","categoryCode":0}
        ]"""
        for ((brand, expected) in listOf("Apple" to "Android", "Samsung" to "Samsung")) {
            val signed = QiekjApiClient(
                IsolatedHttpClient(NetworkNamespace.PANGGUAI, http, ConstantCookiesStorage()),
                QiekjRequestSigner("fixture"), phoneBrand = brand,
            )
            val rows = signed.devices("fixture-session")
            val request = engine.requestHistory.last()
            assertEquals("android_app", request.headers["channel"])
            assertContains(request.headers["User-Agent"].orEmpty(), "Android; userChannel:android_app")
            assertEquals(expected, request.headers["phoneBrand"])
            assertEquals("5", parseQueryString(request.body.toByteArray().decodeToString())["categoryCode"])
            assertEquals(listOf("2345", "3456", "4567", "5678", "6789"), rows.map { it.deviceId })
            assertEquals(listOf("洗衣机", "滚筒", "洗鞋机", "烘干机", ""), rows.map { it.categoryLabel })
            assertEquals(listOf("00", "01", "01", "02", "0"), rows.map { it.categoryCode })
        }
    }

    @Test fun knownCategoryCodesSupplyMissingLabelsAndSkipExtraDetails() = runBlocking {
        val codes = listOf("00", "01", "02", "03", "04", "05", "08", "11")
        latestUsed = codes.joinToString(prefix = "[", postfix = "]") {
            """{"goodsId":"23$it","categoryName":" ","categoryCode":"$it"}"""
        }
        val rows = api.devices("fixture-session")
        assertEquals(listOf("洗衣机", "洗鞋机", "烘干机", "吹风机", "饮水机", "充电", "淋浴", "空调"),
            rows.map { it.categoryLabel })
        skus = { "[]" }
        for (row in rows) assertNull(api.serviceOptions("fixture-session", row).detail)
        assertEquals(codes.size, engine.requestHistory.count { it.url.encodedPath == "/goods/normal/skus" })
    }

    @Test fun reminderAloneKeepsAnExtraLocalDeviceWhenHistoryShrinks() = runBlocking {
        latestUsed = """[
            {"goodsId":"2345","goodsName":"A组团 9号","categoryCode":"00","available":true},
            {"goodsId":"3456","goodsName":"A组团 10号","categoryCode":"01","available":true}
        ]"""
        signIn()
        assertTrue(devices.none { it.isSaved })
        repo.handle(PangguaiUiEvent.StartReminder("2345", true, 20))
        latestUsed = """[{"goodsId":"3456","goodsName":"A组团 10号","available":true}]"""
        detail = """{"goodsId":"2345","available":true}"""
        repo = PangguaiRepository(api, secure, cache)
        repo.handle(PangguaiUiEvent.Refresh)
        assertEquals(listOf("2345", "3456"), devices.map { it.deviceId })
        assertEquals(listOf("00", "01"), devices.map { it.categoryCode })
        assertTrue(devices.first().isSaved)
        assertFalse(devices.last().isSaved)
        assertEquals(listOf("3456"), api.devices("fixture-session").map { it.deviceId })
    }

    @Test fun unknownHistoryNeedsDetailsButNeverInfersLaundryFromSkuNames() = runBlocking {
        latestUsed = """[{"goodsId":"2345","categoryName":"滚筒","available":true}]"""
        skus = { """[{"skuId":"1","name":"大物洗 60min","price":5,"unit":60}]""" }
        for (response in listOf("""{"goodsId":"2345","categoryCode":"99"}""", """{"goodsId":"2345"}""")) {
            detail = response
            signIn()
            val start = engine.requestHistory.size
            repo.handle(PangguaiUiEvent.OpenCatalog("2345"))
            repo.loadPendingCatalog()
            val option = assertNotNull(assertIs<PangguaiUiState.Content>(repo.state.value).catalog).options.single()
            assertFalse(option.supportsSinglePayment)
            assertEquals("大物洗 60min", option.title)
            assertTrue(option.durationText.isEmpty())
            repo.handle(PangguaiUiEvent.SelectService(option))
            repo.checkSelectedPrice(option)
            assertEquals(listOf("/goods/normal/details", "/goods/normal/skus"),
                engine.requestHistory.drop(start).map { it.url.encodedPath })
        }
    }

    @Test fun knownDryerAndCodedWasherSkipCategoryRead() = runBlocking {
        latestUsed = """[
            {"goodsId":"2345","categoryName":"吹风机","available":true},
            {"goodsId":"3456","categoryName":"波轮","categoryCode":"00","available":true}
        ]"""
        signIn()
        val start = engine.requestHistory.size
        skus = { """[{"skuId":"1","name":"左侧","price":1,"unit":10,
            "extAttr":{"perPrice":[{"status":true,"time":2,"price":0.5}]}}]""" }
        assertTrue(api.serviceOptions("fixture-session", devices.first()).options.single().supportsSinglePayment)
        skus = { """[
            {"skuId":"1","name":"筒自洁","price":0,"unit":5},
            {"skuId":"2","name":"单脱水","price":1,"unit":10},
            {"skuId":"3","name":"快速洗","price":3,"unit":20},
            {"skuId":"4","name":"标准洗","price":4,"unit":35},
            {"skuId":"5","name":"大物洗 60min","price":5,"unit":60}
        ]""" }
        val options = api.serviceOptions("fixture-session", devices.last()).options
        assertEquals(listOf(false, true, true, true, true), options.map { it.supportsSinglePayment })
        assertEquals("大物洗", options.last().title)
        assertEquals("约 60 分钟", options.last().durationText)
        assertEquals(listOf("/goods/normal/skus", "/goods/normal/skus"),
            engine.requestHistory.drop(start).map { it.url.encodedPath })
    }

    @Test fun lateCatalogCannotChangeCategoryAfterDismissalAndRefresh() = runBlocking {
        latestUsed = """[{"goodsId":"2345","available":true}]"""
        detail = """{"goodsId":"2345","categoryCode":"00"}"""
        signIn()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        skus = { started.complete(Unit); release.await(); "[]" }
        repo.handle(PangguaiUiEvent.OpenCatalog("2345"))
        withTimeout(5_000) {
            val pending = launch { repo.loadPendingCatalog() }
            try {
                started.await()
                repo.handle(PangguaiUiEvent.CloseCatalog)
                latestUsed = """[{"goodsId":"2345","categoryCode":"01","available":true}]"""
                repo.handle(PangguaiUiEvent.Refresh)
            } finally {
                release.complete(Unit)
            }
            pending.join()
        }
        assertEquals("01", devices.single().categoryCode)
        assertNull(assertIs<PangguaiUiState.Content>(repo.state.value).catalog)
    }

    @Test fun scanCategorySurvivesSparseDetailsLinkAndRefresh() = runBlocking {
        signIn()
        scan(shortQr, ScanResult.NO_MATCH)
        assertTrue(devices.single().isLocalOnly)
        detail = """{"goodsId":"2345","available":true}"""
        scan(shortQr, ScanResult.CODE_ONLY)
        assertEquals("01", devices.single().categoryCode)
        assertEquals("洗鞋机", devices.single().categoryLabel)
        latestUsed = """[{"goodsId":"2345","categoryCode":"00","categoryName":"波轮"}]"""
        repo.handle(PangguaiUiEvent.Refresh)
        assertEquals("00", devices.single().categoryCode)
        assertEquals("波轮", devices.single().categoryLabel)
        latestUsed = """[{"goodsId":"2345","available":true}]"""
        repo.handle(PangguaiUiEvent.Refresh)
        assertEquals("00", devices.single().categoryCode)
    }

    @Test fun businessCodesPreserveLiveEstimatesAndQueueAcrossRefresh() = runBlocking {
        val end = System.currentTimeMillis() + 12 * MINUTE_MS
        latestUsed = """[{"goodsId":"2345","deviceErrorCode":5066,"available":false,
            "deviceErrorMsg":"fixture-private","endUseTimeValue":$end}]"""
        signIn()
        assertTrue(devices.single().canFollow)
        repo.handle(PangguaiUiEvent.StartReminder("2345", true, 0))
        assertEquals(end, repo.reminderPlan.value.alerts.last().fireAtMillis)
        for ((field, expected) in listOf(
            """"remainingSeconds":420""" to 7, """"remainingMinutes":"5"""" to 5,
            """"endUseTimeValue":0,"endUseTime":${end / 1000}""" to 12, """"endUseTime":"$end"""" to 12,
        )) {
            latestUsed = """[{"goodsId":"2345","deviceErrorCode":"B42",$field}]"""
            repo.handle(PangguaiUiEvent.Refresh)
            assertTrue(devices.single().canFollow)
            assertEquals(expected, devices.single().remainingMinutes)
            assertEquals(2, repo.reminderPlan.value.alerts.size)
        }
        detail = """{"available":false,"remainTime":420,"deviceErrorCode":5066}"""
        val raw = api.deviceDetails("fixture-session", "2345")
        assertTrue(raw.isOccupied && raw.hasCountdown == true)
        assertFalse(raw.hasFault || raw.canFollow)
        assertNull(raw.remainingMinutes)
        detail = """{"available":true,"remainingSeconds":60,"deviceErrorCode":5066}"""
        val conflict = api.deviceDetails("fixture-session", "2345")
        assertFalse(conflict.hasFault || conflict.available || conflict.statusKnown || conflict.canFollow)
    }

    @Test fun busyNoticesInRowsAndErrorEnvelopesDoNotInventDeadlines() = runBlocking {
        for (message in listOf("洗涤中", "正在洗涤", "工作中", "正在工作", "忙碌", "脱水", "烘干中",
            "吹风中", "已启动", "进行中", "已被预约", "预约中", "您正在使用", "本人使用", "订单进行中")) {
            detail = """{"deviceErrorCode":409,"deviceErrorMsg":"该设备$message"}"""
            detailEnvelope = null
            val busy = api.deviceDetails("fixture-session", "2345")
            assertTrue(busy.isOccupied && !busy.hasFault && !busy.canFollow, message)
            detailEnvelope = """{"code":409,"message":"$message，请稍后再试"}"""
            val notice = api.deviceDetails("fixture-session", "2345")
            assertTrue(notice.isOccupied && !notice.hasFault && !notice.canFollow, message)
        }
        detailEnvelope = null
        for (message in listOf("未被占用", "空闲", "未启动", "未被预约", "非空闲", "未处于使用中", "无设备故障")) {
            detail = """{"deviceErrorMsg":"设备$message","available":true,"deviceErrorCode":409}"""
            val free = api.deviceDetails("fixture-session", "2345")
            assertFalse(free.isOccupied || free.hasFault, message)
        }
    }

    @Test fun hardwareAndServiceRestrictionsOverrideConflictingCountdowns() = runBlocking {
        for (code in listOf("E01", "f01", "E-03")) {
            detail = """{"deviceErrorCode":"$code","deviceErrorMsg":"正在洗涤","remainingMinutes":7}"""
            assertTrue(api.deviceDetails("fixture-session", "2345").hasFault)
        }
        for (message in listOf("故障", "异常", "离线", "断电", "损坏", "维修中", "无故障，但已离线")) {
            detail = """{"deviceErrorCode":409,"deviceErrorMsg":"正在洗涤，设备$message","remainTime":360}"""
            val fault = api.deviceDetails("fixture-session", "2345")
            assertTrue(fault.hasFault && !fault.isOccupied && fault.hasCountdown == null)
        }
        detailEnvelope = """{"code":5023,"msg":"休息中"}"""
        assertTrue(api.deviceDetails("fixture-session", "2345").isResting)
        detailEnvelope = """{"code":409,"msg":"设备忙碌","message":"设备断电"}"""
        assertTrue(api.deviceDetails("fixture-session", "2345").hasFault)
    }

    @Test fun onlyAllowlistedStatusMetadataReachesDiagnostics() = runBlocking {
        latestUsed = """[{"goodsId":"2345","goodsName":"fixture-name","location":"fixture-location",
            "deviceErrorCode":5066,"deviceErrorMsg":"洗涤中 fixture-private","remainingSeconds":420,
            "workStatus":10,"soldState":1,"phone":"fixture-phone","imei":"fixture-imei"}]"""
        signIn()
        detail = """{"deviceErrorCode":"invalid=fixture-private","soldState":"fixture-private","workStatus":123456789}"""
        scan(shortQr, ScanResult.MATCH)
        val messages = diagnostics.entries.value.map { assertEquals("Pangguai", it.tag); it.message }
        assertEquals(3, messages.size)
        assertEquals("endpoint=goods/latestUsed code=5066 signal=OCCUPIED message=occupied available=null " +
            "endUseTimeValue=false remainTime=false remainingSeconds=true remainingMinutes=false workStatus=10 soldState=1",
            messages.first())
        assertContains(messages[1], "endpoint=goods/scan/v2")
        assertContains(messages.last(), "endpoint=goods/normal/details code=none")
        val log = messages.joinToString()
        assertNoRawQr(log)
        for (secret in listOf("fixture", "2345", "123456789", "洗涤中", "420", "imei", "phone", "NQT")) {
            assertFalse(secret in log)
        }
    }

    @Test fun scanReportsFaultBeforeAvailabilityOrTimingAndRecoversOnRefresh() = runBlocking {
        signIn()
        detail = """{"name":"washer","available":true,"remainingMinutes":7,"deviceErrorCode":"E01","deviceErrorMsg":"fixture-private"}"""
        repo.handle(PangguaiUiEvent.BindDeviceByQr(goodsQr))
        val fault = devices.single()
        assertTrue(fault.hasFault)
        assertFalse(fault.available)
        assertFalse(fault.canFollow)
        assertNull(fault.remainingMinutes)
        assertContains(fault.statusText, "设备故障")
        val notice = assertIs<PangguaiUiState.Content>(repo.state.value).inlineNotice.orEmpty()
        assertContains(notice, "设备故障")
        assertFalse(notice.contains("fixture-private"))
        assertFalse(cache.read(StorageNamespace.PANGGUAI, "bound_devices").orEmpty().contains("fixture-private"))
        detail = """{"available":true,"deviceErrorCode":"0000","deviceErrorMsg":"无设备故障"}"""
        repo.handle(PangguaiUiEvent.Refresh)
        assertFalse(devices.single().hasFault)
        assertTrue(devices.single().available)
    }

    @Test fun restPeriodIsNeitherFaultNorVacancyAndRecoversWhenServiceReopens() = runBlocking {
        latestUsed = """[{"goodsId":"2345","workStatus":10,"endUseTimeValue":null}]"""
        detail = """{"soldState":1,"remainTime":0,"deviceErrorCode":5023,"deviceErrorMsg":"休息中，暂不能使用 fixture-private"}"""
        signIn()
        // Startup history is not a live reading. Opening the page must fetch details immediately, once.
        repo.pollIfDue()
        repo.pollIfDue()
        assertEquals(1, engine.requestHistory.count { it.url.encodedPath == "/goods/normal/details" })
        val resting = devices.single()
        assertTrue(resting.statusKnown)
        assertFalse(resting.hasFault || resting.available || resting.canFollow)
        assertNull(resting.remainingMinutes)
        assertContains(resting.statusText, "休息中")
        repo.handle(PangguaiUiEvent.BindDeviceByQr(goodsQr))
        val notice = assertIs<PangguaiUiState.Content>(repo.state.value).inlineNotice.orEmpty()
        assertContains(notice, "休息中")
        assertFalse(notice.contains("故障"))
        assertFalse(cache.read(StorageNamespace.PANGGUAI, "bound_devices").orEmpty().contains("fixture-private"))

        detail = """{"available":true,"remainTime":0,"deviceErrorCode":null,"deviceErrorMsg":null}"""
        repo.handle(PangguaiUiEvent.Refresh)
        assertTrue(devices.single().available)
        assertEquals("空闲", devices.single().statusText)
    }

    @Test fun serviceHoursDoNotCancelAnExistingCycleOrClaimItEnded() = runBlocking {
        signIn()
        detail = """{"available":false,"remainingSeconds":600}"""
        repo.handle(PangguaiUiEvent.BindDeviceByQr(goodsQr))
        repo.handle(PangguaiUiEvent.StartReminder("2345", true, 0))
        val scheduled = repo.reminderPlan.value.alerts
        assertEquals(2, scheduled.size)
        detail = """{"available":true,"deviceErrorCode":"5023","deviceErrorMsg":"设备休息中","remainTime":0}"""
        repo.handle(PangguaiUiEvent.Refresh)
        assertFalse(devices.single().available)
        assertEquals(scheduled, repo.reminderPlan.value.alerts)
        detail = """{"deviceErrorCode":"5023","deviceErrorMsg":"设备故障，休息中"}"""
        repo.handle(PangguaiUiEvent.Refresh)
        assertTrue(devices.single().hasFault)
        assertTrue(repo.reminderPlan.value.alerts.isEmpty())
    }

    @Test fun knownQrSeparatesFaultFromNormalOccupancyAndPreservesQueueReminder() = runBlocking {
        latestUsed = """[{"goodsId":"2345","nqt":"$uuid","available":false,"remainingMinutes":12,"deviceErrorMsg":"设备使用中"}]"""
        signIn()
        scanWithoutNetwork(shortQr)
        assertTrue(devices.single().canFollow)
        assertFalse(devices.single().hasFault)
        assertContains(assertIs<PangguaiUiState.Content>(repo.state.value).inlineNotice.orEmpty(), "排队提醒")
        repo.handle(PangguaiUiEvent.StartReminder("2345", false, 0))
        assertEquals(1, repo.reminderPlan.value.alerts.size)
        latestUsed = """[{"goodsId":"2345","nqt":"$uuid","deviceErrorMsg":"设备故障"}]"""
        repo.handle(PangguaiUiEvent.Refresh)
        scanWithoutNetwork(longQr)
        assertContains(assertIs<PangguaiUiState.Content>(repo.state.value).inlineNotice.orEmpty(), "设备故障")
        assertFalse(devices.single().canFollow)
        assertTrue(repo.reminderPlan.value.alerts.isEmpty())
        repo.handle(PangguaiUiEvent.StartReminder("2345", true, 12))
        repo.handle(PangguaiUiEvent.Refresh)
        assertEquals(2, repo.reminderPlan.value.alerts.size)
    }

    @Test fun occupiedWithoutEtaDoesNotImplyFailureOrInventAnAlarm() = runBlocking {
        signIn()
        detail = """{"deviceErrorMsg":"设备正在被他人使用，请稍后再试","deviceErrorCode":123,"remainTime":0}"""
        repo.handle(PangguaiUiEvent.BindDeviceByQr(goodsQr))
        val busy = devices.single()
        assertTrue(busy.statusKnown)
        assertFalse(busy.hasFault || busy.available || busy.canFollow)
        assertNull(busy.remainingMinutes)
        assertEquals("使用中 · 剩余时间未知", busy.statusText)
        val notice = assertIs<PangguaiUiState.Content>(repo.state.value).inlineNotice.orEmpty()
        assertContains(notice, "使用中")
        assertFalse(notice.contains("故障"))
        repo.handle(PangguaiUiEvent.StartReminder("2345", false, 0))
        assertTrue(repo.reminderPlan.value.alerts.isEmpty())

        detailEnvelope = """{"code":123,"msg":"设备使用中，fixture-private"}"""
        repo.handle(PangguaiUiEvent.BindDeviceByQr(goodsQr))
        assertEquals(busy.statusText, devices.single().statusText)
        assertFalse(repo.state.value.toString().contains("fixture-private"))
        repo.handle(PangguaiUiEvent.StartReminder("2345", false, 10))
        assertTrue(assertNotNull(devices.single().reminder).manual)
        assertEquals(1, repo.reminderPlan.value.alerts.size)
    }

    @Test fun historyCanConfirmOccupancyWhileOnlyDetailsSupplyTheEstimate() = runBlocking {
        latestUsed = """[{"goodsId":"2345","deviceErrorMsg":"设备已被占用"}]"""
        detail = """{"remainTime":0}"""
        signIn()
        repo.pollIfDue()
        assertEquals("使用中 · 剩余时间未知", devices.single().statusText)
        detail = """{"available":false,"remainTime":0}"""
        repo.handle(PangguaiUiEvent.Refresh)
        assertEquals("使用中 · 剩余时间未知", devices.single().statusText)
        detail = """{"remainingSeconds":420}"""
        repo.handle(PangguaiUiEvent.Refresh)
        assertTrue(devices.single().canFollow)
        assertEquals(7, devices.single().remainingMinutes)

        latestUsed = """[{"goodsId":"2345","available":true,"deviceErrorMsg":"设备未被占用"}]"""
        repo.handle(PangguaiUiEvent.Refresh)
        assertTrue(devices.single().available)
    }

    @Test fun contradictoryBusyAndFreeSignalsCannotTriggerFollowOrRelease() = runBlocking {
        signIn()
        detail = """{"available":true,"deviceErrorMsg":"使用中","remainTime":0}"""
        repo.handle(PangguaiUiEvent.BindDeviceByQr(goodsQr))
        val unknown = devices.single()
        assertFalse(unknown.statusKnown || unknown.available || unknown.canFollow || unknown.hasFault)
        assertFalse(unknown.statusText.contains("空闲"))
    }

    @Test fun nonIdleScanWarnsAboutPossibleFaultAndRejectsVendorTextLeakage() = runBlocking<Unit> {
        signIn()
        detail = """{"available":false,"deviceErrorCode":null,"deviceErrorMsg":null}"""
        repo.handle(PangguaiUiEvent.BindDeviceByQr(goodsQr))
        assertFalse(devices.single().hasFault)
        assertContains(assertIs<PangguaiUiState.Content>(repo.state.value).inlineNotice.orEmpty(), "可能是设备故障")
        detailEnvelope = """{"code":123,"msg":"设备故障 fixture-private"}"""
        repo.handle(PangguaiUiEvent.BindDeviceByQr(goodsQr))
        assertTrue(devices.single().hasFault)
        assertFalse(repo.state.value.toString().contains("fixture-private"))
        assertIs<PangguaiAuthState.SignedIn>(repo.authState.value)
    }

    private fun assertNoRawQr(text: String) {
        assertFalse(text.contains(uuid, ignoreCase = true))
        assertFalse(text.contains("h5.qiekj.com", ignoreCase = true))
    }

    private suspend fun scan(qr: String, lookup: ScanResult?) {
        val before = engine.requestHistory.size
        scanResult = lookup
        try {
            repo.handle(PangguaiUiEvent.BindDeviceByQr(qr))
        } finally {
            scanResult = null
        }
        val paths = engine.requestHistory.drop(before).map { it.url.encodedPath }
        when (lookup) {
            null -> assertEquals(emptyList(), paths)
            ScanResult.MATCH, ScanResult.ID_ONLY, ScanResult.CODE_ONLY ->
                assertEquals(listOf(scanPath, "/goods/normal/details"), paths)
            else -> assertEquals(listOf(scanPath), paths)
        }
        assertNoRawQr(repo.state.value.toString())
        assertNoRawQr((repo.state.value as? PangguaiUiState.Content)?.handoff?.deviceName.orEmpty())
        // Include any separate scan-to-device mapping, not just the visible snapshot.
        driver.executeQuery(null, "SELECT cache_key, payload FROM module_cache_entry", { rows ->
            while (rows.next().value) {
                assertNoRawQr("${rows.getString(0)} ${rows.getString(1)}")
            }
            QueryResult.Value(Unit)
        }, 0)
    }

    private suspend fun scanWithoutNetwork(qr: String) = scan(qr, lookup = null)

    private suspend fun scanForHandoff(qr: String, lookup: ScanResult = ScanResult.NO_MATCH): PangguaiHandoff {
        scan(qr, lookup)
        return assertNotNull(assertIs<PangguaiUiState.Content>(repo.state.value).handoff)
    }

    @Test fun stickerBindsOnlineWithoutHistoryAndRescansWithoutNetwork() = runBlocking {
        signIn()
        assertTrue(devices.isEmpty())
        detail = """{"goodsId":"2345","goodsName":"washer","available":true}"""
        val handoff = scanForHandoff(shortQr, ScanResult.MATCH)
        val bound = devices.single()
        assertEquals("2345", bound.deviceId)
        assertEquals("washer", bound.name)
        assertTrue(bound.isSaved && !bound.isLocalOnly)
        assertTrue(bound.available)
        assertTrue(repo.reminderPlan.value.alerts.isEmpty())
        val launch = Url(assertNotNull(handoff.takeLaunchUri()))
        assertEquals("alipays", launch.protocol.name)
        assertEquals(shortQr, launch.parameters["url"])

        scanWithoutNetwork(longQr)
        assertEquals(bound.deviceId, devices.single().deviceId)
        val next = assertNotNull(assertIs<PangguaiUiState.Content>(repo.state.value).handoff)
        assertEquals(longQr, Url(assertNotNull(next.takeLaunchUri())).parameters["url"])
    }

    @Test fun idOnlyScanJoinsDetailAndCategoryAndDoesNotNeedHistoryAfterRestart() = runBlocking {
        signIn()
        detail = """{"goodsId":"2345","goodsName":"北区洗衣房","remainTime":0}"""
        scan(shortQr, ScanResult.ID_ONLY)
        assertEquals("北区洗衣房", devices.single().name)
        assertEquals("洗衣机", devices.single().categoryLabel)
        assertFalse(devices.single().available)
        assertFalse(devices.single().canFollow)
        repo = PangguaiRepository(api, secure, cache)
        repo.handle(PangguaiUiEvent.Refresh)
        scanWithoutNetwork(shortQr)
        val restored = devices.single()
        assertTrue(restored.isSaved && !restored.isLocalOnly)
        assertEquals("北区洗衣房", restored.name)
        assertEquals("洗衣机", restored.categoryLabel)
    }

    @Test fun invalidMappingOrFailedDetailsKeepRetryableLocalCard() = runBlocking {
        signIn()
        scan(shortQr, ScanResult.INVALID_ID)
        assertTrue(devices.single().isLocalOnly)
        scan(shortQr, ScanResult.MISMATCH)
        assertTrue(devices.single().isLocalOnly)
        detailStatus = HttpStatusCode.ServiceUnavailable
        scan(shortQr, ScanResult.ID_ONLY)
        assertTrue(devices.single().isLocalOnly)
        detailStatus = HttpStatusCode.OK
        detail = """{"goodsId":"7777","available":true}"""
        scan(shortQr, ScanResult.ID_ONLY)
        assertTrue(devices.single().isLocalOnly)
        detail = """{"goodsId":"2345","goodsName":"washer"}"""
        scan(shortQr, ScanResult.ID_ONLY)
        assertEquals("2345", devices.single().deviceId)
    }

    @Test fun rescanMergesLocalCardIntoOnlineDeviceWithoutChangingManualAlerts() = runBlocking {
        signIn()
        scanForHandoff(shortQr)
        val local = devices.single()
        assertTrue(local.isSaved && local.isLocalOnly)
        repo.handle(PangguaiUiEvent.StartReminder(local.deviceId, true, 25))
        val deadlines = repo.reminderPlan.value.alerts.map { it.fireAtMillis }
        assertEquals(2, deadlines.size)

        detail = """{"goodsId":"2345","available":false,"remainingMinutes":8}"""
        scanForHandoff(longQr, ScanResult.MATCH)
        val merged = devices.single()
        assertEquals("2345", merged.deviceId)
        assertTrue(merged.isSaved && !merged.isLocalOnly)
        val reminder = assertNotNull(merged.reminder)
        assertTrue(reminder.manual && reminder.isPickup)
        assertEquals(deadlines, repo.reminderPlan.value.alerts.map { it.fireAtMillis })
        repo.handle(PangguaiUiEvent.CancelReminder(merged.deviceId))
        assertTrue(repo.reminderPlan.value.alerts.isEmpty())
    }

    @Test fun rejectedLookupIgnoresDeviceDataAndKeepsOnlyALocalCard() = runBlocking {
        signIn()
        scanForHandoff(longQr, ScanResult.REJECTED)
        assertIs<PangguaiAuthState.SignedIn>(repo.authState.value)
        val local = devices.single()
        assertTrue(local.isSaved && local.isLocalOnly)
        assertNotEquals("2345", local.deviceId)
        assertFalse(local.statusKnown || local.available || local.canFollow)
        assertNull(local.remainingMinutes)
        assertTrue(repo.reminderPlan.value.alerts.isEmpty())
    }

    @Test fun rescanRevokesOldHandoffAndIgnoresItsLateResultEvenForTheSameDevice() = runBlocking {
        signIn()
        val old = scanForHandoff(shortQr)
        val current = scanForHandoff(longQr)
        assertNotSame(old, current)
        assertNull(old.takeLaunchUri())

        repo.handle(PangguaiUiEvent.HandoffResult(old, opened = false))
        assertSame(current, assertIs<PangguaiUiState.Content>(repo.state.value).handoff)
        assertNotNull(current.takeLaunchUri())

        repo = PangguaiRepository(api, secure, cache)
        repo.handle(PangguaiUiEvent.Refresh)
        assertTrue(devices.single().isLocalOnly)
        assertNull(assertIs<PangguaiUiState.Content>(repo.state.value).handoff)
    }

    @Test fun failedHandoffExplainsHowToOpenAlipayWithoutForcingAPoll() = runBlocking {
        signIn()
        val handoff = scanForHandoff(shortQr)
        val before = engine.requestHistory.size
        assertNotNull(handoff.takeLaunchUri())
        repo.handle(PangguaiUiEvent.HandoffResult(handoff, opened = false))
        val page = assertIs<PangguaiUiState.Content>(repo.state.value)
        assertNull(page.handoff)
        assertContains(page.inlineNotice.orEmpty(), "未能打开支付宝")
        assertContains(page.inlineNotice.orEmpty(), "安装支付宝")
        assertContains(page.inlineNotice.orEmpty(), "扫一扫")
        repo.pollIfDue()
        assertEquals(before, engine.requestHistory.size)
    }

    @Test fun acceptedHandoffOnlyReadsHistoryOnNextForegroundPollAndNeverStartsAReminder() = runBlocking {
        signIn()
        val handoff = scanForHandoff(longQr)
        val scanned = assertIs<PangguaiUiState.Content>(repo.state.value)
        val before = engine.requestHistory.size
        assertNotNull(handoff.takeLaunchUri())
        repo.handle(PangguaiUiEvent.HandoffResult(handoff, opened = true))
        val accepted = assertIs<PangguaiUiState.Content>(repo.state.value)
        assertNull(accepted.handoff)
        val notice = accepted.inlineNotice.orEmpty()
        assertContains(notice, "已尝试打开支付宝")
        assertFalse(notice.contains("支付成功") || notice.contains("付款成功"))
        assertEquals(scanned.balanceText, accepted.balanceText)
        assertEquals(scanned.devices, accepted.devices)
        assertTrue(repo.reminderPlan.value.alerts.isEmpty())
        assertEquals(before, engine.requestHistory.size)

        latestUsed = """[{"goodsId":"2345","nqt":"$uuid","available":false,"remainingMinutes":15}]"""
        repo.pollIfDue()
        assertEquals("2345", devices.single().deviceId)
        assertTrue(devices.single().canFollow)
        assertNull(devices.single().reminder)
        assertTrue(repo.reminderPlan.value.alerts.isEmpty())
        repo.pollIfDue()
        assertEquals(listOf("/goods/latestUsed"), engine.requestHistory.drop(before).map { it.url.encodedPath })
    }

    @Test fun signOutRevokesAnUnusedHandoffAndIgnoresLateResults() = runBlocking {
        signIn()
        val handoff = scanForHandoff(shortQr)
        repo.handle(PangguaiUiEvent.SignOut)
        assertNull(handoff.takeLaunchUri())
        repo.handle(PangguaiUiEvent.HandoffResult(handoff, opened = true))
        assertEquals(PangguaiAuthState.SignedOut, repo.authState.value)
        assertEquals(PangguaiUiState.Empty, repo.state.value)
    }

    @Test fun bothSkipFormsShareOneLocalIdentityAndPersistRename() = runBlocking {
        signIn()
        scanForHandoff(shortQr)
        val local = devices.single()
        assertTrue(local.isSaved && local.isLocalOnly)
        assertTrue(local.deviceId.isNotBlank())
        assertFalse(local.deviceId.contains(uuid, ignoreCase = true))

        scanForHandoff(longQr)
        assertEquals(local.deviceId, devices.single().deviceId)
        repo.handle(PangguaiUiEvent.RenameDevice(local.deviceId, "North washer"))
        repo = PangguaiRepository(api, secure, cache)
        repo.handle(PangguaiUiEvent.Refresh)
        val restored = devices.single()
        assertTrue(restored.isSaved && restored.isLocalOnly)
        assertEquals(local.deviceId, restored.deviceId)
        assertEquals("North washer", restored.name)
    }

    @Test fun manualLinkMergesOnlyTheSelectedRecentDeviceAndSurvivesRescan() = runBlocking {
        latestUsed = """[{"goodsId":"1234"},{"goodsId":"2345"}]"""
        signIn()
        val target = devices.single { it.deviceId == "2345" }
        scanForHandoff(longQr)
        val local = devices.single { it.isSaved }
        assertTrue(local.isLocalOnly)
        repo.handle(PangguaiUiEvent.LinkDevice(local.deviceId, target.deviceId))

        fun assertMerged() {
            assertEquals(listOf("1234", "2345"), devices.map { it.deviceId }.sorted())
            val linked = devices.single { it.isSaved }
            assertEquals(target.deviceId, linked.deviceId)
            assertFalse(linked.isLocalOnly)
        }
        assertMerged()
        repo = PangguaiRepository(api, secure, cache)
        repo.handle(PangguaiUiEvent.Refresh)
        scanWithoutNetwork(shortQr)
        assertMerged()
    }

    @Test fun invalidStickerAndLookalikeHostsCannotBindOrSendRequests() = runBlocking {
        signIn()
        for (qr in listOf(
            shortQr.replace("qiekj.com", "qiekj.com.invalid"),
            goodsQr.replace("qiekj.com", "qiekj.com.invalid"),
            shortQr.replace(uuid, "not-a-uuid"),
            "$shortQr&NQT=$uuid",
            "$shortQr&goodsId=2345",
        )) {
            scanWithoutNetwork(qr)
            assertTrue(devices.isEmpty())
            assertNull(assertIs<PangguaiUiState.Content>(repo.state.value).handoff)
        }
    }

    @Test fun savedGoodsMissingFromLatestUsedRefreshesDetailsAndDisablesFollowOnFailure() = runBlocking {
        signIn()
        repo.handle(PangguaiUiEvent.BindDeviceByQr(goodsQr))
        assertEquals("2345", devices.single().deviceId)

        suspend fun refreshDevice(): LaundryDeviceSummary {
            val before = engine.requestHistory.size
            repo.handle(PangguaiUiEvent.Refresh)
            assertTrue(engine.requestHistory.drop(before).any { it.url.encodedPath == "/goods/normal/details" })
            val device = devices.single()
            assertEquals("2345", device.deviceId)
            assertTrue(device.isSaved && !device.isLocalOnly)
            return device
        }

        detail = """{"goodsId":"2345","available":true}"""
        val free = refreshDevice()
        assertTrue(free.statusKnown && !free.isStale && free.available)
        assertFalse(free.canFollow)

        detail = """{"goodsId":"2345","available":false,"remainingMinutes":17}"""
        val busy = refreshDevice()
        assertTrue(busy.statusKnown && !busy.isStale && !busy.available)
        assertEquals(17, busy.remainingMinutes)
        assertTrue(busy.canFollow)

        detailStatus = HttpStatusCode.ServiceUnavailable
        val failed = refreshDevice()
        assertTrue(!failed.statusKnown || failed.isStale)
        assertFalse(failed.canFollow)
        assertNotNull(secure.read(StorageNamespace.PANGGUAI, "account"))
        assertEquals(PangguaiAuthState.SignedIn, repo.authState.value)
    }

    @Test fun expiredDetailRefreshInvalidatesOnlyPangguaiSession() = runBlocking {
        secure.write(StorageNamespace.QUZHI, "account", "other-fixture")
        signIn()
        repo.handle(PangguaiUiEvent.BindDeviceByQr(goodsQr))
        detailStatus = HttpStatusCode.Unauthorized
        repo.handle(PangguaiUiEvent.Refresh)
        assertIs<DomainError.AuthExpired>(assertIs<PangguaiAuthState.Error>(repo.authState.value).error)
        assertNull(secure.read(StorageNamespace.PANGGUAI, "account"))
        assertEquals("other-fixture", secure.read(StorageNamespace.QUZHI, "account"))
    }

    @Test fun reminderPlanSurvivesRestartAndClearsOnCancelRemoveAndLogout() = runBlocking {
        signIn()
        scanForHandoff(shortQr)
        val id = devices.single().deviceId
        val pickup = PangguaiUiEvent.StartReminder(id, true, 25)
        repo.handle(pickup)
        val original = repo.reminderPlan.value
        assertTrue(original.ready)
        assertEquals(2, original.alerts.size)
        assertEquals(3 * MINUTE_MS, original.alerts.last().fireAtMillis - original.alerts.first().fireAtMillis)
        assertTrue(assertNotNull(devices.single().reminder).manual)
        repo = PangguaiRepository(api, secure, cache)
        assertFalse(repo.reminderPlan.value.ready)
        repo.handle(PangguaiUiEvent.Refresh)
        assertEquals(original, repo.reminderPlan.value)
        repo.handle(PangguaiUiEvent.StartReminder(id, false, 10))
        assertEquals(1, repo.reminderPlan.value.alerts.size)
        assertFalse(assertNotNull(devices.single().reminder).isPickup)
        repo.handle(PangguaiUiEvent.CancelReminder(id))
        assertEquals(LaundryReminderPlan(true, emptyList()), repo.reminderPlan.value)
        assertNull(devices.single().reminder)
        repo.handle(pickup)
        repo.handle(PangguaiUiEvent.RemoveSavedDevice(id))
        assertTrue(repo.reminderPlan.value.alerts.isEmpty())
        assertTrue(devices.isEmpty())
        scanForHandoff(shortQr)
        repo.handle(pickup)
        repo.handle(PangguaiUiEvent.SignOut)
        assertEquals(LaundryReminderPlan(true, emptyList()), repo.reminderPlan.value)
        assertNull(cache.read(StorageNamespace.PANGGUAI, "reminders"))
    }

    @Test fun matchReportedCodeToDeviceAndRescheduleWhenOnlineEstimateChanges() = runBlocking {
        latestUsed = """[{"goodsId":"2345","goodsName":"洗衣机","nqt":"$uuid","available":false,"remainingMinutes":15}]"""
        signIn()
        scanWithoutNetwork(shortQr)
        val matched = devices.single()
        assertFalse(matched.isLocalOnly)
        assertTrue(matched.canFollow)
        repo.handle(PangguaiUiEvent.StartReminder(matched.deviceId, true, 0))
        val first = repo.reminderPlan.value.alerts
        assertEquals(2, first.size)
        latestUsed = """[{"goodsId":"2345","available":false,"remainingMinutes":8}]"""
        repo.handle(PangguaiUiEvent.Refresh)
        val updated = repo.reminderPlan.value.alerts
        assertEquals(first.map { it.key }, updated.map { it.key })
        assertTrue(updated.last().fireAtMillis < first.last().fireAtMillis)
        assertFalse(assertNotNull(devices.single().reminder).manual)
        latestUsed = "[]"
        detailStatus = HttpStatusCode.Unauthorized
        repo.handle(PangguaiUiEvent.Refresh)
        assertEquals(LaundryReminderPlan(true, emptyList()), repo.reminderPlan.value)
    }

    @Test fun onlineMatchAfterLocalScanTransfersTheManualDeadlineButDoesNotGuessFromNames() = runBlocking {
        signIn()
        scanForHandoff(shortQr)
        val id = devices.single().deviceId
        repo.handle(PangguaiUiEvent.RenameDevice(id, "washer"))
        repo.handle(PangguaiUiEvent.StartReminder(id, true, 25))
        val times = repo.reminderPlan.value.alerts.map { it.fireAtMillis }
        latestUsed = """[{"goodsId":"2345","goodsName":"washer","available":true}]"""
        repo.handle(PangguaiUiEvent.Refresh)
        assertEquals(2, devices.size)
        assertTrue(devices.first().isLocalOnly)
        latestUsed = """[{"goodsId":"2345","goodsName":"washer","qrCode":"$longQr","available":false,"remainingMinutes":8}]"""
        repo.handle(PangguaiUiEvent.Refresh)
        assertEquals("2345", devices.single().deviceId)
        assertTrue(assertNotNull(devices.single().reminder).manual)
        assertEquals(times, repo.reminderPlan.value.alerts.map { it.fireAtMillis })
        scanWithoutNetwork(shortQr)
        assertEquals(1, devices.size)
    }

    @Test fun absentEndAndZeroCounterDoNotImplyVacancyButRealEndCanBeFollowed() = runBlocking {
        latestUsed = """[{"goodsId":"2345","goodsName":"washer","workStatus":10,"endUseTimeValue":null}]"""
        detail = """{"name":"washer","soldState":1,"remainTime":0}"""
        signIn()
        repo.handle(PangguaiUiEvent.Refresh)
        val unknown = devices.single()
        assertFalse(unknown.statusKnown)
        assertFalse(unknown.available)
        assertFalse(unknown.canFollow)
        assertContains(unknown.statusText, "当前未运行")
        repo.handle(PangguaiUiEvent.StartReminder("2345", true, 0))
        assertTrue(repo.reminderPlan.value.alerts.isEmpty())
        val end = System.currentTimeMillis() + 12 * MINUTE_MS
        latestUsed = """[{"goodsId":"2345","goodsName":"washer","endUseTimeValue":$end}]"""
        repo.handle(PangguaiUiEvent.Refresh)
        assertTrue(devices.single().canFollow)
        repo.handle(PangguaiUiEvent.StartReminder("2345", true, 0))
        assertEquals(listOf(end - 3 * MINUTE_MS, end), repo.reminderPlan.value.alerts.map { it.fireAtMillis })
    }
}
