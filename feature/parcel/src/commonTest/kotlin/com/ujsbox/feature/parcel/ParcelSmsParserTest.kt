package com.ujsbox.feature.parcel

import kotlin.test.*

class ParcelSmsParserTest {
    private fun parse(text: String) = ParcelSmsParser.parse(text)
    private fun codes(text: String) = parse(text).map { it.pickupCode }

    @Test fun codeListsAndHyphenNormalization() {
        assertEquals(listOf("1-2-3456", "1-2-3457", "A-12-345", "051504"),
            codes("【菜鸟驿站】取件码分别为：1-2-3456、1-2-3457，A-12-345, -051504-，请及时取件"))
        assertEquals(listOf("12-3-4567", "3-4-7788"), codes("12-3-4567、3－4－7788"))
        assertEquals(listOf("AB12", "12345678"), codes("凭ab12取件，另一个提货码是12345678"))
        for (keyword in listOf("取件码", "提货码", "提货号", "取货码", "签收码", "凭", "操作码", "快件码", "包裹码")) {
            assertEquals(listOf("0012"), codes("$keyword 0012"))
        }
    }

    @Test fun separatesMessagesAndRecognizesCampusStationAndCourier() {
        val drafts = parse("""
            【中通快递】包裹已到江苏大学西山A区菜鸟驿站，请凭1-2-3456取件
            【顺丰速运】东山快递点 取件码：009988【京东快递】三江驿站 提货码:JD98
            【圆通速递】江苏大学京江B区快递柜
            取件码：A-12-345
        """.trimIndent())
        assertEquals(listOf("中通快递", "顺丰速运", "京东快递", "圆通速递"), drafts.map { it.courier })
        assertEquals(listOf("江苏大学西山A区菜鸟驿站", "东山快递点", "三江驿站", "江苏大学京江B区快递柜"),
            drafts.map { it.stationName })
    }

    @Test fun detectsKnownStationsAndCouriers() {
        for (name in listOf("菜鸟驿站", "妈妈驿站", "兔喜驿站", "兔喜生活", "丰巢", "中邮速递易", "近邻宝",
                "京东驿站", "学府路快递点", "G区驿站", "江苏大学东门快递柜")) {
            assertEquals(name, parse("到$name 凭345678取件").single().stationName)
        }
        for (name in listOf("韵达快递", "申通快递", "德邦快递", "极兔速递", "中国邮政", "菜鸟速递")) {
            assertEquals(name, parse("【$name】取件码 4321").single().courier)
        }
        assertEquals("中国邮政", parse("【EMS】操作码:2233").single().courier)
    }

    @Test fun compartmentIsDistinctFromCodeAndFreePeriods() {
        assertEquals("7号柜 23-32", parse("丰巢7号柜23-32格口，凭123456领取，36小时内免费").single().shelfOrLocker)
        assertEquals("4号柜", parse("四号柜，凭234567取件，24小时免费，3天后2元").single().shelfOrLocker)
        assertEquals("12号柜", parse("十二号柜，请凭123456领取").single().shelfOrLocker)
        assertEquals("", parse("请凭3-4-7788领取，24小时免费").single().shelfOrLocker)
        assertTrue(parse("丰巢7号柜23-32格口，36小时免费").isEmpty())
    }

    @Test fun excludesUnrelatedOrSensitiveMessages() {
        assertTrue(parse("您的验证码为：\n123456").isEmpty())
        for (noise in listOf("验证码", "动态码", "校验码", "动态密码", "已签收", "已取件", "已代收完成", "已出库")) {
            assertEquals(listOf("2222"), codes("$noise 请凭123456取件\n取件码2222"))
        }
        for (noise in listOf("取件码12345678901", "运单号12345678", "取件码ABCDEF", "取件码1234元",
                "取件码36小时", "取件码24小时免费", "凭3天", "取件码2元", "客服电话12345678", "")) {
            assertTrue(parse(noise).isEmpty(), noise)
        }
    }

    @Test fun supportsWrappedLabelsAndStationMessagesWithoutLeakingContext() {
        assertEquals(listOf("1234", "1-2-3456", "4200"), codes("【取件码】1234\n【菜鸟驿站】 1-2-3456\n取件码：4200"))
        assertEquals("江苏大学东山C区", parse("【京东快递】江苏大学东山C区，取件码：\n1234").single().stationName)
        assertEquals("", parse("东山驿站\n\n取件码1234").single().stationName)
        assertEquals("菜鸟驿站", parse("菜鸟驿站收到您的京东快递，凭1234取件").single().stationName)
    }

    @Test fun extractsCampusSegmentedCodeAndEmbeddedWaybillWhileRejectingDates() {
        val draft = parse("【菜鸟驿站】您的京东快递已到江苏大学京江楼菜鸟驿站，凭101-4-7005到驿站取件，运单号 JD0274468459819").single()
        assertEquals("101-4-7005", draft.pickupCode)
        assertEquals("京东快递", draft.courier)
        assertEquals("JD0274468459819", draft.waybillNo)
        assertTrue(draft.stationName.contains("菜鸟驿站"))

        assertTrue(parse("【菜鸟驿站】2026-12-23 系统升级通知，暂不营业").isEmpty())
    }
}
