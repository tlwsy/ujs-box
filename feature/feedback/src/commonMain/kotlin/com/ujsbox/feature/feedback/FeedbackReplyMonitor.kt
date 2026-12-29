package com.ujsbox.feature.feedback

import com.ujsbox.core.common.DiagnosticLogStore
import com.ujsbox.core.common.ModuleAvailability
import com.ujsbox.core.network.IsolatedHttpClient
import com.ujsbox.core.storage.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class FeedbackReplyMonitor(
    internal val entry: FeedbackModuleEntry, cache: NamespacedCacheStore, private val secure: SecureStorage,
    private val http: IsolatedHttpClient, config: FeedbackRelayEndpointConfig, private val scope: CoroutineScope,
    private val diagnostics: DiagnosticLogStore? = null,
) {
    constructor(
        entry: FeedbackModuleEntry, cache: NamespacedCacheStore, secure: SecureStorage,
        http: IsolatedHttpClient, config: FeedbackRelayEndpointConfig, scope: CoroutineScope,
    ) : this(entry, cache, secure, http, config, scope, null)

    internal val store = FeedbackStore(cache, config, diagnostics)
    private val sync = Mutex()
    internal val refreshing = MutableStateFlow(false)
    internal val problem = MutableStateFlow<FeedbackError?>(null)
    private val active get() = entry.availability.value == ModuleAvailability.Active
    val state: StateFlow<FeedbackWatchUiState> = combine(
        store.ready, store.records, store.settings, entry.availability,
    ) { ready, records, settings, availability ->
        val pending = records.tickets.sumOf { it.pendingComments.size } + records.tickets.count { it.remoteFeedbackId == null }
        val open = records.tickets.count { it.remoteFeedbackId != null && !it.isSpam && it.ticketStatus != FeedbackTicketStatus.CLOSED }
        FeedbackWatchUiState(
            ready, records.tickets.sumOf { maxOf(it.unreadReplyCount, if (it.hasUnreadUpdates) 1 else 0) },
            pending, open, ready && settings.relayConfigured && availability == ModuleAvailability.Active &&
                records.tickets.any { !it.isSpam },
            when { pending > 0 -> 15; open > 0 -> 60; else -> 360 }, records.lastSync,
        )
    }.stateIn(scope, SharingStarted.Eagerly, FeedbackWatchUiState())

    init {
        scope.launch {
            try {
                store.load()
            } catch (failure: FeedbackFailure) {
                problem.value = failure.error
            }
        }
    }

    suspend fun resetAfterWipe() = sync.withLock {
        store.resetAfterWipe()
        problem.value = null
        refreshing.value = false
    }

    internal suspend fun setEndpoint(url: String?) = sync.withLock { store.setEndpoint(url) }

    private fun relay(): FeedbackRelay {
        if (!active) fail(FeedbackError.MAINTENANCE)
        val settings = store.settings.value
        val origin = settings.effectiveBaseUrl ?: fail(FeedbackError.UNCONFIGURED)
        return FeedbackRelay(http, secure, origin, settings = settings, diagnostics = diagnostics) { active }
    }

    suspend fun registerPushToken(platform: String, token: String): Boolean = withContext(Dispatchers.Default) {
        sync.withLock {
            try {
                store.load()
                relay().register(platform, token)
            } catch (failure: FeedbackFailure) {
                problem.value = failure.error
                false
            }
        }
    }

    suspend fun checkAndSync(source: FeedbackSyncSource, force: Boolean = false): FeedbackSyncOutcome =
        runSync(source, force, null)

    internal fun schedule(event: FeedbackUiEvent? = null, source: FeedbackSyncSource = FeedbackSyncSource.MANUAL) {
        scope.launch { runSync(source, source == FeedbackSyncSource.MANUAL, event) }
    }

    private suspend fun runSync(source: FeedbackSyncSource, force: Boolean, event: FeedbackUiEvent?) =
        withContext(Dispatchers.Default) {
            sync.withLock {
                try {
                    store.load()
                    if (!active) return@withLock FeedbackSyncOutcome(error = FeedbackError.MAINTENANCE)
                    if (!store.settings.value.relayConfigured) {
                        problem.value = null
                        return@withLock FeedbackSyncOutcome(error = FeedbackError.UNCONFIGURED)
                    }
                    val records = store.records.value
                    val interval = if (source == FeedbackSyncSource.BACKGROUND) state.value.recommendedIntervalMinutes * 60000L else 30000L
                    val elapsed = nowMillis() - (records.lastSync ?: 0)
                    if (!force && source != FeedbackSyncSource.NETWORK_RESTORED && elapsed in 0 until interval &&
                        records.tickets.none { it.remoteFeedbackId == null || it.pendingComments.isNotEmpty() }) {
                        return@withLock FeedbackSyncOutcome()
                    }
                    refreshing.value = true
                    problem.value = null
                    val api = relay()
                    val retry = event as? FeedbackUiEvent.RetryAttachmentUpload
                    val retryComment = event as? FeedbackUiEvent.RetryFollowUpComment
                    val target = when (event) {
                        is FeedbackUiEvent.RetrySubmission -> event.localId
                        is FeedbackUiEvent.RetryAttachmentUpload -> event.localId
                        is FeedbackUiEvent.SubmitWithoutFailedAttachments -> event.localId
                        is FeedbackUiEvent.RetryFollowUpComment -> event.localId
                        else -> null
                    }
                    if (event is FeedbackUiEvent.SubmitWithoutFailedAttachments) {
                        store.change(event.localId) { ticket ->
                            if (ticket.outboxState != FeedbackOutboxState.ATTACHMENT_FAILED) fail(FeedbackError.INVALID_INPUT)
                            ticket.copy(attachments = ticket.attachments.filterNot { it.status == FeedbackAttachmentStatus.FAILED })
                        }
                    }
                    records.tickets.filter { it.remoteFeedbackId == null }.forEach {
                        if (target == null || it.localId == target) submit(api, it.localId, retry?.attachmentId)
                    }
                    store.records.value.tickets.filter { it.remoteFeedbackId != null && !it.isSpam }.forEach { ticket ->
                        if (target != null && ticket.localId != target) return@forEach
                        for (comment in ticket.pendingComments) {
                            if (retryComment != null && (ticket.localId != retryComment.localId ||
                                    comment.clientCommentId != retryComment.clientCommentId)) continue
                            if (!send(api, ticket, comment)) break
                        }
                    }
                    val notification = pull(api, source)
                    FeedbackSyncOutcome(notification, problem.value)
                } catch (failure: FeedbackFailure) {
                    problem.value = failure.error
                    FeedbackSyncOutcome(error = failure.error)
                } finally {
                    refreshing.value = false
                }
            }
        }

    private suspend fun submit(api: FeedbackRelay, id: String, only: String?) {
        fun current() = store.records.value.ticket(id) ?: fail(FeedbackError.NOT_FOUND)
        suspend fun update(item: FeedbackAttachmentItem) = store.change(id) { ticket ->
            ticket.copy(outboxState = FeedbackOutboxState.UPLOADING_ATTACHMENTS, lastErrorMessage = null,
                attachments = ticket.attachments.map { if (it.attachmentId == item.attachmentId) item else it })
        }
        for (image in current().attachments) {
            if (image.status == FeedbackAttachmentStatus.UPLOADED || (only != null && image.attachmentId != only)) continue
            update(image.copy(status = FeedbackAttachmentStatus.UPLOADING, lastErrorMessage = null))
            try {
                val bytes = store.bytes(image.attachmentId) ?: fail(FeedbackError.STORAGE)
                update(api.upload(image, bytes))
            } catch (failure: FeedbackFailure) {
                problem.value = failure.error
                update(image.copy(status = FeedbackAttachmentStatus.FAILED, lastErrorMessage = failure.error.message))
            }
        }
        if (current().attachments.any { it.status != FeedbackAttachmentStatus.UPLOADED }) {
            store.change(id) { it.copy(outboxState = FeedbackOutboxState.ATTACHMENT_FAILED,
                lastErrorMessage = "截图未上传，请重试或跳过失败的截图") }
            return
        }
        store.change(id) { it.copy(outboxState = FeedbackOutboxState.SUBMITTING, lastErrorMessage = null) }
        try {
            val remote = api.submit(current())
            store.change(id) { remote.copy(pendingComments = it.pendingComments) }
        } catch (failure: FeedbackFailure) {
            problem.value = failure.error
            store.change(id) { it.copy(outboxState = FeedbackOutboxState.FAILED, lastErrorMessage = failure.error.message) }
        }
    }

    private suspend fun send(api: FeedbackRelay, ticket: FeedbackTicket, comment: FeedbackPendingComment): Boolean {
        suspend fun update(status: FeedbackCommentStatus, error: String?) = store.change(ticket.localId) { latest ->
            latest.copy(pendingComments = latest.pendingComments.map {
                if (it.clientCommentId == comment.clientCommentId) it.copy(status = status, lastErrorMessage = error) else it
            })
        }
        update(FeedbackCommentStatus.SENDING, null)
        return try {
            val sent = api.comment(requireNotNull(ticket.remoteFeedbackId), comment)
            store.change(ticket.localId) { latest ->
                latest.copy(pendingComments = latest.pendingComments.filterNot { it.clientCommentId == sent.clientCommentId },
                    comments = latest.comments.filterNot { it.id == sent.id } + sent,
                    ticketStatus = FeedbackTicketStatus.OPEN, updatedAtEpochMillis = sent.updatedAtEpochMillis)
            }
            true
        } catch (failure: FeedbackFailure) {
            problem.value = failure.error
            update(FeedbackCommentStatus.FAILED, failure.error.message)
            false
        }
    }

    private suspend fun pull(api: FeedbackRelay, source: FeedbackSyncSource): FeedbackReplyNotification? {
        var cursor = store.records.value.cursor
        val items = mutableListOf<FeedbackTicket>()
        do {
            val page = api.updates(cursor)
            cursor = page.serverTimeEpochMillis
            items.addAll(page.items)
        } while (page.hasMore && items.size < 360)
        val changed = mutableListOf<String>()
        store.merge { original ->
            var next = original
            for (ticket in items.associateBy { it.remoteFeedbackId }.values) {
                val old = next.ticket(ticket.localId)
                val known = old?.comments.orEmpty().map { it.id }.toSet()
                val newReplies = ticket.comments.count { it.authorRole == FeedbackAuthorRole.MAINTAINER && it.id !in known }
                val statusChanged = old?.remoteFeedbackId != null && old.ticketStatus != ticket.ticketStatus
                val alert = !ticket.isSpam && old != null && (newReplies > 0 || statusChanged)
                if (alert) changed += ticket.localId
                val delivered = ticket.comments.mapNotNull { it.clientCommentId }.toSet()
                next = next.replace(ticket.copy(
                    pendingComments = old?.pendingComments.orEmpty().filterNot { it.clientCommentId in delivered },
                    hasUnreadUpdates = !ticket.isSpam && (alert || old?.hasUnreadUpdates == true),
                    unreadReplyCount = if (ticket.isSpam || old == null) 0 else
                        minOf(old.unreadReplyCount + newReplies, ticket.comments.count { it.authorRole == FeedbackAuthorRole.MAINTAINER }),
                ))
            }
            next.copy(cursor = cursor, lastSync = nowMillis())
        }
        if (source != FeedbackSyncSource.BACKGROUND || changed.isEmpty()) return null
        val target = changed.singleOrNull()?.let { "?id=$it" }.orEmpty()
        return FeedbackReplyNotification("feedback-$cursor", "反馈有新进展",
            "有 ${changed.size} 条反馈已更新", "ujsbox://feedback$target")
    }
}
