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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

private fun JsonObject.deviceFault(): Boolean {
    val message = text("deviceErrorMsg").orEmpty().trim()
    if (reportsFault(message) || message == "故障") return true
    // A busy machine is not a hardware failure. Never echo vendor error text in the UI.
    if (listOf("使用中", "运行中", "占用", "非空闲").any(message::contains)) return false
    val code = text("deviceErrorCode")?.trim()?.lowercase() ?: return false
    return code !in setOf("", "null", "none", "false", "ok", "success", "200") && code.toDoubleOrNull() != 0.0
}

private fun LaundryDeviceSummary.scanNotice(success: String): String = when {
    isLocalOnly -> success
    isStale -> "$name：状态待更新，请刷新后确认。"
    hasFault -> "$name：设备故障，请换一台设备或联系商家。"
    canFollow -> "$name：$statusText，可设置排队提醒。"
    hasCountdown == true -> "$name：检测到计时，请稍后刷新确认剩余时间。"
    statusKnown && !available -> "$name：设备非空闲，若设备未运行，可能是设备故障。"
    else -> success
}
private fun authExpired(): Nothing = throw RequestFailure(DomainError.AuthExpired("登录已过期，请重新短信登录"))
private fun indicatesExpired(message: String): Boolean =
    listOf("未登录", "未登陆", "请先登录").any(message::contains) || (message.contains("token", true) &&
        (message.contains("expired", true) || message.contains("过期")))
private fun malformed(): Nothing = throw RequestFailure(DomainError.ParseFailure("洗衣服务响应缺少所需字段"))
class QiekjApiClient(private val transport: IsolatedHttpClient, private val signer: QiekjRequestSigner?) {
    init { require(transport.namespace == NetworkNamespace.PANGGUAI) }
    // qiekj-android uses a dedicated channel for token reads. A provisioned client
    // keeps the signed light-life protocol for its entire session, including retries.
    private val version = if (signer == null) "1.59.3" else "1.60.3"
    private val apiChannel = if (signer == null) "channel" else "android_app"
    private val countdowns = MutableStateFlow(DeviceCountdowns())
    internal fun clearSamples() { countdowns.value = DeviceCountdowns() }

    private suspend fun form(path: String, fields: Map<String, String>, token: String? = null): JsonElement? {
        val channel = if (token == null) LOGIN_CHANNEL else apiChannel
        val timestamp = Clock.System.now().toEpochMilliseconds().toString()
        val response = transport.client.submitForm("https://userapi.qiekj.com/$path", parameters {
            fields.forEach { (key, value) -> append(key, value) }; if (token != null) append("token", token)
        }) {
            header("Version", version)
            header("channel", channel)
            header("phoneBrand", "Android")
            header("timestamp", timestamp)
            if (token != null) {
                header("token", token)
                header("Authorization", token)
                if (signer != null) header("sign", signer.sign(channel, timestamp, token, version, "/$path"))
            }
        }
        if (token != null && response.status.value in setOf(401, 403)) authExpired()
        if (!response.status.isSuccess()) throw RequestFailure(DomainError.HttpFailure(response.status.value, "洗衣服务请求失败"))
        val root = Json.parseToJsonElement(response.bodyAsText()) as? JsonObject ?: malformed()
        val code = root.text("code")?.toIntOrNull()
        if (token != null && (code == 401 || code == 403 || listOfNotNull(root.text("msg"), root.text("message")).any(::indicatesExpired))) {
            authExpired()
        }
        if (code == null) malformed()
        if (code != 0 && code != 200) {
            if (path == "goods/normal/details" && listOfNotNull(root.text("msg"), root.text("message")).any(::reportsFault)) {
                throw DeviceFaultResponse()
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
    private fun summary(row: JsonObject, requestedId: String? = null, samples: DeviceCountdowns? = null): LaundryDeviceSummary {
        val id = row.text("goodsId")?.takeIf(String::isNotBlank) ?: requestedId ?: row.text("id")?.takeIf(String::isNotBlank) ?: malformed()
        if (id.startsWith("scan:") || (requestedId != null && requestedId != id)) malformed()
        val available = when (row.text("available")?.lowercase()) {
            "true", "1" -> true
            "false", "0" -> false
            else -> null
        }
        val sampledAt = Clock.System.now().toEpochMilliseconds()
        val fault = row.deviceFault()
        // A zero remainTime, soldState or an undocumented workStatus code is not proof of vacancy.
        val counter = row.text("remainTime")?.toLongOrNull()?.takeIf { it in 0L..86_400_000L }
        val measuredMs = samples?.observe(id, counter.takeUnless { fault }, sampledAt)
        val remainingMs = if (fault) null else DeviceCountdowns.untilEnd(row.text("endUseTimeValue"), sampledAt)
            ?: row.text("remainingSeconds")?.toIntOrNull()?.takeIf { it in 1..86400 }?.let { it * 1_000L }
            ?: row.text("remainingMinutes")?.toIntOrNull()?.takeIf { it in 1..1440 }?.let { it * MINUTE_MS }
            ?: measuredMs
        val minutes = remainingMs?.let { ((it + MINUTE_MS - 1) / MINUTE_MS).toInt() }
        val conflict = available == true && (minutes != null || (counter ?: 0L) > 0L)
        val scanKey = PangguaiQrParser.fingerprint(row.text("NQT") ?: row.text("nqt"))
            ?: row.text("qrCode")?.let(PangguaiQrParser::scanKey)
        return LaundryDeviceSummary(
            deviceId = id, name = row.text("goodsName")?.takeIf(String::isNotBlank)
                ?: row.text("name")?.takeIf(String::isNotBlank) ?: "胖乖设备 $id",
            hasFault = fault, hasCountdown = counter?.takeUnless { fault }?.let { it > 0 },
            available = !fault && available == true && !conflict, remainingMinutes = minutes.takeUnless { conflict },
            locationLabel = row.text("location").orEmpty(), categoryLabel = row.text("categoryName").orEmpty(),
            statusKnown = fault || (!conflict && (available != null || minutes != null)),
            lastUpdatedMillis = sampledAt, scanKey = scanKey,
            estimatedEndMillis = remainingMs?.takeUnless { conflict }?.plus(sampledAt),
        )
    }
    private class DeviceFaultResponse : Exception()

    internal suspend fun deviceDetails(token: String, goodsId: String): LaundryDeviceSummary {
        val samples = countdowns.value
        val row = try {
            form("goods/normal/details", mapOf("goodsId" to goodsId), token) as? JsonObject ?: malformed()
        } catch (_: DeviceFaultResponse) {
            samples.observe(goodsId, null, Clock.System.now().toEpochMilliseconds())
            return LaundryDeviceSummary(goodsId, "胖乖设备 $goodsId", false, null, statusKnown = true,
                lastUpdatedMillis = Clock.System.now().toEpochMilliseconds(), hasFault = true)
        }
        if (row.isEmpty()) malformed()
        return summary(row, goodsId, samples)
    }
    internal suspend fun deviceIdentifier(token: String, goodsId: String) = (form("goods/normal/details", mapOf("goodsId" to goodsId), token) as? JsonObject)?.text("imei")
    internal suspend fun skuIds(token: String, goodsId: String) = (form("goods/normal/skus", mapOf("goodsId" to goodsId), token) as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.text("skuId") }
}

@Serializable private class Account(val phone: String, val token: String)
// null means the device query has never succeeded; an empty list is a successful read.
@Serializable private data class Snapshot(val devices: List<LaundryDeviceSummary>?, val balance: String?)
private class SyncRead<T>(val value: T?, val error: DomainError? = null)

class PangguaiRepository(private val api: QiekjApiClient, private val secure: SecureStorage, private val cache: NamespacedCacheStore) {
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
    private fun now() = Clock.System.now().toEpochMilliseconds()
    private fun account() = secure.read(namespace, "account")?.let { Json.decodeFromString<Account>(it) }
    private fun devices() = (saved + recent.devices.orEmpty()).distinctBy { it.deviceId }

    internal suspend fun handle(event: PangguaiUiEvent) = lock.withLock {
        revision++
        try {
            when (event) {
                PangguaiUiEvent.SignOut -> {
                    secure.clear(namespace)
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
        val error = failure.domainError()
        if (error is DomainError.AuthExpired) {
            secure.delete(namespace, "account")
            reset()
        }
        auth.value = PangguaiAuthState.Error(error)
        screen.value = PangguaiUiState.Error(error)
    }

    private fun reset() {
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

    private fun restore() {
        if (restored) return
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
        screen.value = PangguaiUiState.Content(timed, recent.balance, offline, message, refreshing)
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
        when (event) {
            is PangguaiUiEvent.RemoveSavedDevice -> {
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

    private fun link(local: LaundryDeviceSummary, target: LaundryDeviceSummary) {
        if (target.scanKey != null && target.scanKey != local.scanKey) return publish("此设备已关联其他二维码，请核对设备。")
        val active = timers.filter { it.endMillis > now() }
        if (active.any { it.deviceId == local.deviceId } && active.any { it.deviceId == target.deviceId }) {
            return publish("两台设备都设置了提醒，请先取消其中一个。")
        }
        val linked = target.copy(isSaved = true, scanKey = local.scanKey)
        saveDevices(listOf(linked) + saved.filterNot { it.deviceId == local.deviceId || it.deviceId == target.deviceId })
        saveTimers(active.map { if (it.deviceId == local.deviceId) it.copy(deviceId = target.deviceId, name = target.name) else it })
        publish(linked.atTime(now()).scanNotice("已关联：${target.name}"))
    }

    private suspend fun bindDevice(raw: String) {
        val account = account() ?: run {
            auth.value = PangguaiAuthState.Error(DomainError.AuthExpired("请先短信登录胖乖账号"))
            return
        }
        val key = PangguaiQrParser.scanKey(raw)
        if (key != null) {
            val known = saved.firstOrNull { it.scanKey == key }
                ?: recent.devices.orEmpty().singleOrNull { it.scanKey == key }
            if (known != null) {
                pin(known)
                return publish(known.atTime(now()).scanNotice("已识别：${known.name}"))
            }
            // No documented NQT -> goodsId service. A local card never claims a live status.
            pin(LaundryDeviceSummary(key, "胖乖设备 · ${key.takeLast(6).uppercase()}", false, null,
                isLocalOnly = true, scanKey = key))
            return publish("已识别机身码。可命名并手动计时，或关联列表中的同一台在线设备。")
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
        if (local != null) return link(local, device)
        pin(device.copy(scanKey = device.scanKey ?: previous?.scanKey))
        syncTimers()
        publish(device.scanNotice("已绑定设备：${device.name}"))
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
        restore()
        val interactive = screen.value is PangguaiUiState.Content
        if (!interactive && devices().isEmpty()) screen.value = PangguaiUiState.Loading
        else publish(refreshing = true)
        val sample = readDevices(account, saved, includeRecent = interactive)
        val balance = readForRefresh { api.balance(account.token) }
        applyRefresh(sample, balance)
    }

    private class DeviceSample(
        val history: SyncRead<List<LaundryDeviceSummary>>,
        val details: Map<String, SyncRead<LaundryDeviceSummary>>,
    )

    private suspend fun readDevices(account: Account, bindings: List<LaundryDeviceSummary>, includeRecent: Boolean): DeviceSample {
        val history = readForRefresh { api.devices(account.token) }
        val current = history.value.orEmpty().associateBy { it.deviceId }
        // Never query a local fingerprint. Only use a vendor ID confirmed by the account or scan.
        val missing = bindings.filterNot { it.isLocalOnly || current[it.deviceId]?.statusKnown == true }
        val extras = if (includeRecent) current.values.filter { !it.statusKnown }.take(3) else emptyList()
        val details = mutableMapOf<String, SyncRead<LaundryDeviceSummary>>()
        for (group in (missing + extras).distinctBy { it.deviceId }.chunked(3)) {
            coroutineScope {
                group.map { item -> async {
                    item.deviceId to readForRefresh { api.deviceDetails(account.token, item.deviceId) }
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
