package com.ujsbox.schoolauth

import com.ujsbox.core.common.DomainError
import com.ujsbox.core.network.SecureCookiesStorage
import com.ujsbox.core.storage.*
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.*
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*

class DefaultCampusAuthRepository(private val http: CampusHttpExecutor, private val cookies: SecureCookiesStorage,
    private val storage: SecureStorage) : CampusAuthRepository {
    private val ns = StorageNamespace.SCHOOL_AUTH
    private val mutex = Mutex()
    private val session = MutableStateFlow<CampusAuthSessionState>(CampusAuthSessionState.SignedOut)
    private val mode = MutableStateFlow(CampusNetworkMode.AUTO)
    private val ui = MutableStateFlow<CampusAuthUiState>(CampusAuthUiState.SignedOut("", mode.value, null))
    // A random per-login key keeps account identifiers out of the offline database.
    private val scopeId by lazy { MutableStateFlow(storage.read(ns, "academicCacheScope")) }
    override val cacheScope get() = scopeId.asStateFlow()
    private fun forgetScope() {
        scopeId.value = null
        storage.delete(ns, "academicCacheScope")
    }
    override val state = session.asStateFlow()
    override val networkMode = mode.asStateFlow()
    override val authUiState = ui.asStateFlow()
    private val loginUrl = "https://pass.ujs.edu.cn/cas/login"
    private class Challenge(val id: String, val page: CampusResponse, val form: CasLoginForm, val image: String?)
    private var challenge: Challenge? = null
    override fun savedStudentId() = storage.read(ns, "savedStudentId").orEmpty()

    private suspend fun action(block: suspend () -> Unit) = withContext(Dispatchers.Default) { mutex.withLock {
        try { block() }
        catch (e: CancellationException) { throw e }
        catch (e: VpnConflictException) { ui.value = CampusAuthUiState.VpnConflict(DomainError.VpnConflict("无法连接校内服务，请检查 VPN 或代理", e.canIgnore), mode.value) }
        catch (e: CampusFailure) { ui.value = CampusAuthUiState.Error(e.error, mode.value) }
        catch (e: Exception) { ui.value = CampusAuthUiState.Error(DomainError.Unknown("认证或安全存储暂不可用"), mode.value) }
    } }
    override fun setNetworkMode(mode: CampusNetworkMode) = runBlocking { action {
        if (this@DefaultCampusAuthRepository.mode.value == mode) return@action
        this@DefaultCampusAuthRepository.mode.value = mode
        challenge = null
        restoreLocked()
    } }
    override suspend fun login(studentId: String, password: String, rememberAccount: Boolean, captchaCode: String?, ignoreVpnConflict: Boolean) = action {
        val id = studentId.trim()
        if (id.isEmpty() || password.isEmpty()) throw CampusFailure(DomainError.AuthExpired("请输入学号和密码"))
        ui.value = CampusAuthUiState.SigningIn(id, mode.value)
        val pending = challenge?.takeIf { it.id == id && !captchaCode.isNullOrBlank() }
        challenge = null
        val page: CampusResponse
        val form: CasLoginForm
        if (pending == null) {
            // A new account must never inherit a previous account's SSO session.
            session.value = CampusAuthSessionState.SignedOut
            forgetScope()
            cookies.clear()
            storage.delete(ns, "sessionStudentId")
            if (!rememberAccount) storage.delete(ns, "savedStudentId")
            page = http.get(loginUrl, mode.value, ignoreVpnConflict).checked()
            http.casPage(page)
            form = CasLoginFormParser.parse(page.body) ?: protocolFailure()
            val needs = form.captchaRequired || needsCaptcha(page, id, ignoreVpnConflict)
            if (needs) { showChallenge(id, page, form); return@action }
        } else { page = pending.page; form = pending.form }
        val route = route(page)
        val original = http.casPage(page)
        if (form.pwdEncryptSalt.encodeToByteArray().size != 16) protocolFailure()
        val params = buildMap {
            put("username", id); put("password", WiscomCasCrypto.encryptPassword(password, form.pwdEncryptSalt))
            put("lt", form.lt); put("dllt", form.dllt); put("cllt", form.cllt); put("execution", form.execution)
            put("_eventId", form.eventId); put("rmShown", form.rmShown)
            if (pending != null) put("captchaResponse", captchaCode!!)
        }
        val result = http.postForm(original, params, route, ignoreVpnConflict)
        val message = CasLoginFormParser.errorMessage(result.body).orEmpty()
        val newForm = CasLoginFormParser.parse(result.body)
        if (message.contains("验证码") || message.contains("captcha", true) || (newForm?.captchaRequired == true && message.isEmpty())) {
            showChallenge(id, result.checked(), newForm ?: protocolFailure()); return@action
        }
        if (message.contains("锁") || message.contains("lock", true)) throw CampusFailure(DomainError.AuthExpired("账户已锁定，请联系学校统一认证服务"))
        if (message.isNotEmpty() || result.statusCode in listOf(401,403) || newForm != null)
            throw CampusFailure(DomainError.AuthExpired("学号或密码错误，或认证未通过"))
        result.checked()
        if (!hasGrant(page.finalUrl) && !http.isServiceLanding(result, page.finalUrl)) protocolFailure()
        storage.write(ns, "sessionStudentId", id)
        if (rememberAccount) storage.write(ns, "savedStudentId", id) else storage.delete(ns, "savedStudentId")
        authenticated(id)
    }
    private suspend fun needsCaptcha(page: CampusResponse, id: String, ignore: Boolean): Boolean {
        if (!page.body.contains("checkNeedCaptcha", true)) return false
        val endpoint = resolveUrl(http.casPage(page), "checkNeedCaptcha.htl")
        val result = http.get(URLBuilder(endpoint).apply { parameters.append("username", id) }.buildString(), route(page), ignore).checked()
        val flag = try {
            when (val json = Json.parseToJsonElement(result.body)) {
                is JsonPrimitive -> json
                is JsonObject -> json["isNeed"] ?: json["needCaptcha"]
                else -> null
            } as? JsonPrimitive
        } catch (e: SerializationException) { protocolFailure() }
        return when (flag?.content?.lowercase()) {
            "true", "1" -> true
            "false", "0" -> false
            else -> protocolFailure()
        }
    }
    private fun route(page: CampusResponse) = if (page.viaWebVpn) CampusNetworkMode.WEBVPN else CampusNetworkMode.CAMPUS_DIRECT
    private fun showChallenge(id: String, page: CampusResponse, form: CasLoginForm) {
        val image = http.imageUrl(page.finalUrl, form.captchaImagePath ?: "captcha.html", page.viaWebVpn)
        challenge = Challenge(id, page, form, image)
        ui.value = CampusAuthUiState.CaptchaRequired(id, mode.value, image, "请输入学校统一认证页面中的验证码")
    }
    override suspend fun loadCaptchaImage(): ByteArray? {
        var bytes: ByteArray? = null
        action { challenge?.image?.let { bytes = http.captchaBytes(it) } }
        return bytes
    }
    private fun CampusResponse.checked() = apply {
        if (statusCode !in 200..299) throw CampusFailure(DomainError.HttpFailure(statusCode, "校内服务暂不可用"))
    }
    private suspend fun hasGrant(address: String) = cookies.get(Url(address)).any { it.name.equals("CASTGC", true) && it.value.isNotBlank() }
    private fun authenticated(id: String) {
        if (scopeId.value == null) {
            val key = secureRandomBytes(16).toHexString()
            storage.write(ns, "academicCacheScope", key)
            scopeId.value = key
        }
        session.value = CampusAuthSessionState.Authenticated
        ui.value = CampusAuthUiState.Authenticated(id, mode.value)
    }
    override suspend fun restoreSession() = action { restoreLocked() }
    override suspend fun restoreSessionIgnoringVpnConflict() = action { restoreLocked(true) }
    private suspend fun restoreLocked(ignoreVpnConflict: Boolean = false) {
        challenge = null
        val id = storage.read(ns, "sessionStudentId")
        if (id != null) {
            val hasSessionCookie = http.loginAddresses(loginUrl, mode.value).any { cookies.get(it).isNotEmpty() }
            if (hasSessionCookie) {
                val page = http.get(loginUrl, mode.value, ignoreVpnConflict).checked()
                if (CasLoginFormParser.parse(page.body) == null && CasLoginFormParser.errorMessage(page.body) == null &&
                    (http.isServiceLanding(page, loginUrl) || http.isCasSuccessPage(page))) {
                    authenticated(id)
                    return
                }
            }
            forgetScope()
            storage.delete(ns, "sessionStudentId"); cookies.clear()
            session.value = CampusAuthSessionState.Expired
        } else session.value = CampusAuthSessionState.SignedOut
        ui.value = CampusAuthUiState.SignedOut(savedStudentId(), mode.value, if (id != null) "登录已过期，请重新认证" else null)
    }
    override fun signOut() = runBlocking { action {
        challenge = null
        session.value = CampusAuthSessionState.SignedOut
        forgetScope()
        cookies.clear(); storage.clear(ns)
        ui.value = CampusAuthUiState.SignedOut("", mode.value, null)
    } }
}
