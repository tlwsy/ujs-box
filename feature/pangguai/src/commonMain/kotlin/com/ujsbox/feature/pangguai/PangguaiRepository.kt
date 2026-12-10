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
        if (!response.status.isSuccess()) throw RequestFailure(if (response.status.value in setOf(401,403)) DomainError.AuthExpired("请重新登录") else DomainError.HttpFailure(response.status.value,"洗衣服务请求失败"))
        val root = Json.parseToJsonElement(response.bodyAsText()).jsonObject
        when (root.text("code")?.toIntOrNull()) {
            0, 200 -> Unit
            401, 403 -> throw RequestFailure(DomainError.AuthExpired("请重新登录"))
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
            val row = item.jsonObject
            LaundryDeviceSummary(row.text("goodsId") ?: row.text("id") ?: malformed(), row.text("goodsName").orEmpty(),
                row.text("available") == "true", row.text("remainingMinutes")?.toIntOrNull(), row.text("location").orEmpty(), row.text("categoryName").orEmpty())
        }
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
                is PangguaiUiEvent.DebugSetState -> Unit
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) {
            val error = (failure as? RequestFailure)?.reason ?: if (failure is IllegalArgumentException) DomainError.ParseFailure("无法读取洗衣数据") else DomainError.NetworkUnavailable
            auth.value = PangguaiAuthState.Error(error)
            screen.value = PangguaiUiState.Error(error)
        }
    }
    private suspend fun refresh(account: Account) {
        auth.value = PangguaiAuthState.SignedIn
        screen.value = PangguaiUiState.Loading
        try {
            val snapshot = Snapshot(api.devices(account.token), api.balance(account.token))
            cache.write(namespace,"snapshot",Json.encodeToString(snapshot)); screen.value = PangguaiUiState.Content(snapshot.devices, snapshot.balance)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) {
            if (failure is RequestFailure && failure.reason is DomainError.AuthExpired) throw failure
            val snapshot = cache.read(namespace,"snapshot")?.let { Json.decodeFromString<Snapshot>(it) } ?: throw failure
            screen.value = PangguaiUiState.Content(snapshot.devices, snapshot.balance,true,"显示上次保存的设备和余额。")
        }
    }
}
