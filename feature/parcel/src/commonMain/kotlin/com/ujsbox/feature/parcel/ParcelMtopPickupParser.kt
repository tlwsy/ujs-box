package com.ujsbox.feature.parcel

import com.ujsbox.feature.parcel.ParcelMtopJson.classifyMtopFailure
import com.ujsbox.feature.parcel.ParcelMtopJson.epochMillisField
import com.ujsbox.feature.parcel.ParcelMtopJson.longField
import com.ujsbox.feature.parcel.ParcelMtopJson.parseMtopEnvelope
import com.ujsbox.feature.parcel.ParcelMtopJson.resolveCourierName
import com.ujsbox.feature.parcel.ParcelMtopJson.stringField
import com.ujsbox.feature.parcel.ParcelMtopJson.unwrapNestedPayload
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal object ParcelMtopPickupParser {
    private const val DEFAULT_IDENTITY_TTL_MS = 60_000L
    private const val MIN_IDENTITY_TTL_MS = 20_000L
    private const val MAX_IDENTITY_TTL_MS = 180_000L

    /** Parses raw MTOP envelope or data JSON returned by silent isolated WebView extraction. */
    internal fun parseRawIdentityJson(rawJson: String, now: Long): ParcelMtopResult<NativeIdentityPayload> {
        val root = parseMtopEnvelope(rawJson)
            ?: return ParcelMtopResult.TransientFailure("身份码响应格式异常，请点击重试")
        val ret = (root["ret"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        if (ret.isNotEmpty() && ret.none { it.startsWith("SUCCESS::", ignoreCase = true) }) {
            return classifyMtopFailure(ret.joinToString(";").uppercase())
        }
        val dataObj = (root["data"] as? JsonObject) ?: root
        return parseIdentityPayload(dataObj, now)
    }

    internal fun parseIdentityPayload(data: JsonObject, now: Long): ParcelMtopResult<NativeIdentityPayload> {
        val candidateObjects = buildList {
            add(data)
            (data["result"] as? JsonObject)?.let(::add)
            (data["data"] as? JsonObject)?.let(::add)
            (data["model"] as? JsonObject)?.let(::add)
        }
        val code = candidateObjects.firstNotNullOfOrNull { obj ->
            listOf("identityCode", "barCode", "code", "qrCode", "dynamicCode")
                .firstNotNullOfOrNull { key ->
                    obj.stringField(key)?.trim()?.takeIf { it.length in 4..256 && it.none(Char::isISOControl) }
                }
        } ?: return ParcelMtopResult.TransientFailure("未获取到动态身份码，请点击重试")

        val explicitExpireEpoch = candidateObjects.firstNotNullOfOrNull { obj ->
            listOf("expireTimestamp", "expireTime", "validEndTime", "expiredTime")
                .firstNotNullOfOrNull { key -> obj.epochMillisField(key) }
        }
        val explicitTtlSeconds = candidateObjects.firstNotNullOfOrNull { obj ->
            listOf("validTime", "ttl", "expireSeconds", "refreshTime", "refreshInterval")
                .firstNotNullOfOrNull { key -> obj.longField(key) }
        }

        val ttlMillis = when {
            explicitExpireEpoch != null && explicitExpireEpoch > now ->
                (explicitExpireEpoch - now).coerceIn(MIN_IDENTITY_TTL_MS, MAX_IDENTITY_TTL_MS)
            explicitTtlSeconds != null && explicitTtlSeconds > 0L -> {
                val rawMs = if (explicitTtlSeconds > 1_000L) explicitTtlSeconds else explicitTtlSeconds * 1_000L
                rawMs.coerceIn(MIN_IDENTITY_TTL_MS, MAX_IDENTITY_TTL_MS)
            }
            else -> DEFAULT_IDENTITY_TTL_MS
        }
        val expiresAt = now + ttlMillis
        val refreshIntervalSeconds = (ttlMillis / 1_000L).toInt().coerceIn(20, 180)
        return ParcelMtopResult.Success(
            NativeIdentityPayload(
                code = code,
                fetchedAtEpochMillis = now,
                expiresAtEpochMillis = expiresAt,
                refreshIntervalSeconds = refreshIntervalSeconds,
            ),
        )
    }

    private val KNOWN_PARCEL_CONTAINER_KEYS = setOf(
        "staPkgAssembles", "noPkgInfoResp", "componentList", "hitFiveVersionGray",
        "stationGroupList", "stationMessageAndPackages", "homeBarList",
        "certainPkgList", "certainPickupWaybills", "stationInfo", "staInfo",
        "multiStationPackageList", "stationPackageList", "stationList",
        "dataList", "packages", "pkgList", "packageList", "smartPackageList",
        "result", "model",
    )
    private val SKIPPED_COMPONENT_CODES = setOf(
        "trackingPkgGroup", "signedPkgGroup", "returnedPkgGroup",
        "trackingPkgTitle", "trackingPackage", "noTrackingPackage",
        "signedPackage", "noSignedPackage", "allSignPkg",
        "returnedPackage", "noReturnedPackage",
        "ad", "itemRecommendBubble", "satisfactionSurvey",
        "schoolBottomNoticeBoard", "menus", "yzCoreService",
        "searchPkgBoxText", "tabInfo", "headerTop", "notice",
        "substituteRemind", "ssrPopup", "ldPkgEntrance", "historySign",
        "suspiciousPackage", "addPackage", "cabinetOpen",
    )

    /** Parses raw MTOP envelope or data JSON for multi-station parcels from silent extraction. */
    internal fun parseRawParcelsJson(rawJson: String, now: Long): ParcelMtopResult<List<OfficialParcelItem>> {
        val root = parseMtopEnvelope(rawJson)
            ?: return ParcelMtopResult.TransientFailure("官方包裹响应格式异常，请点击重试")
        val ret = (root["ret"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        if (ret.isNotEmpty() && ret.none { it.startsWith("SUCCESS::", ignoreCase = true) }) {
            return classifyMtopFailure(ret.joinToString(";").uppercase())
        }
        val dataObj = (root["data"] as? JsonObject) ?: root
        val parsed = parseOfficialParcels(dataObj, now)
            ?: return ParcelMtopResult.TransientFailure("官方包裹接口结构已变更，请重试")
        return ParcelMtopResult.Success(parsed)
    }

    internal fun parseOfficialParcels(data: JsonObject, now: Long): List<OfficialParcelItem>? {
        // Official Cainiao pickup MTOP responses wrap the payload inside data.result or data.data alongside data.ext.
        val unwrapped: JsonObject = unwrapNestedPayload(data)
        val hasKnownContainer = KNOWN_PARCEL_CONTAINER_KEYS.any { it in data || it in unwrapped } ||
            ("data" in data && ("ext" in data || unwrapped.isEmpty()))
        val results = mutableListOf<OfficialParcelItem>()
        val seenIds = mutableSetOf<String>()

        fun appendPkg(pkg: JsonObject, fallbackStation: String) {
            val pkgType = pkg.stringField("pkgType").orEmpty().lowercase()
            if (pkgType == "errandorder" || pkgType == "ad") return
            val statusStr = pkg.stringField("packageStatus").orEmpty()
            val outbound = pkg.stringField("outboundStatus").orEmpty().uppercase()
            val statusNum = pkg.longField("status")
            if (outbound == "OUT" || outbound == "PICKED_UP" ||
                statusStr.contains("已签收") || statusStr.contains("已出库") || statusStr.contains("已取件") ||
                statusNum == 4L
            ) {
                return
            }

            val rawPickup = pkg.stringField("pickupCode").orEmpty().trim()
            val normalizedPickup = ParcelSmsParser.normalizeCode(rawPickup)
            val waybill = pkg.stringField("waybillNo")
                ?: pkg.stringField("mailNo")
                ?: pkg.stringField("logisticsNo")
                ?: ""
            val cleanWaybill = waybill.trim()
            val displayCode = when {
                normalizedPickup.isNotEmpty() -> normalizedPickup
                cleanWaybill.isNotEmpty() -> "身份码出库 · ${cleanWaybill.takeLast(6)}"
                else -> return
            }

            val station = pkg.stringField("stationName")?.trim()?.takeIf { it.isNotEmpty() }
                ?: fallbackStation.ifBlank { "菜鸟驿站" }
            val courier = resolveCourierName(
                cpName = pkg.stringField("cpName") ?: pkg.stringField("companyName"),
                cpCode = pkg.stringField("cpCode"),
                waybillNo = cleanWaybill,
            )
            val shelf = pkg.stringField("shelfNo")?.trim()?.takeIf { it.isNotEmpty() }
                ?: pkg.stringField("upCode")?.trim()?.takeIf { it.isNotEmpty() }?.let { code ->
                    if (code.length <= 2) "${code}区" else code
                }
                ?: ""
            val arrivedAt = pkg.epochMillisField("collectionTime")
                ?: pkg.epochMillisField("inStationTime")
                ?: pkg.epochMillisField("arriveTime")
                ?: now
            val externalId = pkg.stringField("staOrderCode")?.trim()?.takeIf { it.isNotEmpty() }
                ?: cleanWaybill.takeIf { it.isNotEmpty() }
                ?: "$station::$displayCode"

            if (seenIds.add(externalId)) {
                results += OfficialParcelItem(
                    externalId = externalId,
                    pickupCode = displayCode,
                    waybillNo = cleanWaybill,
                    stationName = station,
                    courier = courier,
                    shelfOrLocker = shelf,
                    arrivedAtEpochMillis = arrivedAt,
                )
            }
        }

        fun walkStationBlock(block: JsonObject, inheritedStation: String) {
            val stationInfo = (block["staInfo"] as? JsonObject)
                ?: (block["stationInfo"] as? JsonObject)
                ?: (block["stationMessage"] as? JsonObject)
                ?: (block["packageTitle"] as? JsonObject)
            val stationName = stationInfo?.stringField("stationName")?.trim()?.takeIf { it.isNotEmpty() }
                ?: block.stringField("stationName")?.trim()?.takeIf { it.isNotEmpty() }
                ?: inheritedStation

            var foundPkgArray = false
            for (pkgKey in listOf(
                "certainPkgList", "certainPickupWaybills", "packages",
                "pkgList", "packageList", "smartPackageList", "list", "items",
            )) {
                val arr = block[pkgKey] as? JsonArray ?: continue
                foundPkgArray = true
                for (el in arr) {
                    val itemObj = el as? JsonObject ?: continue
                    if ("certainPkgList" in itemObj || "staInfo" in itemObj ||
                        "stationInfo" in itemObj || "pkgList" in itemObj ||
                        "packageList" in itemObj || "waybillPickUpResp" in itemObj
                    ) {
                        walkStationBlock(itemObj, stationName)
                    } else {
                        appendPkg(itemObj, stationName)
                    }
                }
            }
            (block["waybillPickUpResp"] as? JsonObject)?.let { resp ->
                foundPkgArray = true
                walkStationBlock(resp, stationName)
            }
            (block["groupList"] as? JsonArray)?.let { groups ->
                foundPkgArray = true
                for (groupEl in groups) {
                    val groupObj = groupEl as? JsonObject ?: continue
                    walkStationBlock(groupObj, stationName)
                }
            }
            if (!foundPkgArray && ("pickupCode" in block || "waybillNo" in block || "mailNo" in block)) {
                appendPkg(block, stationName)
            }
        }

        fun walkStationGroupComponents(components: JsonArray, inheritedStation: String) {
            val titleStation = components.firstNotNullOfOrNull { el ->
                val comp = el as? JsonObject ?: return@firstNotNullOfOrNull null
                val code = comp.stringField("componentCode")
                val compData = comp["data"] as? JsonObject ?: return@firstNotNullOfOrNull null
                when (code) {
                    "packageTitle" -> compData.stringField("stationName")?.trim()?.takeIf { it.isNotEmpty() }
                    else -> (compData["packageTitle"] as? JsonObject)
                        ?.stringField("stationName")?.trim()?.takeIf { it.isNotEmpty() }
                }
            } ?: inheritedStation

            for (el in components) {
                val comp = el as? JsonObject ?: continue
                val code = comp.stringField("componentCode").orEmpty()
                if (code in SKIPPED_COMPONENT_CODES || code == "noPackage" || code == "packageTitle") continue
                val compData = comp["data"] as? JsonObject ?: continue
                val localStation = (compData["packageTitle"] as? JsonObject)
                    ?.stringField("stationName")?.trim()?.takeIf { it.isNotEmpty() }
                    ?: compData.stringField("stationName")?.trim()?.takeIf { it.isNotEmpty() }
                    ?: titleStation
                walkStationBlock(compData, localStation)
            }
        }

        fun walkComponentList(components: JsonArray, inheritedStation: String) {
            for (el in components) {
                val comp = el as? JsonObject ?: continue
                val code = comp.stringField("componentCode").orEmpty()
                if (code in SKIPPED_COMPONENT_CODES || code == "noPackage") continue
                val compData = comp["data"] ?: continue
                when (code) {
                    "stationPkgGroup" -> {
                        val dataObj = compData as? JsonObject ?: continue
                        val groupList = dataObj["stationGroupList"] as? JsonArray ?: continue
                        for (groupWrapper in groupList) {
                            val wrapperObj = groupWrapper as? JsonObject ?: continue
                            val stationGroup = wrapperObj["stationGroup"] as? JsonArray ?: continue
                            walkStationGroupComponents(stationGroup, inheritedStation)
                        }
                    }
                    "packageList", "groupList", "smartPackageList" -> {
                        if (compData is JsonObject) {
                            val localStation = (compData["packageTitle"] as? JsonObject)
                                ?.stringField("stationName")?.trim()?.takeIf { it.isNotEmpty() }
                                ?: inheritedStation
                            walkStationBlock(compData, localStation)
                        }
                    }
                    else -> {
                        if (compData is JsonObject && "stationGroupList" in compData) {
                            val groupList = compData["stationGroupList"] as? JsonArray ?: continue
                            for (groupWrapper in groupList) {
                                val wrapperObj = groupWrapper as? JsonObject ?: continue
                                val stationGroup = wrapperObj["stationGroup"] as? JsonArray ?: continue
                                walkStationGroupComponents(stationGroup, inheritedStation)
                            }
                        }
                    }
                }
            }
        }

        fun walkElement(element: JsonElement, inheritedStation: String) {
            when (element) {
                is JsonArray -> element.forEach { walkElement(it, inheritedStation) }
                is JsonObject -> {
                    val componentList = element["componentList"] as? JsonArray
                    if (componentList != null) {
                        walkComponentList(componentList, inheritedStation)
                    }
                    walkStationBlock(element, inheritedStation)
                    for (nestedKey in listOf(
                        "staPkgAssembles", "stationMessageAndPackages",
                        "multiStationPackageList", "stationPackageList", "stationList",
                        "dataList", "result", "model", "data",
                    )) {
                        element[nestedKey]?.let { walkElement(it, inheritedStation) }
                    }
                }
                else -> Unit
            }
        }

        walkElement(unwrapped, "")
        if (unwrapped !== data && results.isEmpty()) {
            walkElement(data, "")
        }
        return if (results.isNotEmpty() || hasKnownContainer) results else null
    }
}
