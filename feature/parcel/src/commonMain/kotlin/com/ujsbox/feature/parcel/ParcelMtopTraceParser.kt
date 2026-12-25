package com.ujsbox.feature.parcel

import com.ujsbox.feature.parcel.ParcelMtopJson.resolveCourierName
import com.ujsbox.feature.parcel.ParcelMtopJson.stringField
import com.ujsbox.feature.parcel.ParcelMtopJson.unwrapNestedPayload
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

internal object ParcelMtopTraceParser {
    internal fun parseQueryAllTraceResponse(
        data: JsonObject,
        requestedWaybillNo: String,
        now: Long,
    ): WaybillSearchResult? {
        val unwrapped = unwrapNestedPayload(data)
        val resultList = (data["result"] as? JsonArray)
            ?: (unwrapped["result"] as? JsonArray)
            ?: return null
        if (resultList.isEmpty()) return null

        val matched = resultList.mapNotNull { it as? JsonObject }.firstOrNull { obj ->
            obj.stringField("mailNo")?.equals(requestedWaybillNo, ignoreCase = true) == true
        } ?: (resultList.firstOrNull() as? JsonObject) ?: return null

        val resolvedWaybill = matched.stringField("mailNo")?.trim()?.takeIf { it.isNotEmpty() }
            ?: requestedWaybillNo
        val cpObj = matched["cp"] as? JsonObject
        val courier = resolveCourierName(
            cpName = cpObj?.stringField("cpName") ?: cpObj?.stringField("name"),
            cpCode = cpObj?.stringField("cpCode") ?: cpObj?.stringField("code"),
            waybillNo = resolvedWaybill,
        )

        // fullTraceDetail in queryalltrace is chronological (oldest -> newest); reverse to newest first.
        val rawTraces = (matched["fullTraceDetail"] as? JsonArray).orEmpty()
            .mapNotNull { el ->
                val node = el as? JsonObject ?: return@mapNotNull null
                val desc = node.stringField("standerdDesc")?.trim()
                    ?: node.stringField("desc")?.trim()
                    ?: node.stringField("description")?.trim().orEmpty()
                val time = node.stringField("time")?.trim()
                    ?: node.stringField("formatTime")?.trim().orEmpty()
                val rawAction = node.stringField("actionName")?.trim()
                    ?: node.stringField("statusDesc")?.trim()
                    ?: node.stringField("action")?.trim().orEmpty()
                if (desc.isEmpty() && rawAction.isEmpty()) return@mapNotNull null
                WaybillTraceNode(
                    actionDesc = formatTraceActionLabel(rawAction, desc),
                    formatTime = time,
                    detail = desc,
                )
            }
            .reversed()

        val pkgStatusObj = matched["packageStatus"] as? JsonObject
        val statusCode = pkgStatusObj?.stringField("newStatusCode")?.trim().orEmpty()
        val statusDesc = pkgStatusObj?.stringField("statusDesc")?.trim()
            ?: pkgStatusObj?.stringField("status")?.trim()
            ?: pkgStatusObj?.stringField("desc")?.trim().orEmpty()
        val latestDesc = rawTraces.firstOrNull()?.detail.orEmpty()
        val recentTraceText = rawTraces.take(3).joinToString(" ") { it.detail }
        val combinedStatus = "$statusCode $statusDesc ${rawTraces.firstOrNull()?.actionDesc.orEmpty()}".uppercase()

        val spObj = matched["serviceProvider"] as? JsonObject
        val spType = spObj?.stringField("type")?.trim().orEmpty()
        val spName = spObj?.stringField("providerName")?.trim().orEmpty()
        val extAttrObj = matched["extPackageAttr"] as? JsonObject
        val featuresObj = matched["features"] as? JsonObject
        val pickupCodeKeys = listOf("deliveryCode", "pickupCode", "pickUpCode", "authCode", "takeCode", "fetchCode")
        val spDeliveryCode = listOfNotNull(spObj, extAttrObj, featuresObj, matched)
            .firstNotNullOfOrNull { container ->
                pickupCodeKeys.firstNotNullOfOrNull { key ->
                    container.stringField(key)?.trim()?.takeIf { it.isNotEmpty() && it.any(Char::isDigit) }
                }
            }
            .orEmpty()
        val fetcherAddress = matched.stringField("fetcherAddress")?.trim().orEmpty()

        // Extract pickup code from serviceProvider/attrs or top 5 trace descriptions (supports xxx-xx-xxxx campus codes).
        val tracePickupCode = if (spDeliveryCode.isEmpty()) {
            rawTraces.take(5).firstNotNullOfOrNull { node -> extractPickupCodeFromTrace(node.detail) }.orEmpty()
        } else ""
        val normalizedPickup = ParcelSmsParser.normalizeCode(spDeliveryCode).ifEmpty { tracePickupCode }

        val mentionsPersonalPickup = latestDesc.contains("本人签收") ||
            latestDesc.contains("已由本人") ||
            latestDesc.contains("已取件") ||
            latestDesc.contains("完成取件") ||
            latestDesc.contains("已出库") ||
            latestDesc.contains("已取走") ||
            latestDesc.contains("已领取") ||
            latestDesc.contains("客户已签收")
        val mentionsStationHold = spType == "2" || spType == "3" ||
            normalizedPickup.isNotEmpty() ||
            statusDesc.contains("待取") ||
            statusDesc.contains("代收") ||
            latestDesc.contains("驿站") ||
            latestDesc.contains("代收") ||
            latestDesc.contains("暂存") ||
            latestDesc.contains("快递柜") ||
            latestDesc.contains("自提") ||
            latestDesc.contains("取件码") ||
            latestDesc.contains("提货码")

        // JD and some couriers mark campus station handoff as SIGN + spType=2; treat as PENDING unless personal pickup.
        val isPickedUp = (
            statusCode.equals("SIGN", ignoreCase = true) ||
                statusCode.equals("SIGNED", ignoreCase = true) ||
                statusDesc.contains("已签收") ||
                latestDesc.contains("已签收")
            ) && (!mentionsStationHold || mentionsPersonalPickup)

        val isAtStationOrLocker = !isPickedUp && mentionsStationHold

        val resolvedStationName = spName
            .ifBlank { extractStationNameFromTrace(recentTraceText) }
            .ifBlank { fetcherAddress }

        val stationParcel = if (isAtStationOrLocker) {
            val resolvedStation = resolvedStationName.ifBlank { "驿站 / 代收点" }
            val displayCode = normalizedPickup.ifEmpty { "已到站 · 尾号${resolvedWaybill.takeLast(4)}" }
            OfficialParcelItem(
                externalId = matched.stringField("orderCode")?.trim()?.takeIf { it.isNotEmpty() } ?: resolvedWaybill,
                pickupCode = displayCode,
                waybillNo = resolvedWaybill,
                stationName = resolvedStation,
                courier = courier,
                shelfOrLocker = "",
                arrivedAtEpochMillis = now,
            )
        } else null

        if (rawTraces.isEmpty() && stationParcel == null && statusDesc.isEmpty()) {
            return null
        }

        val statusLabel = when {
            stationParcel != null -> "已到站 · 待取件"
            isPickedUp -> if (latestDesc.contains("完成取件") || latestDesc.contains("已取件")) "已取件"
            else statusDesc.ifBlank { "已签收" }
            statusDesc.isNotBlank() -> statusDesc
            rawTraces.isNotEmpty() -> rawTraces.first().actionDesc
            combinedStatus.contains("DELIVER") -> "派送中"
            else -> "运输中"
        }

        return WaybillSearchResult(
            waybillNo = resolvedWaybill,
            courier = courier,
            statusLabel = statusLabel,
            isPickedUp = isPickedUp,
            autoTrackOnArrival = false,
            stationParcel = stationParcel,
            stationAddress = resolvedStationName.ifBlank { fetcherAddress },
            traces = rawTraces,
        )
    }

    private val traceCodeKeywordPattern = Regex(
        """(?:取件码|提货码|取货码|签收码|提货号|操作码|凭码|凭)\s*(?:为|是)?\s*[:：#【\[（(]?\s*([A-Za-z0-9]{1,4}(?:-[A-Za-z0-9]{1,4}){1,2}|[A-Za-z0-9]{4,8})""",
    )
    private val traceCampusSegmentedCodePattern = Regex(
        """(?:^|[^\w-])([A-Za-z0-9]{1,4}-[A-Za-z0-9]{1,3}-[A-Za-z0-9]{2,6})(?=$|[^\w-])""",
    )
    private val traceDateLikePattern = Regex("""^(?:19|20)\d{2}-\d{1,2}-\d{1,2}$""")
    private val traceStationBracketPattern = Regex("""【([^】]{2,24}(?:驿站|代收|快递柜|自提|服务站|妈妈驿站|兔喜|丰巢|近邻宝))】""")

    internal fun formatTraceActionLabel(rawAction: String, desc: String): String {
        val trimmed = rawAction.trim()
        if (trimmed.any { it in '\u4E00'..'\u9FFF' }) return trimmed
        val upper = trimmed.uppercase()
        return when {
            upper.isEmpty() || upper == "OTHER" -> inferTraceAction(desc)
            upper == "TMS_STATION_IN" || upper == "STATION_IN" || upper == "ARRIVE_STATION" ->
                if (desc.contains("驿站") || desc.contains("代收") || desc.contains("暂存")) "已到站" else "到达站点"
            upper == "TMS_STATION_OUT" || upper == "STATION_OUT" || upper == "DEPART_STATION" -> "发出转运"
            upper.contains("TIME_STATION") || upper.contains("STA_IN") || upper.contains("CABINET") ->
                if (desc.contains("完成取件") || desc.contains("已取件")) "已取件"
                else if (desc.contains("离开") || desc.contains("发往")) "运输中"
                else "到达站点"
            upper.contains("AGENT_SIGN") ->
                if (desc.contains("完成取件") || desc.contains("已取件")) "已取件" else "待取件"
            upper == "SIGN" || upper == "TMS_SIGN" || upper == "SIGNED" ->
                if (desc.contains("完成取件") || desc.contains("已取件")) "已取件"
                else if (desc.contains("代收") || desc.contains("暂存")) "待取件"
                else "已签收"
            upper.contains("DELIVER") || upper.contains("DISPATCH") -> "派送中"
            upper.contains("GOT") || upper.contains("ACCEPT") || upper.contains("COLLECT") -> "已揽件"
            upper.contains("CONSIGN") || upper.contains("CREATE") -> "已发货"
            upper.contains("TRANSPORT") || upper.contains("TRANSIT") || upper.contains("DEPART") || upper.contains("ARRIVE") -> "运输中"
            else -> inferTraceAction(desc)
        }
    }

    private fun extractPickupCodeFromTrace(text: String): String {
        if (text.isBlank()) return ""
        traceCodeKeywordPattern.find(text)?.groupValues?.getOrNull(1)?.let { raw ->
            val normalized = ParcelSmsParser.normalizeCode(raw)
            if (normalized.any(Char::isDigit) && !traceDateLikePattern.matches(normalized)) return normalized
        }
        traceCampusSegmentedCodePattern.findAll(text).forEach { match ->
            val candidate = ParcelSmsParser.normalizeCode(match.groupValues[1])
            if (candidate.any(Char::isDigit) && !traceDateLikePattern.matches(candidate)) {
                return candidate
            }
        }
        return ParcelSmsParser.parse(text).firstOrNull()?.pickupCode.orEmpty()
    }

    private fun extractStationNameFromTrace(text: String): String {
        if (text.isBlank()) return ""
        traceStationBracketPattern.find(text)?.groupValues?.getOrNull(1)?.let { return it.trim() }
        return ParcelSmsParser.parse(text).firstOrNull()?.stationName.orEmpty()
    }

    private fun inferTraceAction(desc: String): String = when {
        desc.contains("完成取件") || desc.contains("已取件") -> "已取件"
        desc.contains("已签收") && !desc.contains("代收") && !desc.contains("暂存") -> "已签收"
        desc.contains("待取") || desc.contains("取件码") || desc.contains("取货码") || desc.contains("暂存") || desc.contains("代收") -> "待取件"
        desc.contains("派送") || desc.contains("派件") -> "派送中"
        desc.contains("揽收") || desc.contains("已收取件") || desc.contains("已收件") -> "已揽件"
        desc.contains("离开") || desc.contains("发往") -> "发出转运"
        desc.contains("已到达") -> "到达站点"
        else -> "运输中"
    }
}
