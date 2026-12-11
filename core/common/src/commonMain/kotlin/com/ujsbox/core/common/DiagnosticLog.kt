package com.ujsbox.core.common

import io.ktor.http.Url
import kotlin.time.Clock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.flow.update

enum class DiagnosticLogLevel { INFO, WARN, ERROR }
data class DiagnosticLogEntry(val id: Long, val timestampEpochMillis: Long, val tag: String,
    val level: DiagnosticLogLevel, val message: String)

private val absoluteHttp = Regex("""https?://(?:[^/@?#\s]*@)?(?:[a-z0-9-]+(?:\.[a-z0-9-]+)*|\[[0-9a-f:]+])(?::\d{1,5})?(?:[/?#][^\s\\]*)?""", RegexOption.IGNORE_CASE)
fun sanitizeUrlForLog(rawUrl: String): String {
    if (!absoluteHttp.matches(rawUrl) || rawUrl.any(Char::isISOControl)) return "[INVALID_URL]"
    return try {
        val url = Url(rawUrl)
        if (url.port !in 1..65535) "[INVALID_URL]" else "${url.protocol.name}://${url.host}${url.encodedPath}"
    } catch (_: io.ktor.http.URLParserException) { "[INVALID_URL]" }
      catch (_: IllegalArgumentException) { "[INVALID_URL]" }
}

private val urlInText = Regex("""https?://[^\s]+""", RegexOption.IGNORE_CASE)
private val querySuffix = Regex("""[?#][^\s]*""")
private val privateNumber = Regex("""\d{9,}""")
private val sensitiveAssignment = Regex("""\b(?:pwd|route)\s*[:=]""", RegexOption.IGNORE_CASE)
private fun scrub(value: String): String {
    // Only single-line diagnostics are supported. Never keep part of a folded header or body.
    if (value.any(Char::isISOControl) || sensitiveAssignment.containsMatchIn(value)) return "[REDACTED]"
    val stripped = querySuffix.replace(urlInText.replace(value) { sanitizeUrlForLog(it.value) }, "")
    return AppLogger.redact(privateNumber.replace(stripped, "[REDACTED]"))
}

/** In-memory only. Producers supply diagnostic metadata, never response bodies or user-entered text. */
class DiagnosticLogStore(private val maxEntries: Int = 200) {
    init { require(maxEntries > 0) }
    private val history = MutableStateFlow(emptyList<DiagnosticLogEntry>())
    private val sequence = MutableStateFlow(0L)
    val entries: StateFlow<List<DiagnosticLogEntry>> = history.asStateFlow()
    fun record(tag: String, message: String, level: DiagnosticLogLevel = DiagnosticLogLevel.INFO) {
        val safeTag = scrub(tag).take(64)
        val safeMessage = scrub(message).take(2048)
        history.update { previous ->
            val id = sequence.updateAndGet { it + 1 }
            previous.takeLast(maxEntries - 1) + DiagnosticLogEntry(id, Clock.System.now().toEpochMilliseconds(), safeTag, level, safeMessage)
        }
    }
    fun clear() { history.value = emptyList() }
    fun exportText(): String = entries.value.joinToString("\n") { "${it.timestampEpochMillis} [${it.level}] ${it.tag} ${it.message}" }
}
