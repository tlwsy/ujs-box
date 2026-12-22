package com.ujsbox.feature.pangguai

import kotlinx.serialization.json.Json
import kotlin.test.*

class LaundryServicesTest {
    private fun read(json: String, type: String = "洗衣机") =
        LaundryServices.parse(Json.parseToJsonElement(json), type)

    @Test fun oldCachedSummaryStillDeserializesAndNewMetadataSurvivesCopies() {
        val old = Json.decodeFromString<LaundryDeviceSummary>(
            """{"deviceId":"2345","name":"A组团 10号","available":true,"remainingMinutes":null,"categoryLabel":"波轮"}"""
        )
        assertNull(old.categoryCode)
        assertTrue(LaundryServices.needsCategory(old))
        val updated = old.copy(categoryCode = "00").copy(isSaved = true)
        assertEquals("00", Json.decodeFromString<LaundryDeviceSummary>(Json.encodeToString(updated)).categoryCode)
    }

    @Test fun onlyKnownCycleCodesEnableValidPaidModesAndNeverOverrideDryerTiers() {
        val skus = Json.parseToJsonElement("""[
            {"skuId":"1","name":"单脱水","price":1,"unit":10},
            {"skuId":"2","name":"筒自洁","price":0,"unit":5},
            {"skuId":"bad/id","name":"大物洗 60min","price":5,"unit":60}
        ]""")
        for (code in listOf("00", "01", "02")) {
            val options = LaundryServices.parse(skus, "波轮", code)
            assertEquals(listOf(true, false, false), options.map { it.supportsSinglePayment })
            assertEquals("约 10 分钟", options.first().durationText)
            assertEquals(1, options.first().quoteItem?.quantity)
            assertNull(options.last().quoteItem)
        }
        for (code in listOf("04", "05", "08", "11", null, "0")) {
            assertTrue(LaundryServices.parse(skus, "其他", code).all { it.quoteItem == null && !it.supportsSinglePayment })
        }
        assertTrue(LaundryServices.parse(skus, "洗衣机", "04").all { it.quoteItem == null })
        val dryer = Json.parseToJsonElement("""[{"skuId":"1","name":"左侧","price":1,"unit":10,
            "extAttr":{"perPrice":[{"status":true,"time":2,"price":0.5}]}}]""")
        val tier = LaundryServices.parse(dryer, "吹风机", "00").single()
        assertEquals("2 分钟", tier.durationText)
        assertFalse(tier.supportsSinglePayment)
        for (code in listOf("04", "05", "08", "11", "99")) {
            val blocked = LaundryServices.parse(dryer, "吹风机", code).single()
            assertEquals("¥0.50", blocked.priceText)
            assertNull(blocked.quoteItem)
        }
    }

    @Test fun codedAndUnclassifiedOutletsKeepTheirOwnSortedTierTotalsAndQuantities() {
        val rows = Json.parseToJsonElement("""[
            {"skuId":"11","name":"左边1号","unit":1,"price":0.2,"feature":"左边1号吹风机",
             "extAttr":{"amount":{"perPrice":[
                {"time":5,"price":"0.80","status":1,"delFlag":0},
                {"time":1,"price":"0.17","status":true},
                {"time":0,"price":1,"status":true},
                {"time":241,"price":1,"status":true},
                {"time":2,"price":1,"status":0},
                {"time":3,"price":1,"status":1,"delFlag":1},
                {"time":4,"price":1,"status":"unknown"}
             ]}}},
            {"skuId":"22","name":"右边2号","price":0.2,"scanAvailable":true,
             "extAttr":"{\"scanAvailable\":false,\"perPrice\":[{\"time\":2,\"price\":0.35,\"status\":\"1\"}]}"},
            {"name":"停用","extAttr":{"scanAvailable":0,"perPrice":[{"time":3,"status":1}]}},
            {"name":"停用","extAttr":"{\"scanAvailable\":false,\"perPrice\":[{\"time\":3,\"status\":1}]}"},
            {"name":"停用","scanAvailable":false,"extAttr":{"scanAvailable":true,"perPrice":[{"time":3,"status":1}]}},
            {"name":"无档位","price":0.2,"extAttr":{"perPrice":[]}},
            {"name":"异常配置","price":0.2,"extAttr":{"amount":{"perPrice":{}}}}
        ]""")
        for (code in listOf("03", null, "02")) {
            val options = LaundryServices.parse(rows, "", code)
            assertEquals(listOf("左边1号", "左边1号", "右边2号"), options.map { it.title })
            assertEquals(listOf("1 分钟", "5 分钟", "2 分钟"), options.map { it.durationText })
            assertEquals(listOf("¥0.17", "¥0.80", "¥0.35"), options.map { it.priceText })
            assertEquals(listOf("11", "11", "22"), options.map { it.quoteItem?.id })
            assertEquals(listOf(1, 5, 2), options.map { it.quoteItem?.quantity })
            assertTrue(options.all { it.supportsSinglePayment && it.detailText.isEmpty() })
            assertEquals(if (code == "02") listOf(1, 5, 2) else listOf(0, 0, 0), options.map { it.pickupMinutes })
        }
    }

    @Test fun missingAndNullStatusKeepTiersWhileDisabledDeletedAndMalformedTiersStayHidden() {
        val rows = Json.parseToJsonElement("""[{"skuId":"1","name":"左侧","price":0.2,"extAttr":{"perPrice":[
            {"time":5,"price":0.8,"status":null},
            {"time":1,"price":0.17},
            {"time":2,"price":0.3,"status":false},
            {"time":3,"price":0.4,"status":"0"},
            {"time":4,"price":0.6,"delFlag":true},
            {"time":6,"price":1,"status":{}}
        ]}}]""")
        val options = LaundryServices.parse(rows, "", "03")
        assertEquals(listOf("1 分钟", "5 分钟"), options.map { it.durationText })
        assertEquals(listOf("¥0.17", "¥0.80"), options.map { it.priceText })
        assertTrue(options.all { it.supportsSinglePayment && it.quoteItem?.isTier == true })
    }

    @Test fun missingTiersAndInvalidQuantitiesCannotBecomePaidOutletModes() {
        val base = Json.parseToJsonElement("""[{"skuId":"1","name":"左侧","unit":1,"price":0.2}]""")
        assertFailsWith<IllegalArgumentException> { LaundryServices.parse(base, "", "03") }
        assertNull(WasherItem.from("1", "0.20", 0))
        assertNull(WasherItem.from("1", "0.20", 241))
        assertNull(WasherItem.from("1", "0.20", quantity = 2, isTier = false))
        assertEquals(240, WasherItem.from("1", "0.20", 240)?.quantity)
        val free = read("""[{"skuId":"1","name":"左侧","price":0.2,
            "extAttr":{"perPrice":[{"status":true,"time":5,"price":0}]}}]""", "吹风机").single()
        assertEquals("¥0.00", free.priceText)
        assertFalse(free.supportsSinglePayment)
    }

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
