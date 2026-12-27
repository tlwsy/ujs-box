package com.ujsbox.feature.pangguai

import com.ujsbox.core.common.DiagnosticLogStore
import com.ujsbox.core.common.DomainError
import com.ujsbox.core.network.IsolatedHttpClient
import com.ujsbox.core.network.NetworkNamespace
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import io.ktor.http.parameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.time.Clock

private const val LOGIN_CHANNEL = "android_app"
private val DEVICE_PATHS = setOf("goods/latestUsed", "goods/normal/details", "goods/scan/v2")
private val categoryDigits = Regex("[0-9]{1,8}")

internal class RequestFailure(val reason: DomainError) : Exception()

internal class SyncRead<T>(val value: T?, val error: DomainError? = null)

internal class DeviceSample(
    val history: SyncRead<List<LaundryDeviceSummary>>,
    val details: Map<String, SyncRead<LaundryDeviceSummary>>,
)

internal class CatalogRead(val options: List<LaundryServiceOption>, val detail: LaundryDeviceSummary?)

internal fun Exception.domainError(): DomainError = when (this) {
    is RequestFailure -> reason
    is HttpRequestTimeoutException, is ConnectTimeoutException, is SocketTimeoutException -> DomainError.Timeout
    is IllegalArgumentException -> DomainError.ParseFailure("无法读取洗衣数据")
    else -> DomainError.NetworkUnavailable
}

internal suspend fun <T> readForRefresh(read: suspend () -> T): SyncRead<T> = try {
    SyncRead(read())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    val error = failure.domainError()
    if (error is DomainError.AuthExpired) throw failure
    SyncRead(null, error)
}

private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull

private const val FAULT_WORD = "(?:故障|异常|离线|断电|损坏|维修)"
private val faultNotice = Regex(FAULT_WORD)
private val clearedFault = Regex(
    "(?:没有|无|未|非|不在)(?:发生|出现|检测到)?(?:设备|机器)?$FAULT_WORD|$FAULT_WORD(?:已恢复|已解除|已排除)",
)
private fun reportsFault(message: String) = faultNotice.containsMatchIn(clearedFault.replace(message, ""))

private val occupiedNotice = Regex(
    """(?:使用中|运行中|占用中|洗涤中|洗衣中|清洗中|工作中|忙碌|脱水|烘干中|吹风中|预约中|进行中|已启动|已占用|已预约|本人使用|您在使用|有人使用|""" +
        """(?:正在|正|已)?被(?:他人|其他人|其他用户|别人|您|本人)?(?:使用|占用|预约)|""" +
        """正在(?:使用|运行|洗涤|洗衣|工作|烘干|吹风|预约|进行的?订单)|订单正在进行|有未完成的?订单)""",
)
private val negativeNotice = Regex(
    """未被|未启动|未占用|未使用|未预约|未运行|未在|未处于|没有|并非|不是|无人|无订单|空闲|已结束|已取消|已完成|已关闭""",
)
private val clauseSeparator = Regex("""[，,。！!；;]""")
private fun reportsOccupancy(message: String) = message.split(clauseSeparator).any {
    !negativeNotice.containsMatchIn(it) && occupiedNotice.containsMatchIn(it)
}

private enum class DeviceSignal { NONE, OCCUPIED, RESTING, FAULT }
private enum class MessageCategory { BLANK, FAULT, RESTING, OCCUPIED, OTHER }
private val normalCodes = setOf("", "null", "none", "false", "ok", "success", "200")
private val hardwareCode = Regex("""[ef][-_]?[0-9]+""", RegexOption.IGNORE_CASE)
private val diagnosticCode = Regex("""[a-zA-Z0-9]{1,16}""")
private val longDigits = Regex("""\d{9,}""")
private val statusTag = Regex("""-?[0-9]{1,6}""")

private class DeviceStatus(
    private val row: JsonObject,
    now: Long,
    private val code: String? = row.text("deviceErrorCode")?.trim(),
    message: String = row.text("deviceErrorMsg").orEmpty().trim(),
    envelope: Boolean = false,
) {
    val available = when (row.text("available")?.trim()?.lowercase()) {
        "true", "1" -> true
        "false", "0" -> false
        else -> null
    }
    val counter = row.text("remainTime")?.trim()?.toLongOrNull()?.takeIf { it in 0L..86_400_000L }
    val duration = DeviceCountdowns.untilEnd(row.text("endUseTimeValue"), now, row.text("endUseTime"))
        ?: row.text("remainingSeconds")?.trim()?.toIntOrNull()?.takeIf { it in 1..86400 }?.let { it * 1_000L }
        ?: row.text("remainingMinutes")?.trim()?.toIntOrNull()?.takeIf { it in 1..1440 }?.let { it * MINUTE_MS }
    private val category = when {
        message.isBlank() -> MessageCategory.BLANK
        reportsFault(message) -> MessageCategory.FAULT
        "休息" in message -> MessageCategory.RESTING
        reportsOccupancy(message) -> MessageCategory.OCCUPIED
        else -> MessageCategory.OTHER
    }

    // A vendor business code can accompany a paid, running cycle. An explicit fault or
    // service restriction still wins over a stale ETA, even if availability says otherwise.
    val signal = when {
        category == MessageCategory.FAULT || code?.matches(hardwareCode) == true -> DeviceSignal.FAULT
        category == MessageCategory.RESTING && code == "5023" -> DeviceSignal.RESTING
        category == MessageCategory.OCCUPIED -> DeviceSignal.OCCUPIED
        duration != null || (counter ?: 0) > 0 -> DeviceSignal.OCCUPIED
        envelope || code == null || code.lowercase() in normalCodes || code.toDoubleOrNull() == 0.0 -> DeviceSignal.NONE
        negativeNotice.containsMatchIn(message) || clearedFault.containsMatchIn(message) || "占用" in message -> DeviceSignal.NONE
        else -> DeviceSignal.FAULT
    }

    fun diagnostic(path: String) = buildString {
        val safeCode = code?.takeIf { diagnosticCode.matches(it) && !longDigits.containsMatchIn(it) } ?: "none"
        append("endpoint=$path code=$safeCode signal=$signal message=${category.name.lowercase()} available=$available")
        for (key in listOf("endUseTimeValue", "remainTime", "remainingSeconds", "remainingMinutes")) {
            append(" $key=")
            append(!row.text(key).isNullOrBlank())
        }
        for (key in listOf("workStatus", "soldState")) {
            row.text(key)?.takeIf(statusTag::matches)?.let { append(" $key=$it") }
        }
    }
}

internal val LaundryDeviceSummary.needsDetails: Boolean
    get() = !statusKnown || (isOccupied && !canFollow)

internal fun LaundryDeviceSummary.scanNotice(success: String): String = when {
    isLocalOnly -> success
    isStale -> "$name：状态待更新，请刷新后确认。"
    hasFault -> "$name：设备故障，请换一台设备或联系商家。"
    isResting -> "$name：设备休息中，请在开放时段再试。"
    canFollow -> "$name：$statusText，可设置排队提醒。"
    hasCountdown == true -> "$name：检测到计时，请稍后刷新确认剩余时间。"
    isOccupied -> "$name：设备使用中，暂无剩余时间，无法自动提前提醒。"
    statusKnown && !available -> "$name：设备非空闲，若设备未运行，可能是设备故障。"
    else -> success
}

internal fun authExpired(): Nothing = throw RequestFailure(DomainError.AuthExpired("登录已过期，请重新短信登录"))

private fun indicatesExpired(message: String): Boolean =
    listOf("未登录", "未登陆", "请先登录").any(message::contains) || (message.contains("token", true) &&
        (message.contains("expired", true) || message.contains("过期")))

private fun malformed(): Nothing = throw RequestFailure(DomainError.ParseFailure("洗衣服务响应缺少所需字段"))

class QiekjApiClient(
    private val transport: IsolatedHttpClient,
    private val signer: QiekjRequestSigner?,
    private val authority: WasherOrderAuthority? = null,
    private val phoneBrand: String = "Android",
    internal val diagnostics: DiagnosticLogStore? = null,
) {
    init {
        require(transport.namespace == NetworkNamespace.PANGGUAI)
    }

    // Unprovisioned client keeps the unsigned read-only channel. Provisioned client uses
    // the 1.144.0 android_app wire protocol verified against official app traffic.
    private val version = if (signer == null) "1.59.3" else QiekjRequestSigner.PROTOCOL_VERSION
    private val apiChannel = if (signer == null) "channel" else QiekjRequestSigner.PROTOCOL_CHANNEL
    private val sanitizedBrand = phoneBrand.filter { it.code in 32..126 }.trim()
        .takeUnless { it.isBlank() || (signer != null && apiChannel == "android_app" && it.equals("Apple", true)) }
        ?: "Android"
    private val countdowns = MutableStateFlow(DeviceCountdowns())

    internal fun clearSamples() {
        countdowns.value = DeviceCountdowns()
    }

    private suspend fun form(
        path: String,
        fields: Map<String, String>,
        token: String? = null,
        approval: ApprovedWash? = null,
    ): JsonElement? {
        val channel = if (token == null) LOGIN_CHANNEL else apiChannel
        val timestamp = (approval?.time ?: Clock.System.now().toEpochMilliseconds()).toString()
        val authHeader = token.orEmpty()
        val response = transport.client.submitForm("https://userapi.qiekj.com/$path", parameters {
            fields.forEach { (key, value) -> append(key, value) }
            if (token != null) append("token", token)
        }) {
            header("Version", version)
            header("channel", channel)
            header("phoneBrand", sanitizedBrand)
            header("timestamp", timestamp)
            if (signer != null) {
                header("deviceId", "")
                header("Authorization", authHeader)
                header(
                    "User-Agent",
                    "QEUser/$version (com.qiekj.user; build:${QiekjRequestSigner.PROTOCOL_BUILD}; Android; userChannel:$channel) OkHttp/4.12.0",
                )
                header("sign", signer.sign(channel, timestamp, authHeader, version, "/$path"))
            }
            if (approval != null) {
                check(path == "trade/create" && signer != null && token != null && approval.fresh())
                val proof = approval.permit.proof ?: signer.riskSign(
                    channel = channel,
                    timestamp = timestamp,
                    token = token,
                    version = version,
                    path = "/$path",
                    imei = approval.purchase.machineId,
                    categoryCode = approval.purchase.categoryCode,
                    latitude = approval.permit.latitude,
                    longitude = approval.permit.longitude,
                )
                header("imei", approval.purchase.machineId)
                header("categoryCode", approval.purchase.categoryCode)
                header("lat", approval.permit.latitude)
                header("lng", approval.permit.longitude)
                header("orderRiskTimestamp", timestamp)
                header("orderRiskSign", proof)
            }
            if (token != null) {
                header("token", token)
                if (signer == null) header("Authorization", token)
            }
        }
        if (token != null && response.status.value == 401) authExpired()
        if (response.status.value == 403) {
            if (path == "trade/create") throw OrderRejected(403, "请求被平台拒绝（403）")
            if (path == "order/cancel") throw CancelOrderRejected(403, "请求被平台拒绝（403）")
            throw RequestFailure(DomainError.HttpFailure(403, "洗衣服务拒绝了此次请求（403）"))
        }
        if (!response.status.isSuccess()) throw RequestFailure(DomainError.HttpFailure(response.status.value, "洗衣服务请求失败"))
        val root = Json.parseToJsonElement(response.bodyAsText()) as? JsonObject ?: malformed()
        val code = root.text("code")?.toIntOrNull()
        val serverMsg = listOfNotNull(root.text("msg"), root.text("message")).firstOrNull(String::isNotBlank)?.trim()?.take(120)
        if (token != null && (code == 401 || listOfNotNull(root.text("msg"), root.text("message")).any(::indicatesExpired))) {
            authExpired()
        }
        if (code == null) malformed()
        if (code != 0 && code != 200) {
            if (path in DEVICE_PATHS) {
                // Never consume device data from a rejected operation, including sticker lookups.
                val status = DeviceStatus(
                    JsonObject(emptyMap()), Clock.System.now().toEpochMilliseconds(), code.toString(),
                    listOfNotNull(root.text("msg"), root.text("message")).joinToString("，"), envelope = true,
                )
                diagnostics?.record("Pangguai", status.diagnostic(path))
                if (path == "goods/normal/details" && status.signal != DeviceSignal.NONE) {
                    throw DeviceStatusResponse(status.signal)
                }
            }
            if (path == "trade/create") {
                val safeDetail = serverMsg?.takeIf { it.none(Char::isISOControl) }?.let { "$it（错误码 $code）" } ?: "错误码 $code"
                throw OrderRejected(code, safeDetail)
            }
            if (path == "order/cancel") {
                val safeDetail = serverMsg?.takeIf { it.none(Char::isISOControl) }?.let { "$it（错误码 $code）" } ?: "错误码 $code"
                throw CancelOrderRejected(code, safeDetail)
            }
            if (path == "goods/normal/skus" && code == 2128) {
                throw RequestFailure(DomainError.Unknown("此设备存在未支付订单，请先在原应用或订单状态中处理"))
            }
            val message = when (path) {
                "common/sms/sendCode" -> "验证码发送失败，请检查手机号或稍后重试"
                "user/reg" -> "短信登录失败，请检查手机号和验证码"
                else -> "洗衣服务未接受请求"
            }
            throw RequestFailure(DomainError.Unknown(message))
        }
        val data = root["data"]?.takeUnless { it == JsonNull || (it is JsonPrimitive && it.content.isBlank()) }
        if (diagnostics != null && path in DEVICE_PATHS) {
            val now = Clock.System.now().toEpochMilliseconds()
            val rows = if (data is JsonArray) data else listOfNotNull(data)
            for (row in rows) if (row is JsonObject) {
                diagnostics.record("Pangguai", DeviceStatus(row, now).diagnostic(path))
            }
        }
        return data
    }

    internal suspend fun sendSms(phone: String) {
        form("common/sms/sendCode", mapOf("phone" to phone, "template" to "reg"))
    }

    internal suspend fun login(phone: String, code: String): String {
        val data = form("user/reg", mapOf("channel" to LOGIN_CHANNEL, "phone" to phone, "verify" to code)) as? JsonObject ?: malformed()
        val token = data["token"] as? JsonPrimitive ?: malformed()
        return token.content.takeIf { token.isString && it.isNotBlank() } ?: malformed()
    }

    internal suspend fun balance(token: String): String? {
        val cents = (form("user/balance", emptyMap(), token) as? JsonObject)?.text("tokenCoin")?.toLongOrNull() ?: return null
        return if (cents >= 0) "${cents / 100}.${(cents % 100).toString().padStart(2, '0')}" else null
    }

    internal suspend fun devices(token: String): List<LaundryDeviceSummary> {
        val data = form("goods/latestUsed", mapOf("categoryCode" to "5"), token) ?: return emptyList()
        return (data as? JsonArray ?: malformed()).map { item ->
            summary(item as? JsonObject ?: malformed())
        }
    }

    // The official /skip page resolves a sticker before selecting its destination.
    // Use only the validated sticker field, never an arbitrary QR target or URL.
    internal suspend fun scanSticker(token: String, number: String): LaundryDeviceSummary {
        val key = PangguaiQrParser.fingerprint(number) ?: malformed()
        val row = form("goods/scan/v2", mapOf("NQT" to number), token) as? JsonObject ?: malformed()
        val device = summary(row)
        if (!PangguaiQrParser.isDeviceId(device.deviceId) ||
            listOf(device.deviceId, device.name, device.categoryLabel, device.locationLabel)
                .any { it.contains(number, ignoreCase = true) } ||
            (device.scanKey != null && device.scanKey != key)
        ) malformed()
        return device.copy(scanKey = key)
    }

    private fun summary(row: JsonObject, requestedId: String? = null, samples: DeviceCountdowns? = null): LaundryDeviceSummary {
        val id = row.text("goodsId")?.takeIf(String::isNotBlank) ?: requestedId ?: row.text("id")?.takeIf(String::isNotBlank) ?: malformed()
        if (id.startsWith("scan:") || (requestedId != null && requestedId != id)) malformed()
        val sampledAt = Clock.System.now().toEpochMilliseconds()
        val status = DeviceStatus(row, sampledAt)
        val available = status.available
        val signal = status.signal
        val blocked = signal == DeviceSignal.FAULT || signal == DeviceSignal.RESTING
        val occupied = signal == DeviceSignal.OCCUPIED
        // A zero remainTime, soldState or an undocumented workStatus code is not proof of vacancy.
        val counter = status.counter
        val measuredMs = samples?.observe(id, counter.takeUnless { blocked }, sampledAt)
        val remainingMs = if (blocked) null else status.duration ?: measuredMs
        val minutes = remainingMs?.let { ((it + MINUTE_MS - 1) / MINUTE_MS).toInt() }
        val conflict = available == true && (occupied || minutes != null || (counter ?: 0L) > 0L)
        val scanKey = PangguaiQrParser.fingerprint(row.text("NQT") ?: row.text("nqt"))
            ?: row.text("qrCode")?.let(PangguaiQrParser::scanKey)
        // Keep leading zeros. Never coerce a numeric 0 or 1 into a supported washer code.
        val categoryCode = row.text("categoryCode")?.trim()?.takeIf(categoryDigits::matches)
        return LaundryDeviceSummary(
            deviceId = id,
            name = row.text("goodsName")?.takeIf(String::isNotBlank)
                ?: row.text("name")?.takeIf(String::isNotBlank) ?: "胖乖设备 $id",
            hasFault = signal == DeviceSignal.FAULT,
            isResting = signal == DeviceSignal.RESTING,
            isOccupied = occupied && !conflict,
            hasCountdown = counter?.takeUnless { blocked }?.let { it > 0 },
            available = !blocked && available == true && !conflict,
            remainingMinutes = minutes.takeUnless { conflict },
            locationLabel = row.text("location").orEmpty(),
            categoryLabel = row.text("categoryName").orEmpty().ifBlank { WasherCategory.labelForCode(categoryCode).orEmpty() },
            categoryCode = categoryCode,
            statusKnown = blocked || (!conflict && (occupied || available != null || minutes != null)),
            lastUpdatedMillis = sampledAt,
            scanKey = scanKey,
            estimatedEndMillis = remainingMs?.takeUnless { conflict }?.plus(sampledAt),
        )
    }

    private class DeviceStatusResponse(val signal: DeviceSignal) : Exception()

    internal suspend fun deviceDetails(token: String, goodsId: String): LaundryDeviceSummary {
        val samples = countdowns.value
        val row = try {
            form("goods/normal/details", mapOf("goodsId" to goodsId), token) as? JsonObject ?: malformed()
        } catch (result: DeviceStatusResponse) {
            samples.observe(goodsId, null, Clock.System.now().toEpochMilliseconds())
            return LaundryDeviceSummary(
                goodsId,
                "胖乖设备 $goodsId",
                false,
                null,
                statusKnown = true,
                lastUpdatedMillis = Clock.System.now().toEpochMilliseconds(),
                hasFault = result.signal == DeviceSignal.FAULT,
                isResting = result.signal == DeviceSignal.RESTING,
                isOccupied = result.signal == DeviceSignal.OCCUPIED,
            )
        }
        if (row.isEmpty()) malformed()
        return summary(row, goodsId, samples)
    }

    internal suspend fun deviceIdentifier(token: String, goodsId: String) =
        (form("goods/normal/details", mapOf("goodsId" to goodsId), token) as? JsonObject)?.text("imei")

    internal suspend fun serviceOptions(token: String, device: LaundryDeviceSummary): CatalogRead {
        val detail = if (LaundryServices.needsCategory(device)) deviceDetails(token, device.deviceId) else null
        val classified = detail?.withCategoryFallback(device) ?: device
        val data = form("goods/normal/skus", mapOf("goodsId" to device.deviceId), token)
        return CatalogRead(LaundryServices.parse(data, classified.categoryLabel, classified.categoryCode), detail)
    }

    internal suspend fun quote(token: String, goods: String, mode: WasherItem): QuoteResult =
        WasherQuote { path, fields -> form(path, fields, token) }.check(goods, mode)

    internal val ordersEnabled = signer != null && authority != null &&
        (authority.alipayAppId == null || authority.alipayAppId!!.matches(Regex("[0-9]{16}")))

    internal fun merchant(token: String): WasherMerchant? {
        if (!ordersEnabled || authority == null) return null
        return WasherMerchant(authority) { path, fields, approval -> form(path, fields, token, approval) }
    }

    internal suspend fun readDevices(
        token: String,
        bindings: List<LaundryDeviceSummary>,
        includeRecent: Boolean,
    ): DeviceSample {
        val history = readForRefresh { devices(token) }
        val current = history.value.orEmpty().associateBy { it.deviceId }
        val missing = bindings.filterNot { it.isLocalOnly || current[it.deviceId]?.needsDetails == false }
        val extras = if (includeRecent) current.values.filter { it.needsDetails }.take(3) else emptyList()
        val details = mutableMapOf<String, SyncRead<LaundryDeviceSummary>>()
        for (group in (missing + extras).distinctBy { it.deviceId }.chunked(3)) {
            coroutineScope {
                group.map { item ->
                    async {
                        item.deviceId to readForRefresh {
                            val detail = deviceDetails(token, item.deviceId)
                            if (current[item.deviceId]?.isOccupied == true && !detail.available &&
                                !detail.hasFault && !detail.isResting && !detail.canFollow
                            ) detail.copy(statusKnown = true, isOccupied = true) else detail
                        }
                    }
                }.awaitAll().forEach { (id, result) -> details[id] = result }
            }
        }
        return DeviceSample(history, details)
    }
}
