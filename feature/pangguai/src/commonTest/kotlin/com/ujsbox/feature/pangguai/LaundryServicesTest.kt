package com.ujsbox.feature.pangguai

import kotlinx.serialization.json.Json
import kotlin.test.*

class LaundryServicesTest {
    private fun read(json: String, type: String = "洗衣机") =
        LaundryServices.parse(Json.parseToJsonElement(json), type)

    @Test fun decimalYuanAndModeDurationsAreNotDiscountsOrOrderEstimates() {
        val result = read("""[
            {"name":"筒自洁","price":"0.00","unit":"5","scanAvailable":true,"feature":"清洁保养"},
            {"name":"标准洗","price":4,"discountPrice":1.50,"unit":35},
            {"name":"大物洗60min","price":5.0,"unit":"60"},
            {"name":"停用","price":"3.00","unit":12,"scanAvailable":false},
            {"name":"无库存","stockState":0}
        ]""")
        assertEquals(listOf("筒自洁", "标准洗", "大物洗"), result.map { it.title })
        assertEquals(listOf("¥0.00", "¥4.00", "¥5.00"), result.map { it.priceText })
        assertEquals(listOf(5, 35, 60), result.map { it.pickupMinutes })
        assertEquals("清洁保养", result.first().detailText)
        assertEquals("约 35 分钟", result[1].durationText)
    }

    @Test fun outletsRetainTheirOwnActiveTiersNotTheBaseRateOrRealTimeField() {
        val options = read("""[
          {"name":"左边1号","price":0.2,"unit":1,
           "extAttr":{"amount":{"perPrice":[
             {"status":true,"delFlag":false,"price":0.17,"time":1,"realTime":3},
             {"status":true,"delFlag":false,"price":"0.8","time":5,"realTime":10},
             {"status":false,"delFlag":false,"price":4,"time":20},
             {"status":true,"delFlag":true,"price":5,"time":25}
           ]}}},
          {"name":"右边2号","price":"0.2",
           "extAttr":"{\"perPrice\":[{\"time\":3,\"price\":0.5,\"status\":true}]}"},
          {"name":"异常配置","extAttr":"{\"abc\""}
        ]""", "吹风机")
        assertEquals(listOf("左边1号", "左边1号", "右边2号"), options.map { it.title })
        assertEquals(listOf("1 分钟", "5 分钟", "3 分钟"), options.map { it.durationText })
        assertEquals(listOf("¥0.17", "¥0.80", "¥0.50"), options.map { it.priceText })
        assertTrue(options.all { it.pickupMinutes == 0 })
    }

    @Test fun uncertainPricesAndUnitsDoNotBecomeFreeOrStartable() {
        for (value in listOf("-0.1", "1e2", "0.001", "invalid", "")) {
            val invalid = read("""[{"name":"洗衣","unit":999,"price":"$value"}]""").single()
            assertEquals("价格待确认", invalid.priceText)
            assertEquals(0, invalid.pickupMinutes)
        }
        val unknown = read("""[{"name":"服务","unit":2,"price":"3"}]""", "其他").single()
        assertTrue(unknown.durationText.isEmpty())
        assertEquals(0, unknown.pickupMinutes)
        assertFailsWith<IllegalArgumentException> { read("""[{"name":"右边2号","price":1}]""", "吹风机") }
        assertFailsWith<IllegalArgumentException> { read("""{"wrong":true}""") }
        assertTrue(read("[]").isEmpty())
    }
}
