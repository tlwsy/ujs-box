package com.ujsbox.schoolauth

import com.ujsbox.core.network.SecureCookiesStorage
import io.ktor.http.*
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*

private val captchaFailure = Regex("验证码|滑块|captcha", RegexOption.IGNORE_CASE)
private val invalidPassword = Regex("密码|口令|学号|用户名|password|invalid credentials|bad credentials|认证失败", RegexOption.IGNORE_CASE)
private val risk = Regex("锁|冻结|风控|风险|频繁|受限|次数过多|禁用|账号异常|账户异常|lock|too many|risk", RegexOption.IGNORE_CASE)

internal class CasChallenge(val id: String, val page: CampusResponse, val form: CasLoginForm, val image: String?)

internal class CasLoginResult(val page: CampusResponse, val form: CasLoginForm?, private val renewed: Boolean = false) {
    val shouldRetryCaptcha get() = renewed || captchaFailure.containsMatchIn(form?.errorMessage.orEmpty())
}

internal class CasRejection(val reason: AutoLoginFailureReason) : Exception("CAS rejected login") {
    val messageForLogin get() = if (reason == AutoLoginFailureReason.ACCOUNT_LOCKED)
        "账户已锁定或触发风控，请联系学校统一认证服务" else "学号或密码错误，或认证未通过"
}

internal class CasPasswordLogin(
    private val http: CampusHttpExecutor,
    private val cookies: SecureCookiesStorage,
    private val mode: StateFlow<CampusNetworkMode>,
    private val verifier: CampusSessionVerifier,
    private val attempts: CampusLoginAttempts,
) {
    var sliderCaptchaSolver: CampusSliderChallengeSolver = CampusSliderCaptchaSolver(http)

    // A renewed image challenge may contain a different CAS target. Validate every form
    // against the actual preflight route, including continuations after a rejected code.
    private fun passwordTarget(page: CampusResponse): String {
        val cas = http.casPage(page)
        if (page.viaWebVpn) {
            if (page.requestUrl != WEBVPN_LOGIN_URL ||
                Url(cas).parameters.getAll("service")?.singleOrNull() != WEBVPN_LOGIN_URL) protocolFailure()
        } else if (cas != CAS_LOGIN_URL) protocolFailure()
        return cas
    }

    suspend fun passwordLogin(id: String, password: String, pending: CasChallenge?, captchaCode: String?,
        ignoreVpnConflict: Boolean, automatic: Boolean = false): CasLoginResult {
        val page = pending?.page ?: http.probeWebLogin(CAS_LOGIN_URL, mode.value, ignoreVpnConflict, WebLoginProbe.PREFLIGHT)
        passwordTarget(page)
        val form = pending?.form ?: preflightForm(page)
        var sliderSign: String? = null
        if (pending == null && requiresChallenge(form, page, id, ignoreVpnConflict)) {
            if (automatic && form.sliderCaptchaRequired) sliderSign = sliderCaptchaSolver.solve(page, ignoreVpnConflict)
            if (sliderSign == null) return CasLoginResult(page, form)
        }
        return submitPassword(id, password, page, form, captchaCode.takeIf { pending != null }, sliderSign,
            ignoreVpnConflict, automatic)
    }

    private fun preflightForm(page: CampusResponse): CasLoginForm {
        rejectRisk(page)
        page.checked()
        return CasLoginFormParser.parse(page.body) ?: protocolFailure()
    }

    private suspend fun requiresChallenge(form: CasLoginForm, page: CampusResponse, id: String, ignore: Boolean) =
        form.sliderCaptchaRequired || form.captchaRequired || needsCaptcha(page, id, ignore)

    suspend fun submitPassword(id: String, password: String, page: CampusResponse, form: CasLoginForm,
        captchaCode: String?, sliderSign: String?, ignoreVpnConflict: Boolean, automatic: Boolean): CasLoginResult {
        val original = passwordTarget(page)
        val route = page.loginRoute()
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
        if (automatic) attempts.beforeSubmission()
        val result = if (gateway) http.submitGatewayCas(page, params, ignoreVpnConflict)
            else http.postForm(original, params, route, ignoreVpnConflict)
        val renewed = inspectResponse(result, gateway)
        if (renewed != null) return renewed
        if (gateway) {
            if (verifier.checkCasResponse(route, ignoreVpnConflict) != SessionCheck.VALID) protocolFailure()
        } else if (!hasGrant(page.finalUrl) && !http.isServiceLanding(result, page.finalUrl)) protocolFailure()
        return CasLoginResult(page, null)
    }

    private fun inspectResponse(result: CampusResponse, gateway: Boolean): CasLoginResult? {
        val newForm = CasLoginFormParser.parse(result.body)
        val message = if (newForm != null) newForm.errorMessage.orEmpty() else CasLoginFormParser.errorMessage(result.body).orEmpty()
        rejectRisk(result, message)
        if (result.statusCode >= 500) result.checked()
        // A fresh CAS challenge can carry HTTP 401. A slider flag alone is also present on
        // wrong-password pages, so only an explicit captcha error overrides that status.
        val rejectedCaptcha = captchaFailure.containsMatchIn(message)
        val captchaRequested = newForm?.sliderCaptchaRequired == true || newForm?.captchaRequired == true
        val nextChallenge = result.statusCode in 200..299 && message.isEmpty() && captchaRequested
        if (rejectedCaptcha || nextChallenge) return renewedChallenge(result, newForm, gateway)
        if (invalidPassword.containsMatchIn(message) || result.statusCode == 401)
            throw CasRejection(AutoLoginFailureReason.INVALID_CREDENTIALS)
        if (message.isNotEmpty()) protocolFailure()
        if (newForm != null || result.requiresLogin) throw CasRejection(AutoLoginFailureReason.INVALID_CREDENTIALS)
        result.checked()
        return null
    }

    private fun renewedChallenge(result: CampusResponse, newForm: CasLoginForm?, gateway: Boolean): CasLoginResult {
        if (result.statusCode != 401) result.checked()
        val next = if (gateway) result.copy(requestUrl = WEBVPN_LOGIN_URL) else result
        passwordTarget(next)
        if (newForm == null || newForm.execution.isBlank() || newForm.pwdEncryptSalt.encodeToByteArray().size != 16)
            protocolFailure()
        return CasLoginResult(next, newForm, renewed = true)
    }

    private fun rejectRisk(page: CampusResponse, message: String = CasLoginFormParser.errorMessage(page.body).orEmpty()) {
        if (page.statusCode in listOf(403, 423, 429) || risk.containsMatchIn(message))
            throw CasRejection(AutoLoginFailureReason.ACCOUNT_LOCKED)
    }

    private suspend fun needsCaptcha(page: CampusResponse, id: String, ignore: Boolean): Boolean {
        if (!page.body.contains("checkNeedCaptcha", true)) return false
        val endpoint = resolveUrl(http.casPage(page), "checkNeedCaptcha.htl")
        val result = http.get(URLBuilder(endpoint).apply { parameters.append("username", id) }.buildString(), page.loginRoute(), ignore).checked()
        val flag = try {
            when (val json = Json.parseToJsonElement(result.body)) {
                is JsonPrimitive -> json
                is JsonObject -> json["isNeed"] ?: json["needCaptcha"]
                else -> null
            } as? JsonPrimitive
        } catch (_: SerializationException) { protocolFailure() }
        return when (flag?.content?.lowercase()) {
            "true", "1" -> true
            "false", "0" -> false
            else -> protocolFailure()
        }
    }

    private suspend fun hasGrant(address: String) = cookies.get(Url(address)).any { it.name.equals("CASTGC", true) && it.value.isNotBlank() }
}

internal fun CampusResponse.loginRoute() = if (viaWebVpn) CampusNetworkMode.WEBVPN else CampusNetworkMode.CAMPUS_DIRECT
