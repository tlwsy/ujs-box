package com.ujsbox.feature.feedback

import com.ujsbox.core.common.DiagnosticLogStore
import com.ujsbox.core.storage.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlin.io.encoding.Base64
import kotlin.time.Clock

internal fun nowMillis() = Clock.System.now().toEpochMilliseconds()

@Serializable
internal data class Records(
    val tickets: List<FeedbackTicket> = emptyList(), val cursor: Long = 0, val lastSync: Long? = null,
) {
    fun ticket(id: String) = tickets.firstOrNull { it.localId == id || it.remoteFeedbackId == id }

    fun replace(ticket: FeedbackTicket) = copy(
        tickets = (tickets.filterNot { it.localId == ticket.localId } + ticket).sortedByDescending { it.updatedAtEpochMillis },
    )
}

@Serializable
internal data class LocalData(
    val draft: FeedbackDraft = FeedbackDraft(), val override: String? = null,
    val byOrigin: Map<String, Records> = emptyMap(),
)

internal fun FeedbackDraft.validation(): String? = when {
    title.isBlank() -> "请填写标题"
    title.length > 120 -> "标题最多 120 个字"
    description.isBlank() -> "请填写反馈内容"
    description.length > 5000 -> "反馈内容最多 5000 个字"
    else -> null
}

internal class FeedbackStore(
    private val cache: NamespacedCacheStore, private val config: FeedbackRelayEndpointConfig,
    private val diagnostics: DiagnosticLogStore? = null,
) {
    private val ns = StorageNamespace.FEEDBACK
    private val mutex = Mutex()
    private val key = "feedback.v1"
    private var chunkCount = 0
    private var data = LocalData()
    val draft = MutableStateFlow(data.draft)
    val records = MutableStateFlow(Records())
    val settings = MutableStateFlow(settings(null))
    val ready = MutableStateFlow(false)

    // An Android CursorWindow can be smaller than the combined ticket history.
    // Split UTF-8 bytes (not surrogate pairs) and commit the manifest and parts together.
    private fun writeHistory(saved: LocalData): Int {
        val encoded = Base64.encode(codec.encodeToString(saved.copy(draft = FeedbackDraft())).encodeToByteArray())
        val parts = encoded.chunked(512 * 1024)
        parts.forEachIndexed { index, part -> cache.write(ns, "$key.$index", part) }
        for (index in parts.size until chunkCount) cache.delete(ns, "$key.$index")
        cache.write(ns, key, parts.size.toString())
        return parts.size
    }

    suspend fun resetAfterWipe() = mutex.withLock {
        chunkCount = 0
        data = LocalData()
        settings.value = settings(null)
        records.value = Records()
        draft.value = data.draft
    }

    private fun readHistory(): LocalData {
        chunkCount = cache.read(ns, key)?.toInt() ?: return LocalData()
        require(chunkCount > 0)
        val encoded = buildString {
            repeat(chunkCount) { append(requireNotNull(cache.read(ns, "$key.$it"))) }
        }
        return codec.decodeFromString(Base64.decode(encoded).decodeToString())
    }

    private fun settings(debug: String?): FeedbackRelaySettingsState {
        val override = config.origin(debug)
        val base = override ?: config.origin(config.baseUrl)
        val fallback = config.fallbackGitHubIssuesUrl.takeIf { it.matches(Regex("""https://github\.com/[\w.-]+/[\w.-]+/issues(?:/new(?:/choose)?)?""")) }
            ?: FeedbackRelayEndpointConfig(null).fallbackGitHubIssuesUrl
        return FeedbackRelaySettingsState(base, override, base != null, fallback)
    }

    private fun commit(next: LocalData, remove: List<String> = emptyList(), add: Pair<String, ByteArray>? = null) {
        val current = settings(next.override)
        val origin = current.storageOrigin
        val migration = if (next.override == null && current.adoptLegacy && LEGACY_RELAY in next.byOrigin) {
            RelayAttempt(RelayStage.MIGRATE_ORIGIN, origin, diagnostics)
        } else null
        // Unconfigured offline records retain their existing first-endpoint adoption behavior.
        val adopted = if (origin.isNotEmpty() && "" in next.byOrigin) {
            val pending = next.byOrigin.getValue("").tickets
            val records = next.byOrigin[origin] ?: Records()
            next.copy(byOrigin = next.byOrigin - "" + (origin to records.copy(tickets = pending + records.tickets)))
        } else next
        val saved = if (migration != null) adopted.adoptHistory() else adopted
        var nextCount = chunkCount
        migration.persist(FeedbackError.STORAGE) {
            cache.transaction {
                add?.let { cache.write(ns, "image.${it.first}", Base64.encode(it.second)) }
                if (saved.draft != data.draft) cache.write(ns, "draft.v1", codec.encodeToString(saved.draft))
                if (saved.byOrigin != data.byOrigin || saved.override != data.override) {
                    nextCount = writeHistory(saved)
                }
                remove.forEach { cache.delete(ns, "image.$it") }
            }
        }
        chunkCount = nextCount
        data = saved
        settings.value = current
        draft.value = saved.draft
        records.value = saved.byOrigin[origin] ?: Records()
    }

    suspend fun load() = mutex.withLock {
        if (ready.value) return@withLock
        val initial = guarded(FeedbackError.STORAGE) {
            val stored = readHistory()
            val draft = cache.read(ns, "draft.v1")?.let { codec.decodeFromString<FeedbackDraft>(it) } ?: FeedbackDraft()
            stored.copy(draft = draft)
        }
        data = initial
        // A terminated process cannot still own an in-flight HTTP request.
        val resumed = initial.byOrigin.mapValues { (_, records) ->
            records.copy(tickets = records.tickets.map { ticket ->
                ticket.copy(
                    outboxState = when (ticket.outboxState) {
                        FeedbackOutboxState.SUBMITTING, FeedbackOutboxState.UPLOADING_ATTACHMENTS -> FeedbackOutboxState.PENDING
                        else -> ticket.outboxState
                    },
                    attachments = ticket.attachments.map {
                        if (it.status == FeedbackAttachmentStatus.UPLOADING) it.copy(status = FeedbackAttachmentStatus.LOCAL_PENDING) else it
                    },
                    pendingComments = ticket.pendingComments.map {
                        if (it.status == FeedbackCommentStatus.SENDING) it.copy(status = FeedbackCommentStatus.PENDING) else it
                    },
                )
            })
        }
        commit(initial.copy(byOrigin = resumed))
        ready.value = true
    }

    suspend fun setEndpoint(url: String?) = mutex.withLock {
        val normalized = config.origin(url)
        if (!url.isNullOrBlank() && normalized == null) fail(FeedbackError.INVALID_ENDPOINT)
        commit(data.copy(override = normalized))
    }

    suspend fun edit(transform: (FeedbackDraft) -> FeedbackDraft) = mutex.withLock {
        val updated = transform(data.draft)
        val removed = data.draft.attachments - updated.attachments.toSet()
        commit(data.copy(draft = updated), removed.map { it.attachmentId })
    }

    suspend fun add(bytes: ByteArray, type: String) = mutex.withLock {
        val signature = when (type) {
            "image/jpeg" -> byteArrayOf(-1, -40, -1)
            "image/png" -> byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)
            else -> fail(FeedbackError.INVALID_ATTACHMENT)
        }
        if (data.draft.attachments.size >= 3 || bytes.size !in (signature.size + 1)..409600 ||
            !signature.indices.all { bytes[it] == signature[it] }) fail(FeedbackError.INVALID_ATTACHMENT)
        val item = FeedbackAttachmentItem(uid(), type, bytes.size)
        commit(data.copy(draft = data.draft.copy(attachments = data.draft.attachments + item)), add = item.attachmentId to bytes)
    }

    suspend fun bytes(id: String) = mutex.withLock {
        guarded(FeedbackError.STORAGE) { cache.read(ns, "image.$id")?.let { Base64.decode(it) } }
    }

    private fun save(records: Records, remove: List<String> = emptyList(), draft: FeedbackDraft = data.draft) {
        val origin = settings.value.storageOrigin
        commit(data.copy(draft = draft, byOrigin = data.byOrigin + (origin to records)), remove)
    }

    suspend fun enqueue(info: FeedbackDeviceInfo?): String = mutex.withLock {
        val d = data.draft
        if (d.validation() != null) fail(FeedbackError.INVALID_INPUT)
        val now = nowMillis()
        val ticket = FeedbackTicket(uid(), d.category, d.title.trim(), d.description.trim(), info?.takeIf { d.includeDeviceInfo },
            now, now, d.attachments, lastErrorMessage = FeedbackError.UNCONFIGURED.message.takeUnless { settings.value.relayConfigured })
        save(records.value.replace(ticket), draft = FeedbackDraft())
        ticket.localId
    }

    suspend fun change(id: String, transform: (FeedbackTicket) -> FeedbackTicket) = mutex.withLock {
        val old = records.value.ticket(id) ?: fail(FeedbackError.NOT_FOUND)
        val updated = transform(old)
        val keep = updated.attachments.filter { it.status != FeedbackAttachmentStatus.UPLOADED }.map { it.attachmentId }.toSet()
        val remove = old.attachments.filter { it.status != FeedbackAttachmentStatus.UPLOADED && it.attachmentId !in keep }
        save(records.value.replace(updated), remove.map { it.attachmentId })
    }

    suspend fun merge(transform: (Records) -> Records) = mutex.withLock { save(transform(records.value)) }
}
