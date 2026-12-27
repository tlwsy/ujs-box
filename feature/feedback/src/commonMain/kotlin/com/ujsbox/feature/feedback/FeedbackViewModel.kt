package com.ujsbox.feature.feedback

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ujsbox.core.common.ModuleAvailability
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*

class FeedbackViewModel(private val monitor: FeedbackReplyMonitor) : ViewModel() {
    private val store = monitor.store
    private val events = Channel<FeedbackUiEvent>(Channel.UNLIMITED)
    private val scope = CoroutineScope(viewModelScope.coroutineContext + Dispatchers.Default)
    private val localError = MutableStateFlow<FeedbackError?>(null)
    private val error = combine(localError, monitor.problem) { local, remote -> local ?: remote }
    private val info = MutableStateFlow<FeedbackDeviceInfo?>(null)
    private val submitting = MutableStateFlow(false)
    private val enqueued = MutableStateFlow<String?>(null)
    private val selected = MutableStateFlow<String?>(null)
    private val followUp = MutableStateFlow("")
    val relaySettings = store.settings.asStateFlow()
    val summaryState = monitor.state
    val listState: StateFlow<FeedbackListUiState> = combine(
        monitor.entry.availability, store.ready, store.records, monitor.refreshing, error,
    ) { availability, ready, data, busy, issue ->
        when {
            availability is ModuleAvailability.Maintenance -> FeedbackListUiState.Maintenance(availability.notice)
            data.tickets.isNotEmpty() -> FeedbackListUiState.Content(data.tickets, busy, issue)
            issue != null -> FeedbackListUiState.Error(issue)
            !ready || busy -> FeedbackListUiState.Loading
            else -> FeedbackListUiState.Empty
        }
    }.stateIn(scope, SharingStarted.Eagerly, FeedbackListUiState.Loading)

    private fun compose(draft: FeedbackDraft, device: FeedbackDeviceInfo?, settings: FeedbackRelaySettingsState,
                        busy: Boolean, id: String?, issue: FeedbackError?) = FeedbackComposerUiState(
        draft, device, draft.validation(), busy, settings.relayConfigured, settings.fallbackGitHubUrl, id, issue,
    )
    val composerState: StateFlow<FeedbackComposerUiState> = combine(
        store.draft, info, relaySettings, submitting, enqueued,
    ) { draft, device, settings, busy, id -> compose(draft, device, settings, busy, id, null) }
        .combine(error) { state, issue -> state.copy(error = issue) }
        .stateIn(scope, SharingStarted.Eagerly, compose(store.draft.value, null, relaySettings.value, false, null, null))

    val detailState: StateFlow<FeedbackDetailUiState?> = combine(
        selected, store.records, followUp, monitor.refreshing, error,
    ) { id, records, text, busy, issue ->
        id?.let {
            val ticket = records.ticket(it)
            FeedbackDetailUiState(ticket, text, busy, issue ?: FeedbackError.NOT_FOUND.takeIf { ticket == null && !busy })
        }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    init {
        scope.launch {
            for (event in events) {
                try {
                    store.load()
                    localError.value = null
                    handle(event)
                } catch (failure: FeedbackFailure) {
                    localError.value = failure.error
                }
            }
        }
    }

    fun onEvent(event: FeedbackUiEvent) {
        events.trySend(if (event is FeedbackUiEvent.AddAttachment) event.copy(bytes = event.bytes.copyOf()) else event)
    }
    fun setDebugRelayBaseUrl(url: String?) = onEvent(FeedbackUiEvent.SetDebugRelayBaseUrl(url))
    suspend fun localAttachmentBytes(attachmentId: String): ByteArray? = withContext(Dispatchers.Default) {
        try {
            store.bytes(attachmentId)
        } catch (failure: FeedbackFailure) {
            localError.value = failure.error
            null
        }
    }

    private suspend fun handle(event: FeedbackUiEvent) {
        when (event) {
            FeedbackUiEvent.LoadInitial -> monitor.schedule(source = FeedbackSyncSource.FOREGROUND_AUTO)
            FeedbackUiEvent.Refresh -> monitor.schedule()
            FeedbackUiEvent.NetworkRestored -> monitor.schedule(source = FeedbackSyncSource.NETWORK_RESTORED)
            is FeedbackUiEvent.SetCategory -> store.edit { it.copy(category = event.category) }
            is FeedbackUiEvent.SetTitle -> store.edit { it.copy(title = event.title.take(121)) }
            is FeedbackUiEvent.SetDescription -> store.edit { it.copy(description = event.description.take(5001)) }
            is FeedbackUiEvent.SetIncludeDeviceInfo -> store.edit { it.copy(includeDeviceInfo = event.include) }
            is FeedbackUiEvent.SetDeviceInfo -> info.value = safeDevice(event.info)
            is FeedbackUiEvent.AddAttachment -> store.add(event.bytes, event.contentType)
            is FeedbackUiEvent.RemoveAttachment -> store.edit { draft ->
                draft.copy(attachments = draft.attachments.filterNot { it.attachmentId == event.attachmentId })
            }
            FeedbackUiEvent.ClearDraft -> store.edit { FeedbackDraft() }
            FeedbackUiEvent.Submit -> {
                submitting.value = true
                try {
                    enqueued.value = store.enqueue(info.value)
                    monitor.schedule()
                } finally {
                    submitting.value = false
                }
            }
            is FeedbackUiEvent.OpenDetail -> {
                selected.value = event.id
                followUp.value = ""
                if (store.records.value.ticket(event.id) == null) monitor.schedule()
                else store.change(event.id) { it.copy(hasUnreadUpdates = false, unreadReplyCount = 0) }
            }
            FeedbackUiEvent.CloseDetail -> {
                selected.value = null
                followUp.value = ""
            }
            is FeedbackUiEvent.RetrySubmission, is FeedbackUiEvent.RetryAttachmentUpload,
            is FeedbackUiEvent.SubmitWithoutFailedAttachments, is FeedbackUiEvent.RetryFollowUpComment -> monitor.schedule(event)
            is FeedbackUiEvent.SetFollowUpText -> followUp.value = event.text.take(2001)
            FeedbackUiEvent.SendFollowUpComment -> {
                val id = selected.value ?: fail(FeedbackError.NOT_FOUND)
                val body = followUp.value.trim()
                if (body.length !in 1..2000) fail(FeedbackError.INVALID_INPUT)
                store.change(id) {
                    if (it.isSpam) fail(FeedbackError.REJECTED)
                    it.copy(pendingComments = it.pendingComments + FeedbackPendingComment(uid(), body, nowMillis()))
                }
                followUp.value = ""
                monitor.schedule()
            }
            is FeedbackUiEvent.SetDebugRelayBaseUrl -> {
                monitor.setEndpoint(event.url)
                selected.value = null
                followUp.value = ""
                monitor.schedule()
            }
        }
    }
}
