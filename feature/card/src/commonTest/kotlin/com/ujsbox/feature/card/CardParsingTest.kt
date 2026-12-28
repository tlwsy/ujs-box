package com.ujsbox.feature.card

import com.ujsbox.core.common.DomainError
import com.ujsbox.schoolauth.*
import kotlin.test.*

class CardParsingTest {
    private fun card(fields: String) = parseCards(parseResponse("""{"code":200,"data":{"card":[{"account":"a",$fields}]}}""")).single()

    @Test fun invalidCurrencyIsNeverRoundedAndMeterBoundsAreInclusive() {
        assertNull(card(""""db_balance":"1.02","unsettle_amount":0""").summary("2", "0").displayBalanceFen)
        val rows = """[{"tranamt":"1.5","cardBalance":"9223372036854775808"},{"tranamt":"0","cardBalance":123}]"""
        val page = parseBills(parseResponse("""{"code":200,"data":{"pages":1,"records":$rows}}"""), 1)
        assertFalse(page.hasMore)
        assertNull(page.bills.first().amountFen)
        assertNull(page.bills.first().balanceFen)
        assertEquals(0L, page.bills.last().amountFen)
        for (kwh in listOf(0, 100000)) {
            val value = parseElectricity(parseResponse("""{"code":200,"map":{"data":{"lastSd":$kwh}}}"""))
            assertEquals(kwh.toDouble(), value.remainingKwh)
        }
    }

    @Test fun nestedConfigAndErrorEnvelopes() {
        val config = parseConfig(parseResponse("""{"code":"200","data":{"getEcardConfig":"{\"type\":\"0\"}","getFrontConfig":{"recharge":"123","codeRefreshTime":1}}}"""))
        assertEquals(CardConfig("0", "123", 5), config)
        assertEquals(60, parseConfig(parseResponse("""{"code":200,"data":{"getEcardConfig":{"type":"1"},"getFrontConfig":{}}}""")).codeRefreshSeconds)
        for (message in listOf("https://example.invalid", "token", "x".repeat(161), "Bearer abc")) {
            val failure = assertFailsWith<CampusFailure> {
                parseResponse("""{"code":200,"data":{"retcode":"9","errmsg":"$message"}}""")
            }
            assertFalse(failure.error.toString().contains(message))
        }
        assertIs<DomainError.AuthExpired>(assertFailsWith<CampusFailure> { parseResponse("""{"code":401}""") }.error)
        assertFailsWith<CampusFailure> { parseResponse("not json") }
    }

    @Test fun inseparableBalanceSnapshotsAndOverflow() {
        val base = card(""""db_balance":500,"unsettle_amount":-100,"sno":"old","accinfo":[{"balance":"300.00"},{"balance":100}]""")
        val partial = card(""""db_balance":9000,"elec_accamt":200,"freezeflag":1""")
        val merged = assertNotNull(base.withLiveBalance(partial)).summary("0", "0")
        assertEquals(600L, merged.displayBalanceFen)
        assertEquals(400L, merged.physicalBalanceFen)
        assertTrue(merged.isBlocked)
        assertEquals(400L, base.summary("1", "0").displayBalanceFen)
        assertNull(base.withLiveBalance(partial.copy(number = "other")))
        assertNull(base.withLiveBalance(partial.copy(account = "b")))
        assertEquals(9100L, base.withLiveBalance(partial.copy(unsettled = 100))?.summary("2", "0")?.displayBalanceFen)
        assertNull(base.copy(db = Long.MAX_VALUE, unsettled = 1).summary("2", "0").displayBalanceFen)
        assertNull(base.copy(db = Long.MIN_VALUE, unsettled = -1).summary("0", "0").displayBalanceFen)
        assertNull(base.copy(electronic = Long.MAX_VALUE).summary("0", "0").displayBalanceFen)
        assertNull(card(""""accinfo":[{"balance":1},{"balance":"0.2"}]""").summary("1", "0").displayBalanceFen)
    }

    @Test fun monthlyBillsAndTitles() {
        assertEquals("2024-02-29", billParams(1, BillDirectionFilter.ALL, "2024-02")["timeTo"])
        assertEquals("2100-02-28", billParams(1, BillDirectionFilter.ALL, "2100-02")["timeTo"])
        assertEquals("1", billParams(1, BillDirectionFilter.INCOME, null)["type"])
        assertEquals("2", billParams(2, BillDirectionFilter.EXPENSE, "2026-11")["type"])
        assertNull(billParams(1, BillDirectionFilter.ALL, null)["type"])
        assertFailsWith<CampusFailure> { billParams(1, BillDirectionFilter.ALL, "2026-13") }
        val page = parseBills(parseResponse("""{"code":200,"data":{"pages":2,"records":[
            {"typeId":1,"toMerchant":"宏图","payName":"电子账户消费","tranCode":94,"typeFrom":2,"tranamt":300},
            {"typeId":2,"payName":"微信"},{"typeId":2,"payName":"支付宝"},{"typeId":2,"payName":"银行"},
            {"typeId":2},{"typeId":3},{"typeId":5},{"typeId":1,"toMerchant":"食堂_012","jndatetimeStr":"12:34"}
        ]}}"""), 1)
        assertEquals(listOf("洗浴消费","微信充值","支付宝充值","银行卡充值","校园卡充值","校园卡退款","补助入账","食堂"),
            page.bills.map { it.title })
        assertTrue(page.hasMore)
        assertEquals(BillDirectionFilter.EXPENSE, page.bills.first().direction)
        assertEquals("12:34", page.bills.last().time)
    }

    @Test fun pickerFormsAndMeterRules() {
        val selections = List(4) { DormOption("id$it", "name$it") }
        val names = listOf("campus", "building", "floor", "room")
        for (level in 0..4) {
            val fields = dormFields(selections.take(level))
            assertEquals(names.take(level).toSet() + setOf("feeitemid", "type", "level"), fields.keys)
            assertEquals(if (level == 4) "IEC" else "select", fields["type"])
        }
        val fee = parseResponse("""{"code":200,"feeitem":{"price":"0.55","retain_money":"0.12","maxmoney":300,"layout":"5,20,25.25","flag":"00000002","remark":"<b>充值</b><script>bad</script>"}}""")
        assertEquals(ElectricityRules("0.55", 12, 30000, "充值"), parseElectricRules(fee))
        assertEquals(CardRechargeRules(12, 30000, listOf(500, 2000, 2525), true, true), parseRechargeRules(fee))
        fun read(value: String) = parseElectricity(parseResponse("""{"code":200,"map":{"data":{"lastSd":"$value"},"showData":{"余额":"15"},"customPrice":"0.5","notPay":true,"money":"10.00"}}"""))
        for (v in listOf("-1","100001","NaN","Infinity","")) assertFailsWith<CampusFailure> { read(v) }
        val reading = read("15")
        assertTrue(reading.isLowElectricity && reading.rechargeBlocked)
        assertFalse(reading.copy(alertsEnabled = false).isLowElectricity)
        assertEquals(1000L, reading.fixedFen)
        assertEquals("余额", reading.showDetails.single().label)
    }

    @Test fun historyDeduplicatesAndRestartsAfterRecharge() {
        val day = 86400000L
        val history = MeterHistory().record(0, 30.0).record(day, 20.0).record(day + 1, 20.0)
        assertEquals(day + 1, history.lastCheckedAt)
        assertEquals(2, history.readings.size)
        assertEquals(2.0, history.estimate())
        assertNull(history.record(day * 2, 40.0).estimate())
        assertNull(history.record(day * 30, 12.0).estimate())
    }

    @Test fun codeSelectionTtlAndRedaction() {
        val methods = parseMethods(parseResponse("""{"code":200,"data":[{"status":"true","account":"a","paytype":"1"},
            {"status":0,"account":"b","paytype":"1"},{"status":1,"account":"","paytype":"1"}]}"""))
        assertEquals(1, methods.size)
        val code = parseCode(parseResponse("""{"code":200,"data":{"barcode":["fixture-secret"],"expires":20}}"""), 10)
        assertEquals(10, code.ttl)
        assertFalse(code.toString().contains(code.value))
        val ready = PaymentCodeUiState.Ready(code.value,"",emptyList(),"",1,1)
        assertFalse(ready.toString().contains(code.value))
        assertFailsWith<CampusFailure> { parseCode(parseResponse("""{"code":200,"data":{"barcode":["x"],"expires":0}}"""), 60) }
    }

    @Test fun checkoutOrderIdsRequireOfficialRoutesAndUnambiguousQueries() {
        val vpn = WrdWebVpnUrlRewriter()
        fun checkBoth(url: String, expected: String?) {
            assertEquals(expected, CardNavigationPolicy.extractCheckoutOrderId(url), url)
            assertEquals(expected, CardNavigationPolicy.extractCheckoutOrderId(vpn.rewrite(url)), url)
        }
        for (route in listOf("/payment/?", "/payment/index?", "/charge-app?name=payResult&", "/charge-app/?name=payResult&")) {
            val base = YKT + route
            checkBoth(base + "orderid=ord_1-A", "ord_1-A")
            for (query in listOf("orderid=", "orderid=a&orderid=b", "orderid=a&orderid", "orderid=a&%6Frderid=b", "orderid=a#",
                "orderid=a&ORDERID=b", "orderid=a#result", "orderid=a%2Fb", "orderid=" + "x".repeat(201))) {
                checkBoth(base + query, null)
            }
        }
        checkBoth("$YKT/charge-app/?orderid=a&name=payResult", "a")
        for (path in listOf("/charge-app?orderid=a", "/charge-app/?name=pays&id=408&orderid=a",
            "/charge-app?name=payresult&orderid=a", "/charge-app?name=payResult&name=pays&orderid=a",
            "/charge-app?name=payResult&name=payResult&orderid=a", "/charge-app?name=payResult&name&orderid=a",
            "/charge-app?name=payResult", "/charge-app?NAME=payResult&orderid=a",
            "/charge-app/index?name=payResult&orderid=a", "/payment?orderid=a")) {
            checkBoth(YKT + path, null)
        }
        checkBoth("https://pass.ujs.edu.cn/charge-app?name=payResult&orderid=a", null)
    }

    @Test fun rejectAmbiguousAuthoritiesAndGatewayEscapes() {
        val policy = CardNavigationPolicy
        val vpn = WrdWebVpnUrlRewriter()
        val checkout = "$YKT/payment/index?orderid=ord_1&token=discard"
        assertTrue(policy.isAllowedWebUrl(vpn.rewrite(checkout)))
        assertEquals("ord_1", policy.extractCheckoutOrderId(vpn.rewrite(checkout)))
        assertNull(policy.extractCheckoutOrderId("$checkout&orderid=b"))
        assertNull(policy.extractCheckoutOrderId("$YKT/other?orderid=a"))
        assertTrue(policy.isAllowedWechatPayUrl("weixin://wap/pay?prepayid=abc123"))
        for (url in listOf("weixin://wap/pay?prepayid=a&prepay_id=b", "weixin://wap/pay#prepayid=a",
            "weixin://wap@evil.invalid/pay?prepayid=a")) assertFalse(policy.isAllowedWechatPayUrl(url))
        for (url in listOf("http://ykt.ujs.edu.cn", "$YKT.evil.invalid", "$YKT@evil.invalid", "$YKT:444",
            "$YKT\\@evil.invalid", "https://evil.invalid@pass.ujs.edu.cn", "https://wx.tenpay.com/other",
            "$YKT/%2e%2e/pass", "javascript:alert(1)", vpn.rewrite("https://other.ujs.edu.cn/"),
            vpn.rewrite("http://ykt.ujs.edu.cn/"))) assertFalse(policy.isAllowedWebUrl(url), url)
        assertFalse(policy.isAllowedAuthUrl("https://ecardpay.ujs.edu.cn/"))
        assertTrue(policy.isAllowedWebUrl("https://wx.tenpay.com/cgi-bin/mmpayweb-bin/checkmweb"))
    }

    @Test fun debugStatesAndAlerts() {
        val vm = CardViewModel()
        for (preset in CardPreset.entries) {
            vm.onEvent(CardUiEvent.DebugSetState(preset))
            assertEquals(preset in setOf(CardPreset.CONTENT, CardPreset.LOW_BALANCE), vm.headline.value.available)
        }
        val content = assertIs<CardUiState.Content>(vm.state.value)
        assertTrue(content.isLowBalance && vm.headline.value.isLowElectricity)
        assertFalse(content.copy(alertsEnabled = false).isLowBalance)
        assertFalse(content.copy(lowBalanceThresholdFen = 1).isLowBalance)
    }
}
