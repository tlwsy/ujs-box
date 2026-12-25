package com.ujsbox.feature.parcel

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

internal object ParcelMtopJson {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val RISK_MARKERS = listOf(
        "RGV587", "FAIL_SYS_USER_VALIDATE", "PUNISH", "BAXIA", "DENY", "ANTI", "VERIFY",
    )
    private val SESSION_EXPIRED_MARKERS = listOf(
        "FAIL_SYS_SESSION_EXPIRED", "ERR_SID_INVALID", "FAIL_SYS_ILEGAL_ACCESS",
        "FAIL_SYS_ILLEGAL_ACCESS", "SESSION_EXPIRED", "NO_LOGIN", "NOT_LOGIN",
        "FAIL_SYS_TOKEN_EMPTY", "FAIL_SYS_TOKEN_EXOIRED", "FAIL_SYS_TOKEN_EXPIRED",
    )

    internal fun parseMtopEnvelope(rawBody: String): JsonObject? {
        val trimmed = rawBody.trim()
        val candidate = if (trimmed.startsWith("{")) {
            trimmed
        } else {
            val start = trimmed.indexOf('{')
            val end = trimmed.lastIndexOf('}')
            if (start >= 0 && end > start) trimmed.substring(start, end + 1) else return null
        }
        return runCatching { json.parseToJsonElement(candidate).jsonObject }.getOrNull()
    }

    internal fun classifyMtopFailure(combinedRetUpper: String): ParcelMtopResult<Nothing> {
        if (RISK_MARKERS.any { it in combinedRetUpper }) {
            return ParcelMtopResult.RiskControlRequired("触发淘宝安全验证，请点击完成验证后自动恢复")
        }
        if (SESSION_EXPIRED_MARKERS.any { it in combinedRetUpper }) {
            return ParcelMtopResult.SessionExpired("淘宝登录会话已失效，请重新登录")
        }
        return ParcelMtopResult.TransientFailure("官方接口暂不可用，请点击重试")
    }

    internal fun unwrapNestedPayload(data: JsonObject): JsonObject {
        for (key in listOf("result", "data", "model")) {
            when (val child = data[key]) {
                is JsonObject -> return child
                is JsonPrimitive -> {
                    val parsed = child.contentOrNull?.let(::parseMtopEnvelope)
                    if (parsed != null) return parsed
                }
                else -> Unit
            }
        }
        return data
    }

    internal fun resolveCourierName(cpName: String?, cpCode: String?, waybillNo: String): String {
        val explicit = cpName?.trim().orEmpty()
        if (explicit.isNotEmpty() && !explicit.equals("null", ignoreCase = true)) return explicit
        val code = cpCode?.trim()?.uppercase().orEmpty()
        val waybill = waybillNo.uppercase()
        return when {
            code.contains("JD") || waybill.startsWith("JD") -> "京东物流"
            code.contains("SF") || waybill.startsWith("SF") -> "顺丰速运"
            code.contains("YT") || waybill.startsWith("YT") -> "圆通速递"
            code.contains("ZTO") || code == "ZT" || waybill.startsWith("ZT") -> "中通快递"
            code.contains("STO") || code == "ST" || waybill.startsWith("77") -> "申通快递"
            code.contains("YUNDA") || code == "YD" -> "韵达快递"
            code.contains("JT") || waybill.startsWith("JT") -> "极兔速递"
            code.contains("EMS") || waybill.startsWith("EA") || waybill.startsWith("EB") -> "EMS"
            code.contains("DB") || code.contains("DEPPON") || waybill.startsWith("DPK") -> "德邦快递"
            code.contains("POST") -> "中国邮政"
            else -> "菜鸟驿站"
        }
    }

    internal fun JsonObject.stringField(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    internal fun JsonObject.longField(key: String): Long? {
        val p = this[key] as? JsonPrimitive ?: return null
        return p.longOrNull ?: p.contentOrNull?.toLongOrNull()
    }

    internal fun JsonObject.epochMillisField(key: String): Long? {
        val raw = longField(key) ?: return null
        if (raw <= 0L) return null
        return if (raw < 10_000_000_000L) raw * 1_000L else raw
    }
}
