package com.ujsbox.feature.parcel

import com.ujsbox.core.network.IsolatedHttpClient
import com.ujsbox.core.network.NetworkNamespace
import com.ujsbox.core.network.SecureCookiesStorage
import com.ujsbox.core.storage.StorageNamespace
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Cookie
import io.ktor.http.CookieEncoding
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.util.date.GMTDate
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlin.time.Clock

data class ParcelSessionCookie(
    val name: String,
    val value: String,
    val domain: String,
    val path: String = "/",
    val secure: Boolean = true,
    val httpOnly: Boolean = false,
    val expiresEpochMillis: Long = 0L,
) {
    override fun toString() = "ParcelSessionCookie([redacted])"
}

data class NativeIdentityPayload(
    val code: String,
    val fetchedAtEpochMillis: Long,
    val expiresAtEpochMillis: Long,
    val refreshIntervalSeconds: Int,
) {
    override fun toString() = "NativeIdentityPayload(ttl=${refreshIntervalSeconds}s)"
}

data class OfficialParcelItem(
    val externalId: String,
    val pickupCode: String,
    val waybillNo: String,
    val stationName: String,
    val courier: String,
    val shelfOrLocker: String,
    val arrivedAtEpochMillis: Long,
) {
    override fun toString() = "OfficialParcelItem([redacted])"
}

sealed interface ParcelMtopResult<out T> {
    data class Success<T>(val value: T) : ParcelMtopResult<T> {
        override fun toString() = "Success([redacted])"
    }
    data class SessionExpired(val reason: String) : ParcelMtopResult<Nothing> {
        override fun toString() = "SessionExpired([redacted])"
    }
    data class RiskControlRequired(val reason: String) : ParcelMtopResult<Nothing> {
        override fun toString() = "RiskControlRequired([redacted])"
    }
    data class TransientFailure(val reason: String) : ParcelMtopResult<Nothing> {
        override fun toString() = "TransientFailure([redacted])"
    }
}

interface ParcelNativeGateway {
    suspend fun hasSession(): Boolean
    suspend fun importSessionCookies(cookies: List<ParcelSessionCookie>): Boolean
    suspend fun clearSession()
    suspend fun fetchIdentityCode(): ParcelMtopResult<NativeIdentityPayload>
    suspend fun fetchPendingParcels(): ParcelMtopResult<List<OfficialParcelItem>>
    suspend fun searchWaybill(waybillNo: String): ParcelMtopResult<WaybillSearchResult?> =
        ParcelMtopResult.SessionExpired("请先登录淘宝账号查询运单物流")
}

object NoOpParcelNativeGateway : ParcelNativeGateway {
    override suspend fun hasSession(): Boolean = false
    override suspend fun importSessionCookies(cookies: List<ParcelSessionCookie>): Boolean = false
    override suspend fun clearSession() = Unit
    override suspend fun fetchIdentityCode(): ParcelMtopResult<NativeIdentityPayload> =
        ParcelMtopResult.SessionExpired("请先登录淘宝账号获取动态身份码")
    override suspend fun fetchPendingParcels(): ParcelMtopResult<List<OfficialParcelItem>> =
        ParcelMtopResult.SessionExpired("请先登录淘宝账号同步待取包裹")
    override suspend fun searchWaybill(waybillNo: String): ParcelMtopResult<WaybillSearchResult?> =
        ParcelMtopResult.SessionExpired("请先登录淘宝账号查询运单物流")
}

/**
 * Isolated H5 MTOP client for Taobao/Cainiao campus identity codes and multi-station pending parcels
 * (including JD and other non-Taobao parcels stocked at Cainiao stations).
 * Uses ONLY [NetworkNamespace.PARCEL] + [StorageNamespace.PARCEL]. Never logs cookies or codes.
 */
class DefaultParcelMtopClient(
    private val transport: IsolatedHttpClient,
    private val cookies: SecureCookiesStorage,
    private val nowEpochMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : ParcelNativeGateway {
    init {
        require(transport.namespace == NetworkNamespace.PARCEL) {
            "ParcelMtopClient requires NetworkNamespace.PARCEL"
        }
        require(cookies.storageNamespace == StorageNamespace.PARCEL) {
            "ParcelMtopClient requires StorageNamespace.PARCEL"
        }
    }

    override suspend fun hasSession(): Boolean {
        val stored = cookies.get(MTOP_COOKIE_URL)
        return ParcelWebPolicy.hasAuthenticatedTaobaoCookie(
            stored.filter { it.value.isNotBlank() }.map { it.name },
        )
    }

    override suspend fun importSessionCookies(cookies: List<ParcelSessionCookie>): Boolean {
        for (raw in cookies) {
            val name = raw.name.trim()
            val value = raw.value.trim()
            if (name.isEmpty() || value.isEmpty()) continue
            if (name.any { it.isISOControl() || it.isWhitespace() } || value.any { it.isISOControl() }) continue
            val normalizedDomain = raw.domain.trim().removePrefix(".").lowercase()
            val (targetUrl, cookieDomain) = resolveAllowedCookieScope(normalizedDomain) ?: continue
            val path = raw.path.trim().takeIf { it.startsWith('/') } ?: "/"
            val expires = raw.expiresEpochMillis.takeIf { it > nowEpochMillis() }?.let { GMTDate(it) }
            this.cookies.importCookie(
                targetUrl,
                Cookie(
                    name = name,
                    value = value,
                    encoding = CookieEncoding.RAW,
                    domain = cookieDomain,
                    path = path,
                    secure = raw.secure,
                    httpOnly = raw.httpOnly,
                    expires = expires,
                ),
            )
        }
        return hasSession()
    }

    override suspend fun clearSession() {
        cookies.clear()
    }

    override suspend fun fetchIdentityCode(): ParcelMtopResult<NativeIdentityPayload> {
        if (!hasSession()) {
            return ParcelMtopResult.SessionExpired("请先完成淘宝账号授权登录")
        }
        return when (val resp = callMtop(API_IDENTITY_CODE, VERSION_1, IDENTITY_REQUEST_DATA)) {
            is ParcelMtopResult.Success -> parseIdentityPayload(resp.value, nowEpochMillis())
            is ParcelMtopResult.SessionExpired -> resp
            is ParcelMtopResult.RiskControlRequired -> resp
            is ParcelMtopResult.TransientFailure -> resp
        }
    }

    override suspend fun fetchPendingParcels(): ParcelMtopResult<List<OfficialParcelItem>> {
        if (!hasSession()) {
            return ParcelMtopResult.SessionExpired("请先完成淘宝账号授权登录")
        }
        when (val primary = callMtop(API_MULTI_STATION_PARCELS, VERSION_1, PRIMARY_PARCELS_DATA)) {
            is ParcelMtopResult.SessionExpired -> return primary
            is ParcelMtopResult.RiskControlRequired -> return primary
            is ParcelMtopResult.Success -> {
                val parsed = parseOfficialParcels(primary.value, nowEpochMillis())
                if (parsed != null) return ParcelMtopResult.Success(parsed)
            }
            is ParcelMtopResult.TransientFailure -> Unit
        }
        return when (val fallback = callMtop(API_MULTISITE_FALLBACK, VERSION_1, FALLBACK_PARCELS_DATA)) {
            is ParcelMtopResult.SessionExpired -> fallback
            is ParcelMtopResult.RiskControlRequired -> fallback
            is ParcelMtopResult.TransientFailure -> fallback
            is ParcelMtopResult.Success -> {
                val parsed = parseOfficialParcels(fallback.value, nowEpochMillis())
                    ?: return ParcelMtopResult.TransientFailure("官方包裹接口结构已变更，请重试")
                ParcelMtopResult.Success(parsed)
            }
        }
    }

    override suspend fun searchWaybill(waybillNo: String): ParcelMtopResult<WaybillSearchResult?> {
        val clean = ParcelWaybillParser.extractWaybillNo(waybillNo)
        if (clean.isEmpty()) {
            return ParcelMtopResult.TransientFailure("请输入有效的快递运单号")
        }
        if (!hasSession()) {
            return ParcelMtopResult.SessionExpired("请先完成淘宝账号授权登录后再查运单")
        }
        val payload = buildWaybillSearchRequestData(clean)
        when (val resp = callMtop(API_WAYBILL_SEARCH, VERSION_1, payload)) {
            is ParcelMtopResult.SessionExpired -> return resp
            is ParcelMtopResult.RiskControlRequired -> return resp
            is ParcelMtopResult.Success -> {
                val parsed = parseWaybillSearchResponse(resp.value, clean, nowEpochMillis())
                if (parsed != null) return ParcelMtopResult.Success(parsed)
            }
            is ParcelMtopResult.TransientFailure -> Unit
        }
        // Tier 2: Taobao universal full-network logistics trace API (works for JD/SF/lockers/non-campus stations).
        val inferredCpCode = inferCpCode(clean)
        val cpCandidates = buildList {
            add("")
            if (inferredCpCode.isNotEmpty()) add(inferredCpCode)
        }
        for (cpCode in cpCandidates) {
            val tracePayload = buildQueryAllTraceRequestData(clean, cpCode)
            when (val traceResp = callMtop(API_QUERY_ALL_TRACE, VERSION_1, tracePayload)) {
                is ParcelMtopResult.SessionExpired -> return traceResp
                is ParcelMtopResult.RiskControlRequired -> return traceResp
                is ParcelMtopResult.Success -> {
                    val parsed = parseQueryAllTraceResponse(traceResp.value, clean, nowEpochMillis())
                    if (parsed != null) return ParcelMtopResult.Success(parsed)
                }
                is ParcelMtopResult.TransientFailure -> Unit
            }
        }
        val clipboardPayload = buildClipboardSearchRequestData(clean)
        return when (val fallback = callMtop(API_CLIPBOARD_SEARCH, VERSION_1, clipboardPayload)) {
            is ParcelMtopResult.SessionExpired -> fallback
            is ParcelMtopResult.RiskControlRequired -> fallback
            is ParcelMtopResult.TransientFailure -> fallback
            is ParcelMtopResult.Success -> {
                ParcelMtopResult.Success(
                    parseWaybillSearchResponse(fallback.value, clean, nowEpochMillis()),
                )
            }
        }
    }

    private suspend fun callMtop(
        api: String,
        version: String,
        dataJson: String,
        retriedToken: Boolean = false,
    ): ParcelMtopResult<JsonObject> {
        val currentCookies = cookies.get(MTOP_COOKIE_URL)
        val rawTokenCookie = currentCookies.lastOrNull { it.name.equals("_m_h5_tk", ignoreCase = true) }?.value
        val token = ParcelMtopSigner.extractToken(rawTokenCookie)
        val timestamp = nowEpochMillis()
        val sign = ParcelMtopSigner.sign(token, timestamp, APP_KEY, dataJson)
        val endpoint = "$MTOP_ENDPOINT_PREFIX/${api.lowercase()}/${version.lowercase()}/"

        val response = try {
            transport.client.get(endpoint) {
                header(HttpHeaders.Accept, "application/json")
                header(HttpHeaders.Origin, TAOBAO_ORIGIN)
                header(HttpHeaders.Referrer, ParcelWebPolicy.TAOBAO_IDENTITY_URL)
                header(HttpHeaders.UserAgent, MOBILE_USER_AGENT)
                header("miniappSrc", "ST")
                header("asac", CAINIAO_ASAC)
                header("productType", "XY")
                header("sourceUrl", ParcelWebPolicy.TAOBAO_IDENTITY_URL)
                parameter("jsv", JSV_VERSION)
                parameter("appKey", APP_KEY)
                parameter("t", timestamp.toString())
                parameter("sign", sign)
                parameter("api", api)
                parameter("v", version)
                parameter("type", "originaljson")
                parameter("dataType", "json")
                parameter("data", dataJson)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return ParcelMtopResult.TransientFailure("网络连接异常，请检查网络或代理后重试")
        }

        val status = response.status
        if (status == HttpStatusCode.TooManyRequests || status == HttpStatusCode.Forbidden ||
            status.value == 419 || status.value == 420
        ) {
            return ParcelMtopResult.RiskControlRequired("触发淘宝安全验证，请点击完成验证后自动恢复")
        }
        if (status.value in 300..399) {
            val location = response.headers[HttpHeaders.Location].orEmpty().lowercase()
            return if (location.contains("punish") || location.contains("verify") || location.contains("baxia")) {
                ParcelMtopResult.RiskControlRequired("触发淘宝安全验证，请点击完成验证")
            } else if (location.contains("login") || location.contains("passport")) {
                ParcelMtopResult.SessionExpired("淘宝登录会话已过期，请重新登录")
            } else {
                ParcelMtopResult.TransientFailure("官方接口发生重定向，请稍后重试")
            }
        }
        if (status != HttpStatusCode.OK) {
            return ParcelMtopResult.TransientFailure("官方取件服务暂时繁忙（HTTP ${status.value}），请稍后重试")
        }

        val bodyText = try {
            response.bodyAsText()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return ParcelMtopResult.TransientFailure("读取官方响应失败，请重试")
        }

        val root = parseMtopEnvelope(bodyText)
            ?: return if (bodyText.contains("punish", ignoreCase = true) || bodyText.contains("baxia", ignoreCase = true)) {
                ParcelMtopResult.RiskControlRequired("触发淘宝安全验证，请点击完成验证")
            } else {
                ParcelMtopResult.TransientFailure("官方接口返回异常，请稍后重试")
            }

        val retCodes = (root["ret"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            .orEmpty()
        val combinedRet = retCodes.joinToString(";").uppercase()

        if (retCodes.any { it.startsWith("SUCCESS::", ignoreCase = true) }) {
            val dataObj = (root["data"] as? JsonObject) ?: JsonObject(emptyMap())
            return ParcelMtopResult.Success(dataObj)
        }

        if (!retriedToken && (
            "FAIL_SYS_TOKEN_EMPTY" in combinedRet ||
                "FAIL_SYS_TOKEN_EXOIRED" in combinedRet ||
                "FAIL_SYS_TOKEN_EXPIRED" in combinedRet
            )
        ) {
            val updatedToken = ParcelMtopSigner.extractToken(
                cookies.get(MTOP_COOKIE_URL).lastOrNull { it.name.equals("_m_h5_tk", ignoreCase = true) }?.value,
            )
            if (updatedToken.isNotEmpty()) {
                return callMtop(api, version, dataJson, retriedToken = true)
            }
        }

        return classifyMtopFailure(combinedRet)
    }

    private fun resolveAllowedCookieScope(normalizedDomain: String): Pair<Url, String>? {
        val domain = normalizedDomain.ifBlank { "taobao.com" }
        return when {
            domain == "taobao.com" || domain.endsWith(".taobao.com") -> MTOP_COOKIE_URL to "taobao.com"
            domain == "cainiao.com" || domain.endsWith(".cainiao.com") -> CAINIAO_COOKIE_URL to "cainiao.com"
            else -> null
        }
    }

    companion object {
        internal const val APP_KEY = "12574478"
        private const val JSV_VERSION = "2.7.3"
        private const val VERSION_1 = "1.0"
        private const val TAOBAO_ORIGIN = "https://pages-fast.m.taobao.com"
        private const val CAINIAO_ASAC = "2A24C032ASAUX2BUE25HHF"
        private const val MTOP_ENDPOINT_PREFIX = "https://h5api.m.taobao.com/h5"
        private val MTOP_COOKIE_URL = Url("https://h5api.m.taobao.com/")
        private val CAINIAO_COOKIE_URL = Url("https://page.cainiao.com/")
        private const val API_IDENTITY_CODE = "mtop.cainiao.pickup.identity.getIdentityMessage"
        private const val API_MULTI_STATION_PARCELS = "mtop.cainiao.pickup.plus.queryMultiStaPackages4Xy"
        private const val API_MULTISITE_FALLBACK = "mtop.cainiao.pickup.xiaoyuan.queryMultisitePkgs"
        private const val API_WAYBILL_SEARCH = "mtop.cainiao.pickup.xiaoyuan.queryMultisiteWaybill"
        private const val API_QUERY_ALL_TRACE = "mtop.taobao.logisticstracedetailservice.queryalltrace"
        private const val API_CLIPBOARD_SEARCH = "mtop.cainiao.pickup.clipboard.onesearch.multi"
        internal const val IDENTITY_REQUEST_DATA = """{"stationType":"XY"}"""
        private const val PRIMARY_PARCELS_DATA =
            """{"stationType":"XY","bizVersion":"5.2","productType":"XY","stationCode":""}"""
        private const val FALLBACK_PARCELS_DATA =
            """{"pageSize":50,"pageNum":1,"source":"ST","stationType":"XY","stVersion":"1.1"}"""
        private const val DEFAULT_IDENTITY_TTL_MS = 60_000L
        private const val MIN_IDENTITY_TTL_MS = 20_000L
        private const val MAX_IDENTITY_TTL_MS = 180_000L
        private const val MOBILE_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

        private val json = Json { ignoreUnknownKeys = true; isLenient = true }
        private val RISK_MARKERS = listOf(
            "RGV587", "FAIL_SYS_USER_VALIDATE", "PUNISH", "BAXIA", "DENY", "ANTI", "VERIFY",
        )
        private val SESSION_EXPIRED_MARKERS = listOf(
            "FAIL_SYS_SESSION_EXPIRED", "ERR_SID_INVALID", "FAIL_SYS_ILEGAL_ACCESS",
            "FAIL_SYS_ILLEGAL_ACCESS", "SESSION_EXPIRED", "NO_LOGIN", "NOT_LOGIN",
            "FAIL_SYS_TOKEN_EMPTY", "FAIL_SYS_TOKEN_EXOIRED", "FAIL_SYS_TOKEN_EXPIRED",
        )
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

        internal fun buildWaybillSearchRequestData(waybillNo: String): String =
            buildJsonObject {
                put("searchTypes", """["03"]""")
                put("searchValue", waybillNo)
                put("source", "XY")
                put("stationType", "XY")
                put("stVersion", "1.1")
                put("searchFrom", "SY")
                put("bizVersion", "4.0")
                put("terminal", "ST")
            }.toString()

        internal fun buildClipboardSearchRequestData(waybillNo: String): String =
            buildJsonObject {
                put("clipBoardValue", waybillNo)
                put("bizVersion", "5.3")
                put("stationType", "XY")
            }.toString()

        internal fun buildQueryAllTraceRequestData(waybillNo: String, cpCode: String = ""): String =
            buildJsonObject {
                put("mailNo", waybillNo)
                put("orderCode", "")
                put("cpCode", cpCode)
                put("appName", "GUOGUO")
                put("actor", "RECEIVER")
                put("isAccoutOut", true)
                put("isShowConsignDetail", true)
                put("ignoreInvalidNode", true)
                put("isUnique", true)
                put("isStandard", true)
                put("isShowItem", true)
                put("isShowTemporalityService", true)
                put("isShowCommonService", true)
                put("isStandardActionCode", true)
                put("isOrderByAction", true)
                put("isShowExpressMan", true)
                put("isShowProgressbar", true)
                put("isShowLastOneService", true)
                put("isShowServiceProvider", true)
                put("isShowDeliveryProgress", true)
            }.toString()

        internal fun inferCpCode(waybillNo: String): String {
            val wb = waybillNo.trim().uppercase()
            return when {
                wb.startsWith("JD") -> "JD"
                wb.startsWith("SF") -> "SF"
                wb.startsWith("YT") -> "YTO"
                wb.startsWith("ZT") -> "ZTO"
                wb.startsWith("77") || wb.startsWith("ST") -> "STO"
                wb.startsWith("JT") -> "JTSD"
                wb.startsWith("DPK") -> "DBKD"
                wb.startsWith("EA") || wb.startsWith("EB") || wb.startsWith("EE") -> "EMS"
                else -> ""
            }
        }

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

        private fun unwrapNestedPayload(data: JsonObject): JsonObject {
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

        private fun resolveCourierName(cpName: String?, cpCode: String?, waybillNo: String): String {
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

        private fun JsonObject.stringField(key: String): String? =
            (this[key] as? JsonPrimitive)?.contentOrNull

        private fun JsonObject.longField(key: String): Long? {
            val p = this[key] as? JsonPrimitive ?: return null
            return p.longOrNull ?: p.contentOrNull?.toLongOrNull()
        }

        private fun JsonObject.epochMillisField(key: String): Long? {
            val raw = longField(key) ?: return null
            if (raw <= 0L) return null
            return if (raw < 10_000_000_000L) raw * 1_000L else raw
        }
    }
}
