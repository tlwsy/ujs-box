package com.ujsbox.feature.feedback

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.core.common.*
import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import com.ujsbox.core.storage.db.UjsBoxCache
import io.ktor.client.*
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.cookies.ConstantCookiesStorage
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import kotlin.test.*

class FeedbackTest {
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjsBoxCache.Schema.create(it) }
    private val cache = NamespacedCacheStore(driver)
    private val secure = InMemorySecureStorage()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val config = RemoteConfigStore()
    private val base = "https://feedback.example"
    private val jpeg = byteArrayOf(-1, -40, -1, 1)
    private val remoteId = uid()
    private var bad = true
    private var submissions = 0
    private val uploaded = mutableListOf<String>()
    private val headers = mutableSetOf<String>()
    private var replies = emptyList<RemoteComment>()
    private var spam = false
    private var cursor = 0L
    private var item: RemoteTicket? = null
    private var failedComment = true
    private val sent = mutableListOf<String>()

    private val http = IsolatedHttpClient(NetworkNamespace.FEEDBACK, HttpClient(MockEngine { request ->
        assertNull(request.headers[HttpHeaders.Cookie])
        assertEquals("feedback.example", request.url.host)
        val auth = requireNotNull(request.headers[HttpHeaders.Authorization])
        assertTrue(auth.matches(Regex("Bearer [0-9a-f]{64}")))
        headers += auth
        suspend fun body() = codec.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
        when {
            request.url.encodedPath.endsWith("/attachments") -> {
                val id = requireNotNull(request.headers["X-Client-Attachment-Id"])
                uploaded += id
                if (bad) return@MockEngine respondError(HttpStatusCode.ServiceUnavailable)
                val remote = uid()
                respond(codec.encodeToString(Uploaded(remote, "$base/v1/attachments/$remote?token=public", jpeg.size, "image/jpeg", id)))
            }
            request.url.encodedPath.endsWith("/comments") -> {
                val id = body().getValue("clientCommentId").jsonPrimitive.content
                sent += id
                if (failedComment) return@MockEngine respondError(HttpStatusCode.ServiceUnavailable)
                val comment = RemoteComment(uid(), id, "submitter", "我", "追评", 2, 2)
                replies = listOf(comment)
                respond(codec.encodeToString(comment))
            }
            request.method == HttpMethod.Post -> {
                submissions++
                val json = body()
                assertNull(json["deviceInfo"])
                val images = json.getValue("attachmentIds").jsonArray.map {
                    val remote = it.jsonPrimitive.content
                    Uploaded(remote, "$base/v1/attachments/$remote?token=public", jpeg.size, "image/jpeg", uploaded.first())
                }
                val ticket = RemoteTicket(remoteId, json.getValue("clientSubmissionId").jsonPrimitive.content,
                    "bug", "标题", "描述", null, "open", 1, "https://github.com/test/test/issues/1",
                    false, 1, 1, images, emptyList())
                item = ticket
                respond(codec.encodeToString(ticket))
            }
            request.method == HttpMethod.Put -> respond("""{"ok":true}""")
            else -> {
                assertEquals(cursor.toString(), request.url.parameters["since"])
                val status = if (spam) "closed" else if (replies.any { it.authorRole == "maintainer" }) "replied" else "open"
                val changed = item?.copy(comments = replies, status = status, isSpam = spam)
                respond(codec.encodeToString(UpdatePage(listOfNotNull(changed), ++cursor)))
            }
        }
    }) { followRedirects = false }, ConstantCookiesStorage())

    private fun monitor(endpoint: String? = base) = FeedbackReplyMonitor(FeedbackModuleEntry(config), cache,
        secure, http, FeedbackRelayEndpointConfig(endpoint), scope)

    @AfterTest fun close() {
        runBlocking { scope.coroutineContext.job.cancelAndJoin() }
        http.close()
        cache.close()
    }

    @Test fun restrictedOrigins() {
        val sanitized = safeDevice(FeedbackDeviceInfo("1.2.3", "Authorization: fixture", "Model\nCookie"))
        assertEquals(FeedbackDeviceInfo("1.2.3", "未知", "未知"), sanitized)
        val release = FeedbackRelayEndpointConfig(null)
        val debug = release.copy(allowDebugLocalHttp = true)
        for (bad in listOf("http://example.com", "http://localhost.example", "https://host/path", "https://user@host",
            "https://host?secret", "https://host#fragment", "http://127.0.0.1:65536", "https://host\\@other")) {
            assertNull(debug.origin(bad))
        }
        for (local in listOf("http://localhost", "http://127.0.0.1:8080", "http://10.0.2.2")) {
            assertNull(release.origin(local))
            assertEquals(local, debug.origin(local))
        }
        assertEquals(base, release.origin("$base/"))
    }

    @Test fun draftAndOfflineQueueSurviveRestart() = runBlocking {
        val first = monitor(null).store
        first.load()
        first.edit { it.copy(title = "标题", description = "描述", includeDeviceInfo = false) }
        first.add(jpeg, "image/jpeg")
        val restored = monitor(null).store
        restored.load()
        assertEquals(first.draft.value, restored.draft.value)
        val id = restored.enqueue(FeedbackDeviceInfo("1", "2", "3"))
        val next = monitor(null)
        next.store.load()
        assertEquals(FeedbackDraft(), next.store.draft.value)
        val ticket = next.store.records.value.ticket(id)!!
        assertNull(ticket.deviceInfo)
        assertEquals(FeedbackOutboxState.PENDING, ticket.outboxState)
        assertNotNull(ticket.lastErrorMessage)
        assertEquals(FeedbackError.UNCONFIGURED, next.checkAndSync(FeedbackSyncSource.MANUAL).error)
        assertTrue(headers.isEmpty())
        val image = ticket.attachments.single().attachmentId
        assertContentEquals(jpeg, next.store.bytes(image))
        next.setEndpoint(base)
        assertEquals(base, monitor(null).store.also { it.load() }.settings.value.debugOverrideUrl)
        next.checkAndSync(FeedbackSyncSource.NETWORK_RESTORED)
        assertEquals(FeedbackOutboxState.ATTACHMENT_FAILED, next.store.records.value.ticket(id)!!.outboxState)
        bad = false
        next.schedule(FeedbackUiEvent.RetryAttachmentUpload(id, image))
        withTimeout(5000) { next.store.records.first { it.ticket(id)?.remoteFeedbackId == remoteId } }
        withTimeout(5000) { next.refreshing.first { !it } }
        assertNull(next.store.bytes(image))
        assertEquals(List(3) { image }, uploaded)
        assertEquals(1, submissions)
        val saved = cache.read(StorageNamespace.FEEDBACK, "feedback.v1.0")!!
        assertFalse(kotlin.io.encoding.Base64.decode(saved).decodeToString().contains(headers.single().removePrefix("Bearer ")))
        assertTrue(next.registerPushToken("android", uid()))
        next.setEndpoint("https://other.example")
        assertTrue(next.store.records.value.tickets.isEmpty())
    }

    @Test fun serializedSyncReusesCommentIdAndSuppressesSpam() = runBlocking {
        val m = monitor()
        m.store.load()
        m.store.edit { it.copy(title = "标题", description = "描述") }
        val id = m.store.enqueue(null)
        val comment = FeedbackPendingComment(uid(), "追评", 1)
        m.store.change(id) { it.copy(pendingComments = listOf(comment)) }
        m.checkAndSync(FeedbackSyncSource.MANUAL, true)
        fun ticket() = m.store.records.value.ticket(id)!!
        assertEquals(FeedbackCommentStatus.FAILED, ticket().pendingComments.single().status)
        failedComment = false
        List(4) { async { m.checkAndSync(FeedbackSyncSource.NETWORK_RESTORED) } }.awaitAll()
        assertEquals(1, submissions)
        assertEquals(List(3) { comment.clientCommentId }, sent)
        assertTrue(ticket().pendingComments.isEmpty())
        replies += RemoteComment(uid(), null, "maintainer", "维护者", "已收到", 3, 3)
        val update = m.checkAndSync(FeedbackSyncSource.BACKGROUND, true)
        assertEquals("ujsbox://feedback?id=$id", update.notification?.deepLink)
        assertEquals(1, ticket().unreadReplyCount)
        assertNull(m.checkAndSync(FeedbackSyncSource.BACKGROUND, true).notification)
        spam = true
        assertNull(m.checkAndSync(FeedbackSyncSource.BACKGROUND, true).notification)
        assertFalse(ticket().hasUnreadUpdates)
        assertEquals(FeedbackTicketStatus.CLOSED, ticket().ticketStatus)
        assertEquals(1, headers.size)
    }

    @Test fun attachmentLimitsAndRemoval() = runBlocking {
        val store = monitor().store
        store.load()
        assertFailsWith<FeedbackFailure> { store.add(jpeg, "image/png") }
        assertFailsWith<FeedbackFailure> { store.add(jpeg.copyOf(409601), "image/jpeg") }
        repeat(3) { store.add(jpeg, "image/jpeg") }
        assertFailsWith<FeedbackFailure> { store.add(jpeg, "image/jpeg") }
        val images = store.draft.value.attachments
        store.edit { it.copy(attachments = images.drop(1)) }
        assertNull(store.bytes(images.first().attachmentId))
        assertContentEquals(jpeg, store.bytes(images.last().attachmentId))
    }

    @Test fun interruptedUploadsRecoverAndOnlyFailedImagesAreSkipped() = runBlocking {
        val first = monitor().store
        first.load()
        first.edit { it.copy(title = "标题", description = "描述") }
        first.add(jpeg, "image/jpeg")
        first.add(jpeg, "image/jpeg")
        val id = first.enqueue(null)
        first.change(id) { t ->
            t.copy(outboxState = FeedbackOutboxState.UPLOADING_ATTACHMENTS, attachments = t.attachments.map {
                it.copy(status = FeedbackAttachmentStatus.UPLOADING)
            })
        }
        val restored = monitor()
        restored.store.load()
        fun ticket() = restored.store.records.value.ticket(id)!!
        assertEquals(FeedbackOutboxState.PENDING, ticket().outboxState)
        val images = ticket().attachments
        assertTrue(images.all { it.status == FeedbackAttachmentStatus.LOCAL_PENDING })
        restored.checkAndSync(FeedbackSyncSource.MANUAL)
        bad = false
        restored.schedule(FeedbackUiEvent.RetryAttachmentUpload(id, images.first().attachmentId))
        withTimeout(5000) {
            restored.store.records.first { records ->
                val t = records.ticket(id)!!
                t.outboxState == FeedbackOutboxState.ATTACHMENT_FAILED && t.attachments.first().status == FeedbackAttachmentStatus.UPLOADED
            }
        }
        assertEquals(5, uploaded.size)
        assertEquals(0, submissions)
        assertNull(restored.store.bytes(images.first().attachmentId))
        assertNotNull(restored.store.bytes(images.last().attachmentId))
        restored.schedule(FeedbackUiEvent.SubmitWithoutFailedAttachments(id))
        withTimeout(5000) { restored.store.records.first { it.ticket(id)?.outboxState == FeedbackOutboxState.SYNCED } }
        assertNull(restored.store.bytes(images.last().attachmentId))
        assertEquals(1, ticket().attachments.size)
        assertEquals(1, submissions)
    }

    @Test fun productionHistoryMergesOnceAfterOverrideClearsAndKeepsUploadedIds() = runBlocking {
        val log = DiagnosticLogStore()
        val source = FeedbackStore(cache, FeedbackRelayEndpointConfig(LEGACY_RELAY))
        source.load()
        source.edit { it.copy(title = "标题", description = "描述") }
        val id = source.enqueue(null)
        val remoteImage = uid()
        val image = Uploaded(remoteImage, "$LEGACY_RELAY/v1/attachments/$remoteImage?token=fixture", 4, "image/jpeg", uid())
        source.change(id) { it.copy(attachments = listOf(image.item(LEGACY_RELAY)), outboxState = FeedbackOutboxState.FAILED) }
        source.merge { it.copy(cursor = 123, lastSync = 999) }
        source.setEndpoint(PRODUCTION_RELAY)
        val target = FeedbackStore(cache, FeedbackRelayEndpointConfig(PRODUCTION_RELAY), log)
        target.load()
        assertTrue(target.records.value.tickets.isEmpty())
        assertTrue(log.entries.value.isEmpty())
        target.setEndpoint(null)
        val migrated = target.records.value
        assertEquals(0L, migrated.cursor)
        assertNull(migrated.lastSync)
        val old = migrated.tickets.single()
        assertEquals(id, old.localId)
        assertEquals(remoteImage, old.attachments.single().remoteAttachmentId)
        assertNull(old.attachments.single().url)
        assertContains(log.entries.value.single().message, "stage=migrate_origin outcome=ok")
        val rollback = FeedbackStore(cache, FeedbackRelayEndpointConfig(LEGACY_RELAY))
        rollback.load()
        assertTrue(rollback.records.value.tickets.isEmpty())
        val fresh = image.copy(url = "$PRODUCTION_RELAY/v1/attachments/$remoteImage?token=fresh")
        val mock = IsolatedHttpClient(NetworkNamespace.FEEDBACK, HttpClient(MockEngine { request ->
            assertEquals("/v1/feedback", request.url.encodedPath)
            if (request.method == HttpMethod.Post) {
                val payload = codec.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
                assertEquals(JsonArray(listOf(JsonPrimitive(remoteImage))), payload["attachmentIds"])
                respond(codec.encodeToString(RemoteTicket(remoteId, id, "bug", "标题", "描述", null, "open", 1,
                    "https://github.com/test/test/issues/1", false, 1, 1, listOf(fresh), emptyList())))
            } else {
                assertEquals("0", request.url.parameters["since"])
                respond(codec.encodeToString(UpdatePage(emptyList(), 1)))
            }
        }), ConstantCookiesStorage())
        try {
            val m = FeedbackReplyMonitor(FeedbackModuleEntry(config), cache, secure, mock,
                FeedbackRelayEndpointConfig(PRODUCTION_RELAY), scope, log)
            assertNull(m.checkAndSync(FeedbackSyncSource.MANUAL).error)
            assertEquals(fresh.url, m.store.records.value.tickets.single().attachments.single().url)
            assertEquals(1, log.entries.value.count { "stage=migrate_origin" in it.message })
            assertFalse("fixture" in log.exportText() || "fresh" in log.exportText())
        } finally { mock.close() }
    }

    @Test fun adoptionDeduplicatesByEitherIdAndPreservesTargetHistoryAndOutbox() {
        val ticket = FeedbackTicket(uid(), FeedbackCategory.BUG, "目标", "描述", null, 1, 1, remoteFeedbackId = remoteId)
        val first = FeedbackPendingComment(uid(), "一", 1)
        val second = FeedbackPendingComment(uid(), "二", 2)
        val localDuplicate = ticket.copy(title = "旧", remoteFeedbackId = null, pendingComments = listOf(first))
        val remoteDuplicate = ticket.copy(localId = uid(), pendingComments = listOf(first, second))
        val unique = ticket.copy(localId = uid(), remoteFeedbackId = null)
        val data = LocalData(byOrigin = mapOf(
            LEGACY_RELAY to Records(listOf(localDuplicate, remoteDuplicate)),
            PRODUCTION_RELAY to Records(listOf(ticket, unique), 222, 444),
        ))
        val merged = data.adoptHistory()
        assertEquals(setOf(PRODUCTION_RELAY), merged.byOrigin.keys)
        assertEquals(Records(listOf(ticket.copy(pendingComments = listOf(first, second)), unique)), merged.byOrigin[PRODUCTION_RELAY])
        assertEquals(merged, merged.adoptHistory())
    }

    @Test fun invalidRelayResponseDoesNotAdvanceCursor() = runBlocking {
        val invalid = IsolatedHttpClient(NetworkNamespace.FEEDBACK, HttpClient(MockEngine {
            respond("not JSON")
        }), ConstantCookiesStorage())
        try {
            val m = FeedbackReplyMonitor(FeedbackModuleEntry(config), cache, secure, invalid,
                FeedbackRelayEndpointConfig(base), scope)
            val result = m.checkAndSync(FeedbackSyncSource.MANUAL)
            assertEquals(FeedbackError.PARSE, result.error)
            assertEquals(0L, m.store.records.value.cursor)
            assertNull(m.store.records.value.lastSync)
        } finally { invalid.close() }
    }
}
