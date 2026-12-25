package com.ujsbox.feature.parcel

/** Parses only text explicitly supplied by the caller. No clipboard, SMS permissions or logging. */
object ParcelSmsParser {
    private val reject = Regex("验证码|动态码|校验码|动态密码|已签收|已取件|已代收完成|已出库|已取走|已领取")
    private val keyword = Regex(
        """(?:取件码|提货码|提货号|取货码|签收码|操作码|快件码|包裹码|取件号|取件密码|取货号|凭)】?\s*(?:分别)?(?:为|是)?[\s:：#【\[（(]*"""
    )
    private val separator = Regex("""\s*[,，、;；]\s*""")
    private val token = Regex("""-*(?:[A-Za-z0-9]+-){0,2}[A-Za-z0-9]+-*""")
    private val units = Regex("""\s*(?:小时|分钟|天|元|块|日|时|号柜|格口|格子|件快递|个包裹)""")
    private val segmented = Regex("""[A-Z0-9]{1,4}(?:-[A-Z0-9]{1,4})?-[A-Z0-9]{2,8}""")
    private val plain = Regex("[A-Z0-9]{4,8}")
    private val pickupInstruction = Regex("取件|提货|取货|领取")
    private val stationCode = Regex("""(?:^|[\s，,：:【（(])([A-Za-z0-9]{1,4}-[A-Za-z0-9]{1,3}-[A-Za-z0-9]{2,6})(?=$|[\s】）),，。]|取件|取货|到|或)""")
    private val dateLike = Regex("""^(?:19|20)\d{2}-\d{1,2}-\d{1,2}$""")
    private val embeddedWaybill = Regex(
        """(?:(?:运单号?|快递单号|物流单号|单号)\s*[:：#]?\s*([A-Za-z]{0,5}\d{7,25}[A-Za-z0-9]{0,4})|\b((?:JD[A-Z]{0,3}|SF|YT|ZT|ST|YD|JT|DPK|EA|EB|EC|EE|EG|EJ|EM|EP|EX|EY|EZ|KK|TT|HT|BS|CN)\d{8,22})\b)""",
        RegexOption.IGNORE_CASE,
    )
    private val phoneNumber = Regex("""^1[3-9]\d{9}$""")
    private val locker = Regex("""([零〇一二两三四五六七八九十]{1,3}|\d{1,3})\s*号柜""")
    private val slot = Regex("""(\d{1,4}(?:-\d{1,4})?)\s*(?:号?格口|号?格子|号格)""")
    private val shelf = Regex("""(?:货架|架位)\s*[:：]?\s*([A-Za-z0-9]{1,4}(?:-[A-Za-z0-9]{1,4}){0,2})""")
    private val couriers = listOf(
        "京东快递" to "京东(?:快递|物流)?", "顺丰速运" to "顺丰(?:速运|快递)?",
        "中通快递" to "中通", "圆通速递" to "圆通", "韵达快递" to "韵达",
        "申通快递" to "申通", "极兔速递" to "极兔", "中国邮政" to "中国邮政|邮政快递|EMS",
        "德邦快递" to "德邦", "菜鸟速递" to "菜鸟速递|丹鸟", "百世快递" to "百世",
        "跨越速运" to "跨越",
    ).map { (name, pattern) -> name to Regex(pattern, RegexOption.IGNORE_CASE) }
    private const val BRAND = "菜鸟驿站|妈妈驿站|兔喜(?:生活[+]?|驿站)|丰巢(?:智能)?(?:快递柜)?|中邮速递易|近邻宝|京东(?:驿站|快递)|顺丰(?:速运|驿站)?"
    private const val CAMPUS = "江苏大学|学府路|西山|东山|三江|京江|[A-Ga-g]区|[东西南北]门"
    private val campusStation = Regex(
        """(?:$CAMPUS)(?:[东西南北中大小新老第路校区宿舍学生公寓楼栋号门旁侧店一二三四五六七八九十A-Ga-g0-9 ]|江苏大学|学府路|西山|东山|三江|京江){0,20}?(?:$BRAND|快递点|快递柜|驿站|服务站|快递站)"""
    )
    private val campus = Regex("""(?:$CAMPUS)(?:西山|东山|三江|京江)?(?:[东西南北]门|[A-Ga-g]区|[0-9]{1,3}号?楼)?""")
    private val brand = Regex(BRAND)
    private val messageStart = Regex("""(?=【(?:菜鸟|中通|圆通|韵达|顺丰|申通|极兔|邮政|中国邮政|京东|德邦|丰巢|兔喜|妈妈|近邻宝|EMS))""")
    private val dashes = Regex("[－—–‐‑﹣]")

    internal fun normalizeCode(raw: String): String =
        dashes.replace(raw.trim(), "-").trim('-').uppercase()

    fun parse(rawText: String): List<ParsedParcelDraft> {
        val drafts = mutableListOf<ParsedParcelDraft>()
        var context = ""
        var rejectContinuation = false
        for (line in dashes.replace(rawText, "-").lineSequence()) {
            if (line.isBlank()) {
                context = ""
                rejectContinuation = false
                continue
            }
            for (part in messageStart.split(line.trim())) {
                val text = part.trim()
                if (text.isEmpty()) continue
                if (reject.containsMatchIn(text)) {
                    context = ""
                    rejectContinuation = true
                    continue
                }
                val bareContinuation = rejectContinuation && !keyword.containsMatchIn(text) && token.matches(text)
                rejectContinuation = false
                if (bareContinuation) continue
                val codes = codesIn(text)
                if (codes.isEmpty()) {
                    context = text
                    continue
                }
                val message = if (text.startsWith('【') && !text.startsWith("【取件码")) text else "$context $text"
                context = ""
                val station = stationIn(message)
                val courier = couriers.firstOrNull { it.second.containsMatchIn(message) }?.first.orEmpty()
                val location = locationIn(message)
                val waybill = if (codes.size == 1) waybillIn(message) else ""
                codes.forEach { drafts += ParsedParcelDraft(it, station, courier, location, waybill) }
            }
        }
        return drafts
    }

    private fun codesIn(text: String): List<String> {
        val starts = keyword.findAll(text).map { it.range.last + 1 }.toList()
        val codes = mutableListOf<String>()
        for (start in starts.ifEmpty { listOf(0) }) {
            var pos = start
            while (true) {
                val match = token.matchAt(text, pos) ?: break
                pos = match.range.last + 1
                val code = normalizeCode(match.value)
                if ((!plain.matches(code) && !segmented.matches(code)) || code.none { it in '0'..'9' }) break
                if (units.matchesAt(text, pos)) break
                codes += code
                pos = (separator.matchAt(text, pos)?.range?.last ?: break) + 1
            }
            // Without an explicit keyword, accept only a bare list or a code followed by a pickup instruction.
            if (starts.isEmpty() && pos != text.length && !pickupInstruction.matchesAt(text, pos)) {
                if (!brand.containsMatchIn(text) && !campusStation.containsMatchIn(text)) return emptyList()
                return stationCode.findAll(text)
                    .map { normalizeCode(it.groupValues[1]) }
                    .filterNot { dateLike.matches(it) }
                    .toList()
            }
        }
        return codes
    }

    private fun stationIn(text: String): String {
        campusStation.find(text)?.let { return it.value }
        val address = campus.find(text)?.value
        val stations = brand.findAll(text).map { it.value }.toList()
        val station = stations.lastOrNull { it != "京东快递" && it != "顺丰速运" && it != "顺丰" }
            ?: stations.lastOrNull()?.takeIf { address == null }
        return listOfNotNull(address, station).joinToString("")
    }

    private fun waybillIn(text: String): String {
        val match = embeddedWaybill.find(text) ?: return ""
        val candidate = (match.groupValues[1].ifBlank { match.groupValues[2] }).trim().uppercase()
        return if (candidate.isNotEmpty() && !phoneNumber.matches(candidate)) candidate else ""
    }

    private fun locationIn(text: String): String {
        val cabinet = locker.find(text)?.groupValues?.get(1)?.let { lockerNumber(it) + "号柜" }
        val compartment = slot.find(text)?.groupValues?.get(1)
        val rack = shelf.find(text)?.groupValues?.get(1)?.let { "货架$it" }
        return listOfNotNull(cabinet, compartment, rack).joinToString(" ")
    }

    private fun lockerNumber(raw: String): String {
        if (raw.first().isDigit()) return raw
        fun digits(s: String) = s.replace('两', '二').replace('〇', '零').map { "零一二三四五六七八九".indexOf(it) }.joinToString("")
        if ('十' !in raw) return digits(raw)
        return digits(raw.substringBefore('十')).ifEmpty { "1" } + digits(raw.substringAfter('十')).ifEmpty { "0" }
    }
}
