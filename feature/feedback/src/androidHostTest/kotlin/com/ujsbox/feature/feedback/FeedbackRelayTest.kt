package com.ujsbox.feature.feedback

import com.ujsbox.core.common.DiagnosticLogStore
import com.ujsbox.core.network.IsolatedHttpClient
import com.ujsbox.core.network.NetworkNamespace
import com.ujsbox.core.storage.InMemorySecureStorage
import com.ujsbox.core.storage.StorageNamespace
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpTimeoutCapability
import io.ktor.client.plugins.cookies.ConstantCookiesStorage
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import kotlin.test.*

class FeedbackRelayTest {
    private val log = DiagnosticLogStore()
    private val secure = InMemorySecureStorage()
    private val base = "https://feedback.example:8443"
    private val ns = StorageNamespace.FEEDBACK
    private var active = true
    private val clients = mutableListOf<IsolatedHttpClient>()
    private val legacyKey = "anonymous.v1.$LEGACY_RELAY"
    private val targetKey = "anonymous.v1.$PRODUCTION_RELAY"

    private fun relay(
        origin: String = base, override: String? = null, handler: MockRequestHandler,
    ): FeedbackRelay {
        val client = HttpClient(MockEngine(handler)) { install(HttpTimeout) }
        val http = IsolatedHttpClient(NetworkNamespace.FEEDBACK, client, ConstantCookiesStorage())
        clients += http
        return FeedbackRelay(http, secure, origin, FeedbackRelaySettingsState(origin, override, true, ""), log, 0) { active }
    }

    @AfterTest fun close() = clients.forEach { it.close() }

    @Test fun onlyProductionMayAdoptValidIdentityAndExistingIdentityWins() = runBlocking {
        val identity = "${uid()}:${"a".repeat(64)}"
        secure.write(ns, legacyKey, identity)
        for (host in listOf("https://localhost", "http://10.0.2.2", "https://127.0.0.1", base, "$PRODUCTION_RELAY.evil")) {
            relay(host) { respond("""{"ok":true}""") }.register("ios", "fixture")
            assertNotEquals(identity, secure.read(ns, "anonymous.v1.$host"))
        }
        relay(PRODUCTION_RELAY, PRODUCTION_RELAY) {
            assertFalse(it.headers["X-Submitter-Id"] == identity.substringBefore(':'))
            respond("""{"ok":true}""")
        }.register("ios", "fixture")
        assertNull(secure.read(ns, targetKey))
        relay(PRODUCTION_RELAY) {
            assertTrue(it.headers["X-Submitter-Id"] == identity.substringBefore(':'))
            respond("""{"ok":true}""")
        }.register("ios", "fixture")
        assertTrue(secure.read(ns, legacyKey) == identity && secure.read(ns, targetKey) == identity)
        secure.write(ns, legacyKey, "${uid()}:${"b".repeat(64)}")
        relay(PRODUCTION_RELAY) { respond("""{"ok":true}""") }.register("ios", "fixture")
        assertTrue(secure.read(ns, targetKey) == identity)
        secure.delete(ns, targetKey)
        secure.write(ns, legacyKey, "invalid")
        relay(PRODUCTION_RELAY) { respond("""{"ok":true}""") }.register("ios", "fixture")
        assertTrue(secure.read(ns, targetKey)?.length == 101)
        assertEquals(1, log.entries.value.count { "stage=migrate_origin" in it.message })
        assertFalse(log.exportText().contains(identity.substringBefore(':')))
    }

    @Test fun transientWritesRepeatOnceWithSamePayloadAndTimeouts() = runBlocking {
        val bodies = mutableMapOf<String, String>()
        val image = FeedbackAttachmentItem(uid(), "image/jpeg", 4)
        val remote = uid()
        val uploaded = Uploaded(remote, "$base/v1/attachments/$remote?token=secret", 4, "image/jpeg", image.attachmentId)
        val ticket = FeedbackTicket(uid(), FeedbackCategory.BUG, "hidden", "hidden", null, 1, 1)
        val pending = FeedbackPendingComment(uid(), "hidden", 1)
        val saved = RemoteTicket(uid(), ticket.localId, "bug", "hidden", "hidden", null, "open", 1,
            "https://github.com/test/test/issues/1", false, 1, 1, listOf(uploaded), emptyList())
        val api = relay { request ->
            val path = request.url.encodedPath
            val timeout = requireNotNull(request.getCapabilityOrNull(HttpTimeoutCapability))
            val expected = when {
                request.method != HttpMethod.Post -> 20_000L
                path.endsWith("attachments") -> 45_000L
                else -> 35_000L
            }
            assertEquals(if (expected == 20_000L) 10_000L else 12_000L, timeout.connectTimeoutMillis)
            assertEquals(expected, timeout.requestTimeoutMillis)
            assertEquals(expected, timeout.socketTimeoutMillis)
            if (path.endsWith("attachments")) assertEquals(image.attachmentId, request.headers["X-Client-Attachment-Id"])
            val key = request.method.value + path
            val body = request.body.toByteArray().decodeToString()
            if (key !in bodies) {
                bodies[key] = body
                return@relay respond("""{"error":"github_upstream_error"}""", HttpStatusCode.BadGateway)
            }
            assertEquals(bodies[key], body)
            when {
                path.endsWith("attachments") -> respond(codec.encodeToString(uploaded))
                path.endsWith("comments") -> respond(codec.encodeToString(RemoteComment(uid(), pending.clientCommentId,
                    "submitter", "我", "hidden", 1, 1)))
                request.method == HttpMethod.Post -> respond(codec.encodeToString(saved))
                request.method == HttpMethod.Put -> respond("""{"ok":true}""")
                else -> respond(codec.encodeToString(UpdatePage(listOf(saved), 1)))
            }
        }
        val ready = api.upload(image, byteArrayOf(1, 2, 3, 4))
        val submitted = api.submit(ticket.copy(attachments = listOf(ready)))
        api.comment(requireNotNull(submitted.remoteFeedbackId), pending)
        api.updates(0)
        assertTrue(api.register("android", "hidden"))
        assertEquals(10, log.entries.value.size)
        assertEquals(5, log.entries.value.count { "outcome=ok status=200 code=none attempt=2" in it.message })
        assertTrue(log.entries.value.all { it.tag == "feedback" && it.message.endsWith("host=feedback.example") })
        for (value in listOf("hidden", "secret", remote, pending.clientCommentId, ticket.localId, "8443", "https://")) {
            assertFalse(value in log.exportText())
        }
    }

    @Test fun retriesTransientGatewaysOnlyOnceEvenWhenTheSecondAttemptFails() = runBlocking {
        for ((status, code) in listOf(502 to "github_token_error", 503 to "service_unavailable", 504 to "github_unavailable")) {
            log.clear()
            var calls = 0
            val api = relay {
                calls++
                respond("""{"error":"$code"}""", HttpStatusCode.fromValue(status))
            }
            assertEquals(FeedbackError.SERVER, assertFailsWith<FeedbackFailure> { api.updates(0) }.error)
            assertEquals(2, calls)
            assertEquals(2, log.entries.value.size)
            assertContains(log.entries.value.last().message, "attempt=2")
        }
    }

    @Test fun rejectsOnceAndDoesNotLogArbitraryCodesOrBadUrls() = runBlocking {
        suspend fun failure(status: Int, code: String) {
            val api = relay { respond("""{"error":"$code"}""", HttpStatusCode.fromValue(status)) }
            val count = log.entries.value.size
            assertFailsWith<FeedbackFailure> { api.updates(0) }
            assertEquals(count + 1, log.entries.value.size)
        }
        for (status in listOf(400, 401, 403, 404, 409, 413, 415, 429, 500)) failure(status, "hidden")
        assertTrue(log.entries.value.all { "code=none" in it.message })
        for (code in listOf("github_jwt_invalid", "github_issue_410", "github_comment_422", "configuration", "github_token_401")) {
            failure(502, code)
        }
        assertContains(log.entries.value.last().message, "code=github_install_401")
        val imageId = uid()
        val api = relay { respond(codec.encodeToString(Uploaded(imageId, "$LEGACY_RELAY/v1/attachments/$imageId?token=secret", 1, "image/jpeg"))) }
        val error = assertFailsWith<FeedbackFailure> {
            api.upload(FeedbackAttachmentItem(uid(), "image/jpeg", 1), byteArrayOf(1))
        }
        assertEquals(FeedbackError.PARSE, error.error)
        assertContains(log.entries.value.last().message, "outcome=parse")
        val foreign = Uploaded(imageId, "$LEGACY_RELAY/v1/attachments/$imageId?token=secret", 1, "image/jpeg", uid())
        val item = RemoteTicket(uid(), uid(), "bug", "hidden", "hidden", null, "open", 1,
            "https://github.com/test/test/issues/1", false, 1, 1, listOf(foreign), emptyList())
        val pull = relay { respond(codec.encodeToString(UpdatePage(listOf(item), 1))) }
        assertEquals(FeedbackError.PARSE, assertFailsWith<FeedbackFailure> { pull.updates(0) }.error)
        assertContains(log.entries.value.last().message, "stage=pull_updates outcome=parse")
        assertFalse("secret" in log.exportText())
    }

    @Test fun distinguishesTransportFailuresWithoutExposingMessagesOrRetryingCancellation() = runBlocking {
        for ((cause, outcome) in listOf(
            SocketTimeoutException("hidden") to "timeout",
            Exception("NSURLErrorDomain Code=-1001 hidden") to "timeout",
            Exception("NSURLErrorTimedOut hidden") to "timeout",
            UnknownHostException("hidden") to "dns_or_connect",
            SSLHandshakeException("hidden") to "tls",
            Exception("hidden") to "network",
        )) {
            val api = relay { throw IllegalStateException("hidden", cause) }
            log.clear()
            val error = assertFailsWith<FeedbackFailure> { api.updates(0) }
            assertEquals(if (outcome == "timeout") FeedbackError.TIMEOUT else FeedbackError.NETWORK, error.error)
            assertEquals(2, log.entries.value.size)
            assertTrue(log.entries.value.all { "outcome=$outcome status=none" in it.message && "hidden" !in it.message })
        }
        var calls = 0
        val cancelled = relay { calls++; throw CancellationException("hidden") }
        assertFailsWith<CancellationException> { cancelled.updates(0) }
        assertEquals(1, calls)
        val unavailable = relay { calls++; active = false; respondError(HttpStatusCode.GatewayTimeout) }
        assertFailsWith<FeedbackFailure> { unavailable.updates(0) }
        assertEquals(2, calls)
        assertEquals(FeedbackError.MAINTENANCE, assertFailsWith<FeedbackFailure> { unavailable.updates(0) }.error)
        assertEquals(2, calls)
    }
}
