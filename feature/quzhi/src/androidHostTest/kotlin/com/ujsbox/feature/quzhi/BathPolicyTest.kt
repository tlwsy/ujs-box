package com.ujsbox.feature.quzhi

import kotlinx.serialization.json.Json
import kotlin.test.*

class BathPolicyTest {
    @Test fun strictDigitsAndNoFabricatedCodes() {
        for (bad in listOf("", "1357", "135790", "１3579", "11a22", "11103", "02111", "12300", "57890", "65402", "52321"))
            assertFalse(BathCodePolicy.validPrefix(bad), bad)
        assertTrue(BathCodePolicy.validPrefix("02468"))
        val key = BathCodePolicy.prefixKey("phoneA", "43")
        assertNotEquals(key, BathCodePolicy.prefixKey("phoneB", "43"))
        assertNotEquals(key, BathCodePolicy.prefixKey("phoneA", "44"))
        fun resolve(random: String?, prefix: String? = "02468", enabled: Boolean = true) =
            BathCodePolicy.resolve(random, enabled, prefix, 1L)
        for (raw in listOf(null, "", " ")) {
            assertEquals(BathCodeStatus.UNSET, resolve(raw).status)
            assertNull(resolve(raw).fullCode)
        }
        for (raw in listOf("0000", "3456 789", "1234567８", " 000", "123456789")) {
            assertEquals(BathCodeStatus.INVALID, resolve(raw).status)
            assertNull(resolve(raw).fullCode)
        }
        assertEquals("02468000", resolve("000").fullCode)
        assertEquals("00001111", resolve("00001111", null).fullCode)
        assertEquals(BathCodeStatus.NEEDS_PREFIX, resolve("307", null).status)
        assertNull(resolve("307", "111").fullCode)
        assertNull(resolve("02468000", enabled = false).fullCode)
        assertEquals(BathCodeStatus.DISABLED, resolve("307", enabled = false).status)
    }

    @Test fun redactAllSecretsAndKeepQrRoutingOriginScoped() {
        val data = BathDashboard(BathLogistics(maskedPhone = "fixture", code = BathCode(fullCode = "fixture")),
            BathDryer(candidate = "fixture"))
        listOf(BathUiEvent.SetPrefix("fixture"), BathUiEvent.SaveLocalPrefix("fixture"),
            BathUiEvent.LoginWithPassword("fixture", "fixture"), BathUiEvent.LoginWithSms("fixture", "fixture"),
            BathUiEvent.RequestSmsCode("fixture"), BathUiState.Content(data), data.logistics, data.dryer,
            data.logistics.code, BathSession("fixture", "fixture", "43")).forEach {
            assertEquals("[REDACTED]", it.toString())
        }
        val mac = "AABBCCDDEEFF"
        for (raw in listOf(mac, "KLCXKJ-Water,M,$mac", "https://v3-api.china-qzxy.cn/device?mac=$mac"))
            assertEquals(QuzhiQrRoute.WATER, QuzhiQrParser.classify(raw))
        for (raw in listOf("qzhq:device", "趣智后勤,热水", "https://qzhqapi.china-qzxy.cn/device?mac=$mac",
            "https://www.china-qzxy.cn/bath/42"))
            assertEquals(QuzhiQrRoute.BATH, QuzhiQrParser.classify(raw))
        for (raw in listOf("https://meituan.com/qzhq?mac=$mac", "https://pangguai.cn/?sn=$mac", "",
            "https://qzhqapi.china-qzxy.cn.example.org/bath", "https://v3-api.china-qzxy.cn@other.invalid/"))
            assertNull(QuzhiQrParser.classify(raw))
    }

    @Test fun ledgerUsesNewestValidBalanceAndExactFen() {
        val rows = """[
            {"time":"2026-04-01 10:15:16","xfMoney":"0.15","afterMoney":"4.20","consumeType":"洗浴"},
            {"dealDate":"2026-05-01 10:15:16","dealMoney":"-0.01","afterMoney":"9.99","dealMark":"热水器"},
            {"time":"2026-04-01 11:15:16","upMoney":10,"description":"充值","afterMoney":12},
            {"upMoney":0,"upLeadMoney":"0.5","opName":"退款"},
            {"xfMoney":"1.001","areaName":"浴室"}
        ]"""
        val ledger = BathBilling.logistics(Json.parseToJsonElement(rows), 1, 9L)
        assertEquals(listOf(-15L, -1L, 1000L, 50L, null), ledger.bills.map { it.amountFen })
        assertEquals(999L, ledger.balanceFen)
        assertEquals(BathBalanceSource.LAST_TRANSACTION, ledger.balanceSource)
        assertEquals(BathBillKind.REFUND, ledger.bills[3].kind)
        assertEquals("1970-01-01 08:00:00", bathDate(0))
        val direct = BathBilling.logistics(Json.parseToJsonElement("""{"balance":"0.00","list":$rows}"""), 1, 8L)
        assertEquals(0L, direct.balanceFen)
        assertEquals(BathBalanceSource.WALLET, direct.balanceSource)
        val data = BathDashboard(BathLogistics(BathAccountStatus.SIGNED_IN, ledger = ledger))
        assertTrue(data.headline().isLowBalance)
        assertTrue(data.copy(alerts = BathAlerts(true, 999)).headline().isLowBalance)
        assertFalse(data.copy(alerts = BathAlerts(false, 999)).headline().isLowBalance)
        assertFalse(data.copy(alerts = BathAlerts(true, 998)).headline().isLowBalance)
        assertFalse(BathDashboard().headline().isLowBalance)
        assertTrue(BathDashboard(dryer = BathDryer(BathAccountStatus.SIGNED_IN, ledger = direct)).headline().isLowBalance)
    }
}
