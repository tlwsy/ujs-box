package com.ujsbox.feature.parcel

/**
 * Extracts a clean courier waybill number from direct user input or pasted order/SMS text.
 * Supports JD, SF, ZTO, YTO, STO, Yunda, J&T, EMS, Deppon, China Post, and generic 8-30 char codes.
 */
object ParcelWaybillParser {
    private val explicitLabelPattern = Regex(
        """(?:运单号?|快递单号|物流单号|单号|waybill|mailNo)\s*[:：#]?\s*([A-Za-z]{0,5}\d{7,25}[A-Za-z0-9]{0,4})""",
        RegexOption.IGNORE_CASE,
    )
    private val knownPrefixPattern = Regex(
        """\b((?:JD[A-Z]{0,3}|SF|YT|ZT|ST|YD|JT|DPK|EA|EB|EC|EE|EG|EJ|EM|EP|EX|EY|EZ|KK|TT|HT|BS|CN)\d{8,22})\b""",
        RegexOption.IGNORE_CASE,
    )
    private val genericNumericPattern = Regex("""\b(\d{10,22})\b""")
    private val pureWaybillPattern = Regex("""^[A-Za-z0-9-]{6,32}$""")
    private val phoneNumberPattern = Regex("""^1[3-9]\d{9}$""")

    fun extractWaybillNo(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val compact = trimmed.replace(" ", "")
        if (pureWaybillPattern.matches(compact) && !phoneNumberPattern.matches(compact) && compact.any(Char::isDigit)) {
            return compact.uppercase()
        }
        explicitLabelPattern.find(trimmed)?.groupValues?.getOrNull(1)?.let { candidate ->
            if (!phoneNumberPattern.matches(candidate)) return candidate.uppercase()
        }
        knownPrefixPattern.find(trimmed)?.groupValues?.getOrNull(1)?.let { candidate ->
            return candidate.uppercase()
        }
        genericNumericPattern.findAll(trimmed)
            .map { it.groupValues[1] }
            .firstOrNull { !phoneNumberPattern.matches(it) }
            ?.let { return it }
        return ""
    }
}
