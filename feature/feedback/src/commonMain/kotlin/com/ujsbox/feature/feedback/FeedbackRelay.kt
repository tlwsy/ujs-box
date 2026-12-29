package com.ujsbox.feature.feedback

import com.ujsbox.core.common.AppLogger
import com.ujsbox.core.common.DiagnosticLogStore
import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import kotlin.uuid.Uuid

internal val codec = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }
internal fun uid() = Uuid.random().toString()
internal class FeedbackFailure(val error: FeedbackError) : Exception(error.name)
internal fun fail(error: FeedbackError): Nothing = throw FeedbackFailure(error)
internal inline fun <T> guarded(error: FeedbackError, action: () -> T): T = try {
    action()
} catch (cancel: CancellationException) {
    throw cancel
} catch (failure: FeedbackFailure) {
    throw failure
} catch (_: Exception) {
    fail(error)
}

private val originPattern = Regex("""(https?)://([a-z0-9.-]+)(?::([0-9]{1,5}))?/?""")
internal fun FeedbackRelayEndpointConfig.origin(value: String?): String? {
    val match = originPattern.matchEntire(value?.trim()?.lowercase() ?: return null) ?: return null
    val (scheme, host, port) = match.destructured
    if (port.isNotEmpty() && port.toInt() !in 1..65535) return null
    if (host.length > 253 || host.split('.').any { it.isBlank() || it.length > 63 || it.startsWith('-') || it.endsWith('-') }) return null
    if (scheme != "https" && (!allowDebugLocalHttp || host !in setOf("localhost", "127.0.0.1", "10.0.2.2"))) return null
    return match.value.trimEnd('/')
}

internal fun safeDevice(info: FeedbackDeviceInfo): FeedbackDeviceInfo {
    fun clean(value: String): String {
        if (value.length > 80 || AppLogger.redact(value) != value ||
            value.any { it.isISOControl() } || Regex("""\d{8,}|(?i)bearer\s""").containsMatchIn(value)) return "未知"
        return value.filter { it.isLetterOrDigit() || it in " ._()+,-" }.trim().ifEmpty { "未知" }
    }
    return FeedbackDeviceInfo(clean(info.appVersion), clean(info.osVersion), clean(info.deviceModel))
}

@Serializable internal data class UpdatePage(val items: List<RemoteTicket>, val serverTimeEpochMillis: Long, val hasMore: Boolean = false)
@Serializable internal data class Uploaded(
    val attachmentId: String, val url: String, val byteSize: Int, val contentType: String,
    val clientAttachmentId: String? = null,
) {
    fun item(base: String, local: String = requireNotNull(clientAttachmentId)): FeedbackAttachmentItem {
        require(attachmentId == Uuid.parse(attachmentId).toString() && url.startsWith("$base/v1/attachments/$attachmentId?token="))
        return FeedbackAttachmentItem(local, contentType, byteSize, FeedbackAttachmentStatus.UPLOADED, attachmentId, url)
    }
}
@Serializable internal data class RemoteComment(
    val id: String, val clientCommentId: String? = null, val authorRole: String, val authorLabel: String,
    val body: String, val createdAtEpochMillis: Long, val updatedAtEpochMillis: Long,
) {
    fun model() = FeedbackComment(id, FeedbackAuthorRole.valueOf(authorRole.uppercase()), authorLabel,
        body, createdAtEpochMillis, updatedAtEpochMillis, clientCommentId)
}
@Serializable internal data class RemoteTicket(
    val id: String, val clientSubmissionId: String, val category: String, val title: String, val description: String,
    val deviceInfo: FeedbackDeviceInfo? = null, val status: String, val issueNumber: Int, val issueUrl: String,
    val isSpam: Boolean, val createdAtEpochMillis: Long, val updatedAtEpochMillis: Long,
    val attachments: List<Uploaded>, val comments: List<RemoteComment>,
) {
    fun model(base: String): FeedbackTicket = guarded(FeedbackError.PARSE) {
        require(issueUrl.matches(Regex("""https://github\.com/[\w.-]+/[\w.-]+/issues/$issueNumber""")))
        require(id == Uuid.parse(id).toString() && clientSubmissionId == Uuid.parse(clientSubmissionId).toString())
        FeedbackTicket(clientSubmissionId, FeedbackCategory.valueOf(category.uppercase()), title, description,
            deviceInfo, createdAtEpochMillis, updatedAtEpochMillis, attachments.map { it.item(base) },
            id, issueNumber, issueUrl, FeedbackOutboxState.SYNCED, FeedbackTicketStatus.valueOf(status.uppercase()),
            comments = comments.map { it.model() }, isSpam = isSpam)
    }
}

internal data class TicketPage(val items: List<FeedbackTicket>, val serverTimeEpochMillis: Long, val hasMore: Boolean)

internal class FeedbackRelay(
    private val http: IsolatedHttpClient, private val secure: SecureStorage, private val base: String,
    private val settings: FeedbackRelaySettingsState = FeedbackRelaySettingsState(base, null, true, ""),
    private val diagnostics: DiagnosticLogStore? = null,
    private val retryDelayMillis: Long = 800,
    private val active: () -> Boolean,
) {
    init {
        require(http.namespace == NetworkNamespace.FEEDBACK)
        require(base == settings.effectiveBaseUrl)
    }

    private val identityLock = Mutex()
    private var cachedIdentity: Pair<String, String>? = null

    private suspend fun identity() = identityLock.withLock {
        cachedIdentity ?: guarded(FeedbackError.IDENTITY) {
            val key = "anonymous.v1.${settings.storageOrigin}"
            val pair = secure.read(StorageNamespace.FEEDBACK, key) ?: initializeIdentity(key)
            val token = pair.substringAfter(':')
            require(token.matches(Regex("[0-9a-f]{64}")))
            Uuid.parse(pair.substringBefore(':')).toString() to token
        }.also { cachedIdentity = it }
    }

    private suspend fun initializeIdentity(key: String): String {
        val legacy = if (settings.adoptLegacy) secure.legacyIdentity() else null
        val migration = legacy?.let { RelayAttempt(RelayStage.MIGRATE_ORIGIN, base, diagnostics) }
        // UUID.random uses the platform CSPRNG. Only take bytes before the version and variant bits.
        val value = legacy ?: run {
            val secret = List(6) { Uuid.random().toHexString().take(12) }.joinToString("").take(64)
            "${uid()}:$secret"
        }
        migration.persist(FeedbackError.IDENTITY) { secure.write(StorageNamespace.FEEDBACK, key, value) }
        return value
    }

    private suspend fun exchange(
        attempt: RelayAttempt, stage: RelayStage, path: String, configure: HttpRequestBuilder.() -> Unit,
    ): String {
        val (id, token) = identity()
        if (!active()) fail(FeedbackError.MAINTENANCE)
        val text = runCatching {
            val response = http.client.request("$base/v1/$path") {
                timeout {
                    connectTimeoutMillis = stage.connect
                    requestTimeoutMillis = stage.request
                    socketTimeoutMillis = stage.request
                }
                header("X-Submitter-Id", id)
                bearerAuth(token)
                configure()
            }
            attempt.status = response.status.value
            response.bodyAsText()
        }.getOrElse { cause ->
            if (cause !is Exception || cause is CancellationException) throw cause
            // A broken error body cannot turn a definite HTTP rejection into a retryable network failure.
            if (attempt.status?.let { it !in 200..299 } == true) attempt.reject("")
            attempt.networkFailure(cause)
        }
        if (attempt.status !in 200..299) attempt.reject(text)
        return text
    }

    private suspend fun <T> request(
        stage: RelayStage, path: String, configure: HttpRequestBuilder.() -> Unit = {}, decode: (String) -> T,
    ): T {
        var number = 1
        while (true) {
            if (!active()) fail(FeedbackError.MAINTENANCE)
            val attempt = RelayAttempt(stage, base, diagnostics, number)
            try {
                val text = exchange(attempt, stage, path, configure)
                val result = guarded(FeedbackError.PARSE) { decode(text) }
                attempt.record("ok")
                return result
            } catch (cancel: CancellationException) {
                attempt.record("cancelled")
                throw cancel
            } catch (failure: FeedbackFailure) {
                attempt.record(attempt.outcome(failure.error))
                if (!attempt.retry(failure.error) || !active()) throw failure
                delay(retryDelayMillis)
                number++
            }
        }
    }

    private fun jsonBody(body: JsonObject, verb: HttpMethod = HttpMethod.Post): HttpRequestBuilder.() -> Unit {
        val payload = body.toString()
        return {
            method = verb
            contentType(ContentType.Application.Json)
            setBody(payload)
        }
    }

    suspend fun upload(image: FeedbackAttachmentItem, bytes: ByteArray): FeedbackAttachmentItem =
        request(RelayStage.UPLOAD_ATTACHMENT, "attachments", {
            method = HttpMethod.Post
            header("X-Client-Attachment-Id", image.attachmentId)
            contentType(ContentType.parse(image.contentType))
            setBody(bytes)
        }) { text ->
            val uploaded = codec.decodeFromString<Uploaded>(text)
            require(uploaded.contentType == image.contentType && uploaded.byteSize == bytes.size)
            uploaded.item(base, image.attachmentId)
        }

    suspend fun submit(ticket: FeedbackTicket): FeedbackTicket {
        val body = buildJsonObject {
            put("clientSubmissionId", ticket.localId)
            put("category", ticket.category.name.lowercase())
            put("title", ticket.title)
            put("description", ticket.description)
            ticket.deviceInfo?.let { put("deviceInfo", codec.encodeToJsonElement(it)) }
            putJsonArray("attachmentIds") { ticket.attachments.forEach { add(requireNotNull(it.remoteAttachmentId)) } }
        }
        return request(RelayStage.SUBMIT_FEEDBACK, "feedback", jsonBody(body)) { text ->
            codec.decodeFromString<RemoteTicket>(text).model(base).also { require(it.localId == ticket.localId) }
        }
    }

    suspend fun comment(id: String, comment: FeedbackPendingComment): FeedbackComment {
        val body = buildJsonObject { put("clientCommentId", comment.clientCommentId); put("body", comment.body) }
        return request(RelayStage.POST_COMMENT, "feedback/$id/comments", jsonBody(body)) { text ->
            val response = codec.decodeFromString<RemoteComment>(text)
            require(response.clientCommentId == comment.clientCommentId && response.authorRole == "submitter")
            response.model()
        }
    }

    suspend fun updates(since: Long) = request(RelayStage.PULL_UPDATES, "feedback?since=$since") { text ->
        val page = codec.decodeFromString<UpdatePage>(text)
        require(page.serverTimeEpochMillis >= since && (!page.hasMore || page.serverTimeEpochMillis > since))
        TicketPage(page.items.map { it.model(base) }, page.serverTimeEpochMillis, page.hasMore)
    }

    suspend fun register(platform: String, token: String): Boolean {
        val json = buildJsonObject { put("platform", platform); put("token", token) }
        return request(RelayStage.REGISTER_PUSH, "devices/push-token", jsonBody(json, HttpMethod.Put)) { text ->
            require(codec.decodeFromString<JsonObject>(text)["ok"] == JsonPrimitive(true))
            true
        }
    }
}
