package com.ujsbox.feature.feedback

import com.ujsbox.core.common.DiagnosticLogStore
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.time.TimeSource

internal enum class RelayStage(val connect: Long, val request: Long) {
    UPLOAD_ATTACHMENT(12_000, 45_000),
    SUBMIT_FEEDBACK(12_000, 35_000),
    POST_COMMENT(12_000, 35_000),
    PULL_UPDATES(10_000, 20_000),
    REGISTER_PUSH(10_000, 20_000),
    MIGRATE_ORIGIN(0, 0),
}

private val githubRejection = Regex("github_(token|issue|comment)_4[0-9]{2}")
private val transientCodes = setOf(null, "github_upstream_error", "github_unavailable", "github_token_error",
    "service_unavailable", "storage_unavailable")
private val knownCodes = setOf(
    "github_jwt_invalid", "github_configuration", "github_rejected", "github_token_error",
    "github_upstream_error", "github_unavailable", "service_unavailable", "storage_unavailable",
    "configuration", "invalid_request", "invalid_json", "invalid_image", "invalid_attachment", "too_large",
    "unauthorized", "forbidden", "not_found", "rate_limited", "in_progress", "delivery_uncertain", "suppressed",
)
private val safeCode = Regex("[a-z0-9_]{1,48}")
private val safeHost = Regex("[a-z0-9.-]{1,253}")

private fun errorCode(body: String): String? = try {
    val json = codec.parseToJsonElement(body) as? JsonObject
    val value = json?.get("error") as? JsonPrimitive
    value?.takeIf { it.isString }?.content?.takeIf {
        safeCode.matches(it) && (it in knownCodes || githubRejection.matches(it))
    }
} catch (_: IllegalArgumentException) {
    null // Proxies may return an HTML error page.
}

internal class RelayAttempt(
    private val stage: RelayStage, private val base: String, private val diagnostics: DiagnosticLogStore?,
    private val number: Int = 1,
) {
    private val started = TimeSource.Monotonic.markNow()
    var status: Int? = null
    private var code: String? = null
    private var transport: String? = null

    fun record(outcome: String) {
        // The global scrubber drops entire lines containing the word "token".
        val display = code?.replace("github_token_", "github_install_") ?: "none"
        val host = base.substringAfter("://").substringBefore(':').takeIf(safeHost::matches) ?: "none"
        diagnostics?.record("feedback", "stage=${stage.name.lowercase()} outcome=$outcome status=${status ?: "none"} " +
            "code=$display attempt=$number ms=${started.elapsedNow().inWholeMilliseconds} host=$host")
    }

    fun reject(body: String): Nothing {
        code = errorCode(body)
        fail(when (status) {
            401 -> FeedbackError.UNAUTHORIZED
            413 -> FeedbackError.INVALID_ATTACHMENT
            429 -> FeedbackError.RATE_LIMITED
            in 500..599, 409 -> FeedbackError.SERVER
            else -> FeedbackError.REJECTED
        })
    }

    fun networkFailure(cause: Exception): Nothing {
        transport = classifyTransport(cause)
        fail(if (transport == "timeout") FeedbackError.TIMEOUT else FeedbackError.NETWORK)
    }

    fun outcome(error: FeedbackError): String = when {
        transport != null -> requireNotNull(transport)
        error == FeedbackError.PARSE -> "parse"
        status == 409 -> "conflict_409"
        status == 429 -> "rate_limited"
        status == 401 -> "unauthorized"
        status in 400..499 -> "http_4xx"
        code?.startsWith("github_") == true -> "github_upstream"
        status in 500..599 -> "http_5xx"
        else -> error.name.lowercase()
    }

    fun retry(error: FeedbackError): Boolean {
        val transient = when (error) {
            FeedbackError.NETWORK, FeedbackError.TIMEOUT -> true
            FeedbackError.SERVER -> status in setOf(502, 503, 504) && code in transientCodes
            else -> false
        }
        return number == 1 && transient
    }
}

internal inline fun RelayAttempt?.persist(error: FeedbackError, action: () -> Unit) {
    try {
        guarded(error, action)
        this?.record("ok")
    } catch (failure: FeedbackFailure) {
        this?.record(failure.error.name.lowercase())
        throw failure
    } catch (cancel: CancellationException) {
        this?.record("cancelled")
        throw cancel
    }
}

private val timeoutHint = Regex("""timed?\s*out|NSURLErrorTimedOut|-1001\b""", RegexOption.IGNORE_CASE)
private val dnsHint = Regex("""UnknownHost|ConnectException|NoRouteToHost|UnresolvedAddress|\b10(?:03|04|06)\b""", RegexOption.IGNORE_CASE)
private val tlsHint = Regex("""SSL|TLS|Certificate|\b120[0-6]\b""", RegexOption.IGNORE_CASE)

private fun Throwable.timedOut() = this is HttpRequestTimeoutException || this is SocketTimeoutException ||
    this is ConnectTimeoutException || timeoutHint.containsMatchIn("${this::class.simpleName} $message")

private fun classifyTransport(cause: Exception): String {
    val chain = generateSequence<Throwable>(cause) { it.cause }.take(12).toList()
    chain.filterIsInstance<CancellationException>().firstOrNull()?.let { throw it }
    // Inspect hints locally. Exception text (which may contain signed URLs) never reaches diagnostics.
    val hints = chain.map { "${it::class.simpleName} ${it.message}" }
    return when {
        chain.any { it.timedOut() } -> "timeout"
        hints.any(tlsHint::containsMatchIn) -> "tls"
        hints.any(dnsHint::containsMatchIn) -> "dns_or_connect"
        else -> "network"
    }
}
