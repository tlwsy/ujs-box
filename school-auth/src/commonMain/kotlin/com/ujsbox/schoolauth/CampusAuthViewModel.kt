package com.ujsbox.schoolauth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ujsbox.core.common.DomainError
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

sealed interface CampusAuthUiState {
    data class SignedOut(val savedStudentId: String, val networkMode: CampusNetworkMode, val noticeMessage: String?) : CampusAuthUiState
    data class SigningIn(val studentId: String, val networkMode: CampusNetworkMode) : CampusAuthUiState
    data class CaptchaRequired(val studentId: String, val networkMode: CampusNetworkMode, val captchaImageUrl: String?, val message: String) : CampusAuthUiState
    data class WebLoginRequired(val studentId: String, val networkMode: CampusNetworkMode, val loginUrl: String,
        val viaWebVpn: Boolean, val message: String) : CampusAuthUiState
    data class Authenticated(val studentId: String, val networkMode: CampusNetworkMode) : CampusAuthUiState
    data class VpnConflict(val error: DomainError.VpnConflict, val networkMode: CampusNetworkMode) : CampusAuthUiState
    data class Error(val error: DomainError, val networkMode: CampusNetworkMode) : CampusAuthUiState
}
enum class CampusAuthPreset { SIGNED_OUT, SIGNING_IN, CAPTCHA_REQUIRED, WEB_LOGIN_REQUIRED, AUTHENTICATED, VPN_CONFLICT, ERROR }
sealed interface CampusAuthUiEvent {
    class SubmitLogin(val studentId: String, val password: String, val rememberAccount: Boolean, val captchaCode: String?) : CampusAuthUiEvent
    data class OpenWebLogin(val studentId: String, val rememberAccount: Boolean) : CampusAuthUiEvent
    class CompleteWebLogin(val studentId: String, val rememberAccount: Boolean, val viaWebVpn: Boolean,
        val landingUrl: String, val cookies: List<SyncedWebCookie>) : CampusAuthUiEvent {
        override fun toString() = "CompleteWebLogin([REDACTED])"
    }
    data object CancelWebLogin : CampusAuthUiEvent
    data class SelectNetworkMode(val mode: CampusNetworkMode) : CampusAuthUiEvent
    data object RetryAfterVpnConflict : CampusAuthUiEvent
    data object IgnoreVpnConflictAndRetry : CampusAuthUiEvent
    data object SignOut : CampusAuthUiEvent
    data object RefreshSession : CampusAuthUiEvent
    data class DebugSetState(val preset: CampusAuthPreset) : CampusAuthUiEvent
}
class CampusAuthViewModel(private val repository: CampusAuthRepository) : ViewModel() {
    private val preview = MutableStateFlow<CampusAuthUiState?>(null)
    val state: StateFlow<CampusAuthUiState> = combine(repository.authUiState, preview) { real, debug -> debug ?: real }
        .stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, repository.authUiState.value)
    val sessionDiagnostics: StateFlow<CampusSessionDiagnosticsUiState> = repository.sessionDiagnostics.stateIn(
        viewModelScope + Dispatchers.Default,
        SharingStarted.WhileSubscribed(replayExpirationMillis = 0),
        CampusSessionDiagnosticsUiState.Loading,
    )
    private var operation: Job? = null
    private var retry: CampusAuthUiEvent? = null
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
    /** Dispatch from the native UI thread. Serialize cancellation before starting the next intent. */
    fun onEvent(event: CampusAuthUiEvent) {
        val previous = operation
        previous?.cancel()
        operation = viewModelScope.launch(Dispatchers.Default) {
            previous?.join()
            preview.value = null
            val pending = retry
            retry = null
            when (event) {
                is CampusAuthUiEvent.SubmitLogin, is CampusAuthUiEvent.OpenWebLogin -> login(event, false)
                is CampusAuthUiEvent.CompleteWebLogin -> repository.completeWebLogin(event.studentId, event.rememberAccount,
                    event.viaWebVpn, event.landingUrl, event.cookies)
                CampusAuthUiEvent.CancelWebLogin -> repository.cancelWebLogin()
                is CampusAuthUiEvent.SelectNetworkMode -> repository.setNetworkMode(event.mode)
                CampusAuthUiEvent.RetryAfterVpnConflict, CampusAuthUiEvent.IgnoreVpnConflictAndRetry -> {
                    if (repository.authUiState.value is CampusAuthUiState.VpnConflict) {
                        if (pending != null) login(pending, event == CampusAuthUiEvent.IgnoreVpnConflictAndRetry)
                        else if (event == CampusAuthUiEvent.IgnoreVpnConflictAndRetry) repository.restoreSessionIgnoringVpnConflict()
                        else repository.restoreSession()
                    }
                }
                CampusAuthUiEvent.SignOut -> repository.signOut()
                CampusAuthUiEvent.RefreshSession -> repository.restoreSession()
                is CampusAuthUiEvent.DebugSetState -> preview.value = preset(event.preset, repository.networkMode.value)
            }
        }
    }
    private suspend fun login(event: CampusAuthUiEvent, ignore: Boolean) {
        // A conflict can be observed and retried before the repository call returns.
        retry = event
        try {
            when (event) {
                is CampusAuthUiEvent.SubmitLogin -> repository.login(event.studentId, event.password, event.rememberAccount, event.captchaCode, ignore)
                is CampusAuthUiEvent.OpenWebLogin -> repository.openWebLogin(event.studentId, event.rememberAccount, ignore)
                else -> error("Unexpected login intent")
            }
        } finally {
            if (retry === event && repository.authUiState.value !is CampusAuthUiState.VpnConflict) retry = null
        }
    }
    suspend fun loadCaptchaImage(): ByteArray? = repository.loadCaptchaImage()
    override fun onCleared() { retry = null }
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
