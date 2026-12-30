package com.ujsbox.schoolauth

import com.ujsbox.core.common.*
import com.ujsbox.core.network.SecureCookiesStorage
import com.ujsbox.core.storage.*
import io.ktor.http.*
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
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
    internal var renewalClock: TimeSource = TimeSource.Monotonic
    private var nextRefresh: TimeMark? = null
    // Only restoreLocked can verify another route with its own cookies. Never replay a
    // feature request against an unverified login page after a transport failure.
    override val sessionRoute: CampusNetworkMode
        get() = when (val selected = mode.value) {
            CampusNetworkMode.AUTO -> verifiedSession.value?.route ?: selected
            else -> selected
        }
    private val ui = MutableStateFlow<CampusAuthUiState>(CampusAuthUiState.SignedOut("", mode.value, null))
    // A random local profile key keeps account identifiers out of the offline database.
    private val scopeId = MutableStateFlow<String?>(null)
    private val privateScope = MutableStateFlow<String?>(null)
    private val hydration = Mutex()
    private val scopesReady = MutableStateFlow(false)
    private val auto = CampusAutoLoginStore(storage, mutex)
    private val slider = CampusManualSlider(http, mode, ui, ::endSliderSession)
    internal var sliderCaptchaSolver: CampusSliderChallengeSolver = CampusSliderCaptchaSolver(http)

    private suspend fun hydrateScopes() = hydration.withLock {
        if (scopesReady.value) return@withLock
        val profile = storage.read(ns, "academicCacheScope")
        val generation = storage.read(ns, "privateCacheScope")
        auto.hydrate(profile)
        scopeId.value = profile
        privateScope.value = generation
        scopesReady.value = true
    }

    // Native cleanup treats the first null emission as a confirmed sign-out. Gate collection
    // on both reads, independently of the subsequent (potentially slow) CAS validation.
    @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
    private fun <T> hydrated(source: StateFlow<T>): StateFlow<T> = object : StateFlow<T> by source {
        override val replayCache: List<T> get() = if (scopesReady.value) source.replayCache else emptyList()

        override suspend fun collect(collector: FlowCollector<T>): Nothing {
            try {
                hydrateScopes()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                ui.value = CampusAuthUiState.Error(DomainError.Unknown("安全存储暂不可用，请重试"), mode.value)
                // A later refresh retries hydration. Never emit a fabricated sign-out on failure.
                scopesReady.first { it }
            }
            source.collect(collector)
        }
    }
    override val cacheScope = hydrated(scopeId)
    override val privateCacheScope = hydrated(privateScope)
    override val autoLoginStatus = hydrated(auto.status)

    private suspend fun forgetScope() {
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
    override suspend fun savedStudentId() = storage.read(ns, "savedStudentId").orEmpty()

    override suspend fun saveAutoLoginCredentials(studentId: String, password: String, enableAutoLogin: Boolean,
        triggerLoginIfNeeded: Boolean) = action {
        val hadFailure = autoLoginStatus.value.lastFailure != null
        auto.save(studentId.trim(), password, enableAutoLogin)
        if (hadFailure) clearAutoFailureNotice()
        if (triggerLoginIfNeeded && session.value != CampusAuthSessionState.Authenticated) autoLogin(interactive = true)
    }
    override suspend fun confirmPendingAutoLoginSave(promptId: String, enableAutoLogin: Boolean) = action {
        if (session.value == CampusAuthSessionState.Authenticated) auto.confirmPending(promptId, enableAutoLogin)
        else auto.clearPending()
    }
    override suspend fun discardPendingAutoLoginSave(promptId: String) = action {
        auto.discardPending(promptId)
    }
    override suspend fun setAutoLoginEnabled(enabled: Boolean) = action {
        withContext(NonCancellable) { auto.setEnabled(enabled) }
    }
    override suspend fun clearSavedAutoLoginCredentials() = action {
        val hadFailure = autoLoginStatus.value.lastFailure != null
        withContext(NonCancellable) { auto.clear() }
        if (hadFailure) clearAutoFailureNotice()
    }
    private suspend fun clearAutoFailureNotice() {
        if (ui.value is CampusAuthUiState.SignedOut || ui.value is CampusAuthUiState.VpnConflict)
            ui.value = CampusAuthUiState.SignedOut(savedStudentId(), mode.value,
                CAMPUS_SESSION_EXPIRED_NOTICE.takeIf { autoLoginStatus.value.sessionKickedOut })
    }
    override suspend fun dismissAutoLoginPrompt() = action {
        if (autoLoginStatus.value.pendingCredentialSave == null) withContext(NonCancellable) { auto.dismiss() }
    }
    override suspend fun triggerAutoLogin(ignoreVpnConflict: Boolean) = action {
        if (session.value != CampusAuthSessionState.Authenticated) autoLogin(interactive = true, ignoreVpnConflict)
    }

    // Never replay a credential submission across routes. AUTO may switch during the GET preflight only.
    private suspend fun autoLogin(interactive: Boolean, ignore: Boolean = false) {
        if (slider.clear()) ui.value = CampusAuthUiState.SignedOut(savedStudentId(), mode.value, null)
        val status = autoLoginStatus.value
        if (!interactive && (!status.autoLoginEnabled || status.isAutoLoginPaused)) return
        val saved = auto.credentials() ?: throw CampusFailure(DomainError.AuthExpired("请先保存自动登录凭据"))
        val owner = storage.read(ns, "lastScopeStudentId")
        if (!interactive && owner != null && owner != ANONYMOUS_WEB_LABEL && saved.id != owner) return
        challenge = null
        auto.running(true)
        try {
            val result = cookies.withCookieTransaction(commitIf = { it.form == null || interactive }) {
                cookies.clear()
                passwordLogin(saved.id, saved.password, null, null, ignore, automatic = true)
            }
            if (result.form != null) {
                val reason = if (result.form.sliderCaptchaRequired || result.form.captchaImagePath == null)
                    AutoLoginFailureReason.WEB_VERIFICATION else AutoLoginFailureReason.IMAGE_CAPTCHA
                auto.fail(reason)
                if (interactive) showChallenge(saved.id, result.page, result.form)
                else showAutoFailure(reason)
                return
            }
            withContext(NonCancellable) {
                auto.resetFailure()
                authenticated(saved.id, route(result.page), passwordVerified = true)
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            val reason = when (failure) {
                is CasRejection -> failure.reason
                is VpnConflictException -> AutoLoginFailureReason.VPN_CONFLICT
                is CampusFailure -> when (failure.error) {
                    DomainError.NetworkUnavailable -> AutoLoginFailureReason.NETWORK
                    DomainError.Timeout -> AutoLoginFailureReason.TIMEOUT
                    else -> AutoLoginFailureReason.SERVICE
                }
                else -> AutoLoginFailureReason.SERVICE
            }
            withContext(NonCancellable) {
                auto.fail(reason)
                showAutoFailure(reason)
            }
        } finally {
            auto.finishAttempt()
        }
    }

    private suspend fun showAutoFailure(reason: AutoLoginFailureReason) {
        val message = reason.info().userMessage
        ui.value = if (reason == AutoLoginFailureReason.VPN_CONFLICT)
            CampusAuthUiState.VpnConflict(DomainError.VpnConflict(message, true), mode.value)
        else CampusAuthUiState.SignedOut(savedStudentId(), mode.value,
            if (autoLoginStatus.value.sessionKickedOut) "$CAMPUS_SESSION_EXPIRED_NOTICE $message" else message)
    }

    private suspend fun action(operation: String? = null, block: suspend () -> Unit) = withContext(Dispatchers.Default) { mutex.withLock {
        fun reportError() { if (operation != null) diagnostics?.record("CampusAuth", "$operation 未完成", DiagnosticLogLevel.WARN) }
        try {
            hydrateScopes()
            monitor.observeFailures(block)
        }
        catch (e: CancellationException) { throw e }
        catch (e: VpnConflictException) { reportError(); ui.value = CampusAuthUiState.VpnConflict(DomainError.VpnConflict("无法连接校内服务，请检查 VPN 或代理", e.canIgnore), mode.value) }
        catch (e: CasRejection) { reportError(); ui.value = CampusAuthUiState.Error(DomainError.AuthExpired(e.messageForLogin), mode.value) }
        catch (e: CampusFailure) { reportError(); ui.value = CampusAuthUiState.Error(e.error, mode.value) }
        catch (e: Exception) { reportError(); ui.value = CampusAuthUiState.Error(DomainError.Unknown("认证或安全存储暂不可用"), mode.value) }
    } }
    // A second selection can cancel validation after the first has already published its mode.
    private var interruptedModeCheck = false
    override suspend fun setNetworkMode(mode: CampusNetworkMode) = action {
        val hadSlider = slider.clear()
        if (this@DefaultCampusAuthRepository.mode.value == mode && !interruptedModeCheck && !hadSlider) return@action
        auto.clearPending()
        this@DefaultCampusAuthRepository.mode.value = mode
        try {
            restoreLocked()
        } catch (cancel: CancellationException) {
            interruptedModeCheck = true
            throw cancel
        }
    }
    override suspend fun login(studentId: String, password: String, rememberAccount: Boolean, captchaCode: String?, ignoreVpnConflict: Boolean) = action {
        slider.clear()
        auto.clearPending(hideSetup = true)
        val id = studentId.trim()
        if (id.isEmpty() || password.isEmpty()) throw CampusFailure(DomainError.AuthExpired("请输入学号和密码"))
        ui.value = CampusAuthUiState.SigningIn(id, mode.value)
        val pending = challenge?.takeIf { it.id == id && !captchaCode.isNullOrBlank() }
        challenge = null
        val result = if (pending == null) newLogin(rememberAccount) {
            passwordLogin(id, password, null, null, ignoreVpnConflict)
        } else passwordLogin(id, password, pending, captchaCode, ignoreVpnConflict)
        finishManualLogin(SavedCampusLogin(id, password), rememberAccount, result, ignoreVpnConflict)
    }

    private suspend fun finishManualLogin(login: SavedCampusLogin, rememberAccount: Boolean, result: LoginResult, ignore: Boolean) {
        val id = login.id
        if (result.form != null) {
            if (result.form.sliderCaptchaRequired) {
                val retry = result.renewed || captchaFailure.containsMatchIn(result.form.errorMessage.orEmpty())
                slider.start(login, rememberAccount, result.page, result.form, ignore,
                    message = if (retry) "验证码校验未通过，请重新拖动滑块" else "请拖动滑块完成验证")
            } else showChallenge(id, result.page, result.form)
            return
        }
        if (rememberAccount) storage.write(ns, "savedStudentId", id) else storage.delete(ns, "savedStudentId")
        val saved = auto.credentials()
        val offer = login.takeUnless { saved?.id == id && saved.password == login.password }
        // Preserve the account-switch boundary. Never silently retry a superseded password.
        if (autoLoginStatus.value.hasSavedCredentials && saved?.id != id) auto.clear()
        else if (offer != null && autoLoginStatus.value.autoLoginEnabled) auto.setEnabled(false)
        auto.resetFailure()
        authenticated(id, route(result.page), passwordVerified = true, offer = offer, isUpdate = saved != null)
    }

    private class LoginResult(val page: CampusResponse, val form: CasLoginForm?, val renewed: Boolean = false)

    // A renewed image challenge may contain a different CAS target. Validate every form
    // against the actual preflight route, including continuations after a rejected code.
    private fun passwordTarget(page: CampusResponse): String {
        val cas = http.casPage(page)
        if (page.viaWebVpn) {
            if (page.requestUrl != WEBVPN_LOGIN_URL ||
                Url(cas).parameters.getAll("service")?.singleOrNull() != WEBVPN_LOGIN_URL) protocolFailure()
        } else if (cas != loginUrl) protocolFailure()
        return cas
    }

    private suspend fun passwordLogin(id: String, password: String, pending: Challenge?, captchaCode: String?,
        ignoreVpnConflict: Boolean, automatic: Boolean = false): LoginResult {
        val page = pending?.page ?: http.probeWebLogin(loginUrl, mode.value, ignoreVpnConflict, WebLoginProbe.PREFLIGHT)
        passwordTarget(page)
        val form: CasLoginForm
        var sliderSign: String? = null
        if (pending == null) {
            rejectRisk(page)
            page.checked()
            form = CasLoginFormParser.parse(page.body) ?: protocolFailure()
            val needs = form.sliderCaptchaRequired || form.captchaRequired || needsCaptcha(page, id, ignoreVpnConflict)
            if (needs) {
                if (!automatic || !form.sliderCaptchaRequired) return LoginResult(page, form)
                sliderSign = sliderCaptchaSolver.solve(page, ignoreVpnConflict)
                if (sliderSign == null) return LoginResult(page, form)
            }
        } else form = pending.form
        return submitPassword(id, password, page, form, captchaCode.takeIf { pending != null }, sliderSign,
            ignoreVpnConflict, automatic)
    }

    private suspend fun submitPassword(id: String, password: String, page: CampusResponse, form: CasLoginForm,
        captchaCode: String?, sliderSign: String?, ignoreVpnConflict: Boolean, automatic: Boolean): LoginResult {
        val original = passwordTarget(page)
        val route = route(page)
        if (form.pwdEncryptSalt.encodeToByteArray().size != 16 || form.execution.isBlank()) protocolFailure()
        if (form.sliderCaptchaRequired && sliderSign.isNullOrBlank()) protocolFailure()
        val params = buildMap {
            put("username", id); put("password", WiscomCasCrypto.encryptPassword(password, form.pwdEncryptSalt))
            put("lt", form.lt); put("dllt", form.dllt); put("cllt", form.cllt); put("execution", form.execution)
            put("_eventId", form.eventId); put("rmShown", form.rmShown)
            sliderSign?.let { put("sign", it) }
            captchaCode?.let { put("captchaResponse", it) }
        }
        val gateway = page.viaWebVpn
        if (automatic) auto.beforeSubmission()
        val result = if (gateway) http.submitGatewayCas(page, params, ignoreVpnConflict)
            else http.postForm(original, params, route, ignoreVpnConflict)
        val newForm = CasLoginFormParser.parse(result.body)
        val message = if (newForm != null) newForm.errorMessage.orEmpty() else CasLoginFormParser.errorMessage(result.body).orEmpty()
        rejectRisk(result, message)
        if (result.statusCode >= 500) result.checked()
        // A fresh CAS challenge can carry HTTP 401. A slider flag alone is also present on
        // wrong-password pages, so only an explicit captcha error overrides that status.
        val rejectedCaptcha = captchaFailure.containsMatchIn(message)
        val nextChallenge = result.statusCode in 200..299 && message.isEmpty() &&
            (newForm?.sliderCaptchaRequired == true || newForm?.captchaRequired == true)
        if (rejectedCaptcha || nextChallenge) {
            if (result.statusCode != 401) result.checked()
            val next = if (gateway) result.copy(requestUrl = WEBVPN_LOGIN_URL) else result
            passwordTarget(next)
            if (newForm == null || newForm.execution.isBlank() || newForm.pwdEncryptSalt.encodeToByteArray().size != 16)
                protocolFailure()
            return LoginResult(next, newForm, renewed = true)
        }
        if (invalidPassword.containsMatchIn(message) || result.statusCode == 401)
            throw CasRejection(AutoLoginFailureReason.INVALID_CREDENTIALS)
        if (message.isNotEmpty()) protocolFailure()
        if (newForm != null || result.requiresLogin) throw CasRejection(AutoLoginFailureReason.INVALID_CREDENTIALS)
        result.checked()
        if (gateway) {
            if (checkCasResponse(route, ignoreVpnConflict) != SessionCheck.VALID) protocolFailure()
        } else if (!hasGrant(page.finalUrl) && !http.isServiceLanding(result, page.finalUrl)) protocolFailure()
        return LoginResult(page, null)
    }
    // A new login starts with an empty jar, but a failed preflight must not discard
    // an existing session. Drop ownership before publishing the replacement cookies.
    private suspend fun <T> newLogin(rememberAccount: Boolean, prepare: suspend () -> T): T =
        cookies.withCookieTransaction(commitIf = { true }) {
            cookies.clear()
            val result = prepare()
            clearTransientAuth(rememberAccount, forgetCacheScope = false, clearCookies = false)
            result
        }
    private suspend fun clearTransientAuth(rememberAccount: Boolean, forgetCacheScope: Boolean, clearCookies: Boolean = true) {
        monitor.reset()
        challenge = null
        session.value = CampusAuthSessionState.SignedOut
        verifiedSession.value = null
        // A browser login need not disclose the account. Never infer mailbox ownership from
        // the timetable profile (which intentionally survives anonymous reauthentication).
        offline.value = false
        privateScope.value = null
        storage.delete(ns, "privateCacheScope")
        storage.delete(ns, "passwordPrivateScope")
        if (forgetCacheScope) forgetScope() else retainLegacyOwner()
        storage.delete(ns, "sessionStudentId")
        if (clearCookies) cookies.clear()
        if (!rememberAccount) storage.delete(ns, "savedStudentId")
    }

    // Before the first expiry/login after an upgrade, the only owner record is the live session.
    private suspend fun retainLegacyOwner() {
        if (scopeId.value != null && storage.read(ns, "lastScopeStudentId") == null) {
            storage.read(ns, "sessionStudentId")?.let { storage.write(ns, "lastScopeStudentId", it) }
        }
    }

    override suspend fun openWebLogin(studentId: String, rememberAccount: Boolean, ignoreVpnConflict: Boolean) = action("打开网页认证") {
        val hadSlider = slider.clear()
        auto.clearPending(hideSetup = true)
        // The user can choose a different account when switching from an image challenge.
        val id = if (hadSlider || challenge != null) "" else studentId.trim()
        ui.value = CampusAuthUiState.SigningIn(id, mode.value)
        val page = newLogin(rememberAccount) {
            http.probeWebLogin(webLoginServiceUrl, mode.value, ignoreVpnConflict, WebLoginProbe.PREFLIGHT).checked().also {
                val cas = http.casPage(it)
                if (it.viaWebVpn && Url(cas).parameters.getAll("service")?.singleOrNull() != WEBVPN_LOGIN_URL)
                    protocolFailure()
                if (!it.requiresLogin) protocolFailure()
            }
        }
        ui.value = CampusAuthUiState.WebLoginRequired(id, mode.value, page.browserLoginUrl(), page.viaWebVpn,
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
        slider.clear()
        auto.clearPending(hideSetup = true)
        val id = studentId.trim()
        ui.value = CampusAuthUiState.SigningIn(id, mode.value)
        var verified = false
        try {
            if ((viaWebVpn || landingUrl.isNotEmpty()) && webLoginTargetOrNull(landingUrl, viaWebVpn, http.urlRewriter) == null)
                throw CampusFailure(DomainError.ParseFailure("网页认证地址无效"))
            val imported = capturedCookies.map(::validateCookie)
            val route = if (viaWebVpn || mode.value == CampusNetworkMode.WEBVPN) CampusNetworkMode.WEBVPN else CampusNetworkMode.CAMPUS_DIRECT
            newLogin(rememberAccount) {
                imported.forEach { (url, cookie) -> cookies.importCookie(url, cookie) }
                if (imported.isEmpty() || checkCasResponse(route, ignoreVpnConflict) != SessionCheck.VALID) {
                    throw CampusFailure(DomainError.AuthExpired("未检测到有效的校内认证会话，请在网页完成滑动验证并登录后重试"))
                }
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
                if (storage.read(ns, "sessionStudentId") == null) cookies.clear()
            }
        }
    }

    override suspend fun cancelWebLogin() = action {
        slider.clear()
        auto.clearPending(hideSetup = true)
        if (session.value != CampusAuthSessionState.Authenticated && storage.read(ns, "sessionStudentId") == null) {
            challenge = null
            cookies.clear()
            ui.value = CampusAuthUiState.SignedOut(savedStudentId(), mode.value, null)
        }
    }

    private companion object {
        val captchaFailure = Regex("验证码|滑块|captcha", RegexOption.IGNORE_CASE)
        val invalidPassword = Regex("密码|口令|学号|用户名|password|invalid credentials|bad credentials|认证失败", RegexOption.IGNORE_CASE)
        val risk = Regex("锁|冻结|风控|风险|频繁|受限|次数过多|禁用|账号异常|账户异常|lock|too many|risk", RegexOption.IGNORE_CASE)
        const val ANONYMOUS_WEB_LABEL = "校内已认证账号"
        val cookieToken = Regex("""[!#$%&'*+.^_`|~0-9a-zA-Z-]+""")
        val cookieDomain = Regex("""(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)*ujs\.edu\.cn""")
    }
    private fun rejectRisk(page: CampusResponse, message: String = CasLoginFormParser.errorMessage(page.body).orEmpty()) {
        if (page.statusCode in listOf(403, 423, 429) || risk.containsMatchIn(message))
            throw CasRejection(AutoLoginFailureReason.ACCOUNT_LOCKED)
    }
    private class CasRejection(val reason: AutoLoginFailureReason) : Exception("CAS rejected login") {
        val messageForLogin get() = if (reason == AutoLoginFailureReason.ACCOUNT_LOCKED)
            "账户已锁定或触发风控，请联系学校统一认证服务" else "学号或密码错误，或认证未通过"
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
    // The isolated browser has no preflight cookies. It must start its own gateway CAS exchange.
    private fun CampusResponse.browserLoginUrl() = if (viaWebVpn) WEBVPN_LOGIN_URL else finalUrl
    private fun showChallenge(id: String, page: CampusResponse, form: CasLoginForm) {
        if (form.sliderCaptchaRequired || form.captchaImagePath == null) {
            http.casPage(page)
            // The isolated browser may authenticate a different account from the saved credentials.
            ui.value = CampusAuthUiState.WebLoginRequired("", mode.value, page.browserLoginUrl(), page.viaWebVpn,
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
    override suspend fun loadSliderCaptchaImages(): CampusSliderCaptchaImages? = mutex.withLock { slider.images() }

    override suspend fun submitSliderCaptcha(challengeId: String, moveLength: Int, ignoreVpnConflict: Boolean) =
        interactWithSlider(challengeId, moveLength, ignoreVpnConflict)

    override suspend fun refreshSliderCaptcha(ignoreVpnConflict: Boolean) = interactWithSlider(null, null, ignoreVpnConflict)

    private suspend fun interactWithSlider(challengeId: String?, moveLength: Int?, ignore: Boolean) = action {
        slider.interact(challengeId, moveLength, ignore) { pending, sign ->
            val result = cookies.withCookieTransaction(commitIf = { true }) {
                submitPassword(pending.login.id, pending.login.password, pending.page, pending.form, null, sign,
                    ignore, automatic = false)
            }
            slider.clear()
            finishManualLogin(pending.login, pending.rememberAccount, result, ignore)
        }
    }

    override suspend fun cancelSliderCaptcha() = action {
        if (slider.clear() || ui.value is CampusAuthUiState.SliderCaptchaRequired) endSliderSession()
    }

    private suspend fun endSliderSession() {
        slider.clear()
        if (session.value != CampusAuthSessionState.Authenticated && storage.read(ns, "sessionStudentId") == null) {
            cookies.clear()
            ui.value = CampusAuthUiState.SignedOut(savedStudentId(), mode.value, null)
        }
    }
    private fun CampusResponse.checked() = apply {
        if (statusCode !in 200..299) throw CampusFailure(DomainError.HttpFailure(statusCode, "校内服务暂不可用"))
    }
    private suspend fun hasGrant(address: String) = cookies.get(Url(address)).any { it.name.equals("CASTGC", true) && it.value.isNotBlank() }
    private suspend fun authenticated(id: String, route: CampusNetworkMode, passwordVerified: Boolean = false,
        offer: SavedCampusLogin? = null, isUpdate: Boolean = false) {
        val existingScope = scopeId.value
        val previousOwner = storage.read(ns, "lastScopeStudentId")
        val isDifferentConcreteAccount = previousOwner != null && previousOwner != ANONYMOUS_WEB_LABEL &&
            id != ANONYMOUS_WEB_LABEL && previousOwner != id
        val scope = if (existingScope == null || isDifferentConcreteAccount) secureRandomBytes(16).toHexString()
            else existingScope
        storage.write(ns, "academicCacheScope", scope)
        // The timetable owner survives anonymous web logins. It cannot alone establish that a
        // saved-password login may inherit the current mailbox, card or volunteer generation.
        val unverifiedOwner = passwordVerified && (previousOwner != id ||
            storage.read(ns, "passwordPrivateScope") != privateScope.value)
        if (privateScope.value == null || isDifferentConcreteAccount || unverifiedOwner) {
            val generation = secureRandomBytes(16).toHexString()
            storage.write(ns, "privateCacheScope", generation)
            if (passwordVerified) storage.write(ns, "passwordPrivateScope", generation)
            privateScope.value = generation
        }
        if (id != ANONYMOUS_WEB_LABEL || previousOwner == null || scope != existingScope) {
            storage.write(ns, "lastScopeStudentId", id)
        }
        if (passwordVerified) storage.write(ns, "sessionStudentId", id)
        scopeId.value = scope
        val remaining = monitor.verified(route)
        currentCoroutineContext().ensureActive()
        auto.authenticated(offer, isUpdate)
        verifiedSession.value = Verification(route)
        session.value = CampusAuthSessionState.Authenticated
        ui.value = CampusAuthUiState.Authenticated(id, mode.value)
        val interval = remaining?.let { (it / 2).milliseconds.coerceIn(15.seconds, 30.minutes) } ?: 30.minutes
        nextRefresh = renewalClock.markNow() + interval
    }
    // Foreground maintenance shares the auth lock, but never replaces an interactive
    // error, cancels a login, or grants access based on a cached profile alone.
    internal suspend fun refreshIfDue(): Long = mutex.withLock {
        fun waitMillis() = nextRefresh?.let { (-it.elapsedNow()).inWholeMilliseconds.coerceIn(1_000L, 60_000L) }
            ?: 60_000L
        if (session.value != CampusAuthSessionState.Authenticated || ui.value !is CampusAuthUiState.Authenticated)
            return@withLock 60_000L
        if (nextRefresh?.hasPassedNow() != true) return@withLock waitMillis()
        nextRefresh = renewalClock.markNow() + 5.minutes
        try {
            monitor.observeFailures { restoreLocked(maintenance = true) }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // The monitor publishes the sanitized failure. Keep the last verified UI
            // and retry later, without changing offline access or prompting for a login.
            diagnostics?.record("CampusAuth", "前台会话校验未完成", DiagnosticLogLevel.WARN)
        }
        waitMillis()
    }
    private enum class SessionCheck { VALID, EXPIRED, UNRECOGNIZED }
    private suspend fun verifySession(route: CampusNetworkMode, ignoreVpnConflict: Boolean): SessionCheck =
        cookies.withCookieTransaction(commitIf = { it == SessionCheck.VALID }) {
            checkCasResponse(route, ignoreVpnConflict)
        }

    private suspend fun checkCasResponse(route: CampusNetworkMode, ignoreVpnConflict: Boolean): SessionCheck {
        val cas = http.loginAddress(webLoginServiceUrl, route)
        // A longer legacy WebKit path would send a stale import before a renewed
        // server grant. Stage cleanup before the first hop and commit only on success.
        if (route == CampusNetworkMode.CAMPUS_DIRECT) cookies.discardSupersededImports(cas, "CASTGC")
        // The gateway dashboard alone cannot prove a CAS login. Probe the original ehall service.
        val page = http.probeWebLogin(webLoginServiceUrl, route, ignoreVpnConflict, WebLoginProbe.VALIDATION)
        // A service error, a maintenance page or an unfamiliar redirect is not a CAS rejection.
        // A password field alone can belong to a captive portal. A gateway 401 may be
        // issued by WebVPN itself. Require the original probe or the exact gateway CAS service.
        val form = CasLoginFormParser.parse(page.body)
        val original = if (page.needsAuthentication) http.casLoginAddress(page) else null
        val gatewayLogin = page.viaWebVpn && original != null &&
            Url(original).parameters.getAll("service")?.singleOrNull() == WEBVPN_LOGIN_URL
        if (original != null && (page.finalUrl == page.requestUrl || gatewayLogin) &&
            (page.statusCode == 401 && !page.viaWebVpn && page.body.isBlank() ||
                form != null && form.execution.isNotBlank() && (form.pwdEncryptSalt.isNotBlank() || form.sliderCaptchaRequired)))
            return SessionCheck.EXPIRED
        page.checked()
        if (page.requiresLogin || form != null || CasLoginFormParser.errorMessage(page.body) != null)
            return SessionCheck.UNRECOGNIZED
        if (!http.isCasSuccessPage(page) && !http.isServiceLanding(page, webLoginServiceUrl))
            return SessionCheck.UNRECOGNIZED
        // This redirect chain may itself have issued a matching server grant.
        if (route == CampusNetworkMode.CAMPUS_DIRECT) {
            cookies.discardSupersededImports(cas, "CASTGC")
        }
        return SessionCheck.VALID
    }
    override suspend fun restoreSession() {
        val previous = verifiedSession.value
        action("恢复认证") {
            slider.clear()
            if (previous === verifiedSession.value) restoreLocked()
        }
    }
    override suspend fun restoreSessionIgnoringVpnConflict() = action("恢复认证") { restoreLocked(true) }
    override suspend fun revalidateSession(expectedScope: String, expectedMode: CampusNetworkMode, ignoreVpnConflict: Boolean) {
        val previous = verifiedSession.value
        mutex.withLock {
            hydrateScopes()
            // A cold-start academic query may race the shell's initial restore. A stored scope alone is not a login.
            if (expectedScope != scopeId.value || expectedMode != mode.value)
                throw CampusFailure(DomainError.AuthExpired("会话已变更，请重试"))
            if (storage.read(ns, "sessionStudentId") == null)
                throw CampusFailure(DomainError.AuthExpired(if (autoLoginStatus.value.sessionKickedOut)
                    CAMPUS_SESSION_EXPIRED_NOTICE else "会话已变更，请重试"))
            // Another request may already have completed this check while we waited for the auth lock.
            if (previous === verifiedSession.value) monitor.observeFailures { restoreLocked(ignoreVpnConflict) }
            if (session.value != CampusAuthSessionState.Authenticated || scopeId.value != expectedScope)
                throw CampusFailure(DomainError.AuthExpired(if (autoLoginStatus.value.sessionKickedOut)
                    CAMPUS_SESSION_EXPIRED_NOTICE else "会话已变更，请重试"))
        }
    }
    private suspend fun restoreLocked(ignoreVpnConflict: Boolean = false, maintenance: Boolean = false) {
        slider.clear()
        interruptedModeCheck = false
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
                if (!maintenance) offline.value = routes.isNotEmpty() && privateScope.value != null &&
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
            try {
                withContext(NonCancellable) {
                    retainLegacyOwner()
                    auto.expired()
                    monitor.expired(rejectedByCas = routes.isNotEmpty())
                    verifiedSession.value = null
                    storage.delete(ns, "sessionStudentId")
                    cookies.clear()
                }
            } catch (failure: Exception) {
                verifiedSession.value = null
                session.value = CampusAuthSessionState.Expired
                ui.value = CampusAuthUiState.Error(DomainError.Unknown("认证已失效，安全存储暂不可用，请重试"), mode.value)
                throw failure
            }
        }
        val expired = autoLoginStatus.value.sessionKickedOut
        auto.clearPending()
        diagnostics?.record("CampusAuth", if (expired) "校园认证已过期" else "校园认证未登录")
        if (!expired) {
            session.value = CampusAuthSessionState.SignedOut
            ui.value = CampusAuthUiState.SignedOut(savedStudentId(), mode.value, null)
            return
        }
        // Publishing Expired inside a foreground/feature collector would cancel its own recovery.
        // Defer the terminal state until the single attempt finishes, including cancellation.
        var account = ""
        val previousUi = ui.value
        try {
            account = savedStudentId()
            autoLogin(interactive = false, ignoreVpnConflict)
        } finally {
            if (verifiedSession.value == null) {
                if (ui.value === previousUi) {
                    val reason = autoLoginStatus.value.lastFailure?.userMessage
                    ui.value = CampusAuthUiState.SignedOut(account, mode.value,
                        if (reason == null) CAMPUS_SESSION_EXPIRED_NOTICE else "$CAMPUS_SESSION_EXPIRED_NOTICE $reason")
                }
                session.value = CampusAuthSessionState.Expired
            }
        }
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
                // A temporary service failure on one route must not prevent recovery
                // through a second route that already has its own cookies.
                if (unreachable == null) unreachable = e
            }
        }
        // Don't revoke a session on an unreachable route just because the other route rejected it.
        unreachable?.let { throw it }
        return null
    }
    override suspend fun signOut() = action("退出认证") {
        slider.clear()
        auto.clearPending()
        // Only local revocation is indivisible. A refresh must never reopen a half-cleared login.
        currentCoroutineContext().ensureActive()
        withContext(NonCancellable) {
            clearTransientAuth(rememberAccount = false, forgetCacheScope = true)
            storage.clear(ns)
            auto.signedOut()
            diagnostics?.record("CampusAuth", "已退出校园认证")
            ui.value = CampusAuthUiState.SignedOut("", mode.value, null)
        }
    }
}
