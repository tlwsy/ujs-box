package com.ujsbox.schoolauth

import com.ujsbox.core.common.DomainError
import com.ujsbox.core.network.SecureCookiesStorage
import io.ktor.http.Url

internal const val CAS_LOGIN_URL = "https://pass.ujs.edu.cn/cas/login"
internal const val CAS_SERVICE_URL = "https://pass.ujs.edu.cn/cas/login?service=http%3A%2F%2Fehall.ujs.edu.cn%2Flogin%3Fservice%3Dhttp%3A%2F%2Fehall.ujs.edu.cn%2Fnew%2Findex.html"
internal enum class SessionCheck { VALID, EXPIRED, UNRECOGNIZED }

internal fun CampusResponse.checked() = apply {
    if (statusCode !in 200..299) throw CampusFailure(DomainError.HttpFailure(statusCode, "校内服务暂不可用"))
}

internal class CampusSessionVerifier(
    private val http: CampusHttpExecutor,
    private val cookies: SecureCookiesStorage,
) {
    private suspend fun verifySession(route: CampusNetworkMode, ignoreVpnConflict: Boolean): SessionCheck =
        cookies.withCookieTransaction(commitIf = { it == SessionCheck.VALID }) {
            checkCasResponse(route, ignoreVpnConflict)
        }

    suspend fun checkCasResponse(route: CampusNetworkMode, ignoreVpnConflict: Boolean): SessionCheck {
        val cas = http.loginAddress(CAS_SERVICE_URL, route)
        // A longer legacy WebKit path would send a stale import before a renewed
        // server grant. Stage cleanup before the first hop and commit only on success.
        if (route == CampusNetworkMode.CAMPUS_DIRECT) cookies.discardSupersededImports(cas, "CASTGC")
        // The gateway dashboard alone cannot prove a CAS login. Probe the original ehall service.
        val page = http.probeWebLogin(CAS_SERVICE_URL, route, ignoreVpnConflict, WebLoginProbe.VALIDATION)
        // A service error, a maintenance page or an unfamiliar redirect is not a CAS rejection.
        // A password field alone can belong to a captive portal. A gateway 401 may be
        // issued by WebVPN itself. Require the original probe or the exact gateway CAS service.
        val form = CasLoginFormParser.parse(page.body)
        if (expired(page, form)) return SessionCheck.EXPIRED
        return checkService(page.checked(), form, route, cas)
    }

    private suspend fun checkService(page: CampusResponse, form: CasLoginForm?, route: CampusNetworkMode, cas: Url): SessionCheck {
        if (!recognized(page, form)) return SessionCheck.UNRECOGNIZED
        // This redirect chain may itself have issued a matching server grant.
        if (route == CampusNetworkMode.CAMPUS_DIRECT) {
            cookies.discardSupersededImports(cas, "CASTGC")
        }
        return SessionCheck.VALID
    }

    private fun expired(page: CampusResponse, form: CasLoginForm?): Boolean {
        val original = if (page.needsAuthentication) http.casLoginAddress(page) else null
        val gatewayLogin = page.viaWebVpn && original != null &&
            Url(original).parameters.getAll("service")?.singleOrNull() == WEBVPN_LOGIN_URL
        val expectedTarget = original != null && (page.finalUrl == page.requestUrl || gatewayLogin)
        val directRejection = page.statusCode == 401 && !page.viaWebVpn && page.body.isBlank()
        val challenge = form != null && form.execution.isNotBlank() && form.hasChallengeFields
        return expectedTarget && (directRejection || challenge)
    }

    private val CasLoginForm.hasChallengeFields get() = pwdEncryptSalt.isNotBlank() || sliderCaptchaRequired

    private fun recognized(page: CampusResponse, form: CasLoginForm?): Boolean {
        if (page.requiresLogin || form != null || CasLoginFormParser.errorMessage(page.body) != null) return false
        return http.isCasSuccessPage(page) || http.isServiceLanding(page, CAS_SERVICE_URL)
    }

    suspend fun confirmRoute(routes: List<CampusNetworkMode>, ignore: Boolean): CampusNetworkMode? {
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
}
