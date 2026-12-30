package com.ujsbox.schoolauth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ujsbox.core.common.DomainError
import kotlin.concurrent.Volatile
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

sealed interface CampusAuthUiState {
    data class SignedOut(val savedStudentId: String, val networkMode: CampusNetworkMode, val noticeMessage: String?) : CampusAuthUiState
    data class SigningIn(val studentId: String, val networkMode: CampusNetworkMode) : CampusAuthUiState
    data class CaptchaRequired(val studentId: String, val networkMode: CampusNetworkMode, val captchaImageUrl: String?, val message: String) : CampusAuthUiState
    data class SliderCaptchaRequired(
        val studentId: String,
        val networkMode: CampusNetworkMode,
        val challengeId: String,
        val message: String,
        val isVerifying: Boolean = false,
    ) : CampusAuthUiState
    data class WebLoginRequired(val studentId: String, val networkMode: CampusNetworkMode, val loginUrl: String,
        val viaWebVpn: Boolean, val message: String) : CampusAuthUiState
    data class Authenticated(val studentId: String, val networkMode: CampusNetworkMode) : CampusAuthUiState
    data class VpnConflict(val error: DomainError.VpnConflict, val networkMode: CampusNetworkMode) : CampusAuthUiState
    data class Error(val error: DomainError, val networkMode: CampusNetworkMode) : CampusAuthUiState
}
enum class CampusAuthPreset { SIGNED_OUT, SIGNING_IN, CAPTCHA_REQUIRED, WEB_LOGIN_REQUIRED, AUTHENTICATED, VPN_CONFLICT, ERROR }
sealed interface CampusAuthUiEvent {
    class SubmitLogin(val studentId: String, val password: String, val rememberAccount: Boolean, val captchaCode: String?) : CampusAuthUiEvent {
        override fun toString() = "SubmitLogin([REDACTED])"
    }
    class SaveAutoLoginCredentials(val studentId: String, val password: String, val enableAutoLogin: Boolean,
        val triggerLoginIfNeeded: Boolean) : CampusAuthUiEvent {
        override fun toString() = "SaveAutoLoginCredentials([REDACTED])"
    }
    data class ConfirmPendingAutoLoginSave(val promptId: String, val enableAutoLogin: Boolean) : CampusAuthUiEvent
    data class DiscardPendingAutoLoginSave(val promptId: String) : CampusAuthUiEvent
    data class SetAutoLoginEnabled(val enabled: Boolean) : CampusAuthUiEvent
    data object ClearSavedAutoLoginCredentials : CampusAuthUiEvent
    data object TriggerAutoLogin : CampusAuthUiEvent
    data object DismissAutoLoginPrompt : CampusAuthUiEvent
    data class OpenWebLogin(val studentId: String, val rememberAccount: Boolean) : CampusAuthUiEvent
    class CompleteWebLogin(val studentId: String, val rememberAccount: Boolean, val viaWebVpn: Boolean,
        val landingUrl: String, val cookies: List<SyncedWebCookie>) : CampusAuthUiEvent {
        override fun toString() = "CompleteWebLogin([REDACTED])"
    }
    data object CancelWebLogin : CampusAuthUiEvent
    data class SubmitSliderCaptcha(val challengeId: String, val moveLength: Int) : CampusAuthUiEvent
    data object RefreshSliderCaptcha : CampusAuthUiEvent
    data object CancelSliderCaptcha : CampusAuthUiEvent
    data class SelectNetworkMode(val mode: CampusNetworkMode) : CampusAuthUiEvent
    data object RetryAfterVpnConflict : CampusAuthUiEvent
    data object IgnoreVpnConflictAndRetry : CampusAuthUiEvent
    data object SignOut : CampusAuthUiEvent
    data object RefreshSession : CampusAuthUiEvent
    data class DebugSetState(val preset: CampusAuthPreset) : CampusAuthUiEvent
}
// Only this flag travels with an in-flight login. The retry event itself can contain a password.
internal class CampusLoginLifetime : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<CampusLoginLifetime>
    @Volatile var dismissed = false
}

class CampusAuthViewModel(private val repository: CampusAuthRepository) : ViewModel() {
    private val preview = MutableStateFlow<CampusAuthUiState?>(null)
    val state: StateFlow<CampusAuthUiState> = combine(repository.authUiState, preview) { real, debug -> debug ?: real }
        .stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, repository.authUiState.value)
    val autoLoginStatus: StateFlow<CampusAutoLoginStatus> = combine(repository.autoLoginStatus, preview) { real, debug ->
        when (debug) {
            null -> real
            is CampusAuthUiState.Authenticated -> CampusAutoLoginStatus(hasLoggedInBefore = true, shouldPromptSetup = true)
            else -> CampusAutoLoginStatus()
        }
    }.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, repository.autoLoginStatus.value)
    val sessionDiagnostics: StateFlow<CampusSessionDiagnosticsUiState> = repository.sessionDiagnostics.stateIn(
        viewModelScope + Dispatchers.Default,
        SharingStarted.WhileSubscribed(replayExpirationMillis = 0),
        CampusSessionDiagnosticsUiState.Loading,
    )
    private var operation: Job? = null
    private var settingsWrite = false
    // Only the UI thread selects the slot. The worker can discard its contents, never re-arm a password.
    private class LoginRetry(@Volatile var event: CampusAuthUiEvent? = null) {
        val lifetime = CampusLoginLifetime()
    }
    private var retry = LoginRetry()
    private var foreground: Job? = null

    /** Called on the UI thread by the root lifecycle. Initial restore remains explicit. */
    fun setForeground(active: Boolean) {
        val auth = repository as? DefaultCampusAuthRepository ?: return
        if (!active) {
            foreground?.cancel()
            foreground = null
        } else if (foreground?.isActive != true) {
            foreground = viewModelScope.launch(Dispatchers.Default) {
                auth.state.collectLatest { state ->
                    if (state == CampusAuthSessionState.Authenticated) {
                        while (isActive) {
                            delay(auth.refreshIfDue())
                        }
                    }
                }
            }
        }
    }
    /** Release manual retries and any slider, including a challenge returned after dismissal. */
    fun clearPendingLoginRetry() {
        val event = retry.event
        if (event is CampusAuthUiEvent.SubmitLogin || event is CampusAuthUiEvent.SubmitSliderCaptcha ||
            event == CampusAuthUiEvent.RefreshSliderCaptcha) {
            retry.lifetime.dismissed = true
            retry.event = null
        }
        if (repository.authUiState.value is CampusAuthUiState.SliderCaptchaRequired ||
            event is CampusAuthUiEvent.SubmitSliderCaptcha || event == CampusAuthUiEvent.RefreshSliderCaptcha) {
            onEvent(CampusAuthUiEvent.CancelSliderCaptcha)
        }
    }

    /** Dispatch from the native UI thread. Serialize cancellation before starting the next intent. */
    fun onEvent(event: CampusAuthUiEvent) {
        // A late gesture must not cancel a newer operation before the repository can reject it.
        if (!event.acceptsSliderState(repository.authUiState.value)) return
        // Serialize preference writes in dispatch order without cancelling an in-flight restore.
        val previous = operation
        val write = event.isSettingsWrite()
        if (!write && !settingsWrite) previous?.cancel()
        // Cancellation interrupts verification, but a subsequent gesture must never undo cleanup.
        settingsWrite = write || event == CampusAuthUiEvent.CancelSliderCaptcha
        // Register before dispatch: dismissal can race a queued login or the first conflict emission.
        val slot = when (event) {
            CampusAuthUiEvent.RetryAfterVpnConflict, CampusAuthUiEvent.IgnoreVpnConflictAndRetry -> retry
            is CampusAuthUiEvent.SubmitLogin, is CampusAuthUiEvent.SubmitSliderCaptcha, CampusAuthUiEvent.RefreshSliderCaptcha,
            is CampusAuthUiEvent.OpenWebLogin, CampusAuthUiEvent.TriggerAutoLogin -> LoginRetry(event)
            else -> LoginRetry()
        }
        retry = slot
        operation = viewModelScope.launch(Dispatchers.Default + slot.lifetime) {
            previous?.join()
            preview.value = null
            dispatch(event, slot)
        }
    }

    private suspend fun applySettings(event: CampusAuthUiEvent, slot: LoginRetry) {
        when (event) {
            is CampusAuthUiEvent.SaveAutoLoginCredentials -> {
                repository.saveAutoLoginCredentials(event.studentId, event.password, event.enableAutoLogin, event.triggerLoginIfNeeded)
                if (event.triggerLoginIfNeeded && repository.authUiState.value is CampusAuthUiState.VpnConflict)
                    slot.event = CampusAuthUiEvent.TriggerAutoLogin
            }
            is CampusAuthUiEvent.ConfirmPendingAutoLoginSave ->
                repository.confirmPendingAutoLoginSave(event.promptId, event.enableAutoLogin)
            is CampusAuthUiEvent.DiscardPendingAutoLoginSave -> repository.discardPendingAutoLoginSave(event.promptId)
            is CampusAuthUiEvent.SetAutoLoginEnabled -> repository.setAutoLoginEnabled(event.enabled)
            CampusAuthUiEvent.ClearSavedAutoLoginCredentials -> repository.clearSavedAutoLoginCredentials()
            CampusAuthUiEvent.DismissAutoLoginPrompt -> repository.dismissAutoLoginPrompt()
            else -> error("Unexpected settings intent")
        }
    }

    private suspend fun dispatch(event: CampusAuthUiEvent, slot: LoginRetry) {
        when (event) {
            CampusAuthUiEvent.TriggerAutoLogin,
            is CampusAuthUiEvent.SubmitSliderCaptcha, CampusAuthUiEvent.RefreshSliderCaptcha,
            is CampusAuthUiEvent.SubmitLogin, is CampusAuthUiEvent.OpenWebLogin -> login(event, false, slot)
            CampusAuthUiEvent.CancelSliderCaptcha -> repository.cancelSliderCaptcha()
            is CampusAuthUiEvent.CompleteWebLogin -> repository.completeWebLogin(event.studentId, event.rememberAccount,
                event.viaWebVpn, event.landingUrl, event.cookies)
            CampusAuthUiEvent.CancelWebLogin -> repository.cancelWebLogin()
            is CampusAuthUiEvent.SelectNetworkMode -> repository.setNetworkMode(event.mode)
            CampusAuthUiEvent.RetryAfterVpnConflict, CampusAuthUiEvent.IgnoreVpnConflictAndRetry -> {
                retryLogin(event == CampusAuthUiEvent.IgnoreVpnConflictAndRetry, slot)
            }
            CampusAuthUiEvent.SignOut -> repository.signOut()
            CampusAuthUiEvent.RefreshSession -> repository.restoreSession()
            is CampusAuthUiEvent.DebugSetState -> preview.value = preset(event.preset, repository.networkMode.value)
            is CampusAuthUiEvent.SetAutoLoginEnabled, CampusAuthUiEvent.ClearSavedAutoLoginCredentials,
            is CampusAuthUiEvent.ConfirmPendingAutoLoginSave, is CampusAuthUiEvent.DiscardPendingAutoLoginSave,
            CampusAuthUiEvent.DismissAutoLoginPrompt, is CampusAuthUiEvent.SaveAutoLoginCredentials -> applySettings(event, slot)
        }
    }

    private suspend fun retryLogin(ignore: Boolean, slot: LoginRetry) {
        if (repository.authUiState.value is CampusAuthUiState.VpnConflict) {
            val pending = slot.event
            if (pending != null) login(pending, ignore, slot)
            else if (ignore) repository.restoreSessionIgnoringVpnConflict()
            else repository.restoreSession()
        } else slot.event = null
    }

    private suspend fun login(event: CampusAuthUiEvent, ignore: Boolean, slot: LoginRetry) {
        try {
            when (event) {
                CampusAuthUiEvent.TriggerAutoLogin -> repository.triggerAutoLogin(ignore)
                is CampusAuthUiEvent.SubmitLogin -> repository.login(event.studentId, event.password, event.rememberAccount, event.captchaCode, ignore)
                is CampusAuthUiEvent.SubmitSliderCaptcha -> repository.submitSliderCaptcha(event.challengeId, event.moveLength, ignore)
                CampusAuthUiEvent.RefreshSliderCaptcha -> repository.refreshSliderCaptcha(ignore)
                is CampusAuthUiEvent.OpenWebLogin -> repository.openWebLogin(event.studentId, event.rememberAccount, ignore)
                else -> error("Unexpected login intent")
            }
        } finally {
            if (slot.lifetime.dismissed) withContext(NonCancellable) { repository.cancelSliderCaptcha() }
            if (repository.authUiState.value !is CampusAuthUiState.VpnConflict) slot.event = null
        }
    }
    suspend fun loadCaptchaImage(): ByteArray? = repository.loadCaptchaImage()
    suspend fun loadSliderCaptchaImages(): CampusSliderCaptchaImages? = repository.loadSliderCaptchaImages()
    override fun onCleared() {
        retry.lifetime.dismissed = true
        retry.event = null
        if (repository.authUiState.value is CampusAuthUiState.SliderCaptchaRequired ||
            repository.authUiState.value is CampusAuthUiState.VpnConflict) {
            CoroutineScope(Dispatchers.Default).launch { repository.cancelSliderCaptcha() }
        }
    }
    private fun preset(preset: CampusAuthPreset, mode: CampusNetworkMode): CampusAuthUiState = when (preset) {
        CampusAuthPreset.SIGNED_OUT -> CampusAuthUiState.SignedOut("", mode, null)
        CampusAuthPreset.SIGNING_IN -> CampusAuthUiState.SigningIn("示例学号", mode)
        CampusAuthPreset.CAPTCHA_REQUIRED -> CampusAuthUiState.CaptchaRequired("示例学号", mode, null, "请输入验证码")
        CampusAuthPreset.WEB_LOGIN_REQUIRED -> CampusAuthUiState.WebLoginRequired("", mode, "https://pass.ujs.edu.cn/cas/login", false, "请在官方页面完成登录")
        CampusAuthPreset.AUTHENTICATED -> CampusAuthUiState.Authenticated("示例学号", mode)
        CampusAuthPreset.VPN_CONFLICT -> CampusAuthUiState.VpnConflict(DomainError.VpnConflict("请检查 VPN", true), mode)
        CampusAuthPreset.ERROR -> CampusAuthUiState.Error(DomainError.NetworkUnavailable, mode)
    }
}

private fun CampusAuthUiEvent.acceptsSliderState(state: CampusAuthUiState): Boolean {
    if (this !is CampusAuthUiEvent.SubmitSliderCaptcha && this != CampusAuthUiEvent.RefreshSliderCaptcha) return true
    val ready = state is CampusAuthUiState.SliderCaptchaRequired && !state.isVerifying
    return ready && (this !is CampusAuthUiEvent.SubmitSliderCaptcha ||
        (state.challengeId == challengeId && moveLength in 0..278))
}

private fun CampusAuthUiEvent.isSettingsWrite() = when (this) {
    is CampusAuthUiEvent.SetAutoLoginEnabled, CampusAuthUiEvent.ClearSavedAutoLoginCredentials,
    is CampusAuthUiEvent.ConfirmPendingAutoLoginSave, is CampusAuthUiEvent.DiscardPendingAutoLoginSave,
    CampusAuthUiEvent.DismissAutoLoginPrompt, is CampusAuthUiEvent.SaveAutoLoginCredentials -> true
    else -> false
}
