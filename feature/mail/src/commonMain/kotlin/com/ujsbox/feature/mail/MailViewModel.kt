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
    private val plan = MutableStateFlow<MailWebLaunchPlan?>(null)
    val webmailPlan = plan.asStateFlow()
    private var owner: MailContext? = null
    private var operation: Job? = null
    private var inbox = ""
    private var recent = emptyList<MailEnvelope>()
    private var preparingWebmail = false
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
                preparingWebmail = false
                plan.value = null
                inbox = ""
                recent = emptyList()
                searching = false
                retry = null
                screen.value = MailUiState(loading = next.active)
                badge.value = MailHeadlineSnapshot()
                runOperation(MailUiEvent.Refresh(false)) {
                    val cached = withContext(worker) { repo.restore(next) }
                    if (!next.active && !next.offline) {
                        screen.value = MailUiState(error = DomainError.AuthExpired("请登录校园账号"))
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
    fun openWebmail(reply: Boolean) = onEvent(MailUiEvent.OpenWebmail(reply))
    fun dismissWebmail() = onEvent(MailUiEvent.DismissWebmail)
    fun dismissFeedback() = onEvent(MailUiEvent.DismissFeedback)

    fun onEvent(event: MailUiEvent) = dispatch(event, (event as? MailUiEvent.Refresh)?.ignore == true)

    // The VPN override is captured by this single intent, never stored on the model.
    private fun dispatch(event: MailUiEvent, ignore: Boolean) {
        val before = screen.value
        when (event) {
            MailUiEvent.DismissWebmail -> {
                if (preparingWebmail) {
                    operation?.cancel()
                    preparingWebmail = false
                    screen.update { it.copy(busy = false) }
                }
                if (retry is MailUiEvent.OpenWebmail) retry = null
                plan.value = null
                return
            }
            MailUiEvent.DismissFeedback -> { screen.value = before.copy(feedback = ""); return }
            MailUiEvent.CloseMessage -> {
                if (before.detailLoading) operation?.cancel()
                if (retry is MailUiEvent.OpenMessage) retry = null
                screen.value = before.copy(detail = null, detailLoading = false)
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
        if (operation?.isActive == true) return
        val context = owner ?: return
        if (context != repo.current()) return
        if (!context.active) {
            screen.value = before.copy(error = DomainError.AuthExpired("请重新连接校园账号"))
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
                    if (envelope.isUnread) mutate(context, envelope.mailId, MailChange.READ, ignore)
                }
                is MailUiEvent.ToggleRead -> mutate(context, event.id, MailChange.READ, ignore)
                is MailUiEvent.ToggleStar -> mutate(context, event.id, MailChange.STAR, ignore)
                is MailUiEvent.DeleteMessage -> mutate(context, event.id, MailChange.DELETE, ignore)
                is MailUiEvent.OpenWebmail -> {
                    val replyTo = if (event.reply) before.detail?.envelope?.mailId ?: return@runOperation else null
                    preparingWebmail = true
                    screen.update { it.copy(busy = true, error = null) }
                    val launch = withContext(worker) { repo.launch(context, ignore, replyTo) }
                    preparingWebmail = false
                    screen.update { it.copy(busy = false) }
                    plan.value = launch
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
                preparingWebmail = false
                val error = (e as? CampusFailure)?.error ?: DomainError.Unknown("邮箱或安全存储暂不可用")
                if (error is DomainError.VpnConflict && event !is MailUiEvent.DeleteMessage &&
                    event !is MailUiEvent.ToggleStar && event !is MailUiEvent.ToggleRead) retry = event
                screen.update { it.copy(error = error, loading = false, refreshing = false, busy = false, detailLoading = false) }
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
        if (folder == inbox && query.isEmpty()) recent = messages.take(20)
        screen.update {
            if (headlineOnly) it.copy(folders = folders, refreshing = false, loading = false)
            else it.copy(folders = folders, folderId = folder, query = if (clear) "" else it.query, remoteQuery = query,
                messages = messages, nextPage = next, loading = false, refreshing = false, fromCache = false, detail = null)
        }
        val old = badge.value
        publish(context, metadata?.accountAddress ?: old.accountAddress, metadata?.totalUnread ?: old.totalUnread)
    }
    private suspend fun mutate(context: MailContext, id: String, action: MailChange, ignore: Boolean) {
        val before = screen.value
        val item = before.messages.find { it.mailId == id } ?: before.detail?.envelope?.takeIf { it.mailId == id } ?: return
        screen.value = before.changed(item, action).copy(busy = true, error = null)
        try { withContext(worker) { repo.mutate(context, ignore, item, action) } }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            val live = screen.value
            screen.value = before.copy(query = live.query,
                detail = if (action != MailChange.DELETE && live.detail == null) null else before.detail,
                feedback = "操作未确认，已还原显示，请刷新核对")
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
