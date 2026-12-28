package com.ujsbox.feature.quzhi

import com.ujsbox.core.common.DomainError
import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import io.ktor.client.request.*
import io.ktor.client.request.forms.submitForm
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal val quzhi = StorageNamespace.QUZHI
internal class VendorError(val reason: DomainError) : Exception()
internal fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
internal fun invalidData(): Nothing = throw VendorError(DomainError.ParseFailure("趣智服务响应缺少必要字段"))
@Serializable internal class LoginSession(val telephone: String, val loginCode: String, val userId: String, val accountId: String, val projectId: String) {
    fun fields() = mapOf("telephone" to telephone, "telPhone" to telephone, "loginCode" to loginCode,"userId" to userId,"accountId" to accountId,"projectId" to projectId,
        "version" to "6.5.28", "phoneSystem" to "android")
}
class QzxyCloudClient(private val transport: IsolatedHttpClient) {
    init { require(transport.namespace == NetworkNamespace.QUZHI) }
    private suspend fun request(path: String, form: Boolean, fields: Map<String,String>, unauthenticatedError: String? = null): JsonElement? {
        val url = "https://v3-api.china-qzxy.cn/$path"
        val response = if (form) transport.client.submitForm(url, parameters { fields.forEach { (k,v) -> append(k,v) } })
            else transport.client.get(url) { fields.forEach { (k,v) -> parameter(k,v) } }
        if (!response.status.isSuccess()) throw VendorError(if(unauthenticatedError == null && response.status.value in setOf(401,403)) DomainError.AuthExpired("请重新登录趣智账号") else DomainError.HttpFailure(response.status.value,"趣智服务请求失败"))
        val root = Json.parseToJsonElement(response.bodyAsText()).jsonObject
        if (path.startsWith("account/useCode/new") && root.text("errorCode") == "79") throw DryerQuotaExhausted()
        val checkingUsage = path == "order/tcpDevice/query/rateOrder/using"
        // 307 is occupancy evidence only. Never treat its payload as a successful end-of-use check.
        if (checkingUsage && root.text("errorCode") == "307") {
            val busy = root["data"] as? JsonObject
            return busy?.takeIf { it.text("orderNo") != null && it.text("isOwner") == "true" }
                ?: throw VendorError(DomainError.Unknown("设备正在使用，请确认停水后重新核对"))
        }
        if (unauthenticatedError == null && root.text("errorCode") in setOf("401","403")) throw VendorError(DomainError.AuthExpired("请重新登录趣智账号"))
        if (root.text("success") == "false" || root.text("errorCode")?.let { it != "0" } == true || (root.text("success") != "true" && root.text("errorCode") != "0"))
            throw VendorError(DomainError.Unknown(unauthenticatedError ?: "趣智服务未接受请求"))
        if (checkingUsage && (root.text("success") != "true" || !root.containsKey("data") ||
                (root.hasValue("errorCode") && root.text("errorCode") != "0"))) invalidData()
        return root["data"]
    }
    internal suspend fun login(phone: String, password: String): LoginSession {
        val data = request("user/login",true, mapOf("telephone" to phone,"password" to QzxyPasswordHasher.hash(password),"phoneSystem" to "android","type" to "0","version" to "6.5.28")) as? JsonObject ?: invalidData()
        return parseSession(phone, data)
    }
    internal suspend fun requestSmsCode(phone: String) {
        request("user/verification/code/get", false, mapOf("telephone" to phone, "typeId" to "3",
            "platform" to "1", "secret" to QzxyPasswordHasher.smsSecret(phone)), "验证码发送失败，请稍后重试")
    }
    internal suspend fun loginWithSmsCode(phone: String, smsCode: String): LoginSession {
        require(phone.matches(Regex("""[0-9]{11}""")) && smsCode.matches(Regex("""[0-9]{6}""")))
        val data = request("user/registerAndLogin", true, mapOf("telephone" to phone, "smsCode" to smsCode,
            "type" to "5", "phoneSystem" to "android", "version" to "6.5.28"), "短信登录失败，请检查验证码") as? JsonObject ?: invalidData()
        return parseSession(phone, data)
    }
    private fun parseSession(phone: String, data: JsonObject): LoginSession {
        val account = data["userAccount"] as? JsonObject ?: invalidData()
        return LoginSession(phone,data.text("loginCode") ?: invalidData(),data.text("userId") ?: invalidData(),account.text("accountId") ?: invalidData(),account.text("projectId") ?: invalidData())
    }
    internal suspend fun get(path: String, auth: LoginSession, params: Map<String,String> = emptyMap()) = request(path,false,auth.fields()+params)
    internal suspend fun billDetail(orderId: String, consumeDate: String) =
        request("order/query/account/bill/detail", false, mapOf("orderId" to orderId, "consumeDate" to consumeDate))
    internal suspend fun post(path: String, auth: LoginSession, params: Map<String,String>) = request(path,true,auth.fields() + params)
}

class QuzhiAccountRepository(private val api: QzxyCloudClient, private val secure: SecureStorage, private val cache: NamespacedCacheStore) {
    internal val sessionRevision = MutableStateFlow(0L)
    internal suspend fun session() = secure.read(quzhi,"account")?.let { Json.decodeFromString<LoginSession>(it) }
    internal suspend fun requiredSession() = session() ?: throw VendorError(DomainError.AuthExpired("请先登录趣智账号"))
    internal suspend fun requestSmsCode(phone: String) = api.requestSmsCode(phone)
    internal suspend fun loginWithSms(phone: String, smsCode: String, active: Boolean) =
        updateSession(phone, active) { api.loginWithSmsCode(phone, smsCode) }
    internal suspend fun login(phone: String, password: String, active: Boolean) =
        updateSession(phone, active) { api.login(phone, password) }

    private suspend fun updateSession(phone: String, active: Boolean, authenticate: suspend () -> LoginSession) {
        val old = session()
        if (active && old?.telephone != phone) throw VendorError(DomainError.Unknown("订单尚未结算，请使用原账号核对"))
        val new = authenticate()
        if (old?.accountId != new.accountId || old.projectId != new.projectId || old.telephone != new.telephone) {
            if (active) throw VendorError(DomainError.Unknown("请先核对原账号订单"))
            checkSignOutAllowed()
            cache.clear(quzhi)
        }
        secure.write(quzhi,"account",Json.encodeToString(new))
        sessionRevision.update { it + 1 }
    }
    private fun checkSignOutAllowed() {
        cache.waterSignOutBlock()?.let { throw VendorError(DomainError.Unknown(it.message)) }
    }
    internal suspend fun signOut() {
        checkSignOutAllowed()
        secure.clear(quzhi)
        cache.clear(quzhi)
        sessionRevision.update { it + 1 }
    }
    internal suspend fun balance(): String? = (api.get("account/wallet",requiredSession()) as? JsonObject)?.let { it.text("accountRealMoney") ?: it.text("money") }
    internal fun devices(): List<WaterDeviceSummary> = cache.read(quzhi,"devices")?.let { Json.decodeFromString(it) } ?: emptyList()
    private fun saveDevices(list: List<WaterDeviceSummary>) = cache.write(quzhi,"devices",Json.encodeToString(list))
    private fun bindings(): Map<String, String> =
        cache.read(quzhi, "water-mac-bindings")?.let { Json.decodeFromString<Map<String, String>>(it) }.orEmpty()

    private fun saveBindings(values: Map<String, String>) =
        cache.write(quzhi, "water-mac-bindings", Json.encodeToString(values))

    internal fun boundDevice(normalizedMac: String): WaterDeviceSummary? {
        val id = bindings()[normalizedMac] ?: return null
        return devices().firstOrNull { it.deviceId == id }
    }

    internal suspend fun lookup(mac: String): WaterDeviceSummary {
        require(Regex("(?i)([0-9a-f]{2}[:-]){5}[0-9a-f]{2}|[0-9a-f]{12}").matches(mac))
        val data = api.get("device/info/mac",requiredSession(),mapOf("macAddress" to mac)) as? JsonObject ?: invalidData()
        val id = data.text("snCode") ?: invalidData()
        val device = WaterDeviceSummary(id, data.text("deviceName") ?: id)
        val normalized = mac.replace(":", "").replace("-", "").uppercase()
        saveDevices(devices().filterNot { it.deviceId == id } + device)
        saveBindings(bindings().filterValues { it != id } + (normalized to id))
        return device
    }

    internal fun remove(id: String) {
        saveBindings(bindings().filterValues { it != id })
        saveDevices(devices().filterNot { it.deviceId == id })
    }
}
