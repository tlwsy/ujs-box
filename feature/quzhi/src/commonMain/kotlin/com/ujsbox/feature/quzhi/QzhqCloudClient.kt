package com.ujsbox.feature.quzhi

import com.ujsbox.core.common.DomainError
import com.ujsbox.core.network.IsolatedHttpClient
import com.ujsbox.core.network.NetworkNamespace
import io.ktor.client.request.*
import io.ktor.client.request.forms.submitForm
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

@Serializable internal class BathSession(
    val phone: String,
    val loginCode: String,
    val homeProjectId: String,
) {
    fun fields(project: String) = mapOf("telPhone" to phone, "loginCode" to loginCode, "projectId" to project)
    override fun toString() = "[REDACTED]"
}

internal class BathCodeReply(val random: String?, val enabled: Boolean)
internal fun bathDate(ms: Long) = (Instant.fromEpochMilliseconds(ms) + 8.hours).toString().take(19).replace('T', ' ')

private val expiredMessage = Regex(
    "(登录|登陆|会话|token|令牌|凭证).{0,8}(失效|过期|无效|下线)|重新登[录陆]|被挤下线|异地登录|已过期",
    RegexOption.IGNORE_CASE,
)

internal class QzhqCloudClient(private val transport: IsolatedHttpClient) {
    init { require(transport.namespace == NetworkNamespace.QUZHI_LOGISTICS) }

    private suspend fun request(
        path: String,
        fields: Map<String, String>,
        post: Boolean = false,
        authenticated: Boolean = true,
    ): JsonElement? {
        val url = "https://qzhqapi.china-qzxy.cn/combination/$path"
        val args = if (path == "user/verifyCode") fields else fields + mapOf("phoneSystem" to "WeChat", "version" to "5.0.0")
        val response = if (post) transport.client.submitForm(url, parameters {
            args.forEach { (key, value) -> append(key, value) }
        }) else transport.client.get(url) { args.forEach { (key, value) -> parameter(key, value) } }
        val status = response.status.value
        if (authenticated && status == 401) expired()
        val body = response.bodyAsText()
        val root = try { Json.parseToJsonElement(body) as? JsonObject } catch (_: IllegalArgumentException) { null }
        val code = root?.text("errorCode")
        if (!response.status.isSuccess() || code != "0" || root.text("success") == "false") {
            val messages = listOf("errorMsg", "errorMessage", "message", "msg", "error", "data")
            if (authenticated && (code in setOf("8", "401") ||
                    messages.any { root?.text(it)?.contains(expiredMessage) == true } ||
                    (root == null && body.length < 256 && body.contains(expiredMessage)))) expired()
            if (!response.status.isSuccess()) throw VendorError(DomainError.HttpFailure(status, "趣智后勤请求失败"))
            if (code == null) invalidData()
            throw VendorError(DomainError.Unknown(when (path) {
                "user/login", "sms/login" -> "后勤登录失败，请检查手机号和密码或验证码"
                "user/verifyCode" -> "短信发送失败，请稍后重试"
                else -> "趣智后勤未接受请求，请刷新后重试"
            }))
        }
        val data = root["data"]
        if (path != "wallet/billList") return data
        // Balance and paging fields may sit alongside the payload or inside it.
        val metadata = root - "data"
        return when (data) {
            is JsonArray -> JsonObject(metadata + ("list" to data))
            is JsonObject -> JsonObject(metadata + data)
            else -> root
        }
    }

    private fun expired(): Nothing = throw VendorError(DomainError.AuthExpired("趣智后勤登录已失效，请重新登录"))

    suspend fun requestSms(phone: String) {
        request("user/verifyCode", mapOf("telPhone" to phone, "secret" to QzxyPasswordHasher.smsSecret(phone),
            "typeId" to "3"), authenticated = false)
    }

    suspend fun login(phone: String, credential: String, sms: Boolean): BathSession {
        val fields = if (sms) mapOf("phone" to phone, "msg" to credential)
            else mapOf("telPhone" to phone, "password" to QzxyPasswordHasher.hash(credential), "typeId" to "0")
        val data = request(if (sms) "sms/login" else "user/login", fields, post = true, authenticated = false)
            as? JsonObject ?: invalidData()
        if (data.text("telPhone")?.let { it != phone } == true) invalidData()
        val project = data.text("projectId")?.let { it.toIntOrNull()?.takeIf { id -> id > 0 } ?: invalidData() }
        return BathSession(phone, data.text("loginCode") ?: invalidData(), project?.toString() ?: "43")
    }

    suspend fun projects(auth: BathSession): List<BathProject> {
        val items = request("user/group/project/list", mapOf("projectId" to auth.homeProjectId)) as? JsonArray ?: invalidData()
        return items.mapNotNull { item ->
            val row = item as? JsonObject ?: return@mapNotNull null
            val id = row.text("projectId")?.toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
            val name = row.text("projectName")?.trim() ?: return@mapNotNull null
            BathProject(id.toString(), name.removePrefix("江苏大学洗浴").trim().ifEmpty { name })
        }.distinctBy { it.projectId }
    }

    suspend fun code(auth: BathSession, id: String): BathCodeReply {
        val obj = request("user/useCode", auth.fields(id)) as? JsonObject ?: invalidData()
        val random = obj["randomCode"]
        if (random != null && random !is JsonPrimitive) invalidData()
        return BathCodeReply(obj.text("randomCode"), obj.enabled())
    }

    suspend fun toggle(auth: BathSession, id: String, enabled: Boolean) {
        request("user/useCode/status/update", auth.fields(id) + ("useCodeStatus" to if (enabled) "1" else "0"), post = true)
    }

    suspend fun setPrefix(auth: BathSession, id: String, prefix: String) {
        require(BathCodePolicy.validPrefix(prefix))
        request("user/useCode/set", auth.fields(id) + ("securityCode" to prefix), post = true)
    }

    suspend fun bills(auth: BathSession, id: String, page: Int, now: Long): BathLedger {
        val data = request("wallet/billList", auth.fields(id) + mapOf(
            "curNum" to page.toString(), "typeId" to "0", "isOpUser" to "0",
            "beginDate" to "2015-09-01 21:30:28", "endDate" to bathDate(now),
        ))
        return BathBilling.logistics(data, page, now)
    }
}

internal fun JsonObject.enabled() = when (text("useCodeStatus")) {
    "1" -> true
    "0" -> false
    else -> invalidData()
}
