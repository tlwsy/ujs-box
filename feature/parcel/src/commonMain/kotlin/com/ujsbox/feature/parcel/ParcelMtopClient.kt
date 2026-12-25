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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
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
        private const val MOBILE_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

        internal fun parseMtopEnvelope(rawBody: String): JsonObject? =
            ParcelMtopJson.parseMtopEnvelope(rawBody)

        internal fun classifyMtopFailure(combinedRetUpper: String): ParcelMtopResult<Nothing> =
            ParcelMtopJson.classifyMtopFailure(combinedRetUpper)

        internal fun parseRawIdentityJson(rawJson: String, now: Long): ParcelMtopResult<NativeIdentityPayload> =
            ParcelMtopPickupParser.parseRawIdentityJson(rawJson, now)

        internal fun parseRawParcelsJson(rawJson: String, now: Long): ParcelMtopResult<List<OfficialParcelItem>> =
            ParcelMtopPickupParser.parseRawParcelsJson(rawJson, now)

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
        ): WaybillSearchResult? =
            ParcelMtopTraceParser.parseQueryAllTraceResponse(data, requestedWaybillNo, now)

        internal fun formatTraceActionLabel(rawAction: String, desc: String): String =
            ParcelMtopTraceParser.formatTraceActionLabel(rawAction, desc)

        internal fun parseRawWaybillJson(
            rawJson: String,
            requestedWaybillNo: String,
            now: Long,
        ): ParcelMtopResult<WaybillSearchResult?> =
            ParcelMtopWaybillParser.parseRawWaybillJson(rawJson, requestedWaybillNo, now)

        internal fun parseWaybillSearchResponse(
            data: JsonObject,
            requestedWaybillNo: String,
            now: Long,
        ): WaybillSearchResult? =
            ParcelMtopWaybillParser.parseWaybillSearchResponse(data, requestedWaybillNo, now)

        internal fun parseIdentityPayload(data: JsonObject, now: Long): ParcelMtopResult<NativeIdentityPayload> =
            ParcelMtopPickupParser.parseIdentityPayload(data, now)

        internal fun parseOfficialParcels(data: JsonObject, now: Long): List<OfficialParcelItem>? =
            ParcelMtopPickupParser.parseOfficialParcels(data, now)
    }
}
