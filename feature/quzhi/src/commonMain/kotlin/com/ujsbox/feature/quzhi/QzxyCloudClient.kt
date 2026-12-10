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

internal val quzhi = StorageNamespace.QUZHI
internal class VendorError(val reason: DomainError) : Exception()
internal fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
internal fun invalidData(): Nothing = throw VendorError(DomainError.ParseFailure("趣智服务响应缺少必要字段"))
@Serializable internal class LoginSession(val telephone: String, val loginCode: String, val userId: String, val accountId: String, val projectId: String) {
    fun fields() = mapOf("telephone" to telephone, "loginCode" to loginCode,"userId" to userId,"accountId" to accountId,"projectId" to projectId,
        "version" to "6.5.28", "phoneSystem" to "android")
}
class QzxyCloudClient(private val transport: IsolatedHttpClient) {
    init { require(transport.namespace == NetworkNamespace.QUZHI) }
    private suspend fun request(path: String, form: Boolean, fields: Map<String,String>): JsonElement? {
        val url = "https://v3-api.china-qzxy.cn/$path"
        val response = if (form) transport.client.submitForm(url, parameters { fields.forEach { (k,v) -> append(k,v) } })
            else transport.client.get(url) { fields.forEach { (k,v) -> parameter(k,v) } }
        if (!response.status.isSuccess()) throw VendorError(if(response.status.value in setOf(401,403)) DomainError.AuthExpired("请重新登录趣智账号") else DomainError.HttpFailure(response.status.value,"趣智服务请求失败"))
        val root = Json.parseToJsonElement(response.bodyAsText()).jsonObject
        if (root.text("errorCode") in setOf("401","403")) throw VendorError(DomainError.AuthExpired("请重新登录趣智账号"))
        if (root.text("success") == "false" || root.text("errorCode")?.let { it != "0" } == true || (root.text("success") != "true" && root.text("errorCode") != "0"))
            throw VendorError(DomainError.Unknown("趣智服务未接受请求"))
        return root["data"]
    }
    internal suspend fun login(phone: String, password: String): LoginSession {
        val data = request("user/login",true, mapOf("telephone" to phone,"password" to QzxyPasswordHasher.hash(password),"phoneSystem" to "android","type" to "0","version" to "6.5.28")) as? JsonObject ?: invalidData()
        val account = data["userAccount"] as? JsonObject ?: invalidData()
        return LoginSession(phone,data.text("loginCode") ?: invalidData(),data.text("userId") ?: invalidData(),account.text("accountId") ?: invalidData(),account.text("projectId") ?: invalidData())
    }
    internal suspend fun get(path: String, auth: LoginSession, params: Map<String,String> = emptyMap()) = request(path,false,auth.fields()+params)
    internal suspend fun post(path: String, auth: LoginSession, params: Map<String,String>) = request(path,true,auth.fields() + ("telPhone" to auth.telephone) + params)
}

class QuzhiAccountRepository(private val api: QzxyCloudClient, private val secure: SecureStorage, private val cache: NamespacedCacheStore) {
    internal fun session() = secure.read(quzhi,"account")?.let { Json.decodeFromString<LoginSession>(it) }
    internal fun requiredSession() = session() ?: throw VendorError(DomainError.AuthExpired("请先登录趣智账号"))
    internal suspend fun login(phone: String, password: String, active: Boolean) {
        val old = session()
        if (active && old?.telephone != phone) throw VendorError(DomainError.Unknown("订单尚未结算，请使用原账号核对"))
        val new = api.login(phone,password)
        if (old?.accountId != new.accountId || old.projectId != new.projectId) {
            if (active) throw VendorError(DomainError.Unknown("请先核对原账号订单"))
            cache.clear(quzhi)
        }
        secure.write(quzhi,"account",Json.encodeToString(new))
    }
    internal fun signOut() { cache.clear(quzhi); secure.clear(quzhi) }
    internal suspend fun balance(): String? = (api.get("account/wallet",requiredSession()) as? JsonObject)?.let { it.text("accountRealMoney") ?: it.text("money") }
    internal fun devices(): List<WaterDeviceSummary> = cache.read(quzhi,"devices")?.let { Json.decodeFromString(it) } ?: emptyList()
    private fun saveDevices(list: List<WaterDeviceSummary>) = cache.write(quzhi,"devices",Json.encodeToString(list))
    internal suspend fun lookup(mac: String) {
        require(Regex("(?i)([0-9a-f]{2}[:-]){5}[0-9a-f]{2}|[0-9a-f]{12}").matches(mac))
        val data = api.get("device/info/mac",requiredSession(),mapOf("macAddress" to mac)) as? JsonObject ?: invalidData()
        val id = data.text("snCode") ?: invalidData()
        saveDevices(devices().filterNot { it.deviceId == id } + WaterDeviceSummary(id,data.text("deviceName") ?: id))
    }
    internal fun remove(id: String) = saveDevices(devices().filterNot { it.deviceId == id })
}
