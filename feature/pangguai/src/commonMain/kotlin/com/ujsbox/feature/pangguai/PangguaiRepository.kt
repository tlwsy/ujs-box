package com.ujsbox.feature.pangguai

import com.ujsbox.core.common.DomainError
import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import kotlin.time.Clock

private const val CHANNEL = "android_app"
private const val VERSION = "1.60.3"
private val namespace = StorageNamespace.PANGGUAI
private class RequestFailure(val reason: DomainError) : Exception()
private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
private fun authExpired(): Nothing = throw RequestFailure(DomainError.AuthExpired("登录已过期，请重新短信登录"))
private fun indicatesExpired(message: String): Boolean =
    listOf("未登录", "未登陆", "请先登录").any(message::contains) || (message.contains("token", true) &&
        (message.contains("expired", true) || message.contains("过期")))
private fun malformed(): Nothing = throw RequestFailure(DomainError.ParseFailure("洗衣服务响应缺少所需字段"))
class QiekjApiClient(private val transport: IsolatedHttpClient, private val signer: QiekjRequestSigner?) {
    init { require(transport.namespace == NetworkNamespace.PANGGUAI) }
    private suspend fun form(path: String, fields: Map<String, String>, token: String? = null): JsonElement? {
        val timestamp = Clock.System.now().toEpochMilliseconds().toString()
        val response = transport.client.submitForm("https://userapi.qiekj.com/$path", parameters {
            fields.forEach { (key, value) -> append(key, value) }; if (token != null) append("token", token)
        }) {
            header("Version", VERSION); header("channel", CHANNEL); header("phoneBrand", "Android"); header("timestamp", timestamp)
            if (token != null) {
                val registered = signer ?: throw RequestFailure(DomainError.Unknown("尚未配置服务商签名凭据"))
                header("token", token); header("Authorization", token); header("sign", registered.sign(CHANNEL, timestamp, token, VERSION, "/$path"))
            }
        }
        if (response.status.value in setOf(401, 403)) authExpired()
        if (!response.status.isSuccess()) throw RequestFailure(DomainError.HttpFailure(response.status.value, "洗衣服务请求失败"))
        val root = Json.parseToJsonElement(response.bodyAsText()) as? JsonObject ?: malformed()
        if (listOfNotNull(root.text("msg"), root.text("message")).any(::indicatesExpired)) authExpired()
        when (root.text("code")?.toIntOrNull()) {
            0, 200 -> Unit
            401, 403 -> authExpired()
            null -> malformed()
            else -> throw RequestFailure(DomainError.Unknown("洗衣服务未接受请求"))
        }
        return root["data"]?.takeUnless { it == JsonNull || (it is JsonPrimitive && it.content.isBlank()) }
    }
    internal suspend fun sendSms(phone: String) { form("common/sms/sendCode", mapOf("phone" to phone, "template" to "reg")) }
    internal suspend fun login(phone: String, code: String) = (form("user/reg", mapOf("channel" to CHANNEL, "phone" to phone, "verify" to code)) as? JsonObject)?.text("token")?.takeIf { it.isNotBlank() } ?: malformed()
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
    private fun summary(row: JsonObject, requestedId: String? = null): LaundryDeviceSummary {
        val id = row.text("goodsId")?.takeIf(String::isNotBlank) ?: row.text("id")?.takeIf(String::isNotBlank) ?: requestedId ?: malformed()
        return LaundryDeviceSummary(id, row.text("goodsName")?.takeIf(String::isNotBlank) ?: "胖乖设备 $id",
            row.text("available")?.let { it == "true" || it == "1" } ?: true, row.text("remainingMinutes")?.toIntOrNull(),
            row.text("location").orEmpty(), row.text("categoryName").orEmpty())
    }
    internal suspend fun deviceDetails(token: String, goodsId: String): LaundryDeviceSummary {
        val row = form("goods/normal/details", mapOf("goodsId" to goodsId), token) as? JsonObject ?: malformed()
        if (row.isEmpty()) malformed()
        return summary(row, goodsId)
    }
    internal suspend fun deviceIdentifier(token: String, goodsId: String) = (form("goods/normal/details", mapOf("goodsId" to goodsId), token) as? JsonObject)?.text("imei")
    internal suspend fun skuIds(token: String, goodsId: String) = (form("goods/normal/skus", mapOf("goodsId" to goodsId), token) as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.text("skuId") }
}

@Serializable private class Account(val phone: String, val token: String)
@Serializable private data class Snapshot(val devices: List<LaundryDeviceSummary>, val balance: String?)
class PangguaiRepository(private val api: QiekjApiClient, private val secure: SecureStorage, private val cache: NamespacedCacheStore) {
    private val lock = Mutex()
    private val auth = MutableStateFlow<PangguaiAuthState>(PangguaiAuthState.SignedOut)
    val authState = auth.asStateFlow()
    private val screen = MutableStateFlow<PangguaiUiState>(PangguaiUiState.Empty)
    internal val state = screen.asStateFlow()
    private fun account() = secure.read(namespace,"account")?.let { Json.decodeFromString<Account>(it) }
    internal suspend fun handle(event: PangguaiUiEvent) = lock.withLock {
        try {
            when (event) {
                PangguaiUiEvent.SignOut -> {
                    cache.clear(namespace); secure.clear(namespace); screen.value = PangguaiUiState.Empty; auth.value = PangguaiAuthState.SignedOut
                }
                is PangguaiUiEvent.SendSmsCode -> { api.sendSms(event.phone); auth.value = PangguaiAuthState.CodeSent }
                is PangguaiUiEvent.VerifySmsLogin -> {
                    val newAccount = Account(event.phone, api.login(event.phone, event.code))
                    cache.clear(namespace); screen.value = PangguaiUiState.Empty
                    secure.write(namespace,"account",Json.encodeToString(newAccount)); refresh(newAccount)
                }
                PangguaiUiEvent.Refresh -> account()?.let { refresh(it) } ?: run { auth.value = PangguaiAuthState.SignedOut; screen.value = PangguaiUiState.Empty }
                is PangguaiUiEvent.BindDeviceByQr -> bindDevice(event.qrContent)
                is PangguaiUiEvent.RemoveSavedDevice -> if (account() != null) {
                    updateBoundDevices(boundDevices().filterNot { it.deviceId == event.deviceId }, null)
                }
                is PangguaiUiEvent.DebugSetState -> Unit
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) {
            val error = (failure as? RequestFailure)?.reason ?: if (failure is IllegalArgumentException) DomainError.ParseFailure("无法读取洗衣数据") else DomainError.NetworkUnavailable
            if (error is DomainError.AuthExpired) secure.delete(namespace, "account")
            auth.value = PangguaiAuthState.Error(error)
            screen.value = PangguaiUiState.Error(error)
        }
    }
    private fun boundDevices(): List<LaundryDeviceSummary> = cache.read(namespace, "bound_devices")?.let { Json.decodeFromString(it) } ?: emptyList()
    private fun savedSnapshot() = cache.read(namespace, "snapshot")?.let { Json.decodeFromString<Snapshot>(it) }
    private fun content(snapshot: Snapshot?, bound: List<LaundryDeviceSummary>, offline: Boolean, notice: String?) = PangguaiUiState.Content(
        (bound + snapshot?.devices.orEmpty()).distinctBy { it.deviceId }, snapshot?.balance, offline, notice)

    private fun updateBoundDevices(devices: List<LaundryDeviceSummary>, notice: String?) {
        val snapshot = savedSnapshot()
        val offline = (screen.value as? PangguaiUiState.Content)?.isOfflineCached ?: (snapshot != null)
        cache.write(namespace, "bound_devices", Json.encodeToString(devices))
        auth.value = PangguaiAuthState.SignedIn
        screen.value = content(snapshot, devices, offline, notice)
    }
    private suspend fun bindDevice(raw: String) {
        val account = account() ?: run {
            auth.value = PangguaiAuthState.Error(DomainError.AuthExpired("请先短信登录胖乖账号"))
            return
        }
        val existing = screen.value as? PangguaiUiState.Content
        try {
            val id = PangguaiQrParser.extractGoodsId(raw) ?: throw RequestFailure(
                DomainError.ParseFailure("未识别到有效的胖乖设备二维码，请扫描洗衣机机身二维码"))
            val device = api.deviceDetails(account.token, id)
            updateBoundDevices(listOf(device) + boundDevices().filterNot { it.deviceId == device.deviceId }, "已绑定设备：${device.name}")
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) {
            val reason = (failure as? RequestFailure)?.reason
            if (existing == null || reason is DomainError.AuthExpired) throw failure
            screen.value = existing.copy(inlineNotice = (reason as? DomainError.ParseFailure)?.userMessage ?: "设备绑定失败，请稍后重试")
        }
    }
    private suspend fun refresh(account: Account) {
        auth.value = PangguaiAuthState.SignedIn
        screen.value = PangguaiUiState.Loading
        try {
            val snapshot = Snapshot(api.devices(account.token), api.balance(account.token))
            cache.write(namespace,"snapshot",Json.encodeToString(snapshot)); screen.value = content(snapshot, boundDevices(), false, null)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) {
            if (failure is RequestFailure && failure.reason is DomainError.AuthExpired) throw failure
            val snapshot = savedSnapshot()
            val bound = boundDevices()
            if (snapshot == null && bound.isEmpty()) throw failure
            screen.value = content(snapshot, bound, true, "显示上次保存的设备和余额。")
        }
    }
}
