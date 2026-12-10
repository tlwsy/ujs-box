package com.ujsbox.schoolauth

import com.ujsbox.core.network.NetworkSignal
import kotlinx.coroutines.flow.*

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
interface CampusAuthRepository { val state: StateFlow<CampusAuthSessionState>; fun signOut() }
class StubCampusAuthRepository : CampusAuthRepository {
    private val session = MutableStateFlow<CampusAuthSessionState>(CampusAuthSessionState.SignedOut)
    override val state = session.asStateFlow()
    override fun signOut() { session.value = CampusAuthSessionState.SignedOut }
}
