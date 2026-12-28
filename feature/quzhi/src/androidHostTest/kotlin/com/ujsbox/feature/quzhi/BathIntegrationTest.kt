package com.ujsbox.feature.quzhi

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.core.common.*
import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import com.ujsbox.core.storage.db.UjsBoxCache
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.cookies.ConstantCookiesStorage
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlin.test.*
import kotlin.time.Clock
import kotlin.time.Instant

private const val phone = "10000000000"
private const val other = "10000000001"
private const val primary = "02468001"

private class BathFixture : AutoCloseable {
    val secure = InMemorySecureStorage()
    val cache = NamespacedCacheStore(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjsBoxCache.Schema.create(it) })
    var random = primary
    var enabled = true
    var logins = 0
    var reads = 0
    var offline = false
    var timeout = false
    var waitForCandidate: (suspend () -> Unit)? = null
    var failSet = false
    var directBalance = false
    var failCode: String? = null
    var unauthorized = false
    var late: (suspend () -> Unit)? = null
    var campusCode = "24681002"
    var campusEnabled = true
    var times = 2
    var quotaError = false
    var generated = 0
    var confirmed = 0
    var reset = 1
    var now = 1_780_000_000_000L
    val clock = object : Clock { override fun now() = Instant.fromEpochMilliseconds(this@BathFixture.now) }

    private val logistics = IsolatedHttpClient(NetworkNamespace.QUZHI_LOGISTICS, HttpClient(MockEngine { req ->
        assertEquals("qzhqapi.china-qzxy.cn", req.url.host)
        val fields = if (req.method == HttpMethod.Get) req.url.parameters else parseQueryString(req.body.toByteArray().decodeToString())
        val path = req.url.encodedPath.removePrefix("/combination/")
        if (path != "user/verifyCode") {
            assertEquals("WeChat", fields["phoneSystem"])
            assertEquals("5.0.0", fields["version"])
        }
        if (offline) return@MockEngine respond("unavailable", HttpStatusCode.InternalServerError)
        if (timeout) throw HttpRequestTimeoutException(req)
        val data = when (path) {
            "user/verifyCode" -> {
                assertEquals(QzxyPasswordHasher.smsSecret(phone), fields["secret"])
                assertEquals("3", fields["typeId"])
                "null"
            }
            "user/login", "sms/login" -> {
                assertEquals(HttpMethod.Post, req.method)
                if (path == "user/login") {
                    assertEquals(QzxyPasswordHasher.hash("fixture"), fields["password"])
                    assertEquals("0", fields["typeId"])
                } else assertEquals("123456", fields["msg"])
                val user = fields["telPhone"] ?: fields["phone"]
                """{"loginCode":"fixture-${++logins}","telPhone":"$user","projectId":43}"""
            }
            "user/group/project/list" -> {
                assertEquals("43", fields["projectId"])
                """[{"projectId":43,"projectName":"江苏大学洗浴一区"},{"projectId":44,"projectName":"江苏大学洗浴二区"},
                    {"projectId":44,"projectName":"重复"},{"projectId":-1,"projectName":"无效"},{}]"""
            }
            "user/useCode" -> {
                reads++
                assertNotNull(fields["loginCode"])
                val delayed = late
                if (delayed != null) {
                    late = null
                    delayed()
                    return@MockEngine respond("""{"errorCode":8}""")
                }
                if (unauthorized) return@MockEngine respond("expired", HttpStatusCode.Unauthorized)
                failCode?.let { return@MockEngine respond(it) }
                """{"randomCode":"$random","useCodeStatus":${if (enabled) 1 else 0}}"""
            }
            "user/useCode/set" -> {
                assertEquals(HttpMethod.Post, req.method)
                assertEquals("13579", fields["securityCode"])
                if (failSet) throw HttpRequestTimeoutException(req)
                "null"
            }
            "user/useCode/status/update" -> {
                enabled = fields["useCodeStatus"] == "1"
                "null"
            }
            "wallet/billList" -> {
                assertEquals("2015-09-01 21:30:28", fields["beginDate"])
                assertEquals(bathDate(now), fields["endDate"])
                assertEquals("0", fields["isOpUser"])
                assertEquals("0", fields["typeId"])
                when (fields["curNum"]) {
                    "1" -> """{"list":[{"xfMoney":"1.22","afterMoney":"9.81"}],"pages":2}"""
                    "2" -> """{"list":[{"dealMoney":"3","afterMoney":"15.23"}],"pages":2}"""
                    else -> error("Invalid page")
                }
            }
            else -> error("Unexpected logistics path")
        }
        if (directBalance && path == "wallet/billList") respond("""{"errorCode":0,"balance":"22.09","data":$data}""")
        else respond("""{"errorCode":0,"data":$data}""")
    }), ConstantCookiesStorage())

    private val campus = IsolatedHttpClient(NetworkNamespace.QUZHI, HttpClient(MockEngine { req ->
        assertEquals("v3-api.china-qzxy.cn", req.url.host)
        val fields = if (req.method == HttpMethod.Get) req.url.parameters else parseQueryString(req.body.toByteArray().decodeToString())
        assertEquals("campus-fixture", fields["loginCode"])
        val data = when (req.url.encodedPath) {
            "/account/useCode/new" -> """{"useCode":"$campusCode","useCodeStatus":${if (campusEnabled) 1 else 0},
                "resetAvailability":$reset,"remainTimes":$times,"useCodeRandom":1,"resetAvailabilityWarMark":"换码提示"}"""
            "/account/wallet" -> """{"accountRealMoney":"8.99"}"""
            "/order/query/account/bill/list" -> {
                assertEquals(waterMonth(now), fields["month"])
                assertEquals("2", fields["billRequestType"])
                """[{"consumeBillDTO":{"description":"吹风机","consumeMoney":"0.35"}},
                    {"consumeBillDTO":{"description":"开水机"}},{"consumeBillDTO":{"description":"热水器"}}]"""
            }
            "/account/useCode/new/generate" -> {
                generated++
                waitForCandidate?.invoke()
                assertEquals(HttpMethod.Post, req.method)
                if (quotaError) return@MockEngine respond("""{"errorCode":79}""")
                """{"remainTimes":${--times},"useCode":"13579111"}"""
            }
            "/account/useCode/new/set" -> {
                confirmed++
                assertEquals("13579111", fields["useCode"])
                campusCode = checkNotNull(fields["useCode"])
                "null"
            }
            "/account/useCode/new/status/update" -> {
                campusEnabled = fields["useCodeStatus"] == "1"
                "null"
            }
            else -> error("Unexpected campus path")
        }
        respond("""{"errorCode":0,"data":$data}""")
    }), ConstantCookiesStorage())

    private val api = QzxyCloudClient(campus)
    val accounts = QuzhiAccountRepository(api, secure, cache)
    fun create() = BathRepository(logistics, secure, cache, api, accounts).also {
        it.clock = clock
        it.dryer.clock = clock
    }
    val repo = create()
    val bath get() = repo.logistics.value
    val dryer get() = repo.dryer.state.value
    suspend fun campusLogin() = secure.write(quzhi, "account", Json.encodeToString(LoginSession(other, "campus-fixture", "u", "a", "p")))
    suspend fun login(user: String = phone) = repo.handle(BathUiEvent.LoginWithPassword(user, "fixture"))
    override fun close() {
        logistics.close()
        campus.close()
        cache.close()
    }
}

class BathIntegrationTest {
    private fun fixture(test: suspend BathFixture.() -> Unit) = runBlocking {
        BathFixture().use { withTimeout(10000) { it.test() } }
    }

    @Test fun smsProjectsLocalPrefixPaginationAndSwitch() = fixture {
        repo.handle(BathUiEvent.RequestSmsCode(phone))
        assertTrue(bath.smsSent)
        repo.handle(BathUiEvent.LoginWithSms(phone, "123456"))
        assertEquals(listOf("一区", "二区"), bath.projects.map { it.label })
        assertEquals(primary, bath.code.fullCode)
        assertEquals("02468", secure.read(logisticsNamespace, BathCodePolicy.prefixKey(phone, "43")))
        assertFalse(cache.read(logisticsNamespace, "status.43")!!.contains(primary))
        assertEquals(981L, bath.ledger.balanceFen)
        repo.handle(BathUiEvent.LoadMoreBills)
        assertFalse(bath.ledger.hasMore)
        assertEquals(2, bath.ledger.page)
        assertEquals(981L, bath.ledger.balanceFen)
        assertEquals(listOf(-122L, -300L), bath.ledger.bills.map { it.amountFen })
        random = "007"
        repo.handle(BathUiEvent.SelectProject("44"))
        assertEquals(BathCodeStatus.NEEDS_PREFIX, bath.code.status)
        val count = reads
        repo.handle(BathUiEvent.SaveLocalPrefix("86420"))
        assertEquals(count, reads)
        assertEquals("86420007", bath.code.fullCode)
        repo.handle(BathUiEvent.SelectProject("43"))
        assertEquals("02468007", bath.code.fullCode)
        directBalance = true
        repo.handle(BathUiEvent.Refresh)
        assertEquals(2209L, bath.ledger.balanceFen)
        assertEquals(BathBalanceSource.WALLET, bath.ledger.balanceSource)
        repo.handle(BathUiEvent.SetBathEnabled(false))
        assertNull(bath.code.fullCode)
        assertEquals(BathCodeStatus.DISABLED, bath.code.status)
        repo.handle(BathUiEvent.SetBathEnabled(true))
        assertEquals("02468007", bath.code.fullCode)
        random = ""
        repo.handle(BathUiEvent.Refresh)
        assertEquals(BathCodeStatus.UNSET, bath.code.status)
        assertNull(bath.code.fullCode)
        random = "007"
        login(other)
        assertNull(bath.code.fullCode)
    }

    @Test fun timeoutClearsOldPrefixAndRequiresReadBack() = fixture {
        login()
        failSet = true
        random = "077"
        repo.handle(BathUiEvent.SetPrefix("13579"))
        assertEquals(2, reads)
        assertEquals(DomainError.Timeout, bath.error)
        assertNull(bath.code.fullCode)
        assertNull(secure.read(logisticsNamespace, BathCodePolicy.prefixKey(phone, "43")))
        failSet = false
        repo.handle(BathUiEvent.SetPrefix("13579"))
        assertEquals("13579077", bath.code.fullCode)
        assertEquals(3, reads)
        random = primary
        repo.handle(BathUiEvent.SetPrefix("13579"))
        assertEquals(BathCodeStatus.INVALID, bath.code.status)
        assertNull(bath.code.fullCode)
    }

    @Test fun serverErrorRestoresOnlyLastKnownMetadataAcrossRestart() = fixture {
        login()
        repo.updateAlerts(BathAlerts(false, 1500L))
        val synced = now
        now += 2000
        offline = true
        val restarted = create()
        restarted.handle(BathUiEvent.LoadInitial)
        val cached = restarted.logistics.value
        assertEquals(BathAccountStatus.SIGNED_IN, cached.account)
        assertIs<DomainError.HttpFailure>(cached.error)
        assertTrue(cached.code.isFromCache && cached.ledger.isFromCache)
        assertEquals(synced, cached.code.lastSyncedEpochMillis)
        assertEquals(synced, cached.ledger.lastSyncedEpochMillis)
        assertEquals(981L, cached.ledger.balanceFen)
        assertEquals(BathCodeStatus.CACHED_ENABLED, cached.code.status)
        assertNull(cached.code.fullCode)
        assertEquals(BathAlerts(false, 1500L), restarted.alerts.value)
        assertNotNull(secure.read(logisticsNamespace, "account"))
        offline = false
        timeout = true
        restarted.handle(BathUiEvent.Refresh)
        assertIs<DomainError.Timeout>(restarted.logistics.value.error)
        assertEquals(synced, restarted.logistics.value.ledger.lastSyncedEpochMillis)
        assertTrue(restarted.logistics.value.code.isFromCache)
        assertEquals(BathAccountStatus.SIGNED_IN, restarted.logistics.value.account)
    }

    @Test fun expiryPurgesOnlyLogisticsAndNeverExposesCode() = fixture {
        campusLogin()
        for (response in listOf(null, """{"errorCode":8}""", """{"errorCode":"401"}""",
            """{"errorCode":97,"errorMsg":"被挤下线"}""", """{"errorCode":-1,"message":"TOKEN已失效"}""")) {
            login()
            assertNotNull(bath.code.fullCode)
            unauthorized = response == null
            failCode = response
            repo.handle(BathUiEvent.Refresh)
            assertEquals(BathAccountStatus.EXPIRED, bath.account)
            assertIs<DomainError.AuthExpired>(bath.error)
            assertNull(bath.code.fullCode)
            assertNull(cache.read(logisticsNamespace, "status.43"))
            assertNull(secure.read(logisticsNamespace, "account"))
            assertNotNull(accounts.session())
            unauthorized = false
            failCode = null
        }
    }

    @Test fun staleExpiryCannotEvictNewLogin() = fixture {
        login()
        val began = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        late = { began.complete(Unit); release.await() }
        coroutineScope {
            val old = launch { repo.handle(BathUiEvent.Refresh) }
            began.await()
            login(other)
            release.complete(Unit)
            old.join()
        }
        assertEquals(BathAccountStatus.SIGNED_IN, bath.account)
        assertEquals(primary, bath.code.fullCode)
        assertTrue(secure.read(logisticsNamespace, "account")!!.contains("fixture-2"))
    }

    @Test fun logoutIsBidirectionallyIsolated() = fixture {
        campusLogin()
        val session = WaterSessionSnapshot("fixture", "device", WaterChannel.CLOUD_4G,
            WaterPhase.RECONCILING, WaterStopTrigger.UNKNOWN, 5L, 0L)
        cache.write(quzhi, "water-session", Json.encodeToString(session))
        login()
        repo.handle(BathUiEvent.SignOutLogistics)
        assertNotNull(accounts.session())
        assertEquals(Json.encodeToString(session), cache.read(quzhi, "water-session"))
        assertNull(secure.read(logisticsNamespace, "account"))
        cache.write(quzhi, "water-session", "null")
        login()
        accounts.signOut()
        assertNotNull(secure.read(logisticsNamespace, "account"))
        assertNotNull(cache.read(logisticsNamespace, "ledger.43"))
        assertEquals("02468", secure.read(logisticsNamespace, BathCodePolicy.prefixKey(phone, "43")))
        repo.dryer.handle(BathUiEvent.RefreshDryer)
        assertEquals(BathAccountStatus.SIGNED_OUT, dryer.account)
        assertEquals(primary, bath.code.fullCode)
    }

    @Test fun dryerQuotaExpiryReplacementAndWallet() = fixture {
        campusLogin()
        repo.dryer.handle(BathUiEvent.RefreshDryer)
        assertEquals(899L, dryer.ledger.balanceFen)
        assertEquals(listOf(BathBillKind.DRYER, BathBillKind.WATER_HEATER), dryer.ledger.bills.map { it.kind })
        assertEquals(-35L, dryer.ledger.bills.first().amountFen)
        assertEquals(BathSource.CAMPUS, dryer.ledger.bills.first().source)
        repo.dryer.handle(BathUiEvent.GenerateDryerCode)
        assertEquals(1, dryer.remainTimes)
        assertEquals(60, dryer.candidateSeconds)
        now += 61000
        repo.dryer.tick()
        assertNull(dryer.candidate)
        repo.dryer.handle(BathUiEvent.ConfirmDryerCode)
        assertEquals(0, confirmed)
        assertEquals(campusCode, dryer.code.fullCode)
        repo.dryer.handle(BathUiEvent.GenerateDryerCode)
        assertEquals(0, dryer.remainTimes)
        assertEquals("13579111", dryer.candidate)
        repo.dryer.handle(BathUiEvent.ConfirmDryerCode)
        assertEquals("13579111", dryer.code.fullCode)
        assertNull(dryer.candidate)
        assertEquals(1, confirmed)
        repo.dryer.handle(BathUiEvent.GenerateDryerCode)
        assertEquals(2, generated)
        assertNotNull(dryer.error)
        repo.dryer.handle(BathUiEvent.SetDryerEnabled(false))
        assertNull(dryer.code.fullCode)
        times = 3
        reset = 0
        repo.dryer.handle(BathUiEvent.RefreshDryer)
        repo.dryer.handle(BathUiEvent.GenerateDryerCode)
        assertEquals(2, generated)
        reset = 1
        quotaError = true
        repo.dryer.handle(BathUiEvent.RefreshDryer)
        repo.dryer.handle(BathUiEvent.GenerateDryerCode)
        assertEquals(3, generated)
        assertEquals(0, dryer.remainTimes)
        assertNull(dryer.candidate)
    }

    @Test fun cancelledPreviewDoesNotReappearAfterResponse() = fixture {
        campusLogin()
        repo.dryer.handle(BathUiEvent.RefreshDryer)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        waitForCandidate = { started.complete(Unit); release.await() }
        coroutineScope {
            val generate = launch { repo.dryer.handle(BathUiEvent.GenerateDryerCode) }
            started.await()
            repo.dryer.handle(BathUiEvent.CancelDryerCode)
            release.complete(Unit)
            generate.join()
        }
        assertNull(dryer.candidate)
        assertFalse(dryer.busy)
    }

    @Test fun viewModelObservesLogoutAndMaintenanceAndKeepsTheOtherPanelUsable() = fixture {
        campusLogin()
        val config = RemoteConfigStore()
        val model = BathViewModel(BathModuleEntry(config), repo)
        model.onEvent(BathUiEvent.LoadInitial)
        model.headline.first { it.campusBalanceFen == 899L && it.isLowBalance }
        model.onEvent(BathUiEvent.LoginWithPassword(phone, "fixture"))
        model.headline.first { it.logisticsBalanceFen == 981L }
        model.onEvent(BathUiEvent.UpdateAlerts(false, 1000L))
        model.headline.first { it.available && !it.isLowBalance }
        model.onEvent(BathUiEvent.GenerateDryerCode)
        model.state.first { (it as? BathUiState.Content)?.data?.dryer?.candidate != null }
        accounts.signOut()
        model.state.first {
            it is BathUiState.Content && it.data.dryer.account == BathAccountStatus.SIGNED_OUT &&
                it.data.dryer.candidate == null && it.data.logistics.code.fullCode == primary
        }
        config.applyJson("""{"modules":[{"key":"bath","active":false}]}""")
        model.headline.first { it.isMaintenance }
        model.onEvent(BathUiEvent.DebugSetState(BathPreset.CONTENT))
        assertIs<BathUiState.Maintenance>(model.state.value)
        config.applyJson("""{"modules":[]}""")
        model.state.first { it is BathUiState.Content && !it.data.logistics.busy && it.data.logistics.code.fullCode == primary }
        model.onEvent(BathUiEvent.SignOutLogistics)
        model.state.first { it is BathUiState.Empty }
    }
}
