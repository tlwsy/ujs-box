package com.ujsbox.schoolauth

import com.ujsbox.core.common.*
import com.ujsbox.core.network.SecureCookiesStorage
import com.ujsbox.core.storage.*
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.*
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*

class DefaultCampusAuthRepository(private val http: CampusHttpExecutor, private val cookies: SecureCookiesStorage,
    private val storage: SecureStorage, private val diagnostics: DiagnosticLogStore? = null) : CampusAuthRepository {
    private val ns = StorageNamespace.SCHOOL_AUTH
    init { require(cookies.storageNamespace == ns && http.usesCookieJar(cookies)) }
    private val mutex = Mutex()
    private val session = MutableStateFlow<CampusAuthSessionState>(CampusAuthSessionState.SignedOut)
    private val offline = MutableStateFlow(false)
    internal val offlineAccess = offline.asStateFlow()
    private val mode = MutableStateFlow(CampusNetworkMode.AUTO)
    private class Verification(val route: CampusNetworkMode)
    private val verifiedSession = MutableStateFlow<Verification?>(null)
    // Keep AUTO's transport fallback for direct sessions. Gateway cookies never apply to direct requests.
    override val sessionRoute: CampusNetworkMode get() = if (mode.value == CampusNetworkMode.AUTO &&
        verifiedSession.value?.route == CampusNetworkMode.WEBVPN) CampusNetworkMode.WEBVPN else mode.value
    private val ui = MutableStateFlow<CampusAuthUiState>(CampusAuthUiState.SignedOut("", mode.value, null))
    // A random local profile key keeps account identifiers out of the offline database.
    private val scopeId by lazy { MutableStateFlow(storage.read(ns, "academicCacheScope")) }
    override val cacheScope get() = scopeId.asStateFlow()
    private val privateScope by lazy { MutableStateFlow(storage.read(ns, "privateCacheScope")) }
    override val privateCacheScope get() = privateScope.asStateFlow()
    private fun forgetScope() {
        scopeId.value = null
        storage.delete(ns, "academicCacheScope")
        storage.delete(ns, "lastScopeStudentId")
    }
    override val state = session.asStateFlow()
    override val networkMode = mode.asStateFlow()
    override val authUiState = ui.asStateFlow()
    private val loginUrl = "https://pass.ujs.edu.cn/cas/login"
    private val monitor = CampusSessionMonitor(cookies) { http.loginAddress(loginUrl, it) }
    override val sessionDiagnostics = monitor.snapshots(state, networkMode)
    private val webLoginServiceUrl = "https://pass.ujs.edu.cn/cas/login?service=http%3A%2F%2Fehall.ujs.edu.cn%2Flogin%3Fservice%3Dhttp%3A%2F%2Fehall.ujs.edu.cn%2Fnew%2Findex.html"
    private class Challenge(val id: String, val page: CampusResponse, val form: CasLoginForm, val image: String?)
    private var challenge: Challenge? = null
    override fun savedStudentId() = storage.read(ns, "savedStudentId").orEmpty()

    private suspend fun action(operation: String? = null, block: suspend () -> Unit) = withContext(Dispatchers.Default) { mutex.withLock {
        fun reportError() { if (operation != null) diagnostics?.record("CampusAuth", "$operation 未完成", DiagnosticLogLevel.WARN) }
        try { monitor.observeFailures(block) }
        catch (e: CancellationException) { throw e }
        catch (e: VpnConflictException) { reportError(); ui.value = CampusAuthUiState.VpnConflict(DomainError.VpnConflict("无法连接校内服务，请检查 VPN 或代理", e.canIgnore), mode.value) }
        catch (e: CampusFailure) { reportError(); ui.value = CampusAuthUiState.Error(e.error, mode.value) }
        catch (e: Exception) { reportError(); ui.value = CampusAuthUiState.Error(DomainError.Unknown("认证或安全存储暂不可用"), mode.value) }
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
            clearTransientAuth(rememberAccount, forgetCacheScope = false)
            page = http.get(loginUrl, mode.value, ignoreVpnConflict).checked()
            http.casPage(page)
            form = CasLoginFormParser.parse(page.body) ?: protocolFailure()
            val needs = form.sliderCaptchaRequired || form.captchaRequired || needsCaptcha(page, id, ignoreVpnConflict)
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
        if (newForm?.sliderCaptchaRequired == true || message.contains("验证码") || message.contains("captcha", true) || (newForm?.captchaRequired == true && message.isEmpty())) {
            showChallenge(id, result.checked(), newForm ?: protocolFailure()); return@action
        }
        if (message.contains("锁") || message.contains("lock", true)) throw CampusFailure(DomainError.AuthExpired("账户已锁定，请联系学校统一认证服务"))
        if (message.isNotEmpty() || result.statusCode in listOf(401,403) || newForm != null)
            throw CampusFailure(DomainError.AuthExpired("学号或密码错误，或认证未通过"))
        result.checked()
        if (!hasGrant(page.finalUrl) && !http.isServiceLanding(result, page.finalUrl)) protocolFailure()
        storage.write(ns, "sessionStudentId", id)
        if (rememberAccount) storage.write(ns, "savedStudentId", id) else storage.delete(ns, "savedStudentId")
        authenticated(id, route)
    }
    private suspend fun clearTransientAuth(rememberAccount: Boolean, forgetCacheScope: Boolean) {
        monitor.reset()
        challenge = null
        session.value = CampusAuthSessionState.SignedOut
        verifiedSession.value = null
        // A browser login need not disclose the account. Never infer mailbox ownership from
        // the timetable profile (which intentionally survives anonymous reauthentication).
        offline.value = false
        privateScope.value = null
        storage.delete(ns, "privateCacheScope")
        if (forgetCacheScope) forgetScope() else retainLegacyOwner()
        storage.delete(ns, "sessionStudentId")
        cookies.clear()
        if (!rememberAccount) storage.delete(ns, "savedStudentId")
    }

    // Before the first expiry/login after an upgrade, the only owner record is the live session.
    private fun retainLegacyOwner() {
        if (scopeId.value != null && storage.read(ns, "lastScopeStudentId") == null) {
            storage.read(ns, "sessionStudentId")?.let { storage.write(ns, "lastScopeStudentId", it) }
        }
    }

    override suspend fun openWebLogin(studentId: String, rememberAccount: Boolean, ignoreVpnConflict: Boolean) = action("打开网页认证") {
        clearTransientAuth(rememberAccount, forgetCacheScope = false)
        val id = studentId.trim()
        ui.value = CampusAuthUiState.SigningIn(id, mode.value)
        val page = http.get(webLoginServiceUrl, mode.value, ignoreVpnConflict).checked()
        http.casPage(page)
        ui.value = CampusAuthUiState.WebLoginRequired(id, mode.value, page.finalUrl, page.viaWebVpn,
            "请在江苏大学官方统一身份认证页面完成登录与滑动验证。")
        diagnostics?.record("CampusAuth", "网页认证已打开")
    }

    private fun validateCookie(input: SyncedWebCookie): Pair<Url, Cookie> {
        val domain = input.domain.removePrefix(".").lowercase()
        val path = input.path.ifEmpty { "/" }
        if (!cookieToken.matches(input.name) || input.value.isBlank() || !cookieDomain.matches(domain) ||
            !path.startsWith('/') || listOf(input.value, path).any { field -> field.any { it.isISOControl() || it == ';' } }) {
            throw CampusFailure(DomainError.ParseFailure("网页认证 Cookie 无效"))
        }
        return Url("https://$domain$path") to Cookie(input.name, input.value, CookieEncoding.RAW, domain = domain,
            maxAge = 7 * 24 * 3600, path = path, secure = input.secure, httpOnly = input.httpOnly)
    }

    override suspend fun completeWebLogin(studentId: String, rememberAccount: Boolean, viaWebVpn: Boolean,
        landingUrl: String, capturedCookies: List<SyncedWebCookie>, ignoreVpnConflict: Boolean) = action {
        clearTransientAuth(rememberAccount, forgetCacheScope = false)
        val id = studentId.trim()
        ui.value = CampusAuthUiState.SigningIn(id, mode.value)
        var verified = false
        try {
            if (landingUrl.isNotBlank()) try { validateCampusTarget(landingUrl, http.urlRewriter) }
            catch (_: IllegalArgumentException) { throw CampusFailure(DomainError.ParseFailure("网页认证地址无效")) }
            val imported = capturedCookies.map(::validateCookie)
            imported.forEach { (url, cookie) -> cookies.importCookie(url, cookie) }
            val route = if (viaWebVpn || mode.value == CampusNetworkMode.WEBVPN) CampusNetworkMode.WEBVPN else CampusNetworkMode.CAMPUS_DIRECT
            if (imported.isEmpty() || verifySession(route, ignoreVpnConflict) != SessionCheck.VALID) {
                throw CampusFailure(DomainError.AuthExpired("未检测到有效的校内认证会话，请在网页完成滑动验证并登录后重试"))
            }
            val resolvedId = id.ifEmpty { ANONYMOUS_WEB_LABEL }
            storage.write(ns, "sessionStudentId", resolvedId)
            if (rememberAccount && id.isNotEmpty()) storage.write(ns, "savedStudentId", id)
            authenticated(resolvedId, route)
            verified = true
            diagnostics?.record("CampusAuth", "网页认证已确认")
        } finally {
            if (!verified) withContext(NonCancellable) {
                diagnostics?.record("CampusAuth", "网页认证未完成", DiagnosticLogLevel.WARN)
                clearTransientAuth(rememberAccount, forgetCacheScope = false)
            }
        }
    }

    override fun cancelWebLogin() = runBlocking { action {
        if (session.value != CampusAuthSessionState.Authenticated) {
            challenge = null
            cookies.clear()
            ui.value = CampusAuthUiState.SignedOut(savedStudentId(), mode.value, null)
        }
    } }

    private companion object {
        const val ANONYMOUS_WEB_LABEL = "校内已认证账号"
        val cookieToken = Regex("""[!#$%&'*+.^_`|~0-9a-zA-Z-]+""")
        val cookieDomain = Regex("""(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)*ujs\.edu\.cn""")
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
        if (form.sliderCaptchaRequired || form.captchaImagePath == null) {
            http.casPage(page)
            ui.value = CampusAuthUiState.WebLoginRequired(id, mode.value, page.finalUrl, page.viaWebVpn,
                "学校统一身份认证已启用滑动验证，请在下方官方页面中拖动滑块完成登录。")
            return
        }
        val image = http.imageUrl(page.finalUrl, form.captchaImagePath, page.viaWebVpn)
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
    private suspend fun authenticated(id: String, route: CampusNetworkMode) {
        val existingScope = scopeId.value ?: storage.read(ns, "academicCacheScope")
        val previousOwner = storage.read(ns, "lastScopeStudentId")
        val isDifferentConcreteAccount = previousOwner != null && previousOwner != ANONYMOUS_WEB_LABEL &&
            id != ANONYMOUS_WEB_LABEL && previousOwner != id
        val scope = if (existingScope == null || isDifferentConcreteAccount) secureRandomBytes(16).toHexString()
            else existingScope
        storage.write(ns, "academicCacheScope", scope)
        if (id != ANONYMOUS_WEB_LABEL || previousOwner == null || scope != existingScope) {
            storage.write(ns, "lastScopeStudentId", id)
        }
        if (privateScope.value == null || isDifferentConcreteAccount) {
            val generation = secureRandomBytes(16).toHexString()
            storage.write(ns, "privateCacheScope", generation)
            privateScope.value = generation
        }
        scopeId.value = scope
        verifiedSession.value = Verification(route)
        session.value = CampusAuthSessionState.Authenticated
        ui.value = CampusAuthUiState.Authenticated(id, mode.value)
        monitor.verified(route)
    }
    private enum class SessionCheck { VALID, EXPIRED, UNRECOGNIZED }
    private suspend fun verifySession(route: CampusNetworkMode, ignoreVpnConflict: Boolean): SessionCheck {
        val cas = http.loginAddress(webLoginServiceUrl, route)
        val previousGrants = cookies.get(cas).filter { it.name.equals("CASTGC", true) }.map { it.value }.toSet()
        val page = http.get(webLoginServiceUrl, route, ignoreVpnConflict)
        // A service error, a maintenance page or an unfamiliar redirect is not a CAS rejection.
        if (page.needsAuthentication && http.casLoginAddress(page) != null) return SessionCheck.EXPIRED
        page.checked()
        if (page.requiresLogin || CasLoginFormParser.parse(page.body) != null || CasLoginFormParser.errorMessage(page.body) != null)
            return SessionCheck.UNRECOGNIZED
        val freshGrant = cookies.get(cas).any { it.name.equals("CASTGC", true) && it.value.isNotBlank() && it.value !in previousGrants }
        if (!freshGrant && !http.isCasSuccessPage(page) && !http.isServiceLanding(page, webLoginServiceUrl))
            return SessionCheck.UNRECOGNIZED
        // A restored jar may already contain both WebKit's /cas/ import and a server
        // grant at /cas. After validation, retire the import even without a rotation.
        if (route == CampusNetworkMode.CAMPUS_DIRECT) {
            cookies.discardSupersededImports(cas, "CASTGC")
        }
        return SessionCheck.VALID
    }
    override suspend fun restoreSession() = action("恢复认证") { restoreLocked() }
    override suspend fun restoreSessionIgnoringVpnConflict() = action("恢复认证") { restoreLocked(true) }
    override suspend fun revalidateSession(expectedScope: String, expectedMode: CampusNetworkMode, ignoreVpnConflict: Boolean) {
        val previous = verifiedSession.value
        mutex.withLock {
            // A cold-start academic query may race the shell's initial restore. A stored scope alone is not a login.
            if (expectedScope != scopeId.value || expectedMode != mode.value || storage.read(ns, "sessionStudentId") == null)
                throw CampusFailure(DomainError.AuthExpired("会话已变更，请重试"))
            // Another request may already have completed this check while we waited for the auth lock.
            if (previous === verifiedSession.value) monitor.observeFailures { restoreLocked(ignoreVpnConflict) }
            if (session.value != CampusAuthSessionState.Authenticated)
                throw CampusFailure(DomainError.AuthExpired("登录已过期，请重新认证"))
        }
    }
    private suspend fun restoreLocked(ignoreVpnConflict: Boolean = false) {
        challenge = null
        val id = storage.read(ns, "sessionStudentId")
        if (id != null) {
            // In AUTO a reachable direct CAS form says nothing about a WebVPN login (and vice versa).
            val available = listOf(CampusNetworkMode.CAMPUS_DIRECT, CampusNetworkMode.WEBVPN)
                .filter { cookies.get(http.loginAddress(loginUrl, it)).isNotEmpty() }
            val routes = available.filter { mode.value == CampusNetworkMode.AUTO || mode.value == it }
                .sortedByDescending { it == verifiedSession.value?.route }
            val confirmed = try { confirmRoute(routes, ignoreVpnConflict) }
            catch (failure: CampusFailure) {
                offline.value = routes.isNotEmpty() && privateScope.value != null &&
                    (failure.error == DomainError.NetworkUnavailable || failure.error == DomainError.Timeout)
                throw failure
            }
            offline.value = false
            if (confirmed != null) {
                authenticated(id, confirmed)
                diagnostics?.record("CampusAuth", "校园认证已恢复")
                return
            }
            if (available.size > routes.size) {
                // The other route and the local academic profile remain available.
                verifiedSession.value = null
                session.value = CampusAuthSessionState.SignedOut
                ui.value = CampusAuthUiState.SignedOut(savedStudentId(), mode.value, "当前线路未登录，可切回自动模式重新校验")
                return
            }
            verifiedSession.value = null
            retainLegacyOwner()
            monitor.expired(rejectedByCas = routes.isNotEmpty())
            storage.delete(ns, "sessionStudentId"); cookies.clear()
            session.value = CampusAuthSessionState.Expired
        } else session.value = CampusAuthSessionState.SignedOut
        diagnostics?.record("CampusAuth", if (id != null) "校园认证已过期" else "校园认证未登录")
        ui.value = CampusAuthUiState.SignedOut(savedStudentId(), mode.value, if (id != null) "登录已过期，请重新认证" else null)
    }
    private suspend fun confirmRoute(routes: List<CampusNetworkMode>, ignore: Boolean): CampusNetworkMode? {
        var unreachable: Exception? = null
        for (route in routes) {
            try {
                when (verifySession(route, ignore)) {
                    SessionCheck.VALID -> return route
                    SessionCheck.UNRECOGNIZED -> protocolFailure()
                    SessionCheck.EXPIRED -> continue
                }
            } catch (e: VpnConflictException) {
                unreachable = e
            } catch (e: CampusFailure) {
                if (e.error != DomainError.NetworkUnavailable && e.error != DomainError.Timeout) throw e
                unreachable = e
            }
        }
        // Don't revoke a session on an unreachable route just because the other route rejected it.
        unreachable?.let { throw it }
        return null
    }
    override fun signOut() = runBlocking { action("退出认证") {
        clearTransientAuth(rememberAccount = false, forgetCacheScope = true)
        storage.clear(ns)
        diagnostics?.record("CampusAuth", "已退出校园认证")
        ui.value = CampusAuthUiState.SignedOut("", mode.value, null)
    } }
}
