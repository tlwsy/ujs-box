package com.ujsbox.feature.card

import androidx.lifecycle.viewModelScope
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.core.common.DomainError
import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import com.ujsbox.core.storage.db.UjsBoxCache
import com.ujsbox.schoolauth.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlin.io.encoding.Base64
import kotlin.test.*

class CardIntegrationTest {
    private val token = "synthetic-authorization"
    private val barcode = "synthetic-barcode"
    private val jwt get() = listOf("""{"alg":"RS256"}""", """{"exp":4102444800}""", "fixture")
        .joinToString(".") { Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(it.encodeToByteArray()) }

    private inner class Fixture {
        val secure = InMemorySecureStorage()
        val cache = NamespacedCacheStore(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjsBoxCache.Schema.create(it) })
        val scope = MutableStateFlow<String?>("alpha")
        val authState = MutableStateFlow<CampusAuthSessionState>(CampusAuthSessionState.Authenticated)
        val mode = MutableStateFlow(CampusNetworkMode.CAMPUS_DIRECT)
        val auth = object : CampusAuthRepository by StubCampusAuthRepository() {
            override val state = authState
            override val privateCacheScope = scope
            override val networkMode = mode
            override val sessionRoute get() = mode.value
        }
        val parent = SecureCookiesStorage(secure, StorageNamespace.SCHOOL_AUTH)
        val jar = CampusFeatureCookies(parent, StorageNamespace.CARD, auth)
        var unreachable = false
        val signals = object : PlatformNetworkSignalProvider {
            override fun currentSignal() = NetworkSignal(unreachable, false, false)
        }
        var apiStatus = 200
        var json401 = false
        var automatic = false
        var redirect: String? = null
        var headerExchange = false
        var mismatched = false
        var refreshFails = false
        var codeCount = 0
        var queries = 0
        var lastMethod = ""
        var lastTarget = ""
        val rewriter = WrdWebVpnUrlRewriter()
        val engine = MockEngine { req ->
            lastTarget = req.url.toString()
            val original = rewriter.restore(lastTarget)?.let(::Url) ?: req.url
            assertEquals("ykt.ujs.edu.cn", original.host)
            val path = original.encodedPath
            if (path.endsWith("/wisedu")) {
                assertNull(req.headers["synjones-auth"])
                redirect?.let { return@MockEngine respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, it)) }
                if (headerExchange) return@MockEngine respond("", headers = headersOf("synjones-auth", "Bearer $jwt"))
                if (automatic) return@MockEngine respond("", HttpStatusCode.Found,
                    headersOf(HttpHeaders.Location, "$YKT/plat/?access_token=$jwt"))
                return@MockEngine respond("<html>SPA</html>")
            }
            assertTrue(req.headers["synjones-auth"] in setOf("bearer $token", "bearer $jwt"))
            assertEquals("h5", req.headers["synAccessSource"])
            assertEquals("application/json", req.headers[HttpHeaders.Accept])
            if (req.method == HttpMethod.Get) assertEquals("h5", original.parameters["synAccessSource"])
            if (unreachable) throw java.io.IOException("fixture")
            if (apiStatus != 200) return@MockEngine respond("", HttpStatusCode.fromValue(apiStatus),
                headersOf(HttpHeaders.Location, "https://example.invalid/"))
            if (json401) return@MockEngine respond("""{"code":401}""")
            val body = when (path.substringAfterLast('/')) {
                "frontInfo" -> """"data":{"getEcardConfig":{"type":"0"},"getFrontConfig":{"recharge":"100"}}"""
                "queryCard" -> {
                    queries++
                    """"data":{"card":[{"account":"a","db_balance":1100,"unsettle_amount":-100}]}"""
                }
                "getCampusCards" -> """"data":{"card":[{"account":"a","sno":"fixture-number","name":"fixture-owner","accinfo":[{"balance":300}]}]}"""
                "turnover" -> """"data":{"pages":1,"records":[{"typeId":"1","toMerchant":"食堂","tranamt":333}]}"""
                "singleFeeitem" -> """"feeitem":{"price":"0.55","maxmoney":100}"""
                "codebarPayinfo" -> """"data":[{"id":"a","account":"a","paytype":"1","status":1},{"id":"b","account":"a","paytype":"2","status":true}]"""
                "batchGetBarCodeGet" -> {
                    codeCount++
                    lastMethod = original.parameters["paytype"].orEmpty()
                    if (refreshFails) return@MockEngine respond("""{"code":503}""")
                    """"data":{"barcode":["$barcode"],"expires":1}"""
                }
                "getThirdData" -> {
                    assertEquals(HttpMethod.Post, req.method)
                    val fields = parseQueryString(req.body.toByteArray().decodeToString())
                    assertEquals("h5", fields["synAccessSource"])
                    val level = fields["level"]!!.toInt()
                    listOf("campus","building","floor","room").take(level).forEachIndexed { i, key ->
                        assertEquals("id$i", fields[key])
                    }
                    if (level == 4) """"map":{"data":{"lastSd":"14.0"}}"""
                    else """"map":{"data":[{"value":"id$level","name":"label$level"}]}"""
                }
                "personal_data" -> """"orderList":[{"orderid":"ord","tranamt":30,"status":1}]"""
                "app_account" -> """"accountList":[{"ORDERID":"ord","TURNOVERID":"flow"}]"""
                "appAccountDetail" -> {
                    val id = if (mismatched) "different" else "ord"
                    """"turnoverBean":{"turnoverid":"flow","feeitemid":"408","tranamt":30,"orderBean":{"orderid":"$id","flag":"01"}}"""
                }
                else -> error("Unexpected test request")
            }
            respond("""{"code":200,$body}""")
        }
        val http = HttpClient(engine) {
            followRedirects = false
            install(HttpCookies) { storage = jar }
        }
        val client = IsolatedHttpClient(NetworkNamespace.CARD, http, jar)
        val session = DefaultCampusSessionClient(CampusHttpExecutor(client, signals, VpnConflictProbe(), rewriter),
            jar, auth, rewriter)
        val repo = CardRepository(session, client, secure, cache, signals)
        suspend fun saved() = secure.read(StorageNamespace.CARD, "bearer.v1")
        fun cacheText() = cache.read(StorageNamespace.CARD, "summary.v1.alpha").orEmpty()
    }

    private fun fixture(block: suspend Fixture.(CoroutineDispatcher) -> Unit) = runBlocking {
        val f = Fixture()
        val monitor = launch { f.repo.monitorSession() }
        try { withTimeout(12000) { f.block(coroutineContext[kotlin.coroutines.ContinuationInterceptor] as CoroutineDispatcher) } }
        finally {
            monitor.cancelAndJoin()
            f.http.close()
            f.cache.close()
        }
    }
    private suspend fun CardViewModel.awaitContent(match: (CardUiState.Content) -> Boolean) =
        state.filterIsInstance<CardUiState.Content>().first(match)

    @Test fun expiredPaymentNeverPublishesAUsableCode() = runBlocking<Unit> {
        val methods = parseMethods(parseResponse("""{"code":200,"data":[{"status":1,"account":"a","paytype":"1"}]}"""))
        val states = mutableListOf<PaymentCodeUiState>()
        displayCodes(methods, methods.single(), { PaymentPayload("expired", 0) }) { states += it }
        assertEquals(2, states.size)
        assertIs<PaymentCodeUiState.Loading>(states.first())
        assertIs<PaymentCodeUiState.Expired>(states.last())
    }

    @Test fun manualRevocationInvalidatesOldOwnerAndKeepsCampusAuth() = fixture { dispatcher ->
        automatic = true
        val old = assertNotNull(repo.owner())
        val vm = CardViewModel(repo, dispatcher)
        try {
            vm.awaitContent { !it.isRefreshing }
            repo.signOut()
            vm.state.first { it is CardUiState.CardAuthRequired }
            assertFalse(vm.headline.value.available)
            assertNull(saved())
            assertEquals(CampusAuthSessionState.Authenticated, authState.value)
            assertFailsWith<CampusFailure> { repo.connect(old, false, token) }
            apiStatus = 503
            vm.onEvent(CardUiEvent.Refresh)
            vm.state.first { it is CardUiState.Error }
            unreachable = true
            vm.onEvent(CardUiEvent.Refresh)
            vm.state.first { it is CardUiState.VpnConflict }
        } finally { vm.viewModelScope.cancel() }
    }

    @Test fun redirectAllowlistAndHeaderExchange() = fixture {
        val owner = repo.owner()!!
        for (other in listOf("https://other.ujs.edu.cn/", "https://pass.ujs.edu.cn/cas/login?access_token=fixture")) {
            redirect = other
            assertFailsWith<CampusFailure> { repo.connect(owner, false) }
            assertNull(saved())
        }
        redirect = null
        headerExchange = true
        repo.connect(owner, false)
        assertTrue(saved() == "alpha\n$jwt")
        authState.value = CampusAuthSessionState.Expired
        while (saved() != null) delay(10)
        assertFailsWith<CampusFailure> { repo.connect(owner, false) }
    }

    @Test fun silentExchangeAndOneHop401InvalidateOnlyCard() = fixture {
        automatic = true
        val owner = repo.owner()!!
        val api = repo.connect(owner, false)
        assertTrue(saved() == "alpha\n$jwt")
        secure.write(StorageNamespace.SCHOOL_AUTH, "marker", "retained")
        apiStatus = 302
        assertIs<DomainError.HttpFailure>(assertFailsWith<CampusFailure> { api.config() }.error)
        apiStatus = 401
        assertIs<DomainError.AuthExpired>(assertFailsWith<CampusFailure> { api.config() }.error)
        assertNull(saved())
        apiStatus = 200
        json401 = true
        val next = repo.connect(owner, false, token)
        assertIs<DomainError.AuthExpired>(assertFailsWith<CampusFailure> { next.config() }.error)
        assertNull(saved())
        assertEquals("retained", secure.read(StorageNamespace.SCHOOL_AUTH, "marker"))
        assertEquals(CampusAuthSessionState.Authenticated, authState.value)
        assertNull(validToken("token\nheader"))
        assertNull(validToken("a b c d e f"))
        assertNull(validToken("bad.jwt.value"))
        assertFalse(CardUiEvent.CompleteWebAuth(token).toString().contains(token))
    }

    @Test fun directRechargeUsesOfficialPagesWithoutUrlCredentials() = fixture {
        val api = repo.connect(repo.owner()!!, false, token)
        val plan = api.rechargePlan(CardRechargeKind.ELECTRICITY)
        assertFalse(plan.viaWebVpn)
        assertEquals("$YKT/charge-app/?name=pays&id=408", plan.targetUrl)
        assertEquals("$YKT/campus-card/cardRecharge/", api.rechargePlan(CardRechargeKind.CARD).targetUrl)
    }

    @Test fun webVpnAndOrderConfirmationRequireMatchingDetails() = fixture {
        mode.value = CampusNetworkMode.WEBVPN
        val current = repo.owner()!!
        val web = repo.webPlan(current)
        assertTrue(web.viaWebVpn && web.loginUrl.startsWith("https://webvpn.ujs.edu.cn/"))
        val api = repo.connect(current, false, token)
        val plan = api.rechargePlan(CardRechargeKind.ELECTRICITY)
        assertTrue(plan.viaWebVpn)
        assertEquals(rewriter.rewrite("$YKT/charge-app/?name=pays&id=408"), plan.targetUrl)
        assertFalse(plan.toString().contains(token))
        assertTrue(CardNavigationPolicy.isCardOrigin(plan.targetUrl))
        assertTrue(api.reconcile(CardRechargeKind.ELECTRICITY, "ord").contains("已确认电费入账"))
        assertTrue(lastTarget.startsWith("https://webvpn.ujs.edu.cn/"))
        mismatched = true
        assertTrue(api.reconcile(CardRechargeKind.ELECTRICITY, "ord").contains("待确认"))
        assertTrue(api.reconcile(CardRechargeKind.CARD, "other").contains("暂未确认"))
    }

    @Test fun isolatedWebLoginPaymentAndAccountSwitch() = fixture { dispatcher ->
        parent.addCookie(Url("https://pass.ujs.edu.cn/cas/login"), Cookie("CAS", "fixture", path = "/cas"))
        val vm = CardViewModel(repo, dispatcher)
        try {
            vm.state.first { it is CardUiState.CardAuthRequired }
            vm.onEvent(CardUiEvent.StartWebAuth)
            val plan = vm.webAuthPlan.filterNotNull().first()
            assertEquals(listOf("pass.ujs.edu.cn"), plan.syncedCookies.map { it.domain })
            vm.onEvent(CardUiEvent.CompleteWebAuth(token))
            assertNull(vm.webAuthPlan.value)
            val content = vm.awaitContent { it.bills.isNotEmpty() }
            assertEquals(1300L, content.displayBalanceFen)
            assertTrue(vm.headline.value.isLowBalance)
            vm.onEvent(CardUiEvent.OpenPaymentCode)
            vm.awaitContent { it.paymentCode is PaymentCodeUiState.Ready }
            vm.onEvent(CardUiEvent.SelectCodeMethod("b"))
            vm.awaitContent { (it.paymentCode as? PaymentCodeUiState.Ready)?.selectedMethodId == "b" }
            assertEquals("2", lastMethod)
            vm.onEvent(CardUiEvent.SetPaymentCodeForeground(false))
            assertIs<PaymentCodeUiState.Hidden>((vm.state.value as CardUiState.Content).paymentCode)
            vm.onEvent(CardUiEvent.SetPaymentCodeForeground(true))
            vm.awaitContent { it.paymentCode is PaymentCodeUiState.Ready }
            refreshFails = true
            vm.awaitContent { it.paymentCode is PaymentCodeUiState.Error }
            assertTrue(codeCount >= 4)
            assertFalse(cacheText().contains(barcode) || cacheText().contains(token) || cacheText().contains("fixture-number"))
            assertFalse(saved().orEmpty().contains(barcode))
            vm.onEvent(CardUiEvent.ClosePaymentCode)
            vm.onEvent(CardUiEvent.OpenRecharge(CardRechargeKind.CARD))
            vm.rechargeLaunchPlan.filterNotNull().first()
            vm.onEvent(CardUiEvent.OnRechargeReturned(CardRechargeKind.CARD, "ord"))
            vm.awaitContent { it.rechargeNotice?.contains("已支付") == true && !it.isRefreshing }
            assertTrue(queries >= 2)
            vm.onEvent(CardUiEvent.OpenRecharge(CardRechargeKind.CARD))
            vm.rechargeLaunchPlan.filterNotNull().first()
            scope.value = "beta"
            vm.state.first { it is CardUiState.CardAuthRequired }
            assertFalse(vm.headline.value.available)
            assertNull(vm.rechargeLaunchPlan.value)
            while (saved() != null || cacheText().isNotEmpty()) delay(10)
            vm.onEvent(CardUiEvent.CompleteWebAuth(token))
            assertNull(saved())
        } finally { vm.viewModelScope.cancel() }
    }

    @Test fun coldCacheIsReadOnlyAndVpnIgnoreStillReportsTransportFailure() = fixture { dispatcher ->
        val owner = repo.owner()!!
        repo.connect(owner, false, token)
        val summary = CardSummary("0", "校园卡", "", "", 1800, 1800, 0, 0, false)
        repo.update(owner) { it.copy(summary = summary, syncedAt = 123456L) }
        apiStatus = 503
        val vm = CardViewModel(repo, dispatcher)
        try {
            val cached = vm.awaitContent { it.isFromCache && !it.isRefreshing }
            assertEquals(1800L, cached.displayBalanceFen)
            assertNotNull(cached.inlineNotice)
            assertTrue(vm.headline.value.fromCache)
            vm.onEvent(CardUiEvent.OpenPaymentCode)
            vm.onEvent(CardUiEvent.OpenRecharge(CardRechargeKind.CARD))
            assertNull(vm.rechargeLaunchPlan.value)
            assertEquals(0, codeCount)
            unreachable = true
            vm.onEvent(CardUiEvent.Refresh)
            vm.state.first { it is CardUiState.VpnConflict }
            val failure = assertFailsWith<CampusFailure> { repo.connect(owner, true).config() }
            assertEquals(DomainError.NetworkUnavailable, failure.error)
            unreachable = false
            apiStatus = 200
            vm.onEvent(CardUiEvent.RetryAfterVpnConflict)
            vm.awaitContent { !it.isFromCache && !it.isRefreshing && it.displayBalanceFen == 1300L }
        } finally { vm.viewModelScope.cancel() }
    }

    @Test fun bindingAlertsPersistAndSignOutWipesOnlyCard() = fixture { dispatcher ->
        automatic = true
        val vm = CardViewModel(repo, dispatcher)
        try {
            vm.awaitContent { it.electricity.rules != null }
            vm.onEvent(CardUiEvent.OpenDormPicker)
            repeat(4) { level ->
                val picker = vm.awaitContent { it.electricity.picker.level == level && it.electricity.picker.options.isNotEmpty() }
                vm.onEvent(CardUiEvent.SelectDormOption(picker.electricity.picker.options.single().id))
            }
            vm.awaitContent { it.electricity.isLowElectricity }
            vm.onEvent(CardUiEvent.SetElectricityAlert(false, 20.0))
            vm.onEvent(CardUiEvent.SetBalanceAlert(true, 1200))
            vm.awaitContent { !it.electricity.isLowElectricity && !it.isLowBalance }
            val cached = repo.stored(repo.owner()!!)
            assertEquals(14.0, cached.electricity().remainingKwh)
            assertEquals(1, cached.history.readings.size)
            assertFalse(cached.electricityEnabled)
            assertEquals(1200L, cached.balanceThreshold)
            assertTrue(cached.content()!!.isFromCache)
            secure.write(StorageNamespace.MAIL, "key", "keep")
            authState.value = CampusAuthSessionState.SignedOut
            vm.state.first { it == CardUiState.SignedOut }
            while (saved() != null || cacheText().isNotEmpty()) delay(10)
            assertEquals("keep", secure.read(StorageNamespace.MAIL, "key"))
        } finally { vm.viewModelScope.cancel() }
    }

    @Test fun selectSectionBeforeContentLoadsAppliesOnceContentRenders() = fixture { dispatcher ->
        automatic = true
        authState.value = CampusAuthSessionState.SignedOut
        val vm = CardViewModel(repo, dispatcher)
        try {
            vm.state.first { it == CardUiState.SignedOut }
            // Dispatch deep-link / search intent while SignedOut before Content exists.
            vm.onEvent(CardUiEvent.SelectSection(CardSection.ELECTRICITY))
            authState.value = CampusAuthSessionState.Authenticated
            val content = vm.awaitContent { !it.isRefreshing }
            assertEquals(CardSection.ELECTRICITY, content.section)
        } finally { vm.viewModelScope.cancel() }
    }
}
