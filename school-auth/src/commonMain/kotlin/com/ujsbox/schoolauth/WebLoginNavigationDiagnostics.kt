package com.ujsbox.schoolauth

import com.ujsbox.core.common.DiagnosticLogLevel
import com.ujsbox.core.common.DiagnosticLogStore
import io.ktor.http.Url

enum class WebLoginFrameKind {
    MAIN_FRAME,
    SUB_FRAME,
    NEW_WINDOW,
}

enum class WebLoginNavigationPhase {
    OPEN_PAGE,
    SLIDER_CAPTCHA,
    SUBMIT_LOGIN,
    POST_LOGIN_CALLBACK,
}

enum class WebLoginBlockCategory {
    EMPTY_TARGET,
    EXTERNAL_COMBINED_LOGIN,
    UNTRUSTED_TARGET,
}

data class SanitizedWebLoginTarget(
    val scheme: String,
    val host: String,
    val pathTemplate: String,
    val queryKeys: List<String>,
    val category: WebLoginBlockCategory,
)

private val diagRewriter = WrdWebVpnUrlRewriter()
private val diagSchemePattern = Regex("""^([a-zA-Z][a-zA-Z0-9+.-]{0,15}):""")
private val diagRewrittenGatewayPath = Regex(
    """^/(https?(?:-\d{1,5})?)/([0-9a-f]{32,})(/.*)?$""",
    RegexOption.IGNORE_CASE,
)
private val diagSafeTokenChars = Regex("""[^a-zA-Z0-9_.-]""")
private val diagLongDigits = Regex("""\d{6,}""")
private val diagLongOpaqueSegment = Regex("""^[A-Za-z0-9._~-]{24,}$""")
private val diagHexSegment = Regex("""^[0-9a-f]{12,}$""", RegexOption.IGNORE_CASE)
private val diagLoggerSensitiveWord = Regex(
    listOf(
        "cookie", "token", "password", "passwd", "authorization", "ticket", "session",
        "castgc", "pwd", "execution", """\blt\b""", "captcha", "username", "student[_-]?id",
        "biz_content", "out_trade_no", "alipay_sdk", "prepayparam", "sign", "nqt", "imei",
        "phone", "route",
    ).joinToString("|"),
    RegexOption.IGNORE_CASE,
)
private val diagExternalCombinedHosts = setOf(
    "qq.com",
    "weixin.qq.com",
    "wechat.com",
    "work.weixin.qq.com",
    "dingtalk.com",
    "weibo.com",
    "weibo.cn",
)
private val diagExactQueryKeyAliases = mapOf(
    "ticket" to "grant_key",
    "authorization" to "auth_key",
    "ck_data" to "ck_key",
    "sid" to "sess_key",
    "lt" to "flow_key",
    "execution" to "flow_key",
    "route" to "path_key",
    "phone" to "param_key",
    "imei" to "param_key",
    "sign" to "param_key",
    "sign_type" to "param_key",
    "biz_content" to "param_key",
    "out_trade_no" to "param_key",
)
private val diagSubstringQueryKeyAliases = listOf(
    "ticket" to "grant_key",
    "token" to "auth_key",
    "cookie" to "ck_key",
    "password" to "cred_key",
    "passwd" to "cred_key",
    "pwd" to "cred_key",
    "username" to "acct_key",
    "student" to "acct_key",
    "session" to "sess_key",
    "captcha" to "verify_key",
)

private fun isExternalCombinedHost(host: String): Boolean =
    host.isNotEmpty() && diagExternalCombinedHosts.any { suffix ->
        host == suffix || host.endsWith(".$suffix")
    }

private fun extractHost(rawUrl: String): String = try {
    Url(rawUrl).host.lowercase()
} catch (_: Exception) {
    val afterScheme = rawUrl.substringAfter("://", "")
    if (afterScheme.isEmpty()) {
        ""
    } else {
        afterScheme.substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
            .substringAfterLast('@')
            .substringBefore(':')
            .lowercase()
    }
}

private fun extractPath(rawUrl: String): String = try {
    Url(rawUrl).encodedPath.ifEmpty { "/" }
} catch (_: Exception) {
    val afterScheme = rawUrl.substringAfter("://", "")
    val idx = afterScheme.indexOf('/')
    if (idx < 0) "/" else afterScheme.substring(idx).substringBefore('?').substringBefore('#')
}

private fun scrubDiagnosticToken(raw: String): String {
    val stripped = diagSafeTokenChars.replace(raw, "_").take(40)
    if (stripped.isEmpty()) return ""
    val noDigits = diagLongDigits.replace(stripped, "<n>")
    return diagLoggerSensitiveWord.replace(noDigits) { match ->
        when (match.value.lowercase()) {
            "cookie" -> "<kw:ck>"
            "ticket" -> "<kw:grant>"
            "token" -> "<kw:tok>"
            "session" -> "<kw:sess>"
            "captcha" -> "<kw:verify>"
            "route" -> "<kw:ch>"
            else -> "<kw:redacted>"
        }
    }
}

private fun sanitizeSegment(segment: String): String = when {
    segment.isEmpty() || segment == "." || segment == ".." -> segment
    segment.contains("%2e", ignoreCase = true) ||
        segment.contains("%2f", ignoreCase = true) ||
        segment.contains("%5c", ignoreCase = true) -> "<enc_sep>"
    diagHexSegment.matches(segment) ||
        diagLongOpaqueSegment.matches(segment) ||
        diagLongDigits.containsMatchIn(segment) -> "<id>"
    else -> scrubDiagnosticToken(segment)
}

private fun sanitizePathSegments(rawPath: String): String {
    if (rawPath.isEmpty() || rawPath == "/") return "/"
    val leadingSlash = rawPath.startsWith('/')
    val trailingSlash = rawPath.length > 1 && rawPath.endsWith('/')
    val segments = rawPath.trim('/').split('/').take(8).map { segment ->
        val hasMatrix = segment.contains(';')
        val cleanBase = sanitizeSegment(segment.substringBefore(';'))
        if (hasMatrix) "$cleanBase;[m]" else cleanBase
    }
    val joined = segments.joinToString("/")
    val prefix = if (leadingSlash) "/" else ""
    val suffix = if (trailingSlash && joined.isNotEmpty()) "/" else ""
    return "$prefix$joined$suffix".ifEmpty { "/" }
}

private fun buildPathTemplate(rawUrl: String, host: String, rawPath: String): String {
    val match = if (host == "webvpn.ujs.edu.cn") diagRewrittenGatewayPath.matchEntire(rawPath) else null
    if (match == null) return sanitizePathSegments(rawPath)
    val proto = match.groupValues[1].lowercase()
    val tail = match.groupValues[3]
    val restoredHost = diagRewriter.restore(rawUrl)?.let(::extractHost).orEmpty()
    val encTag = when {
        restoredHost == "ujs.edu.cn" || restoredHost.endsWith(".ujs.edu.cn") ->
            "<enc:${scrubDiagnosticToken(restoredHost)}>"
        isExternalCombinedHost(restoredHost) ->
            "<enc_ext:${scrubDiagnosticToken(restoredHost)}>"
        restoredHost.isNotEmpty() -> "<enc_ext>"
        else -> "<enc>"
    }
    return "/$proto/$encTag${sanitizePathSegments(tail)}"
}

private fun sanitizeQueryKey(rawKey: String): String {
    val lower = rawKey.lowercase()
    return diagExactQueryKeyAliases[lower]
        ?: diagSubstringQueryKeyAliases.firstOrNull { (token, _) -> lower.contains(token) }?.second
        ?: scrubDiagnosticToken(rawKey).ifEmpty { "key" }
}

private fun extractSanitizedQueryKeys(rawUrl: String): List<String> {
    val query = rawUrl.substringBefore('#').substringAfter('?', "")
    if (query.isEmpty()) return emptyList()
    val counts = linkedMapOf<String, Int>()
    query.split('&')
        .asSequence()
        .map { it.substringBefore('=').trim() }
        .filter { it.isNotEmpty() }
        .forEach { rawKey ->
            val mapped = sanitizeQueryKey(rawKey)
            if (mapped in counts || counts.size < 12) {
                counts[mapped] = (counts[mapped] ?: 0) + 1
            }
        }
    return counts.entries.map { (key, count) -> if (count > 1) "$key*$count" else key }
}

private fun normalizedMethod(method: String?): String =
    method?.trim()?.uppercase()?.takeIf {
        it in setOf("GET", "POST", "PUT", "DELETE", "HEAD", "OPTIONS", "PATCH")
    } ?: "UNKNOWN"

/**
 * Produces and records privacy-safe diagnostics for blocked interactive campus login navigations.
 * Never logs credentials, student IDs, ticket/cookie/query values, or raw URLs.
 */
object CampusWebLoginDiagnostics {
    fun classifyBlockedNavigation(rawUrl: String?): WebLoginBlockCategory {
        val trimmed = rawUrl?.trim().orEmpty()
        val host = if (trimmed.isNotEmpty()) extractHost(trimmed) else ""
        val restoredHost = if (host == "webvpn.ujs.edu.cn") {
            diagRewriter.restore(trimmed)?.let(::extractHost).orEmpty()
        } else {
            ""
        }
        return when {
            trimmed.isEmpty() -> WebLoginBlockCategory.EMPTY_TARGET
            isExternalCombinedHost(host) || isExternalCombinedHost(restoredHost) ->
                WebLoginBlockCategory.EXTERNAL_COMBINED_LOGIN
            extractPath(trimmed).contains("combinedLogin", ignoreCase = true) ->
                WebLoginBlockCategory.EXTERNAL_COMBINED_LOGIN
            else -> WebLoginBlockCategory.UNTRUSTED_TARGET
        }
    }

    fun blockedUserNotice(rawUrl: String?): String = when (classifyBlockedNavigation(rawUrl)) {
        WebLoginBlockCategory.EMPTY_TARGET -> "已拦截空目标链接"
        WebLoginBlockCategory.EXTERNAL_COMBINED_LOGIN ->
            "暂不支持 QQ / 微信等外部快捷登录，请使用校内学号与密码完成统一身份认证"
        WebLoginBlockCategory.UNTRUSTED_TARGET ->
            "已拦截非校内目标链接，仅允许校内官方认证与受控校园域名"
    }

    fun sanitizeTarget(rawUrl: String?): SanitizedWebLoginTarget {
        val trimmed = rawUrl?.trim().orEmpty()
        val scheme = diagSchemePattern.find(trimmed)?.groupValues?.get(1)?.lowercase() ?: "unknown"
        val category = classifyBlockedNavigation(trimmed)
        return when {
            trimmed.isEmpty() -> SanitizedWebLoginTarget(
                scheme = "empty",
                host = "none",
                pathTemplate = "/",
                queryKeys = emptyList(),
                category = WebLoginBlockCategory.EMPTY_TARGET,
            )
            scheme !in setOf("http", "https") -> {
                val rawOpaque = trimmed.substringAfter(':', "").substringBefore('?').substringBefore('#')
                val template = when (scheme) {
                    "about" -> if (rawOpaque.equals("blank", ignoreCase = true)) "blank" else "<opaque>"
                    "javascript", "data", "blob" -> "<opaque>"
                    else -> sanitizeSegment(rawOpaque).ifEmpty { "<opaque>" }
                }
                SanitizedWebLoginTarget(
                    scheme = scrubDiagnosticToken(scheme),
                    host = "none",
                    pathTemplate = template,
                    queryKeys = emptyList(),
                    category = category,
                )
            }
            else -> {
                val host = scrubDiagnosticToken(extractHost(trimmed)).ifEmpty { "none" }
                SanitizedWebLoginTarget(
                    scheme = scheme,
                    host = host,
                    pathTemplate = buildPathTemplate(trimmed, host, extractPath(trimmed)),
                    queryKeys = extractSanitizedQueryKeys(trimmed),
                    category = category,
                )
            }
        }
    }

    fun formatBlockedBannerDetail(
        frameKind: WebLoginFrameKind,
        method: String?,
        phase: WebLoginNavigationPhase,
        rawUrl: String?,
    ): String {
        val sanitized = sanitizeTarget(rawUrl)
        val frameLabel = when (frameKind) {
            WebLoginFrameKind.MAIN_FRAME -> "主框架"
            WebLoginFrameKind.SUB_FRAME -> "子框架"
            WebLoginFrameKind.NEW_WINDOW -> "新窗口"
        }
        val phaseLabel = when (phase) {
            WebLoginNavigationPhase.OPEN_PAGE -> "打开页面"
            WebLoginNavigationPhase.SLIDER_CAPTCHA -> "滑块验证"
            WebLoginNavigationPhase.SUBMIT_LOGIN -> "点击登录"
            WebLoginNavigationPhase.POST_LOGIN_CALLBACK -> "登录后回调"
        }
        val safeMethod = normalizedMethod(method)
        val targetSummary = if (sanitized.scheme in setOf("http", "https")) {
            "${sanitized.scheme}://${sanitized.host}${sanitized.pathTemplate}"
        } else {
            "${sanitized.scheme}:${sanitized.pathTemplate}"
        }
        val keysSuffix = if (sanitized.queryKeys.isEmpty()) {
            ""
        } else {
            " [keys: ${sanitized.queryKeys.joinToString(",")}]"
        }
        return "诊断：$frameLabel $safeMethod · $phaseLabel · $targetSummary$keysSuffix"
    }

    fun formatBlockedNavigationRecord(
        platform: String,
        viaWebVpn: Boolean,
        frameKind: WebLoginFrameKind,
        method: String?,
        phase: WebLoginNavigationPhase,
        rawUrl: String?,
        callbackSource: String,
    ): String {
        val sanitized = sanitizeTarget(rawUrl)
        val safePlatform = scrubDiagnosticToken(platform).ifEmpty { "unknown" }
        val safeMethod = normalizedMethod(method)
        val safeSource = scrubDiagnosticToken(callbackSource).ifEmpty { "unknown" }
        val channel = if (viaWebVpn) "WEBVPN" else "DIRECT"
        val phaseToken = when (phase) {
            WebLoginNavigationPhase.OPEN_PAGE -> "open_page"
            WebLoginNavigationPhase.SLIDER_CAPTCHA -> "slider_challenge"
            WebLoginNavigationPhase.SUBMIT_LOGIN -> "submit_login"
            WebLoginNavigationPhase.POST_LOGIN_CALLBACK -> "post_login_callback"
        }
        val keysText = if (sanitized.queryKeys.isEmpty()) "none" else sanitized.queryKeys.joinToString(",")
        return "blocked platform=$safePlatform channel=$channel phase=$phaseToken " +
            "frame=${frameKind.name} method=$safeMethod src=$safeSource " +
            "scheme=${sanitized.scheme} host=${sanitized.host} path=${sanitized.pathTemplate} " +
            "keys=$keysText cat=${sanitized.category.name}"
    }

    fun recordBlockedNavigation(
        diagnostics: DiagnosticLogStore?,
        platform: String,
        viaWebVpn: Boolean,
        frameKind: WebLoginFrameKind,
        method: String?,
        phase: WebLoginNavigationPhase,
        rawUrl: String?,
        callbackSource: String,
    ): String {
        val message = formatBlockedNavigationRecord(
            platform = platform,
            viaWebVpn = viaWebVpn,
            frameKind = frameKind,
            method = method,
            phase = phase,
            rawUrl = rawUrl,
            callbackSource = callbackSource,
        )
        diagnostics?.record("CampusWebLogin", message, DiagnosticLogLevel.WARN)
        return message
    }
}
