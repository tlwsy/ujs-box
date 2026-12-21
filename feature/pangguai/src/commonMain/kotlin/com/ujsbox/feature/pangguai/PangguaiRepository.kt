package com.ujsbox.feature.pangguai

import com.ujsbox.core.common.DomainError
import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import kotlin.time.Clock

private const val LOGIN_CHANNEL = "android_app"
private val namespace = StorageNamespace.PANGGUAI
private class RequestFailure(val reason: DomainError) : Exception()
private fun Exception.domainError(): DomainError = when (this) {
    is RequestFailure -> reason
    is HttpRequestTimeoutException, is ConnectTimeoutException, is SocketTimeoutException -> DomainError.Timeout
    is IllegalArgumentException -> DomainError.ParseFailure("无法读取洗衣数据")
    else -> DomainError.NetworkUnavailable
}
private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
private fun reportsFault(message: String): Boolean =
    listOf("设备故障", "机器故障", "设备发生故障", "设备异常").any(message::contains) &&
        listOf("无故障", "无设备故障", "暂无设备故障", "未发生", "已恢复", "已解除").none(message::contains)

// Only a positive statement about the device counts. "非空闲", "未被占用" and
// a missing countdown are not evidence of an active cycle.
private val occupiedNotice = Regex(
    """^(?:当前|目前)?(?:[该此本]?(?:设备|机器|洗衣机|吹风机))?(?:当前|目前)?""" +
        """(?:使用中|运行中|占用中|已占用|正在(?:使用|运行)中?|(?:正在|正|已)?被(?:他人|其他人|其他用户|别人)?(?:使用|占用))(?:[，,。！!；;\s]|$)"""
)
private fun reportsOccupancy(message: String) = occupiedNotice.containsMatchIn(message.trim())

private enum class DeviceSignal { NONE, OCCUPIED, RESTING, FAULT }

private fun JsonObject.deviceSignal(): DeviceSignal {
    val message = text("deviceErrorMsg").orEmpty().trim()
    if (reportsFault(message) || message == "故障") return DeviceSignal.FAULT
    val code = text("deviceErrorCode")?.trim()?.lowercase()
    // A service-hours restriction says nothing about whether a previous cycle has finished.
    if (code == "5023" && "休息" in message) return DeviceSignal.RESTING
    if (reportsOccupancy(message)) return DeviceSignal.OCCUPIED
    // A busy machine is not a hardware failure. Never echo vendor error text in the UI.
    if (listOf("使用中", "运行中", "占用", "非空闲").any(message::contains)) return DeviceSignal.NONE
    if (code == null || code in setOf("", "null", "none", "false", "ok", "success", "200") ||
        code.toDoubleOrNull() == 0.0) return DeviceSignal.NONE
    return DeviceSignal.FAULT
}

private val LaundryDeviceSummary.needsDetails: Boolean
    get() = !statusKnown || (isOccupied && !canFollow)

private fun LaundryDeviceSummary.scanNotice(success: String): String = when {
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
private fun authExpired(): Nothing = throw RequestFailure(DomainError.AuthExpired("登录已过期，请重新短信登录"))
private fun indicatesExpired(message: String): Boolean =
    listOf("未登录", "未登陆", "请先登录").any(message::contains) || (message.contains("token", true) &&
        (message.contains("expired", true) || message.contains("过期")))
private fun malformed(): Nothing = throw RequestFailure(DomainError.ParseFailure("洗衣服务响应缺少所需字段"))
class QiekjApiClient(
    private val transport: IsolatedHttpClient, private val signer: QiekjRequestSigner?,
    private val authority: WasherOrderAuthority? = null,
    private val phoneBrand: String = "Android",
) {
    init { require(transport.namespace == NetworkNamespace.PANGGUAI) }
    // Unprovisioned client keeps the unsigned read-only channel. Provisioned client uses
    // the 1.144.0 android_app wire protocol verified against official app traffic.
    private val version = if (signer == null) "1.59.3" else QiekjRequestSigner.PROTOCOL_VERSION
    private val apiChannel = if (signer == null) "channel" else QiekjRequestSigner.PROTOCOL_CHANNEL
    private val sanitizedBrand = phoneBrand.filter { it.code in 32..126 }.ifBlank { "Android" }
    private val countdowns = MutableStateFlow(DeviceCountdowns())
    internal fun clearSamples() { countdowns.value = DeviceCountdowns() }

    private suspend fun form(
        path: String, fields: Map<String, String>, token: String? = null, approval: ApprovedWash? = null,
    ): JsonElement? {
        val channel = if (token == null) LOGIN_CHANNEL else apiChannel
        val timestamp = (approval?.time ?: Clock.System.now().toEpochMilliseconds()).toString()
        val authHeader = token.orEmpty()
        val response = transport.client.submitForm("https://userapi.qiekj.com/$path", parameters {
            fields.forEach { (key, value) -> append(key, value) }; if (token != null) append("token", token)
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
            if (path == "goods/normal/details") {
                val messages = listOfNotNull(root.text("msg"), root.text("message"))
                if (messages.any(::reportsFault)) throw DeviceStatusResponse(DeviceSignal.FAULT)
                if (messages.any(::reportsOccupancy)) throw DeviceStatusResponse(DeviceSignal.OCCUPIED)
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
        return root["data"]?.takeUnless { it == JsonNull || (it is JsonPrimitive && it.content.isBlank()) }
    }
    internal suspend fun sendSms(phone: String) { form("common/sms/sendCode", mapOf("phone" to phone, "template" to "reg")) }
    internal suspend fun login(phone: String, code: String): String {
        val data = form("user/reg", mapOf("channel" to LOGIN_CHANNEL, "phone" to phone, "verify" to code)) as? JsonObject ?: malformed()
        val token = data["token"] as? JsonPrimitive ?: malformed()
        return token.content.takeIf { token.isString && it.isNotBlank() } ?: malformed()
    }
    internal suspend fun balance(token: String): String? {
        val cents = (form("user/balance", emptyMap(), token) as? JsonObject)?.text("tokenCoin")?.toLongOrNull() ?: return null
        return if (cents >= 0) "${cents / 100}.${(cents % 100).toString().padStart(2,'0')}" else null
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
            (device.scanKey != null && device.scanKey != key)) malformed()
        return device.copy(scanKey = key)
    }

    private fun summary(row: JsonObject, requestedId: String? = null, samples: DeviceCountdowns? = null): LaundryDeviceSummary {
        val id = row.text("goodsId")?.takeIf(String::isNotBlank) ?: requestedId ?: row.text("id")?.takeIf(String::isNotBlank) ?: malformed()
        if (id.startsWith("scan:") || (requestedId != null && requestedId != id)) malformed()
        val available = when (row.text("available")?.lowercase()) {
            "true", "1" -> true
            "false", "0" -> false
            else -> null
        }
        val sampledAt = Clock.System.now().toEpochMilliseconds()
        val signal = row.deviceSignal()
        val blocked = signal == DeviceSignal.FAULT || signal == DeviceSignal.RESTING
        val occupied = signal == DeviceSignal.OCCUPIED
        // A zero remainTime, soldState or an undocumented workStatus code is not proof of vacancy.
        val counter = row.text("remainTime")?.toLongOrNull()?.takeIf { it in 0L..86_400_000L }
        val measuredMs = samples?.observe(id, counter.takeUnless { blocked }, sampledAt)
        val remainingMs = if (blocked) null else DeviceCountdowns.untilEnd(row.text("endUseTimeValue"), sampledAt)
            ?: row.text("remainingSeconds")?.toIntOrNull()?.takeIf { it in 1..86400 }?.let { it * 1_000L }
            ?: row.text("remainingMinutes")?.toIntOrNull()?.takeIf { it in 1..1440 }?.let { it * MINUTE_MS }
            ?: measuredMs
        val minutes = remainingMs?.let { ((it + MINUTE_MS - 1) / MINUTE_MS).toInt() }
        val conflict = available == true && (occupied || minutes != null || (counter ?: 0L) > 0L)
        val scanKey = PangguaiQrParser.fingerprint(row.text("NQT") ?: row.text("nqt"))
            ?: row.text("qrCode")?.let(PangguaiQrParser::scanKey)
        return LaundryDeviceSummary(
            deviceId = id, name = row.text("goodsName")?.takeIf(String::isNotBlank)
                ?: row.text("name")?.takeIf(String::isNotBlank) ?: "胖乖设备 $id",
            hasFault = signal == DeviceSignal.FAULT, isResting = signal == DeviceSignal.RESTING,
            isOccupied = occupied && !conflict,
            hasCountdown = counter?.takeUnless { blocked }?.let { it > 0 },
            available = !blocked && available == true && !conflict, remainingMinutes = minutes.takeUnless { conflict },
            locationLabel = row.text("location").orEmpty(), categoryLabel = row.text("categoryName").orEmpty(),
            statusKnown = blocked || (!conflict && (occupied || available != null || minutes != null)),
            lastUpdatedMillis = sampledAt, scanKey = scanKey,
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
            return LaundryDeviceSummary(goodsId, "胖乖设备 $goodsId", false, null, statusKnown = true,
                lastUpdatedMillis = Clock.System.now().toEpochMilliseconds(),
                hasFault = result.signal == DeviceSignal.FAULT, isOccupied = result.signal == DeviceSignal.OCCUPIED)
        }
        if (row.isEmpty()) malformed()
        return summary(row, goodsId, samples)
    }
    internal suspend fun deviceIdentifier(token: String, goodsId: String) = (form("goods/normal/details", mapOf("goodsId" to goodsId), token) as? JsonObject)?.text("imei")
    internal suspend fun serviceOptions(token: String, device: LaundryDeviceSummary): List<LaundryServiceOption> {
        val data = form("goods/normal/skus", mapOf("goodsId" to device.deviceId), token)
        return LaundryServices.parse(data, device.categoryLabel)
    }

    internal suspend fun quote(token: String, goods: String, mode: WasherItem): QuoteResult =
        WasherQuote { path, fields -> form(path, fields, token) }.check(goods, mode)

    internal val ordersEnabled = signer != null && authority != null &&
        (authority.alipayAppId == null || authority.alipayAppId!!.matches(Regex("[0-9]{16}")))

    internal fun merchant(token: String): WasherMerchant? {
        if (!ordersEnabled || authority == null) return null
        return WasherMerchant(authority) { path, fields, approval -> form(path, fields, token, approval) }
    }
}

@Serializable private class Account(val phone: String, val token: String)
// null means the device query has never succeeded; an empty list is a successful read.
@Serializable private data class Snapshot(val devices: List<LaundryDeviceSummary>?, val balance: String?)
private class SyncRead<T>(val value: T?, val error: DomainError? = null)

class PangguaiRepository(
    private val api: QiekjApiClient,
    private val secure: SecureStorage,
    private val cache: NamespacedCacheStore,
    private val orderPollDelayMillis: Long = 1_500L,
) {
    private val lock = Mutex()
    private val auth = MutableStateFlow<PangguaiAuthState>(PangguaiAuthState.SignedOut)
    val authState = auth.asStateFlow()
    private val screen = MutableStateFlow<PangguaiUiState>(PangguaiUiState.Empty)
    internal val state = screen.asStateFlow()
    private val plan = MutableStateFlow(LaundryReminderPlan(false, emptyList()))
    internal val reminderPlan = plan.asStateFlow()
    private var timers = emptyList<LaundryTimer>()
    private var saved = emptyList<LaundryDeviceSummary>()
    private var recent = Snapshot(null, null)
    private var lastRefresh = 0L
    private var revision = 0L
    private var restored = false
    private var offline = false
    private var balanceFailure: DomainError? = null
    private var notice: String? = null
    private val orders = WasherOrders(
        secure = secure,
        lock = lock,
        publish = { publish() },
        handleSessionFailure = { failure ->
            if (failure.domainError() is DomainError.AuthExpired) {
                handleFailure(failure)
                true
            } else false
        },
        onOrderPaid = ::syncAfterPayment,
        pollDelayMillis = orderPollDelayMillis,
    )
    private var simulation: SimulatedWasherOrder? = null
    private var catalog: LaundryCatalog? = null
        set(value) {
            if (value?.checkout == null) simulation = null
            field = value
        }
    private var loadingCatalog: LaundryCatalog? = null
    private var catalogHandoffNotice: String? = null
    private var handoff: PangguaiHandoff? = null
        set(value) {
            field?.revoke()
            field = value
        }
    private fun now() = Clock.System.now().toEpochMilliseconds()
    private fun account() = secure.read(namespace, "account")?.let { Json.decodeFromString<Account>(it) }
    private fun devices() = (saved + recent.devices.orEmpty()).distinctBy { it.deviceId }

    internal suspend fun handle(event: PangguaiUiEvent, active: () -> Boolean = { true }) {
        if (event is PangguaiUiEvent.PayWithAlipay ||
            event is PangguaiUiEvent.ResumePayment ||
            event is PangguaiUiEvent.CancelPayment ||
            (event is PangguaiUiEvent.CheckPayment && !event.checkout.simulated)
        ) {
            val work = lock.withLock {
                if (!active() || auth.value != PangguaiAuthState.SignedIn || orders.busy) return
                try {
                    val account = account() ?: authExpired()
                    val merchant = api.merchant(account.token) ?: return publish("暂不支持直接付款，请在胖乖生活核对。")
                    val sessionActive = { active() && auth.value == PangguaiAuthState.SignedIn }
                    val action = when (event) {
                        is PangguaiUiEvent.PayWithAlipay -> {
                            val page = catalog ?: return
                            if (!canOrder(page)) return
                            orders.start(account.phone, page, event, merchant, sessionActive) { mode ->
                                api.quote(account.token, page.deviceId, mode)
                            }
                        }
                        is PangguaiUiEvent.CheckPayment -> orders.recheck(event.checkout, merchant, sessionActive)
                        is PangguaiUiEvent.ResumePayment -> orders.resume(event.checkout, event.cashier, merchant, sessionActive)
                        is PangguaiUiEvent.CancelPayment -> orders.cancel(event.checkout, merchant, sessionActive)
                    } ?: return
                    revision++
                    catalog = null
                    handoff = null
                    publish()
                    action
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    handleFailure(failure)
                    return
                }
            }
            work()
            return
        }
        handleLocal(event)
    }

    private suspend fun syncAfterPayment(deviceId: String, pickupMinutes: Int): Boolean {
        val account = lock.withLock {
            if (auth.value != PangguaiAuthState.SignedIn) return false
            try { account() } catch (_: Exception) { null }
        } ?: return false
        var latest: LaundryDeviceSummary? = null
        repeat(2) { attempt ->
            val sample = readForRefresh { api.deviceDetails(account.token, deviceId) }
            val detail = sample.value
            if (detail != null) {
                latest = detail
                if (detail.canFollow) return@repeat
            }
            if (attempt == 0 && orderPollDelayMillis > 0L) delay(orderPollDelayMillis)
        }
        return lock.withLock {
            if (auth.value != PangguaiAuthState.SignedIn) return@withLock false
            val existing = devices().firstOrNull { it.deviceId == deviceId }
            val fresh = latest
            val target = when {
                fresh != null && existing != null -> fresh.copy(
                    isSaved = true,
                    name = existing.name,
                    scanKey = existing.scanKey ?: fresh.scanKey,
                    locationLabel = fresh.locationLabel.ifBlank { existing.locationLabel },
                    categoryLabel = fresh.categoryLabel.ifBlank { existing.categoryLabel },
                )
                fresh != null -> fresh.copy(isSaved = true)
                existing != null -> existing
                else -> return@withLock false
            }
            pin(target)
            val now = now()
            val timer = LaundryTimer.startAutoAfterPayment(target, pickupMinutes, now)
            if (timer != null) {
                val others = timers.filter { it.endMillis > now && it.deviceId != target.deviceId }
                if (others.size < 20) saveTimers(others + timer, now)
            }
            lastRefresh = 0L
            publish()
            timer != null
        }
    }

    private fun canOrder(page: LaundryCatalog): Boolean {
        if (!api.ordersEnabled || !orders.clearToOrder || page.loading || page.checkout != null) return false
        val device = devices().firstOrNull { it.deviceId == page.deviceId && !it.isLocalOnly } ?: return false
        return !device.isStale && !device.hasFault && !device.isResting && !device.isOccupied &&
            device.hasCountdown != true && device.remainingMinutes == null &&
            (!device.statusKnown || device.available)
    }

    private suspend fun handleLocal(event: PangguaiUiEvent) = lock.withLock {
        revision++
        try {
            if (orders.visible != null && event !is PangguaiUiEvent.DismissCheckout &&
                event != PangguaiUiEvent.SignOut && event !is PangguaiUiEvent.VerifySmsLogin &&
                event != PangguaiUiEvent.Refresh) return@withLock
            when (event) {
                PangguaiUiEvent.SignOut -> {
                    // A pending merchant order outlives the login. Never let logout cause a duplicate.
                    secure.delete(namespace, "account")
                    reset()
                    auth.value = PangguaiAuthState.SignedOut
                }
                is PangguaiUiEvent.SendSmsCode -> {
                    api.sendSms(event.phone)
                    auth.value = PangguaiAuthState.CodeSent
                }
                is PangguaiUiEvent.VerifySmsLogin -> {
                    val newAccount = Account(event.phone, api.login(event.phone, event.code))
                    reset()
                    secure.write(namespace, "account", Json.encodeToString(newAccount))
                    refresh(newAccount)
                }
                PangguaiUiEvent.Refresh -> account()?.let { refresh(it) } ?: run {
                    reset()
                    auth.value = PangguaiAuthState.SignedOut
                }
                is PangguaiUiEvent.BindDeviceByQr -> bindDevice(event.qrContent)
                is PangguaiUiEvent.DebugSetState -> Unit
                else -> if (auth.value == PangguaiAuthState.SignedIn) edit(event)
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { handleFailure(failure) }
    }

    private fun handleFailure(failure: Exception) {
        handoff = null
        catalog = null
        val error = failure.domainError()
        if (error is DomainError.AuthExpired) {
            secure.delete(namespace, "account")
            reset()
        }
        auth.value = PangguaiAuthState.Error(error)
        screen.value = PangguaiUiState.Error(error)
    }

    private fun reset() {
        orders.reset()
        handoff = null
        catalog = null
        loadingCatalog = null
        catalogHandoffNotice = null
        api.clearSamples()
        plan.value = LaundryReminderPlan(true, emptyList())
        saved = emptyList()
        timers = emptyList()
        recent = Snapshot(null, null)
        lastRefresh = 0
        restored = false
        offline = false
        balanceFailure = null
        notice = null
        screen.value = PangguaiUiState.Empty
        cache.clear(namespace)
    }

    private fun restore(account: Account) {
        if (restored) return
        orders.restore(account.phone, api.ordersEnabled)
        saved = cache.read(namespace, "bound_devices")?.let { Json.decodeFromString<List<LaundryDeviceSummary>>(it) }
            .orEmpty().map { it.copy(isSaved = true, isStale = !it.isLocalOnly) }
        val snapshot = cache.read(namespace, "snapshot")?.let { Json.decodeFromString<Snapshot>(it) }
        recent = Snapshot(snapshot?.devices?.map { it.copy(isStale = true) }, snapshot?.balance)
        val now = now()
        timers = cache.read(namespace, "reminders")?.let { Json.decodeFromString<List<LaundryTimer>>(it) }
            .orEmpty().filter { it.endMillis > now && saved.any { d -> d.deviceId == it.deviceId } }
        plan.value = LaundryReminderPlan(true, timers.flatMap { it.alerts(now) })
        offline = saved.any { !it.isLocalOnly } || snapshot != null
        restored = true
    }

    private fun saveDevices(list: List<LaundryDeviceSummary>) {
        if (list == saved) return
        cache.write(namespace, "bound_devices", Json.encodeToString(list))
        saved = list
    }

    private fun saveTimers(list: List<LaundryTimer>, now: Long = now()) {
        val active = list.filter { it.endMillis > now }
        if (active == timers) return
        cache.write(namespace, "reminders", Json.encodeToString(active))
        timers = active
        plan.value = LaundryReminderPlan(true, active.flatMap { it.alerts(now) })
    }

    private fun publish(message: String? = notice, refreshing: Boolean = false) {
        notice = message
        val now = now()
        val timed = devices().map { device ->
            val timer = timers.firstOrNull { it.deviceId == device.deviceId }
            device.atTime(now).copy(reminder = timer?.ui(now))
        }
        if (handoff?.expired == true) handoff = null
        val visible = catalog?.let { page ->
            val device = timed.firstOrNull { it.deviceId == page.deviceId && !it.isLocalOnly }
            if (device == null) {
                catalog = null
                return@let null
            }
            val reminderExists = device.reminder != null && (page.selected?.pickupMinutes ?: 0) > 0
            page.copy(
                deviceName = device.name,
                directPaymentAvailable = canOrder(page),
                handoff = handoff?.takeIf { device.scanKey != null && it.scanKey == device.scanKey },
                canSetPickup = !reminderExists && (page.selected?.pickupMinutes ?: 0) in 1..240,
                notice = catalogHandoffNotice ?: when {
                    reminderExists -> "该设备已设置提醒，可在设备卡片中管理。"
                    device.hasFault || device.isResting || device.isOccupied || device.canFollow -> device.statusText
                    else -> null
                },
            )
        }
        screen.value = PangguaiUiState.Content(timed, recent.balance, offline, message, refreshing, handoff, visible,
            payment = orders.visible, pendingPayment = orders.hidden)
    }

    private fun beginCatalog(device: LaundryDeviceSummary) {
        catalogHandoffNotice = null
        if (!device.isLocalOnly) catalog = LaundryCatalog(device.deviceId, device.name, loading = true)
    }

    // Do not hold the repository mutex during a service read. A newer scan,
    // dismissal, account change or retry invalidates the earlier request by identity.
    internal suspend fun loadPendingCatalog() {
        val (page, device, account) = lock.withLock {
            val page = catalog?.takeIf { it.loading && it !== loadingCatalog } ?: return
            if (auth.value != PangguaiAuthState.SignedIn) return
            val device = devices().firstOrNull { !it.isLocalOnly && it.deviceId == page.deviceId } ?: return
            val current = try { account() ?: authExpired() } catch (failure: Exception) {
                handleFailure(failure)
                return
            }
            loadingCatalog = page
            Triple(page, device, current)
        }
        try {
            val result = readForRefresh { api.serviceOptions(account.token, device) }
            lock.withLock {
                if (catalog !== page) return
                val error = when (result.error) {
                    null -> null
                    DomainError.Timeout -> "查询超时，请重试。"
                    DomainError.NetworkUnavailable -> "网络不可用，请检查网络后重试。"
                    is DomainError.ParseFailure -> "暂时无法读取模式和价格，请在官方页面核对。"
                    else -> "未能获取模式和价格，请稍后重试。"
                }
                catalog = page.copy(loading = false, options = result.value.orEmpty(), errorMessage = error)
                publish()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            lock.withLock { if (catalog === page) handleFailure(failure) }
        } finally {
            withContext(NonCancellable) {
                lock.withLock {
                    if (loadingCatalog === page) loadingCatalog = null
                    if (catalog === page) {
                        catalog = page.copy(loading = false, errorMessage = "查询已中断，请重试。")
                        publish()
                    }
                }
            }
        }
    }

    internal suspend fun checkSelectedPrice(option: LaundryServiceOption) {
        val mode = option.quoteItem ?: return
        val (page, account) = lock.withLock {
            val current = catalog ?: return
            if (current.selected !== option || current.checkingPrice || auth.value != PangguaiAuthState.SignedIn) return
            val account = try { account() ?: authExpired() } catch (failure: Exception) {
                handleFailure(failure)
                return
            }
            val pending = current.copy(checkingPrice = true, priceNotice = null)
            catalog = pending
            publish()
            pending to account
        }
        try {
            val result = readForRefresh { api.quote(account.token, page.deviceId, mode) }
            lock.withLock {
                if (catalog !== page) return
                val message = result.value?.message ?: when (result.error) {
                    DomainError.Timeout -> "核价超时，可重新选择模式。"
                    DomainError.NetworkUnavailable -> "网络不可用，暂时无法核价。"
                    else -> "暂时无法核价，请在官方页面确认。"
                }
                catalog = page.copy(checkingPrice = false, priceNotice = message)
                publish()
            }
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) {
                lock.withLock {
                    if (catalog === page) {
                        catalog = page.copy(checkingPrice = false, priceNotice = "核价已中断，请重试。")
                        publish()
                    }
                }
            }
            throw cancelled
        } catch (failure: Exception) {
            lock.withLock { if (catalog === page) handleFailure(failure) }
        }
    }

    // Don't queue periodic work behind an explicit scan or logout. All deadlines use absolute time.
    internal fun tick() {
        if (!lock.tryLock()) return
        try {
            if (screen.value is PangguaiUiState.Content) publish()
        } finally { lock.unlock() }
    }

    // Slow background reads must not freeze the countdown or block cancellation. A user
    // event (in particular sign-out or account change) invalidates the entire in-flight read.
    internal suspend fun pollIfDue() {
        if (!lock.tryLock()) return
        val version = revision
        val bindings = saved
        val account = try {
            if (auth.value != PangguaiAuthState.SignedIn || screen.value !is PangguaiUiState.Content ||
                now() - lastRefresh in 0L until 29_000L || devices().isEmpty()) return
            account() ?: return
        } catch (failure: Exception) {
            handleFailure(failure)
            return
        } finally { lock.unlock() }
        try {
            val sample = readDevices(account, bindings, includeRecent = true)
            lock.withLock {
                if (version == revision) applyRefresh(sample, null)
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) {
            lock.withLock { if (version == revision) handleFailure(failure) }
        }
    }

    private fun edit(event: PangguaiUiEvent) {
        if (event == PangguaiUiEvent.OpenPayment) {
            if (orders.hidden == null) return
            handoff = null
            catalog = null
            orders.open()
            return publish()
        }
        if (event is PangguaiUiEvent.DismissCheckout && !event.checkout.simulated) {
            orders.dismiss(event.checkout)
            return publish()
        }
        val page = catalog
        if (page != null && event is PangguaiUiEvent.SimulatePayment) {
            val order = SimulatedWasherOrder.create(page, event.option) ?: return
            simulation = order
            // Do not leave a live device handoff underneath a simulated transaction.
            handoff = null
            catalogHandoffNotice = null
            catalog = page.copy(checkout = order.current, selected = null, checkingPrice = false, priceNotice = null)
            return publish()
        }
        if (page?.checkout != null) {
            val order = simulation ?: return
            when (event) {
                is PangguaiUiEvent.SimulationResult -> order.answer(event.checkout, event.result)
                is PangguaiUiEvent.CheckPayment -> order.recheck(event.checkout)
                is PangguaiUiEvent.DismissCheckout -> {
                    if (event.checkout !== order.current) return
                    catalog = page.copy(checkout = null)
                    return publish()
                }
                PangguaiUiEvent.CloseCatalog -> {
                    catalog = null
                    return publish()
                }
                else -> return
            }
            catalog = page.copy(checkout = order.current)
            return publish()
        }
        if (event is PangguaiUiEvent.HandoffResult) {
            if (event.handoff !== handoff) return
            handoff = null
            val message = if (event.opened) {
                // The next foreground poll checks for new history. Never infer a purchase or start a timer.
                lastRefresh = 0L
                "已尝试打开支付宝，如未进入设备页请用支付宝「扫一扫」。"
            } else {
                "未能打开支付宝，请确认已安装支付宝，或用支付宝扫一扫扫描机身码。"
            }
            // A user may leave for Alipay before the price request finishes.
            if ((screen.value as? PangguaiUiState.Content)?.catalog?.handoff === event.handoff) {
                catalogHandoffNotice = message
            }
            return publish(message)
        }
        if (event is PangguaiUiEvent.RemoveSavedDevice || event is PangguaiUiEvent.LinkDevice ||
            event is PangguaiUiEvent.RenameDevice) handoff = null
        when (event) {
            is PangguaiUiEvent.OpenCatalog -> {
                val device = devices().firstOrNull { !it.isLocalOnly && it.deviceId == event.deviceId } ?: return
                if (catalog?.deviceId == event.deviceId && catalog?.loading == true) return
                beginCatalog(device)
                publish()
            }
            PangguaiUiEvent.CloseCatalog -> {
                catalog = null
                publish()
            }
            is PangguaiUiEvent.SelectService -> {
                val page = catalog ?: return
                if (page.options.none { it === event.option }) return
                if (page.selected === event.option && page.checkingPrice) return
                catalog = page.copy(selected = event.option, checkingPrice = false, priceNotice = null)
                publish()
            }
            is PangguaiUiEvent.StartModeTimer -> {
                val page = catalog ?: return
                if (page.selected !== event.option || event.option.pickupMinutes !in 1..240) return
                if (timers.any { it.deviceId == page.deviceId && it.endMillis > now() }) return
                catalog = null
                edit(PangguaiUiEvent.StartReminder(page.deviceId, true, event.option.pickupMinutes))
            }
            is PangguaiUiEvent.RemoveSavedDevice -> {
                if (catalog?.deviceId == event.deviceId) catalog = null
                saveTimers(timers.filterNot { it.deviceId == event.deviceId })
                saveDevices(saved.filterNot { it.deviceId == event.deviceId })
                publish("已移除保存的设备及其提醒")
            }
            is PangguaiUiEvent.RenameDevice -> {
                val name = event.name.trim()
                if (name.length !in 1..32 || name.any { it.isISOControl() }) return publish("请输入 1 至 32 个字符的设备名称")
                val device = devices().find { it.deviceId == event.deviceId } ?: return
                pin(device.copy(name = name))
                saveTimers(timers.map { if (it.deviceId == event.deviceId) it.copy(name = name) else it })
                publish("已保存设备名")
            }
            is PangguaiUiEvent.LinkDevice -> {
                val local = saved.find { it.deviceId == event.deviceId && it.isLocalOnly } ?: return
                val target = devices().find { it.deviceId == event.targetId && !it.isLocalOnly } ?: return
                link(local, target)
            }
            is PangguaiUiEvent.StartReminder -> {
                val device = devices().find { it.deviceId == event.deviceId } ?: return
                val now = now()
                val timer = LaundryTimer.start(device, event.isPickup, event.minutes, now)
                    ?: return publish("暂无有效的剩余时间，请刷新或手动输入 1 至 240 分钟。")
                val others = timers.filter { it.endMillis > now && it.deviceId != device.deviceId }
                if (others.size >= 20) return publish("提醒数量已达上限，请先取消不需要的提醒。")
                if (!device.isSaved) pin(device)
                saveTimers(others + timer, now)
                publish(if (timer.endMillis - now <= 3 * MINUTE_MS) "预计不足 3 分钟，请现在准备。" else "已设置提醒，实际结束时间以设备为准。")
            }
            is PangguaiUiEvent.CancelReminder -> {
                saveTimers(timers.filterNot { it.deviceId == event.deviceId })
                publish("已取消提醒")
            }
            else -> Unit
        }
    }

    private fun pin(device: LaundryDeviceSummary) {
        saveDevices(listOf(device.copy(isSaved = true)) + saved.filterNot { it.deviceId == device.deviceId })
    }

    private fun link(local: LaundryDeviceSummary, target: LaundryDeviceSummary, scanned: Boolean = false) {
        if (target.scanKey != null && target.scanKey != local.scanKey) return publish("此设备已关联其他二维码，请核对设备。")
        val active = timers.filter { it.endMillis > now() }
        if (active.any { it.deviceId == local.deviceId } && active.any { it.deviceId == target.deviceId }) {
            return publish("两台设备都设置了提醒，请先取消其中一个。")
        }
        val linked = target.copy(isSaved = true, scanKey = local.scanKey)
        saveDevices(listOf(linked) + saved.filterNot { it.deviceId == local.deviceId || it.deviceId == target.deviceId })
        saveTimers(active.map { if (it.deviceId == local.deviceId) it.copy(deviceId = target.deviceId, name = target.name) else it })
        syncTimers()
        if (scanned) beginCatalog(linked)
        publish(linked.atTime(now()).scanNotice("已关联：${target.name}"))
    }

    private suspend fun bindDevice(raw: String) {
        handoff = null
        catalog = null
        val account = account() ?: run {
            auth.value = PangguaiAuthState.Error(DomainError.AuthExpired("请先短信登录胖乖账号"))
            return
        }
        val key = PangguaiQrParser.scanKey(raw)
        if (key != null) {
            val known = saved.firstOrNull { it.scanKey == key }
                ?: recent.devices.orEmpty().singleOrNull { it.scanKey == key }
            val device = known ?: LaundryDeviceSummary(key, "胖乖设备 · ${key.takeLast(6).uppercase()}", false, null,
                isLocalOnly = true, scanKey = key)
            val number = PangguaiQrParser.stickerNumber(raw)
            if (device.isLocalOnly && number != null) return resolveSticker(account, raw, number, device)
            pin(device)
            handoff = PangguaiQrParser.alipayHandoff(raw, device.name)
            beginCatalog(device)
            val success = if (known == null) "已识别机身码。可命名并手动计时，或关联列表中的同一台在线设备。"
                else "已识别：${device.name}"
            return publish(device.atTime(now()).scanNotice(success))
        }
        val id = PangguaiQrParser.extractGoodsId(raw) ?: return publish("未识别到有效的胖乖设备二维码，请扫描机身贴纸。")
        val result = readForRefresh { api.deviceDetails(account.token, id) }
        val device = result.value ?: return publish(when (val reason = result.error) {
            is DomainError.ParseFailure -> reason.userMessage
            DomainError.Timeout -> "设备查询超时，请稍后重试。"
            else -> "设备绑定失败，请稍后重试。"
        })
        val previous = saved.firstOrNull { it.deviceId == id }
        val local = saved.firstOrNull { it.isLocalOnly && it.scanKey == device.scanKey }
        if (local != null) return link(local, device, scanned = true)
        pin(device.copy(scanKey = device.scanKey ?: previous?.scanKey))
        syncTimers()
        beginCatalog(device)
        publish(device.scanNotice("已绑定设备：${device.name}"))
    }

    private suspend fun resolveSticker(account: Account, raw: String, number: String, local: LaundryDeviceSummary) {
        publish("正在查询机身码对应的设备…", refreshing = true)
        val key = local.scanKey
        fun fallback(error: DomainError?) {
            pin(local)
            handoff = PangguaiQrParser.alipayHandoff(raw, local.name)
            val reason = when (error) {
                DomainError.Timeout -> "查询超时"
                DomainError.NetworkUnavailable -> "网络不可用"
                is DomainError.ParseFailure -> "设备信息不完整"
                else -> "未能查询在线设备"
            }
            publish("已识别机身码，$reason。仅保存在本机，可手动计时或重新扫码。")
        }
        val result = readForRefresh { api.scanSticker(account.token, number) }
        val scanned = result.value ?: return fallback(result.error)
        val previous = devices().firstOrNull { it.deviceId == scanned.deviceId }
        if (previous?.scanKey != null && previous.scanKey != key) {
            return publish("该设备已关联其他机身码，请核对设备。")
        }
        val details = if (scanned.needsDetails) readForRefresh {
            api.deviceDetails(account.token, scanned.deviceId)
        } else null
        val fresh = details?.value
        // A scan can return only an ID and a category. Don't permanently pin a
        // placeholder on a failed detail read; rescanning must be able to retry.
        if (details?.error != null) return fallback(details.error)
        if (fresh?.scanKey != null && fresh.scanKey != key) return publish("机身码与设备详情不符，请核对设备。")
        val status = if (fresh == null || (scanned.statusKnown && !fresh.statusKnown)) scanned else fresh
        val name = previous?.takeIf { it.isSaved }?.name
            ?: scanned.name.takeUnless { it == "胖乖设备 ${scanned.deviceId}" }
            ?: previous?.name ?: status.name
        val target = status.copy(name = name, scanKey = key,
            locationLabel = status.locationLabel.ifBlank { scanned.locationLabel },
            categoryLabel = status.categoryLabel.ifBlank { scanned.categoryLabel })
        handoff = PangguaiQrParser.alipayHandoff(raw, name)
        if (local.isSaved) return link(local, target, scanned = true)
        pin(target)
        syncTimers()
        beginCatalog(target)
        publish(target.scanNotice("已识别：$name"))
    }

    private fun syncTimers() {
        val now = now()
        val byId = saved.associateBy { it.deviceId }
        saveTimers(timers.mapNotNull { timer ->
            val device = byId[timer.deviceId] ?: return@mapNotNull null
            // A fault invalidates device-based predictions, not a user's independent manual timer.
            if (!timer.manual && device.hasFault && !device.atTime(now).isStale) return@mapNotNull null
            timer.reconcile(device, now)
        }, now)
    }

    private suspend fun <T> readForRefresh(read: suspend () -> T): SyncRead<T> = try {
        SyncRead(read())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        val error = failure.domainError()
        if (error is DomainError.AuthExpired) throw failure
        SyncRead(null, error)
    }

    private suspend fun refresh(account: Account) {
        auth.value = PangguaiAuthState.SignedIn
        restore(account)
        val interactive = screen.value is PangguaiUiState.Content
        if (!interactive && devices().isEmpty()) screen.value = PangguaiUiState.Loading
        else publish(refreshing = true)
        val sample = readDevices(account, saved, includeRecent = interactive)
        val balance = readForRefresh { api.balance(account.token) }
        applyRefresh(sample, balance)
        // The app shell loads history even when the laundry page is closed. That read
        // must not defer the first foreground status query by a full polling interval.
        if (!interactive && sample.history.value.orEmpty().any { it.needsDetails && it.deviceId !in sample.details }) {
            lastRefresh = 0L
        }
    }

    private class DeviceSample(
        val history: SyncRead<List<LaundryDeviceSummary>>,
        val details: Map<String, SyncRead<LaundryDeviceSummary>>,
    )

    private suspend fun readDevices(account: Account, bindings: List<LaundryDeviceSummary>, includeRecent: Boolean): DeviceSample {
        val history = readForRefresh { api.devices(account.token) }
        val current = history.value.orEmpty().associateBy { it.deviceId }
        // Never query a local fingerprint. Only use a vendor ID confirmed by the account or scan.
        val missing = bindings.filterNot { it.isLocalOnly || current[it.deviceId]?.needsDetails == false }
        val extras = if (includeRecent) current.values.filter { it.needsDetails }.take(3) else emptyList()
        val details = mutableMapOf<String, SyncRead<LaundryDeviceSummary>>()
        for (group in (missing + extras).distinctBy { it.deviceId }.chunked(3)) {
            coroutineScope {
                group.map { item -> async {
                    item.deviceId to readForRefresh {
                        val detail = api.deviceDetails(account.token, item.deviceId)
                        // A zero/absent timer cannot erase explicit occupancy from this same refresh.
                        if (current[item.deviceId]?.isOccupied == true && !detail.available &&
                            !detail.hasFault && !detail.isResting && !detail.canFollow) {
                            detail.copy(statusKnown = true, isOccupied = true)
                        } else detail
                    }
                } }.awaitAll().forEach { (id, result) -> details[id] = result }
            }
        }
        return DeviceSample(history, details)
    }

    private fun applyRefresh(sample: DeviceSample, balance: SyncRead<String?>?) {
        val history = sample.history
        val details = sample.details
        val current = history.value.orEmpty().associateBy { it.deviceId }
        val updated = saved.map { device ->
            if (device.isLocalOnly) return@map device
            val fresh = details[device.deviceId]?.value ?: current[device.deviceId]
            if (fresh == null) device.copy(isStale = true)
            else fresh.copy(
                isSaved = true, name = device.name, scanKey = device.scanKey ?: fresh.scanKey,
                locationLabel = fresh.locationLabel.ifBlank { device.locationLabel },
                categoryLabel = fresh.categoryLabel.ifBlank { device.categoryLabel },
            )
        }
        val fallback = if (history.error != null) recent.devices?.map { it.copy(isStale = true) } else null
        val observed = history.value?.map { item ->
            val detail = details[item.deviceId]?.value ?: return@map item
            detail.copy(name = item.name, scanKey = item.scanKey ?: detail.scanKey,
                categoryLabel = detail.categoryLabel.ifBlank { item.categoryLabel },
                locationLabel = detail.locationLabel.ifBlank { item.locationLabel })
        }
        // A scan may precede the first online record. Join only on an unambiguous vendor
        // fingerprint, never by display name, room, category, list position or sticker number.
        val resolved = mutableMapOf<String, LaundryDeviceSummary>()
        val merged = updated.map { local ->
            if (!local.isLocalOnly || local.scanKey == null) return@map local
            val target = observed?.singleOrNull { it.scanKey == local.scanKey } ?: return@map local
            if (updated.any { it.deviceId == target.deviceId }) return@map local
            target.copy(isSaved = true).also { resolved[local.deviceId] = it }
        }
        saveDevices(merged)
        if (resolved.isNotEmpty()) {
            saveTimers(timers.map { timer ->
                val target = resolved[timer.deviceId] ?: return@map timer
                timer.copy(deviceId = target.deviceId, name = target.name)
            })
        }
        if (balance != null) balanceFailure = balance.error
        recent = Snapshot(observed ?: fallback, if (balance == null || balance.error != null) recent.balance else balance.value)
        if (history.error == null || (balance != null && balance.error == null)) {
            cache.write(namespace, "snapshot", Json.encodeToString(recent))
        }
        offline = fallback != null || saved.any { it.isStale } || (balanceFailure != null && recent.balance != null)
        syncTimers()
        lastRefresh = now()
        val failed = details.values.firstNotNullOfOrNull { it.error }
        publish(syncNotice(history.error ?: failed, balanceFailure))
    }

    private fun syncNotice(devices: DomainError?, balance: DomainError?): String? {
        val error = devices ?: balance ?: return null
        val subject = when {
            devices == null -> "余额"
            balance == null -> "设备列表"
            else -> "设备列表和余额"
        }
        val reason = when (error) {
            DomainError.Timeout -> "同步超时"
            DomainError.NetworkUnavailable -> "因网络问题未同步"
            is DomainError.ParseFailure -> "数据格式异常"
            else -> "暂时无法同步"
        }
        return "$subject$reason，请稍后刷新。"
    }
}
