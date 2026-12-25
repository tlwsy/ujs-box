package com.ujsbox.feature.parcel

import com.ujsbox.feature.parcel.ParcelMtopJson.classifyMtopFailure
import com.ujsbox.feature.parcel.ParcelMtopJson.epochMillisField
import com.ujsbox.feature.parcel.ParcelMtopJson.longField
import com.ujsbox.feature.parcel.ParcelMtopJson.parseMtopEnvelope
import com.ujsbox.feature.parcel.ParcelMtopJson.resolveCourierName
import com.ujsbox.feature.parcel.ParcelMtopJson.stringField
import com.ujsbox.feature.parcel.ParcelMtopJson.unwrapNestedPayload
import com.ujsbox.feature.parcel.ParcelMtopTraceParser.parseQueryAllTraceResponse
import io.ktor.client.request.get
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

internal object ParcelMtopWaybillParser {
    /** Parses raw MTOP envelope or data JSON for waybill lookup returned by silent extraction. */
    internal fun parseRawWaybillJson(
        rawJson: String,
        requestedWaybillNo: String,
        now: Long,
    ): ParcelMtopResult<WaybillSearchResult?> {
        val root = parseMtopEnvelope(rawJson)
            ?: return ParcelMtopResult.TransientFailure("运单查询响应格式异常，请点击重试")
        val ret = (root["ret"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        if (ret.isNotEmpty() && ret.none { it.startsWith("SUCCESS::", ignoreCase = true) }) {
            return classifyMtopFailure(ret.joinToString(";").uppercase())
        }
        val dataObj = (root["data"] as? JsonObject) ?: root
        val parsed = parseWaybillSearchResponse(dataObj, requestedWaybillNo, now)
            ?: parseQueryAllTraceResponse(dataObj, requestedWaybillNo, now)
        return ParcelMtopResult.Success(parsed)
    }

    internal fun parseWaybillSearchResponse(
        data: JsonObject,
        requestedWaybillNo: String,
        now: Long,
    ): WaybillSearchResult? {
        val payload = unwrapNestedPayload(data)
        val autoTrack = (payload["trackPkg"] as? JsonPrimitive)?.booleanOrNull ?: false
        val trajectory = (payload["logisticsTrajectoryResponse"] as? JsonObject)
            ?: (data["logisticsTrajectoryResponse"] as? JsonObject)
        val traces = (trajectory?.get("trackInfoList") as? JsonArray)
            ?.mapNotNull { el ->
                val node = el as? JsonObject ?: return@mapNotNull null
                val desc = node.stringField("description")?.trim().orEmpty()
                val action = node.stringField("actionCodeDesc")?.trim().orEmpty()
                val time = node.stringField("formatTime")?.trim()
                    ?: node.stringField("time")?.trim().orEmpty()
                if (desc.isEmpty() && action.isEmpty()) return@mapNotNull null
                WaybillTraceNode(
                    actionDesc = action.ifEmpty { "物流更新" },
                    formatTime = time,
                    detail = desc,
                )
            }.orEmpty()

        val stationEntries = (payload["stationMessageAndPackages"] as? JsonArray)
            ?: (data["stationMessageAndPackages"] as? JsonArray)
        var stationParcel: OfficialParcelItem? = null
        var stationAddress = ""
        var stationOfficeTime = ""
        var stationCourierCode: String? = null
        var stationPackageStatus: String? = null
        var isPickedUp = false
        var matchedAnyStationWaybill = false

        fun extractWaybillFromObject(
            wb: JsonObject,
            stationName: String,
            addr: String,
            office: String,
        ) {
            matchedAnyStationWaybill = true
            stationAddress = addr.ifBlank { stationAddress }
            stationOfficeTime = office.ifBlank { stationOfficeTime }
            stationCourierCode = wb.stringField("upCpCode")
                ?: wb.stringField("cpCode")
                ?: stationCourierCode
            stationPackageStatus = wb.stringField("packageStatus")?.trim()?.takeIf { it.isNotEmpty() }
                ?: stationPackageStatus
            val rawWaybill = wb.stringField("waybillNo")?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: wb.stringField("mailNo")?.trim()?.takeIf { it.isNotEmpty() }
                ?: requestedWaybillNo
            val rawPickup = wb.stringField("pickupCode")?.trim().orEmpty()
            val normalizedPickup = ParcelSmsParser.normalizeCode(rawPickup)
            val displayCode = when {
                normalizedPickup.isNotEmpty() -> normalizedPickup
                rawWaybill.isNotEmpty() -> "身份码出库 · ${rawWaybill.takeLast(6)}"
                else -> ""
            }
            val outbound = wb.stringField("outboundStatus").orEmpty().uppercase()
            val statusStr = wb.stringField("packageStatus").orEmpty()
            val statusNum = wb.longField("status")
            // Official p_school-search-ssr-index.js: se=["4","-6","3500"] or (status=="2300" && outboundStatus==1)
            val picked = outbound == "OUT" || outbound == "PICKED_UP" ||
                statusNum == 4L || statusNum == -6L || statusNum == 3500L ||
                (statusNum == 2300L && outbound == "1") ||
                statusStr.contains("已签收") || statusStr.contains("已出库") || statusStr.contains("已取件")
            isPickedUp = picked
            if (displayCode.isNotEmpty() && !picked) {
                val courier = resolveCourierName(
                    cpName = wb.stringField("cpName") ?: wb.stringField("companyName"),
                    cpCode = stationCourierCode,
                    waybillNo = rawWaybill,
                )
                val shelf = wb.stringField("shelfNo")?.trim()?.takeIf { it.isNotEmpty() }
                    ?: wb.stringField("upCode")?.trim()?.takeIf { it.isNotEmpty() }?.let { c ->
                        if (c.length <= 2) "${c}区" else c
                    }
                    ?: ""
                val arrivedAt = wb.epochMillisField("collectionTime")
                    ?: wb.epochMillisField("inStationTime")
                    ?: now
                val externalId = wb.stringField("staOrderCode")?.trim()?.takeIf { it.isNotEmpty() }
                    ?: rawWaybill
                stationParcel = OfficialParcelItem(
                    externalId = externalId,
                    pickupCode = displayCode,
                    waybillNo = rawWaybill,
                    stationName = stationName.ifBlank { "菜鸟驿站" },
                    courier = courier,
                    shelfOrLocker = shelf,
                    arrivedAtEpochMillis = arrivedAt,
                )
            }
        }

        if (stationEntries != null && stationEntries.isNotEmpty()) {
            for (entryEl in stationEntries) {
                val stationEntry = entryEl as? JsonObject ?: continue
                val stationMsg = stationEntry["stationMessage"] as? JsonObject
                val stationName = stationMsg?.stringField("stationName")?.trim().orEmpty()
                val addr = stationMsg?.stringField("stationAddress")?.trim().orEmpty()
                val office = stationMsg?.stringField("officeTime")?.trim().orEmpty()
                val pickupResp = stationEntry["waybillPickUpResp"] as? JsonObject
                val candidateArrays = listOfNotNull(
                    pickupResp?.get("certainPickupWaybills") as? JsonArray,
                    pickupResp?.get("lightPickupWaybills") as? JsonArray,
                    stationEntry["certainPkgList"] as? JsonArray,
                )
                val firstWb = candidateArrays.firstNotNullOfOrNull { arr ->
                    arr.firstOrNull() as? JsonObject
                }
                if (firstWb != null) {
                    extractWaybillFromObject(firstWb, stationName, addr, office)
                    if (stationParcel != null) break
                }
            }
        }

        // Support clipboard.onesearch.multi flat response shape (waybillNo / pickupCode / stationName at top level).
        if (!matchedAnyStationWaybill &&
            ("waybillNo" in payload || "pickupCode" in payload || "mailNo" in payload)
        ) {
            extractWaybillFromObject(
                wb = payload,
                stationName = payload.stringField("stationName")?.trim().orEmpty(),
                addr = payload.stringField("stationAddress")?.trim().orEmpty(),
                office = payload.stringField("officeTime")?.trim().orEmpty(),
            )
        }

        if (traces.isEmpty() && !matchedAnyStationWaybill && trajectory.isNullOrEmpty()) {
            return null
        }

        val resolvedWaybill = trajectory?.stringField("mailNo")?.trim()?.takeIf { it.isNotEmpty() }
            ?: stationParcel?.waybillNo?.takeIf { it.isNotEmpty() }
            ?: payload.stringField("waybillNo")?.trim()?.takeIf { it.isNotEmpty() }
            ?: requestedWaybillNo
        val resolvedCourier = resolveCourierName(
            cpName = trajectory?.stringField("cpName")
                ?: stationParcel?.courier?.takeIf { it != "菜鸟驿站" }
                ?: payload.stringField("cpName"),
            cpCode = trajectory?.stringField("cpCode") ?: stationCourierCode,
            waybillNo = resolvedWaybill,
        )
        val trajCodeDesc = trajectory?.stringField("codeDesc")?.trim()
        val pkgStatus = stationPackageStatus?.takeIf { it.isNotBlank() }
        val statusLabel = when {
            stationParcel != null -> "已到达驿站 · 待取件"
            isPickedUp -> pkgStatus ?: "已取件 / 已签收"
            traces.isNotEmpty() -> traces.first().actionDesc
            !trajCodeDesc.isNullOrBlank() -> trajCodeDesc
            pkgStatus != null -> pkgStatus
            else -> "运输中"
        }

        return WaybillSearchResult(
            waybillNo = resolvedWaybill,
            courier = resolvedCourier,
            statusLabel = statusLabel,
            isPickedUp = isPickedUp,
            autoTrackOnArrival = autoTrack,
            stationParcel = stationParcel,
            stationAddress = stationAddress,
            stationOfficeTime = stationOfficeTime,
            traces = traces,
        )
    }
}
