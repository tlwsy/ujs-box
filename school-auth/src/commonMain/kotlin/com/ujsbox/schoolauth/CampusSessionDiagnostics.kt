package com.ujsbox.schoolauth

import com.ujsbox.core.common.DomainError
import com.ujsbox.core.network.SecureCookiesStorage
import com.ujsbox.core.network.StoredCookieTiming
import io.ktor.http.Url
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*

/** Local, read-only summary. A zero timestamp means no observation, not the Unix epoch. */
sealed interface CampusSessionDiagnosticsUiState {
    data object Loading : CampusSessionDiagnosticsUiState
    data object Empty : CampusSessionDiagnosticsUiState
    data object Error : CampusSessionDiagnosticsUiState
    data class Content(
        val statusText: String,
        val lastVerifiedAtMillis: Long,
        val lastCookieUpdateAtMillis: Long,
        val localLifetimeText: String,
        val lastFailureText: String,
        val lastFailureAtMillis: Long,
    ) : CampusSessionDiagnosticsUiState
}

/** Keep the history in memory, independent of UI previews and the exportable log. */
internal class CampusSessionMonitor(
    private val cookies: SecureCookiesStorage,
    private val address: (CampusNetworkMode) -> Url,
) {
    private data class History(
        val verifiedAt: Long = 0L,
        val route: CampusNetworkMode? = null,
        val cookieUpdatedAt: Long = 0L,
        val failure: String = "",
        val failedAt: Long = 0L,
    )
    private val history = MutableStateFlow(History())
    private fun now() = Clock.System.now().toEpochMilliseconds()
    fun reset() { history.value = History() }

    suspend fun verified(route: CampusNetworkMode): Long? {
        // Retain the last observation even after a subsequent rejection clears the jar.
        val timing = try { cookies.timingFor(address(route), "CASTGC") }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { null } // Unavailable metadata must not turn a successful login into a failure.
        history.value = history.value.copy(verifiedAt = now(), route = route,
            cookieUpdatedAt = timing?.serverUpdatedAtMillis ?: 0L)
        return timing?.remainingMillis
    }

    private fun failed(reason: String) {
        history.value = history.value.copy(failure = reason, failedAt = now())
    }
    fun expired(rejectedByCas: Boolean) = failed(if (rejectedByCas) "统一认证要求重新登录" else "本地认证凭据缺失或已过期")

    // Never pass exception messages, page bodies, login identifiers or raw server errors into the UI.
    suspend fun observeFailures(block: suspend () -> Unit) {
        try { block() }
        catch (cancel: CancellationException) { throw cancel }
        catch (e: Exception) {
            val error = (e as? CampusFailure)?.error
            failed(when {
                e is VpnConflictException || error is DomainError.VpnConflict -> "可能存在 VPN 或代理冲突"
                error is DomainError.NetworkUnavailable -> "网络不可用"
                error is DomainError.Timeout -> "连接超时"
                error is DomainError.HttpFailure -> "校内服务异常（HTTP ${error.statusCode}）"
                error is DomainError.ParseFailure -> "无法识别认证响应"
                error is DomainError.AuthExpired -> "统一认证未通过"
                else -> "认证或安全存储暂不可用"
            })
            throw e
        }
    }

    // This cold ticker runs only while the developer panel is observing. It never sends a probe.
    private val ticks = flow {
        while (true) { emit(Unit); delay(30_000L) }
    }

    fun snapshots(session: StateFlow<CampusAuthSessionState>, mode: StateFlow<CampusNetworkMode>): Flow<CampusSessionDiagnosticsUiState> =
        combine(history, session, mode, cookies.changes, ticks) { record, state, selected, _, _ ->
            if (state == CampusAuthSessionState.SignedOut && record == History()) return@combine CampusSessionDiagnosticsUiState.Empty
            val route = if (selected == CampusNetworkMode.AUTO) record.route ?: CampusNetworkMode.CAMPUS_DIRECT else selected
            val gateway = route == CampusNetworkMode.WEBVPN
            val timing = try { cookies.timingFor(address(route), "CASTGC") }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { return@combine CampusSessionDiagnosticsUiState.Error }
            val status = when (state) {
                CampusAuthSessionState.SignedOut -> "未登录"
                CampusAuthSessionState.Expired -> "会话已过期"
                CampusAuthSessionState.Authenticated -> when {
                    timing?.remainingMillis == 0L -> "本地凭据已过期，待校验"
                    record.failedAt > record.verifiedAt -> "最近校验失败，保留原会话"
                    gateway -> "已认证 · WebVPN"
                    else -> "已认证 · 校园直连"
                }
            }
            CampusSessionDiagnosticsUiState.Content(
                statusText = status,
                lastVerifiedAtMillis = record.verifiedAt,
                lastCookieUpdateAtMillis = timing?.serverUpdatedAtMillis ?: record.cookieUpdatedAt.takeIf { record.route == route } ?: 0L,
                localLifetimeText = lifetime(timing, gateway),
                lastFailureText = record.failure,
                lastFailureAtMillis = record.failedAt,
            )
        }.distinctUntilChanged()

    private fun lifetime(timing: StoredCookieTiming?, gateway: Boolean): String {
        if (timing == null) return if (gateway) "网关未提供认证期限" else "无本地认证凭据"
        val remaining = timing.remainingMillis ?: return "仅本次会话，未指定期限"
        if (remaining <= 0) return "已过期"
        val minutes = remaining / 60_000L
        return when {
            minutes == 0L -> "不足 1 分钟"
            minutes < 60L -> "$minutes 分钟"
            minutes < 1440L -> "${minutes / 60} 小时 ${minutes % 60} 分钟"
            else -> "${minutes / 1440} 天 ${minutes / 60 % 24} 小时 ${minutes % 60} 分钟"
        }
    }
}
