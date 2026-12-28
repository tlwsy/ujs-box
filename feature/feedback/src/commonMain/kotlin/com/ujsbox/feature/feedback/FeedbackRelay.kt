package com.ujsbox.feature.feedback

import com.ujsbox.core.common.AppLogger
import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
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

internal class FeedbackRelay(
    private val http: IsolatedHttpClient, private val secure: SecureStorage, private val base: String,
    private val active: () -> Boolean,
) {
    init { require(http.namespace == NetworkNamespace.FEEDBACK) }

    // UUID.random uses the platform CSPRNG. Only take bytes before the version and variant bits.
    private val identityLock = Mutex()
    private var cachedIdentity: Pair<String, String>? = null
    private suspend fun identity() = identityLock.withLock {
        cachedIdentity ?: guarded(FeedbackError.IDENTITY) {
            val key = "anonymous.v1.$base"
            val ns = StorageNamespace.FEEDBACK
            val pair = secure.read(ns, key) ?: run {
                val secret = List(6) { Uuid.random().toHexString().take(12) }.joinToString("").take(64)
                "${uid()}:$secret".also { secure.write(ns, key, it) }
            }
            val token = pair.substringAfter(':')
            require(token.matches(Regex("[0-9a-f]{64}")))
            Uuid.parse(pair.substringBefore(':')).toString() to token
        }.also { cachedIdentity = it }
    }

    private suspend inline fun <reified T> request(
        path: String, payload: String? = null, image: FeedbackAttachmentItem? = null, bytes: ByteArray? = null,
        verb: HttpMethod = if (payload == null && bytes == null) HttpMethod.Get else HttpMethod.Post,
    ): T {
        if (!active()) fail(FeedbackError.MAINTENANCE)
        val (id, token) = identity()
        val text = guarded(FeedbackError.NETWORK) {
            val response = try {
                http.client.request("$base/v1/$path") {
                    method = verb
                    header("X-Submitter-Id", id)
                    bearerAuth(token)
                    if (image != null) {
                        header("X-Client-Attachment-Id", image.attachmentId)
                        contentType(ContentType.parse(image.contentType))
                        setBody(requireNotNull(bytes))
                    } else if (payload != null) {
                        contentType(ContentType.Application.Json)
                        setBody(payload)
                    }
                }
            } catch (_: HttpRequestTimeoutException) {
                fail(FeedbackError.TIMEOUT)
            } catch (_: io.ktor.client.network.sockets.SocketTimeoutException) {
                fail(FeedbackError.TIMEOUT)
            } catch (_: io.ktor.client.network.sockets.ConnectTimeoutException) {
                fail(FeedbackError.TIMEOUT)
            }
            when (response.status.value) {
                in 200..299 -> response.bodyAsText()
                401 -> fail(FeedbackError.UNAUTHORIZED)
                413 -> fail(FeedbackError.INVALID_ATTACHMENT)
                429 -> fail(FeedbackError.RATE_LIMITED)
                in 500..599, 409 -> fail(FeedbackError.SERVER)
                else -> fail(FeedbackError.REJECTED)
            }
        }
        return guarded(FeedbackError.PARSE) { codec.decodeFromString<T>(text) }
    }

    suspend fun upload(image: FeedbackAttachmentItem, bytes: ByteArray): FeedbackAttachmentItem {
        val uploaded = request<Uploaded>("attachments", image = image, bytes = bytes)
        return guarded(FeedbackError.PARSE) {
            require(uploaded.contentType == image.contentType && uploaded.byteSize == bytes.size)
            uploaded.item(base, image.attachmentId)
        }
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
        val result = request<RemoteTicket>("feedback", body.toString()).model(base)
        if (result.localId != ticket.localId) fail(FeedbackError.PARSE)
        return result
    }

    suspend fun comment(id: String, comment: FeedbackPendingComment): FeedbackComment {
        val body = buildJsonObject { put("clientCommentId", comment.clientCommentId); put("body", comment.body) }
        val response = request<RemoteComment>("feedback/$id/comments", body.toString())
        return guarded(FeedbackError.PARSE) {
            require(response.clientCommentId == comment.clientCommentId && response.authorRole == "submitter")
            response.model()
        }
    }

    suspend fun updates(since: Long) = request<UpdatePage>("feedback?since=$since")
    suspend fun register(platform: String, token: String): Boolean {
        val json = buildJsonObject { put("platform", platform); put("token", token) }
        return request<JsonObject>("devices/push-token", json.toString(), verb = HttpMethod.Put)["ok"] == JsonPrimitive(true)
    }
}
