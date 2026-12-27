package com.ujsbox.core.common

import io.ktor.http.encodeURLParameter
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Instant

private const val REDACTED = "[REDACTED]"

// Do not split a surrogate pair at a storage or URL budget boundary.
private fun String.prefix(limit: Int): String {
    val end = limit.coerceIn(0, length)
    return substring(0, if (end in 1 until length && this[end - 1].isHighSurrogate()) end - 1 else end)
}

object CrashReportSanitizer {
    private val url = Regex("""https?://[^\s]+""", RegexOption.IGNORE_CASE)
    private val sensitive = Regex(
        """pwd|biz_content|out_trade_no|alipay_sdk|prepayParam|(?:sign(?:_type)?|NQT|imei|phone|route)["']?\s*[:=]""",
        RegexOption.IGNORE_CASE,
    )
    private val addressOrDigits = Regex("""0[xX][a-fA-F0-9]+|\d{9,}""")

    fun sanitizeLine(line: String): String {
        val clean = line.filterNot(Char::isISOControl)
        val stripped = url.replace(clean) { sanitizeUrlForLog(it.value) }
        if (sensitive.containsMatchIn(stripped) || AppLogger.redact(stripped) == REDACTED) return REDACTED
        return addressOrDigits.replace(stripped) {
            if (it.value.startsWith("0x", ignoreCase = true)) it.value else REDACTED
        }
    }

    fun sanitizeMultiline(text: String, maxChars: Int = 8192): String = buildString {
        if (maxChars <= 0) return@buildString
        for (line in text.splitToSequence('\n').withIndex()) {
            if (line.index > 0) append('\n')
            // Classify the whole line before truncating so a cut cannot hide a secret marker.
            val safe = sanitizeLine(line.value)
            val remaining = maxChars - length
            append(safe.prefix(remaining))
            if (safe.length >= remaining) break
        }
    }

    // Rolling files are chronological. Keep the events closest to the crash. Start at a
    // complete line so truncation cannot remove a credential name and retain its value.
    internal fun recentBreadcrumbs(text: String): String {
        val start = (text.length - 8192).coerceAtLeast(0)
        val lineStart = text.lastIndexOf('\n', start - 1) + 1
        val clean = sanitizeMultiline(text.substring(lineStart), Int.MAX_VALUE)
        return clean.takeLast(8192).dropWhile(Char::isLowSurrogate)
    }
}

@Serializable
data class CrashReport(
    val id: String,
    val timestampEpochMillis: Long,
    val platform: String,
    val appVersion: String,
    val osVersion: String,
    val source: String,
    val title: String,
    val summary: String,
    val stackTrace: String,
    val breadcrumbs: String,
    val acknowledged: Boolean = false,
) {
    companion object {
        fun sanitized(
            id: String, timestampEpochMillis: Long, platform: String, appVersion: String, osVersion: String,
            source: String, title: String, summary: String, stackTrace: String, breadcrumbs: String,
            acknowledged: Boolean = false,
        ): CrashReport = with(CrashReportSanitizer) {
            CrashReport(
                sanitizeLine(id), timestampEpochMillis, sanitizeLine(platform), sanitizeLine(appVersion),
                sanitizeLine(osVersion), sanitizeLine(source), sanitizeLine(title), sanitizeMultiline(summary),
                sanitizeMultiline(stackTrace), recentBreadcrumbs(breadcrumbs), acknowledged,
            )
        }
    }

    // Public constructors, copy(), and files from previous versions may contain unsanitized input.
    internal fun scrubbed() = sanitized(
        id, timestampEpochMillis, platform, appVersion, osVersion, source, title, summary, stackTrace,
        breadcrumbs, acknowledged,
    )
}

object CrashReportFormatter {
    const val DEFAULT_GITHUB_REPO = "tlwsy/ujs-box"
    private const val URL_LIMIT = 3800
    private const val PRIVACY = "提交前请检查并移除个人信息、账号凭据和支付数据。"
    private val repository = Regex("""[A-Za-z0-9-]{1,39}/[A-Za-z0-9_-][A-Za-z0-9_.-]{0,99}""")
    private val json = Json { ignoreUnknownKeys = true }

    fun formatMarkdown(report: CrashReport): String = with(report.scrubbed()) {
        buildString {
            appendLine("## 崩溃报告 / Crash report")
            appendLine()
            appendLine("> $PRIVACY")
            appendLine()
            appendLine("- 时间  " + Instant.fromEpochMilliseconds(timestampEpochMillis))
            appendLine("- 系统  $platform $osVersion")
            appendLine("- 应用版本  $appVersion")
            appendLine("- 来源  $source")
            appendLine()
            appendLine("### 摘要")
            appendLine()
            appendLine((title + "\n" + summary).prependIndent())
            appendLine()
            appendLine("### 调用栈 / Stack trace")
            appendLine()
            appendLine(stackTrace.ifBlank { "—" }.prependIndent())
            appendLine()
            appendLine("### 最近日志 / Breadcrumbs")
            appendLine()
            append(breadcrumbs.ifBlank { "—" }.prependIndent())
        }
    }

    fun buildGitHubIssueUrl(report: CrashReport, repo: String = DEFAULT_GITHUB_REPO): String =
        with(report.scrubbed()) {
            val target = repo.takeIf(repository::matches) ?: DEFAULT_GITHUB_REPO
            val heading = "[Crash][$platform] $title".encodedPart(600)
            val base = "https://github.com/$target/issues/new?title=$heading&body="
            val metadata = "$platform $osVersion · $appVersion · $source".encodedPart(350)
            val intro = base + ("> $PRIVACY\n\n").encodeURLParameter() + metadata +
                ("\n" + Instant.fromEpochMilliseconds(timestampEpochMillis) + "\n\n").encodeURLParameter() +
                summary.prependIndent().encodedPart(450)
            val stackHeading = "\n\n### Stack trace\n\n".encodeURLParameter()
            val logHeading = "\n\n### Breadcrumbs\n\n".encodeURLParameter()
            val budget = URL_LIMIT - intro.length - stackHeading.length - logHeading.length
            val stack = stackTrace.prependIndent().encodedPart(if (breadcrumbs.isBlank()) budget else budget * 2 / 3)
            val logs = breadcrumbs.prependIndent().encodedPart(budget - stack.length, fromEnd = true)
            intro + stackHeading + stack + logHeading + logs
        }

    // Budget the encoded bytes, keeping every UTF-8 character and percent escape intact.
    private fun String.encodedPart(limit: Int, fromEnd: Boolean = false): String {
        fun encode(size: Int) = (if (fromEnd) takeLast(size).dropWhile(Char::isLowSurrogate) else prefix(size))
            .encodeURLParameter()
        var low = 0
        var high = minOf(length, limit)
        while (low < high) {
            val mid = (low + high + 1) / 2
            if (encode(mid).length <= limit) low = mid else high = mid - 1
        }
        return encode(low)
    }

    fun encodeJson(reports: List<CrashReport>): String = json.encodeToString(reports.map { it.scrubbed() })

    fun decodeJson(raw: String): List<CrashReport> = try {
        json.decodeFromString<List<CrashReport>>(raw).map { it.scrubbed() }
    } catch (_: IllegalArgumentException) {
        emptyList()
    }
}
