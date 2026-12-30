package com.ujsbox.schoolauth

import com.ujsbox.core.common.*
import com.ujsbox.core.network.*
import io.ktor.client.plugins.*
import io.ktor.client.plugins.cookies.CookiesStorage
import io.ktor.client.request.*
import io.ktor.client.request.forms.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.utils.io.readRemaining
import kotlinx.io.IOException
import kotlinx.io.readByteArray
import kotlinx.coroutines.CancellationException

enum class CampusNetworkMode { AUTO, CAMPUS_DIRECT, WEBVPN }
internal enum class WebLoginProbe { PREFLIGHT, VALIDATION, GATEWAY_SUBMIT }
data class CampusResponse(val statusCode: Int, val finalUrl: String, val body: String, val viaWebVpn: Boolean,
    val requestUrl: String = finalUrl, val requiresLogin: Boolean = false, val serviceAuthorization: String? = null) {
    val needsAuthentication: Boolean get() = statusCode == 401 || (statusCode in 200..299 && requiresLogin)
    override fun toString() = "CampusResponse(statusCode=$statusCode, viaWebVpn=$viaWebVpn)"
}
class CampusFailure(val error: DomainError) : Exception("Campus request failed")
private class TransportFailure(val timeout: Boolean) : Exception()
internal fun protocolFailure(): Nothing = throw CampusFailure(DomainError.ParseFailure("无法识别统一认证服务的响应"))
internal fun resolveUrl(base: String, relative: String): String {
    // A redirect supplying a new path or query replaces the base query, which can contain a CAS ticket.
    return URLBuilder(base).apply {
        if (relative.isNotEmpty() && !relative.startsWith('#')) {
            parameters.clear()
            trailingQuery = false
        }
        fragment = ""
        takeFrom(relative)
    }.buildString()
}

class CampusHttpExecutor(private val httpClient: IsolatedHttpClient, private val signalProvider: PlatformNetworkSignalProvider,
    private val vpnProbe: VpnConflictProbe, internal val urlRewriter: WrdWebVpnUrlRewriter,
    private val diagnostics: DiagnosticLogStore? = null) {
    init { require(httpClient.namespace in setOf(NetworkNamespace.SCHOOL_AUTH, NetworkNamespace.ACADEMIC,
        NetworkNamespace.PORTAL, NetworkNamespace.VOLUNTEER, NetworkNamespace.MAIL, NetworkNamespace.CARD)) }
    internal fun usesCookieJar(jar: CookiesStorage) = httpClient.cookies === jar && when (jar) {
        is CampusFeatureCookies -> httpClient.namespace.name == jar.namespace.name
        else -> httpClient.namespace == NetworkNamespace.SCHOOL_AUTH
    }
    private fun trusted(value: String): Url {
        if (!allowedCampusAddress(value)) protocolFailure()
        return Url(value)
    }
    internal fun imageUrl(base: String, reference: String, vpn: Boolean): String {
        if (vpn) {
            val outer = resolveUrl(base, reference)
            val upstream = urlRewriter.restore(outer)
            if (upstream != null) {
                requireCasOrigin(upstream)
                return outer
            }
        }
        val resolved = resolveUrl(if (vpn) urlRewriter.restore(base) ?: protocolFailure() else base, reference)
        requireCasOrigin(resolved)
        return if (vpn) urlRewriter.rewrite(resolved) else resolved
    }
    private fun requireCasOrigin(address: String): Url = trusted(address).also {
        if (it.host != "pass.ujs.edu.cn" || it.port != 443) protocolFailure()
    }
    internal fun loginAddress(campusUrl: String, route: CampusNetworkMode): Url = when (route) {
        CampusNetworkMode.AUTO -> error("Select a concrete login route first")
        CampusNetworkMode.CAMPUS_DIRECT -> Url(campusUrl)
        CampusNetworkMode.WEBVPN -> Url(urlRewriter.rewrite(campusUrl))
    }
    internal fun casLoginAddress(page: CampusResponse): String? {
        val original = if (page.viaWebVpn) urlRewriter.restore(page.finalUrl) ?: protocolFailure() else page.finalUrl
        val u = trusted(original)
        return original.takeIf { u.host == "pass.ujs.edu.cn" && u.port == 443 && u.encodedPath == "/cas/login" }
    }
    internal fun casPage(page: CampusResponse): String = casLoginAddress(page) ?: protocolFailure()
    internal fun isServiceLanding(page: CampusResponse, start: String): Boolean {
        if (page.finalUrl == start) return false
        val original = if (page.viaWebVpn) urlRewriter.restore(page.finalUrl) ?: return false else page.finalUrl
        val u = trusted(original)
        if (Url(start).parameters["service"] != null) {
            return u.host == "ehall.ujs.edu.cn" && u.encodedPath == "/new/index.html" && !CasLoginFormParser.hasPasswordInput(page.body)
        }
        return u.host != "webvpn.ujs.edu.cn" && !u.encodedPath.contains("login", true) &&
            !Regex("""type\s*=\s*['"]?password""", RegexOption.IGNORE_CASE).containsMatchIn(page.body) &&
            (u.host != "pass.ujs.edu.cn" || isCasSuccessPage(page))
    }
    internal fun isCasSuccessPage(page: CampusResponse): Boolean {
        val upstream = if (page.viaWebVpn) urlRewriter.restore(page.finalUrl) ?: return false else page.finalUrl
        return Url(upstream).host == "pass.ujs.edu.cn" && !page.requiresLogin && !CasLoginFormParser.hasPasswordInput(page.body) &&
            listOf("登录成功", "successfully logged in", "/cas/logout", "安全退出", "注销", "personcenter").any { page.body.contains(it, true) }
    }
    internal suspend fun captchaBytes(value: String): ByteArray {
        val url = trusted(value)
        if (url.host == "webvpn.ujs.edu.cn" && trusted(urlRewriter.restore(value) ?: protocolFailure()).host != "pass.ujs.edu.cn") protocolFailure()
        if (url.host !in setOf("pass.ujs.edu.cn", "webvpn.ujs.edu.cn")) protocolFailure()
        val response = httpClient.client.get(url)
        if (response.status.value != 200 || response.contentType()?.let { it.contentType == "image" && it.contentSubtype in setOf("png", "jpeg", "gif", "webp") } != true) protocolFailure()
        return response.bodyAsBytes()
    }
    internal suspend fun sliderChallenge(page: CampusResponse, ignoreVpnConflict: Boolean): CampusResponse =
        sliderRequest(page, "sliderCaptcha.do", ignoreVpnConflict = ignoreVpnConflict)
    internal suspend fun verifySlider(page: CampusResponse, offset: Int, ignoreVpnConflict: Boolean): CampusResponse {
        if (offset !in 0..278) protocolFailure()
        return sliderRequest(page, "verifySliderImageCode.do", mapOf(
            "canvasLength" to "280",
            "moveLength" to offset.toString(),
        ), ignoreVpnConflict)
    }
    private suspend fun sliderRequest(page: CampusResponse, endpoint: String,
        query: Map<String, String> = emptyMap(), ignoreVpnConflict: Boolean): CampusResponse {
        val base = casPage(page)
        val address = URLBuilder(resolveUrl(base, endpoint)).apply {
            query.forEach { (name, value) -> parameters.append(name, value) }
        }.buildString()
        return get(address, if (page.viaWebVpn) CampusNetworkMode.WEBVPN else CampusNetworkMode.CAMPUS_DIRECT, ignoreVpnConflict)
    }
    suspend fun get(campusUrl: String, mode: CampusNetworkMode, ignoreVpnConflict: Boolean) = execute(campusUrl, null, mode, ignoreVpnConflict)
    internal suspend fun probeWebLogin(serviceUrl: String, mode: CampusNetworkMode, ignoreVpnConflict: Boolean,
        probe: WebLoginProbe): CampusResponse {
        if (httpClient.namespace != NetworkNamespace.SCHOOL_AUTH || probe == WebLoginProbe.GATEWAY_SUBMIT) protocolFailure()
        return execute(serviceUrl, null, mode, ignoreVpnConflict, webLoginProbe = probe)
    }
    internal suspend fun submitGatewayCas(page: CampusResponse, params: Map<String, String>, ignore: Boolean): CampusResponse {
        val original = casPage(page)
        if (httpClient.namespace != NetworkNamespace.SCHOOL_AUTH || !page.viaWebVpn) protocolFailure()
        if (page.requestUrl != WEBVPN_LOGIN_URL ||
            Url(original).parameters.getAll("service")?.singleOrNull() != WEBVPN_LOGIN_URL) protocolFailure()
        return execute(original, params, CampusNetworkMode.WEBVPN, ignore, webLoginProbe = WebLoginProbe.GATEWAY_SUBMIT)
    }
    suspend fun postForm(campusUrl: String, formParams: Map<String, String>, mode: CampusNetworkMode, ignoreVpnConflict: Boolean) =
        execute(campusUrl, formParams, mode, ignoreVpnConflict)

    internal suspend fun sessionRequest(url: String, form: Map<String, String>?, mode: CampusNetworkMode, ignore: Boolean,
        multipart: Boolean = false): CampusResponse {
        if (multipart && (httpClient.namespace != NetworkNamespace.MAIL || form.isNullOrEmpty() ||
                form.keys.any { !it.matches(Regex("[a-zA-Z0-9_]+")) })) protocolFailure()
        return execute(url, form, mode, ignore, strictTargets = true, multipart = multipart)
    }

    // A binary request is one hop on the existing mail lease. No redirect, route replay,
    // response logging, text conversion of files, or unbounded buffering of a chunked body.
    internal suspend fun mailTransfer(url: String, name: String?, bytes: ByteArray?, mode: CampusNetworkMode,
        ignore: Boolean): ByteArray {
        val upload = bytes != null
        val target = validateCampusTarget(url, urlRewriter)
        val path = if (upload) "/cgi-bin/upload" else "/cgi-bin/download"
        if (httpClient.namespace != NetworkNamespace.MAIL || !url.startsWith("https://mail.ujs.edu.cn$path?") ||
            target.encodedPath != path || target.parameters.getAll("sid")?.singleOrNull().isNullOrBlank() ||
            target.fragment.isNotEmpty()) protocolFailure()
        if (bytes != null && (bytes.size !in 1..10 * 1024 * 1024 || name.isNullOrBlank() || name.length > 180 ||
                name.any { it.isISOControl() || it in "/\\\"" })) protocolFailure()
        val dest = if (mode == CampusNetworkMode.WEBVPN) urlRewriter.rewrite(url) else url
        val limit = if (upload) 64 * 1024 else 20 * 1024 * 1024
        fun invalid(): Nothing = throw CampusFailure(DomainError.ParseFailure(
            if (upload) "附件上传失败，邮件未发送" else "无法下载附件，请检查文件是否过期或超过 20 MB"))
        try {
            val request = if (bytes != null) httpClient.client.preparePost(dest) {
                header("X-QQMAIL-FILENAME", name!!.encodeURLParameter())
                contentType(ContentType.Application.OctetStream)
                setBody(bytes)
            } else httpClient.client.prepareGet(dest)
            return request.execute { response ->
                if (response.status.value in listOf(401, 403)) throw CampusFailure(DomainError.AuthExpired("校园邮箱会话已过期"))
                if (response.status.value != 200 || (response.contentLength() ?: 0L) > limit) invalid()
                if (!upload && (response.headers[HttpHeaders.ContentDisposition].isNullOrBlank() ||
                    response.contentType()?.match(ContentType.Text.Html) == true)) invalid()
                val result = response.bodyAsChannel().readRemaining(limit.toLong() + 1).readByteArray()
                if (result.size !in 1..limit) invalid()
                result
            }
        } catch (e: CancellationException) { throw e }
        catch (e: IOException) {
            if (vpnProbe.assess(CampusReachabilityResult.UNREACHABLE, signalProvider.currentSignal(), ignore) ==
                VpnConflictVerdict.POSSIBLE_CONFLICT) throw VpnConflictException(true)
            throw CampusFailure(if (e is HttpRequestTimeoutException || e is io.ktor.client.network.sockets.ConnectTimeoutException ||
                e is io.ktor.client.network.sockets.SocketTimeoutException) DomainError.Timeout else DomainError.NetworkUnavailable)
        }
    }

    private fun diagnosticTarget(address: String): String {
        if (!allowedCampusAddress(address)) return "[INVALID_URL]"
        if (httpClient.namespace != NetworkNamespace.MAIL) return sanitizeUrlForLog(address)
        // Redirect paths can contain opaque identifiers too. Log only known mail stages.
        return when (sanitizeUrlForLog(urlRewriter.restore(address) ?: address)) {
            "https://pass.ujs.edu.cn/cas/login" -> "mail.cas"
            "http://mailqzj.ujs.edu.cn/", "https://mailqzj.ujs.edu.cn/" -> "mail.broker"
            "https://mail.ujs.edu.cn/cgi-bin/login" -> "mail.login"
            "https://mail.ujs.edu.cn/cgi-bin/frame_html" -> "mail.frame"
            "https://mail.ujs.edu.cn/cgi-bin/folderlist" -> "mail.folders"
            "https://mail.ujs.edu.cn/cgi-bin/mail_list" -> "mail.list"
            else -> "mail.other"
        }
    }

    private suspend fun execute(campusUrl: String, form: Map<String, String>?, mode: CampusNetworkMode, ignore: Boolean,
        strictTargets: Boolean = false, multipart: Boolean = false, webLoginProbe: WebLoginProbe? = null): CampusResponse {
        if (!allowedCampusAddress(campusUrl)) {
            diagnostics?.record("CampusHttp", "invalid start ProtocolFailure", DiagnosticLogLevel.ERROR)
            protocolFailure()
        }
        val routes = when (mode) {
            CampusNetworkMode.AUTO -> listOf(false, true)
            CampusNetworkMode.CAMPUS_DIRECT -> listOf(false)
            CampusNetworkMode.WEBVPN -> listOf(true)
        }
        for (vpn in routes) {
            val start = when {
                !vpn -> campusUrl
                webLoginProbe == WebLoginProbe.PREFLIGHT -> WEBVPN_LOGIN_URL
                else -> urlRewriter.rewrite(campusUrl)
            }
            try { return request(start, form, vpn, strictTargets, multipart, webLoginProbe != null) }
            catch (failure: TransportFailure) {
                if (vpn != routes.last() && !(httpClient.namespace == NetworkNamespace.MAIL && form != null)) continue
                if (vpnProbe.assess(CampusReachabilityResult.UNREACHABLE, signalProvider.currentSignal(), ignore) == VpnConflictVerdict.POSSIBLE_CONFLICT) {
                    diagnostics?.record("CampusHttp", "${if (form == null) "GET" else "POST"} ${if (vpn) "WEBVPN" else "DIRECT"} ${diagnosticTarget(campusUrl)} VpnConflict", DiagnosticLogLevel.WARN)
                    throw VpnConflictException(true)
                }
                throw CampusFailure(if (failure.timeout) DomainError.Timeout else DomainError.NetworkUnavailable)
            }
        }
        error("Missing campus route")
    }
    private suspend fun request(start: String, form: Map<String, String>?, vpn: Boolean, strictTargets: Boolean,
        multipart: Boolean, webLogin: Boolean): CampusResponse {
        var address = start
        var submit = form != null
        var hops = 0
        fun trace(outcome: String, level: DiagnosticLogLevel) {
            diagnostics?.record("CampusHttp", "${if (form == null) "GET" else "POST"} ${if (vpn) "WEBVPN" else "DIRECT"} start=${diagnosticTarget(start)} final=${diagnosticTarget(address)} hops=$hops $outcome", level)
        }
        try {
            repeat(12) {
                val dest = when {
                    webLogin -> webLoginTargetOrNull(address, vpn, urlRewriter) ?: protocolFailure()
                    strictTargets -> validateCampusTarget(address, urlRewriter)
                    else -> trusted(address).also {
                        // Only the scoped authentication exchange may visit the gateway itself.
                        if (it.host == "webvpn.ujs.edu.cn") trusted(urlRewriter.restore(address) ?: protocolFailure())
                    }
                }
                if (vpn && dest.host != "webvpn.ujs.edu.cn") protocolFailure()
                val upstream = if (dest.host == "webvpn.ujs.edu.cn" && strictTargets)
                    trusted(urlRewriter.restore(address) ?: protocolFailure()) else dest
                if (httpClient.namespace != NetworkNamespace.MAIL && upstream.host == "mailqzj.ujs.edu.cn" && upstream.protocol == URLProtocol.HTTP) protocolFailure()
                if (httpClient.namespace == NetworkNamespace.VOLUNTEER && upstream.host !in setOf("ehall.ujs.edu.cn", "pass.ujs.edu.cn")) protocolFailure()
                if (httpClient.namespace == NetworkNamespace.CARD) {
                    if (!strictTargets || submit || upstream.protocol != URLProtocol.HTTPS ||
                        upstream.host !in setOf("pass.ujs.edu.cn", "ykt.ujs.edu.cn")) protocolFailure()
                    // Do not forward a credential-bearing redirect, even to another campus service.
                    val credentialKeys = setOf("access_token", "userToken", "synjones-auth")
                    if (hops > 0 && (upstream.parameters.names().any { it in credentialKeys } ||
                            parseQueryString(upstream.fragment.substringAfter('?')).names().any { it in credentialKeys })) {
                        if (upstream.host != "ykt.ujs.edu.cn") protocolFailure()
                        return CampusResponse(200, address, "", vpn, start)
                    }
                }
                if (httpClient.namespace == NetworkNamespace.MAIL) {
                    // Only the school's SSO broker is HTTP-only. Never send mail data over HTTP.
                    when (upstream.host) {
                        "pass.ujs.edu.cn", "mail.ujs.edu.cn" -> if (upstream.protocol != URLProtocol.HTTPS) protocolFailure()
                        "mailqzj.ujs.edu.cn" -> if (submit || upstream.parameters.names().any { it.equals("sid", true) }) protocolFailure()
                        else -> protocolFailure()
                    }
                }
                try {
                    val response = if (submit && multipart) {
                        if (upstream.host != "mail.ujs.edu.cn" || upstream.encodedPath != "/cgi-bin/compose_send" ||
                            upstream.encodedQuery.isNotEmpty()) protocolFailure()
                        httpClient.client.submitFormWithBinaryData(dest.toString(), formData {
                            form!!.forEach { (name, value) -> append(name, value) }
                        }) {
                            header(HttpHeaders.Origin, "${dest.protocol.name}://${dest.authority}")
                            header(HttpHeaders.Referrer, address.substringBefore('?'))
                        }
                    } else if (submit) httpClient.client.submitForm(dest.toString(), parameters {
                        form!!.forEach { (name, value) -> append(name, value) }
                    }) {
                        header(HttpHeaders.Origin, "${dest.protocol.name}://${dest.authority}")
                        header(HttpHeaders.Referrer, address.substringBefore('?'))
                        if (strictTargets) {
                            header("X-Requested-With", "XMLHttpRequest")
                            header(HttpHeaders.Accept, "application/json, text/javascript, */*; q=0.01")
                        }
                    }
                    else httpClient.client.get(dest)
                    val status = response.status.value
                    if (httpClient.namespace == NetworkNamespace.CARD && upstream.host == "ykt.ujs.edu.cn" && status in 200..399) {
                        val credential = response.headers["synjones-auth"] ?: response.headers["access_token"]
                            ?: response.headers["userToken"]
                        credential?.let {
                            response.bodyAsChannel().cancel(null)
                            return CampusResponse(200, address, "", vpn, start, serviceAuthorization = it)
                        }
                    }
                    if (status !in listOf(301, 302, 303, 307, 308)) {
                        val body = response.campusText()
                        val upstream = urlRewriter.restore(address)?.let(::Url) ?: dest
                        val login = upstream.host == "pass.ujs.edu.cn" && upstream.encodedPath.trimEnd('/') == "/cas/login" &&
                            (CasLoginFormParser.hasPasswordInput(body) || CasLoginFormParser.parse(body) != null) ||
                            (upstream.host == "jwxt.ujs.edu.cn" && upstream.encodedPath.contains("/xtgl/login_slogin", true))
                        trace("status=$status requiresLogin=$login", DiagnosticLogLevel.INFO)
                        return CampusResponse(status, address, body, vpn, start, login)
                    }
                    if (submit && (multipart || status in listOf(307, 308))) protocolFailure()
                    val location = response.headers[HttpHeaders.Location] ?: protocolFailure()
                    response.bodyAsChannel().cancel(null)
                    hops++
                    address = resolveUrl(address, location)
                    if (webLogin && vpn && form != null) {
                        address = unwrapWebVpnLoginCallbackOrNull(address, true, urlRewriter) ?: address
                    }
                    if (httpClient.namespace == NetworkNamespace.MAIL) {
                        val original = if (vpn) urlRewriter.restore(address) ?: protocolFailure() else address
                        val upgraded = secureMailLanding(original)
                        if (original != upgraded) address = if (vpn) urlRewriter.rewrite(upgraded) else upgraded
                    }
                    submit = false
                } catch (cancel: CancellationException) { throw cancel }
                catch (e: HttpRequestTimeoutException) { throw TransportFailure(true) }
                catch (e: io.ktor.client.network.sockets.ConnectTimeoutException) { throw TransportFailure(true) }
                catch (e: io.ktor.client.network.sockets.SocketTimeoutException) { throw TransportFailure(true) }
                catch (e: IOException) { throw TransportFailure(false) }
            }
            protocolFailure()
        } catch (e: TransportFailure) {
            trace(if (e.timeout) "Timeout" else "IOException", DiagnosticLogLevel.WARN)
            throw e
        } catch (e: CampusFailure) {
            trace("ProtocolFailure", DiagnosticLogLevel.ERROR)
            throw e
        } catch (e: IllegalArgumentException) {
            trace("ProtocolFailure", DiagnosticLogLevel.ERROR)
            throw e
        }
    }
}
