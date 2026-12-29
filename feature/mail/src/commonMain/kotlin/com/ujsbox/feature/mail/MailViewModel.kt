package com.ujsbox.feature.mail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ujsbox.core.common.DomainError
import com.ujsbox.schoolauth.*
import com.ujsbox.core.storage.SecureStorage
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlin.time.Clock

internal fun MailUiState.changed(item: MailEnvelope, action: MailChange): MailUiState {
    val updated = when (action) {
        MailChange.READ -> item.copy(isUnread = !item.isUnread)
        MailChange.STAR -> item.copy(isStarred = !item.isStarred)
        MailChange.DELETE -> null
    }
    val delta = (if (updated?.isUnread == true) 1 else 0) - (if (item.isUnread) 1 else 0)
    return copy(
        messages = messages.mapNotNull { old ->
            if (old.mailId != item.mailId) old
            else updated?.takeUnless { folderId == STARRED && remoteQuery.isEmpty() && !it.isStarred }
        },
        folders = folders.map { folder ->
            if (folder.id != item.folderId) folder else folder.copy(
                unreadCount = (folder.unreadCount + delta).coerceAtLeast(0),
                totalCount = (folder.totalCount - if (updated == null) 1 else 0).coerceAtLeast(0))
        },
        detail = detail?.let { mail ->
            if (mail.envelope.mailId != item.mailId) mail else updated?.let {
                mail.copy(envelope = mail.envelope.copy(isUnread = it.isUnread, isStarred = it.isStarred))
            }
        },
    )
}

class MailViewModel internal constructor(
    private val repo: MailRepository, dispatcher: CoroutineDispatcher, private val worker: CoroutineDispatcher,
) : ViewModel(CoroutineScope(SupervisorJob() + dispatcher)) {
    constructor(client: CampusSessionClient, storage: SecureStorage) :
        this(DefaultMailRepository(client, storage), Dispatchers.Main.immediate, Dispatchers.Default)
    private val screen = MutableStateFlow(MailUiState())
    val state = screen.asStateFlow()
    private val badge = MutableStateFlow(MailHeadlineSnapshot())
    val headline = badge.asStateFlow()
    private var owner: MailContext? = null
    private var operation: Job? = null
    private var inbox = ""
    private var sentFolder: String? = null
    // The server may skip page numbers. Remember where a displayed envelope actually came from.
    private val sourcePages = mutableMapOf<String, Int>()
    private var recent = emptyList<MailEnvelope>()
    private var searching = false
    private var retry: MailUiEvent? = null

    init {
        viewModelScope.launch {
            val contexts = try { withContext(worker) { repo.contexts } }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) {
                screen.value = MailUiState(error = DomainError.Unknown("无法读取本机安全存储"))
                return@launch
            }
            contexts.collect { next ->
                operation?.cancel()
                owner = next
                inbox = ""
                sentFolder = null
                sourcePages.clear()
                recent = emptyList()
                searching = false
                retry = null
                screen.value = MailUiState(loading = next.active)
                badge.value = MailHeadlineSnapshot()
                runOperation(MailUiEvent.Refresh(false)) {
                    val cached = withContext(worker) { repo.restore(next) }
                    if (!next.active && !next.offline) {
                        screen.value = MailUiState(error = DomainError.AuthExpired(if (next.auth == CampusAuthSessionState.Expired)
                            CAMPUS_SESSION_EXPIRED_NOTICE else "请登录校园账号"))
                        return@runOperation
                    }
                    if (cached != null) {
                        inbox = cached.inbox
                        recent = cached.messages
                        screen.value = MailUiState(folders = cached.folders, folderId = inbox, messages = recent,
                            fromCache = true, refreshing = next.active)
                        badge.value = MailHeadlineSnapshot("", cached.unread, recent.take(2), true, true, cached.synced)
                    }
                    if (next.active) load(next, inbox, "", 0)
                    else if (cached == null) screen.value = MailUiState(error = DomainError.AuthExpired("请重新连接校园账号"))
                }
            }
        }
    }
    fun refreshHeadline() = onEvent(MailUiEvent.RefreshHeadline)
    fun retryHeadlineIgnoringVpn() {
        if (screen.value.error is DomainError.VpnConflict) dispatch(MailUiEvent.RefreshHeadline, true)
    }
    fun refresh(ignore: Boolean) = onEvent(MailUiEvent.Refresh(ignore))
    fun selectFolder(id: String) = onEvent(MailUiEvent.SelectFolder(id))
    fun search(query: String) = onEvent(MailUiEvent.UpdateSearchQuery(query))
    fun submitSearch() = onEvent(MailUiEvent.SubmitSearch)
    fun nextPage() = onEvent(MailUiEvent.LoadNextPage)
    fun openMessage(id: String) = onEvent(MailUiEvent.OpenMessage(id))
    fun closeMessage() = onEvent(MailUiEvent.CloseMessage)
    fun toggleRead(id: String) = onEvent(MailUiEvent.ToggleRead(id))
    fun toggleStar(id: String) = onEvent(MailUiEvent.ToggleStar(id))
    fun deleteMessage(id: String) = onEvent(MailUiEvent.DeleteMessage(id))
    fun compose(reply: Boolean) = onEvent(MailUiEvent.Compose(reply))
    fun editRecipient(value: String) = onEvent(MailUiEvent.EditDraft(recipient = value))
    fun editSubject(value: String) = onEvent(MailUiEvent.EditDraft(subject = value))
    fun editBody(value: String) = onEvent(MailUiEvent.EditDraft(body = value))
    fun addFile(draft: MailDraft, name: String, bytes: ByteArray) = onEvent(MailUiEvent.AddFile(draft, name, bytes))
    fun removeFile(file: MailFile) = onEvent(MailUiEvent.RemoveFile(file))
    fun fileIssue(draft: MailDraft, message: String) = onEvent(MailUiEvent.FileIssue(draft, message))
    fun downloadFile(attachment: MailAttachment) = onEvent(MailUiEvent.Download(attachment))
    fun finishDownload(file: MailFile, saved: Boolean) = onEvent(MailUiEvent.FinishDownload(file, saved))
    fun cancelDownload(file: MailFile) = onEvent(MailUiEvent.FinishDownload(file, null))
    fun send(confirmed: MailDraft, ignore: Boolean) = dispatch(MailUiEvent.Send(confirmed, ignore), ignore)
    fun discardDraft() = onEvent(MailUiEvent.DiscardDraft)
    fun dismissFeedback() = onEvent(MailUiEvent.DismissFeedback)

    fun onEvent(event: MailUiEvent) = dispatch(event, (event as? MailUiEvent.Refresh)?.ignore == true)

    // The VPN override is captured by this single intent, never stored on the model.
    private fun dispatch(event: MailUiEvent, ignore: Boolean) {
        val before = screen.value
        val draft = before.draft
        if (draft != null) {
            if (before.busy) return
            when (event) {
                MailUiEvent.DiscardDraft -> screen.value = before.copy(draft = null)
                is MailUiEvent.EditDraft -> if (!draft.unconfirmed) {
                    screen.value = before.copy(draft = draft.copy(
                        recipient = event.recipient ?: draft.recipient,
                        subject = event.subject ?: draft.subject,
                        body = event.body ?: draft.body,
                        dirty = true,
                        error = null,
                    ))
                }
                is MailUiEvent.AddFile -> if (!draft.unconfirmed && event.draft === draft) {
                    screen.value = before.copy(draft = draft.attach(event.name, event.bytes))
                }
                is MailUiEvent.RemoveFile -> if (!draft.unconfirmed && event.file in draft.files) {
                    screen.value = before.copy(draft = draft.copy(files = draft.files - event.file, fileIssue = "", error = null))
                }
                is MailUiEvent.FileIssue -> if (!draft.unconfirmed && event.draft === draft) {
                    screen.value = before.copy(draft = draft.copy(fileIssue = event.message))
                }
                is MailUiEvent.Send -> {
                    if (event.confirmed !== draft || draft.unconfirmed || draft.validation.isNotEmpty()) return
                    if (ignore && draft.error !is DomainError.VpnConflict) return
                    val context = owner ?: return
                    if (context != repo.current() || !context.active || operation?.isActive == true) return
                    val sent = sentFolder
                    if (sent == null) {
                        screen.value = before.copy(draft = draft.copy(error = DomainError.ParseFailure("找不到已发送文件夹，请使用网页版发信。")))
                        return
                    }
                    screen.value = before.copy(busy = true, draft = draft.copy(error = null))
                    runOperation(event) {
                        val accepted = withContext(worker) { repo.send(context, ignore, sent, draft) }
                        if (context != repo.current()) return@runOperation
                        screen.value = if (accepted) before.copy(draft = null, feedback = "邮件已发送")
                            else before.copy(draft = draft.copy(unconfirmed = true, error = null))
                    }
                }
                else -> Unit // Background refresh and navigation cannot replace an active draft.
            }
            return
        }
        when (event) {
            MailUiEvent.DismissFeedback -> { screen.value = before.copy(feedback = ""); return }
            MailUiEvent.CloseMessage -> {
                if (before.detailLoading || before.downloading != null) operation?.cancel()
                val downloadFailed = retry is MailUiEvent.Download
                if (retry is MailUiEvent.OpenMessage || downloadFailed) retry = null
                screen.value = before.copy(detail = null, detailLoading = false, download = null, downloading = null,
                    error = if (downloadFailed) null else before.error,
                    busy = before.busy && before.downloading == null && before.download == null)
                return
            }
            is MailUiEvent.FinishDownload -> {
                if (event.file !== before.download) return
                screen.value = before.copy(download = null, busy = false, feedback = when (event.saved) {
                    true -> "附件已保存"
                    false -> "附件保存失败，请检查存储空间或选择其他位置"
                    null -> ""
                })
                return
            }
            is MailUiEvent.UpdateSearchQuery -> {
                // A search result belongs to the submitted text, not the next edit. Never cancel
                // a write or a folder refresh when the search field changes.
                if (searching && event.query != before.query) {
                    operation?.cancel()
                    searching = false
                    screen.value = before.copy(query = event.query, refreshing = false)
                } else screen.value = before.copy(query = event.query)
                if (event.query.isBlank() && before.remoteQuery.isNotEmpty()) submitSearch()
                return
            }
            else -> Unit
        }
        if (operation?.isActive == true || before.download != null) return
        val context = owner ?: return
        if (context != repo.current()) return
        if (!context.active) {
            screen.value = before.copy(error = DomainError.AuthExpired(if (context.auth == CampusAuthSessionState.Expired)
                CAMPUS_SESSION_EXPIRED_NOTICE else "请重新连接校园账号"))
            return
        }
        val pending = retry
        retry = null
        if (event is MailUiEvent.Refresh && pending != null && pending !is MailUiEvent.Refresh) {
            dispatch(pending, ignore)
            return
        }
        searching = event is MailUiEvent.SubmitSearch
        runOperation(event) {
            when (event) {
                MailUiEvent.RefreshHeadline -> {
                    // Refresh the inbox even while the retained tab displays search results or another folder.
                    val preserve = before.detail != null || before.remoteQuery.isNotEmpty() || (before.folderId.isNotEmpty() && before.folderId != inbox)
                    load(context, inbox, "", 0, ignore, headlineOnly = preserve)
                }
                is MailUiEvent.Refresh -> load(context, before.folderId, before.remoteQuery, 0, ignore)
                is MailUiEvent.SelectFolder -> if (before.folders.any { it.id == event.id }) load(context, event.id, "", 0, ignore, clear = true)
                is MailUiEvent.SubmitSearch -> load(context, before.folderId, before.query.trim(), 0, ignore)
                MailUiEvent.LoadNextPage -> if (before.nextPage >= 0) load(context, before.folderId, before.remoteQuery, before.nextPage, ignore)
                is MailUiEvent.OpenMessage -> {
                    val envelope = before.messages.find { it.mailId == event.id } ?: return@runOperation
                    screen.value = before.copy(detailLoading = true, error = null)
                    val detail = withContext(worker) { repo.detail(context, ignore, envelope) }
                    screen.update { it.copy(detail = detail, detailLoading = false) }
                    if (envelope.isUnread) mutate(context, envelope.mailId, MailChange.READ, ignore, automatic = true)
                }
                is MailUiEvent.Download -> {
                    val detail = before.detail ?: return@runOperation
                    if (event.attachment !in detail.attachments || before.fromCache) return@runOperation
                    screen.value = before.copy(downloading = event.attachment, busy = true, error = null, feedback = "")
                    val file = withContext(worker) { repo.download(context, ignore, detail.envelope, event.attachment) }
                    if (context == repo.current() && screen.value.detail === detail) {
                        screen.update { it.copy(downloading = null, download = file) }
                    }
                }
                is MailUiEvent.ToggleRead -> mutate(context, event.id, MailChange.READ, ignore)
                is MailUiEvent.ToggleStar -> mutate(context, event.id, MailChange.STAR, ignore)
                is MailUiEvent.DeleteMessage -> mutate(context, event.id, MailChange.DELETE, ignore)
                is MailUiEvent.Compose -> {
                    if (before.fromCache || before.folders.isEmpty()) return@runOperation
                    val draft = if (event.reply) {
                        val message = before.detail?.envelope ?: return@runOperation
                        MailDraft.replyTo(message, message.folderId == sentFolder)
                    } else MailDraft()
                    screen.value = before.copy(draft = draft, feedback = "", error = null)
                }
                else -> Unit
            }
        }
    }
    private fun runOperation(event: MailUiEvent, block: suspend () -> Unit) {
        operation = viewModelScope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                val error = (e as? CampusFailure)?.error ?: DomainError.Unknown("邮箱或安全存储暂不可用")
                if (event is MailUiEvent.Send) {
                    screen.update { it.copy(busy = false, draft = it.draft?.copy(error = error)) }
                    return@launch
                }
                if (event is MailUiEvent.Download || error is DomainError.VpnConflict && event !is MailUiEvent.DeleteMessage &&
                    event !is MailUiEvent.ToggleStar && event !is MailUiEvent.ToggleRead) retry = event
                screen.update { it.copy(error = error, loading = false, refreshing = false, busy = false, detailLoading = false, downloading = null) }
            } finally {
                if (isActive) searching = false
            }
        }
    }
    private suspend fun load(context: MailContext, requested: String, query: String, page: Int, ignore: Boolean = false, clear: Boolean = false, headlineOnly: Boolean = false) {
        screen.update { it.copy(loading = it.folders.isEmpty(), refreshing = it.folders.isNotEmpty(), error = null) }
        val metadata = if (page == 0) withContext(worker) { repo.folders(context, ignore) } else null
        val folders = metadata?.folders?.plus(MailFolder(STARRED, "星标邮件", 0, 0)) ?: screen.value.folders
        val primary = folders.firstOrNull { it.id == "1" || it.name == "收件箱" }?.id ?: folders.firstOrNull { it.id != STARRED }?.id
            ?: throw CampusFailure(DomainError.ParseFailure("邮箱未返回收件箱"))
        val folder = requested.takeIf { id -> folders.any { it.id == id } } ?: primary
        val batch = withContext(worker) { repo.page(context, ignore, folder, query, page) }
        val prefix = if (page == 0) emptyList() else screen.value.messages
        val messages = (prefix + batch.messages).distinctBy { it.mailId }
        val next = if (batch.nextPage > page && messages.size > prefix.size) batch.nextPage else -1
        inbox = primary
        if (metadata != null) sentFolder = metadata.sentFolderId
        if (!headlineOnly) {
            if (page == 0) sourcePages.clear()
            batch.messages.forEach { sourcePages.getOrPut(it.mailId) { page } }
        }
        if (folder == inbox && query.isEmpty()) recent = messages.take(20)
        screen.update {
            if (headlineOnly) it.copy(folders = folders, refreshing = false, loading = false)
            else it.copy(folders = folders, folderId = folder, query = if (clear) "" else it.query, remoteQuery = query,
                messages = messages, nextPage = next, loading = false, refreshing = false, fromCache = false, detail = null)
        }
        val old = badge.value
        publish(context, metadata?.accountAddress ?: old.accountAddress, metadata?.totalUnread ?: old.totalUnread)
    }
    private suspend fun mutate(
        context: MailContext, id: String, action: MailChange, ignore: Boolean, automatic: Boolean = false,
    ) {
        val before = screen.value
        val item = before.messages.find { it.mailId == id } ?: before.detail?.envelope?.takeIf { it.mailId == id } ?: return
        screen.value = before.changed(item, action).copy(busy = true, error = null, feedback = "")
        val page = sourcePages[id]
        try {
            withContext(worker) {
                try {
                    repo.mutate(context, ignore, item, action)
                } catch (failure: CampusFailure) {
                    // readmail itself may mark the message read. An opaque mail_mgr reply
                    // is not success or failure: verify the exact row without repeating any POST.
                    if (action != MailChange.READ || page == null ||
                        (failure.error !is DomainError.ParseFailure && failure.error != DomainError.Timeout)) throw failure
                    val fresh = repo.page(context, ignore, before.folderId, before.remoteQuery, page)
                    if (!fresh.confirmsReadChange(item)) throw failure
                }
            }
        }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            val live = screen.value
            val error = (e as? CampusFailure)?.error
            val readOnlyNotice = action == MailChange.READ && error != null &&
                error !is DomainError.AuthExpired && error !is DomainError.VpnConflict
            screen.value = before.copy(query = live.query,
                detail = if (action != MailChange.DELETE && live.detail == null) null else before.detail,
                feedback = if (readOnlyNotice) "已读状态未确认，请刷新邮件列表核对" else "操作未确认，已还原显示，请刷新核对")
            // A delivered body is still readable. Don't turn a flag failure into a
            // failed message load or queue OpenMessage (including its write) for VPN retry.
            if (automatic && readOnlyNotice) return
            if (automatic && error is DomainError.VpnConflict) {
                screen.update { it.copy(error = error) }
                return
            }
            throw e
        }
        recent = MailUiState(messages = recent).changed(item, action).messages
        val delta = when (action) {
            MailChange.STAR -> 0
            MailChange.READ -> if (item.isUnread) -1 else 1
            MailChange.DELETE -> if (item.isUnread) -1 else 0
        }
        screen.update { it.copy(busy = false) }
        publish(context, badge.value.accountAddress, (badge.value.totalUnread + delta).coerceAtLeast(0))
    }
    private suspend fun publish(context: MailContext, address: String, unread: Int) {
        val now = Clock.System.now().toEpochMilliseconds()
        badge.value = MailHeadlineSnapshot(address, unread, recent.take(2), false, true, now)
        val snapshot = MailCache(context.scope ?: mailExpired(), screen.value.folders, inbox, unread, recent, now)
        withContext(worker) { repo.save(context, snapshot) }
    }
}
