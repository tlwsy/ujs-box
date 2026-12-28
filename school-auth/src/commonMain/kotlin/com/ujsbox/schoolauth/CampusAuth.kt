package com.ujsbox.schoolauth

import com.ujsbox.core.network.NetworkSignal
import kotlinx.coroutines.flow.*
import kotlin.native.HiddenFromObjC

enum class CampusReachabilityResult { REACHABLE, UNREACHABLE, INCONCLUSIVE }
enum class VpnConflictVerdict { CLEAR, POSSIBLE_CONFLICT, UNREACHABLE, INCONCLUSIVE, IGNORED }
class VpnConflictException(val canIgnore: Boolean) : Exception("Campus service unreachable while VPN or proxy is active")
class VpnConflictProbe {
    fun assess(reachability: CampusReachabilityResult, signal: NetworkSignal, ignoreConflict: Boolean): VpnConflictVerdict = when {
        reachability == CampusReachabilityResult.REACHABLE -> VpnConflictVerdict.CLEAR
        reachability == CampusReachabilityResult.INCONCLUSIVE -> VpnConflictVerdict.INCONCLUSIVE
        !signal.hasActiveVpnTransport && !signal.hasSystemProxy -> VpnConflictVerdict.UNREACHABLE
        ignoreConflict -> VpnConflictVerdict.IGNORED
        else -> VpnConflictVerdict.POSSIBLE_CONFLICT
    }
}
interface WebVpnUrlRewriter { fun rewrite(campusUrl: String): String }
sealed interface CampusAuthSessionState {
    data object SignedOut : CampusAuthSessionState
    data object Authenticated : CampusAuthSessionState
    data object Expired : CampusAuthSessionState
}

interface CampusAuthRepository {
    val state: StateFlow<CampusAuthSessionState>
    /** Collect or call first() for a hydrated scope. Until then value is a memory-only snapshot and may be null. */
    val cacheScope: StateFlow<String?>
    // Unlike a timetable profile, private inbox data cannot survive a new unidentified web login.
    val privateCacheScope: StateFlow<String?> get() = cacheScope
    val authUiState: StateFlow<CampusAuthUiState>
    // Native consumers subscribe to the lifecycle-bound StateFlow on CampusAuthViewModel only.
    @OptIn(kotlin.experimental.ExperimentalObjCRefinement::class)
    @HiddenFromObjC
    val sessionDiagnostics: Flow<CampusSessionDiagnosticsUiState> get() = flowOf(CampusSessionDiagnosticsUiState.Empty)
    val networkMode: StateFlow<CampusNetworkMode>
    val sessionRoute: CampusNetworkMode get() = networkMode.value
    @Throws(Exception::class)
    suspend fun revalidateSession(expectedScope: String, expectedMode: CampusNetworkMode, ignoreVpnConflict: Boolean)
    suspend fun setNetworkMode(mode: CampusNetworkMode)
    @Throws(Exception::class)
    suspend fun savedStudentId(): String
    suspend fun login(studentId: String, password: String, rememberAccount: Boolean, captchaCode: String?, ignoreVpnConflict: Boolean = false)
    suspend fun openWebLogin(studentId: String, rememberAccount: Boolean, ignoreVpnConflict: Boolean = false)
    suspend fun completeWebLogin(studentId: String, rememberAccount: Boolean, viaWebVpn: Boolean, landingUrl: String,
        capturedCookies: List<SyncedWebCookie>, ignoreVpnConflict: Boolean = false)
    suspend fun cancelWebLogin()
    suspend fun restoreSession()
    suspend fun restoreSessionIgnoringVpnConflict()
    suspend fun loadCaptchaImage(): ByteArray?
    suspend fun signOut()
}
class StubCampusAuthRepository : CampusAuthRepository {
    private val session = MutableStateFlow<CampusAuthSessionState>(CampusAuthSessionState.SignedOut)
    private val mode = MutableStateFlow(CampusNetworkMode.AUTO)
    private val ui = MutableStateFlow<CampusAuthUiState>(CampusAuthUiState.SignedOut("", mode.value, null))
    override val cacheScope = MutableStateFlow<String?>(null).asStateFlow()
    override val state = session.asStateFlow()
    override val networkMode = mode.asStateFlow()
    override val authUiState = ui.asStateFlow()
    override suspend fun savedStudentId() = ""
    override suspend fun setNetworkMode(mode: CampusNetworkMode) { this.mode.value = mode; signOut() }
    override suspend fun login(studentId: String, password: String, rememberAccount: Boolean, captchaCode: String?, ignoreVpnConflict: Boolean) {
        ui.value = CampusAuthUiState.Error(com.ujsbox.core.common.DomainError.NetworkUnavailable, mode.value)
    }
    override suspend fun openWebLogin(studentId: String, rememberAccount: Boolean, ignoreVpnConflict: Boolean) {
        ui.value = CampusAuthUiState.Error(com.ujsbox.core.common.DomainError.NetworkUnavailable, mode.value)
    }
    override suspend fun completeWebLogin(studentId: String, rememberAccount: Boolean, viaWebVpn: Boolean, landingUrl: String,
        capturedCookies: List<SyncedWebCookie>, ignoreVpnConflict: Boolean) = openWebLogin(studentId, rememberAccount, ignoreVpnConflict)
    override suspend fun cancelWebLogin() = signOut()
    override suspend fun restoreSessionIgnoringVpnConflict() = restoreSession()
    override suspend fun restoreSession() = signOut()
    override suspend fun revalidateSession(expectedScope: String, expectedMode: CampusNetworkMode, ignoreVpnConflict: Boolean) {
        throw CampusFailure(com.ujsbox.core.common.DomainError.NetworkUnavailable)
    }
    override suspend fun loadCaptchaImage(): ByteArray? = null
    override suspend fun signOut() { session.value = CampusAuthSessionState.SignedOut; ui.value = CampusAuthUiState.SignedOut("", mode.value, null) }
}
