package com.ujsbox.feature.parcel

import com.ujsbox.feature.parcel.ParcelIdentityDisplayMode.H5_FALLBACK
import com.ujsbox.feature.parcel.ParcelIdentityDisplayMode.NATIVE
import com.ujsbox.feature.parcel.ParcelNativeIdentityPhase.ERROR_FALLBACK
import com.ujsbox.feature.parcel.ParcelNativeIdentityPhase.EXPIRED
import com.ujsbox.feature.parcel.ParcelNativeIdentityPhase.LOADING
import com.ujsbox.feature.parcel.ParcelNativeIdentityPhase.LOGIN_REQUIRED
import com.ujsbox.feature.parcel.ParcelNativeIdentityPhase.RISK_CONTROL_FALLBACK
import com.ujsbox.feature.parcel.ParcelUiState.Content
import com.ujsbox.feature.parcel.ParcelWebSessionPhase.READY
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

private const val PROACTIVE_REFRESH_THRESHOLD_SECONDS = 10

internal class ParcelIdentityCoordinator(
    private val scope: CoroutineScope,
    private val screen: MutableStateFlow<ParcelUiState>,
    private val repository: ParcelRepository,
    private val nativeGateway: ParcelNativeGateway,
    private val nowEpochMillis: () -> Long,
) {
    private var nativeIdentityFetchJob: Job? = null
    private var nativeIdentityTickerJob: Job? = null
    private var silentIdentityToken = 0L
    private var pendingSilentIdentityToken: Long? = null
    // Existing M1 shells manage foreground visibility themselves until they opt into this event.
    internal var foregroundActive = true

    internal fun fetch(silent: Boolean) {
        if (nativeGateway === NoOpParcelNativeGateway) return
        if (!foregroundActive) return
        val before = screen.value as? Content ?: return
        if (before.isLoggingOutOfficialSession || before.identityDisplayMode != NATIVE ||
            before.activeTab != ParcelTab.IDENTITY_CODE
        ) {
            return
        }
        nativeIdentityFetchJob?.cancel()
        pendingSilentIdentityToken = null
        if (!silent) {
            nativeIdentityTickerJob?.cancel()
            screen.value = before.copy(
                nativeIdentityPhase = LOADING,
                nativeIdentityMessage = "正在获取淘宝动态身份码…",
                nativeIdentity = before.nativeIdentity.takeIf { it.isRenderable } ?: NativeIdentityCodeState(),
                scanCodeVisible = before.nativeIdentity.isRenderable && foregroundActive,
            )
        }
        nativeIdentityFetchJob = scope.launch {
            val result = try {
                nativeGateway.fetchIdentityCode()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ParcelMtopResult.TransientFailure("网络连接异常，正在通过隔离会话重试…")
            }
            val latest = screen.value as? Content ?: return@launch
            if (!foregroundActive || latest.isLoggingOutOfficialSession ||
                latest.activeTab != ParcelTab.IDENTITY_CODE || latest.identityDisplayMode != NATIVE
            ) {
                return@launch
            }
            when (result) {
                is ParcelMtopResult.Success -> applyNativeIdentitySuccess(latest, result.value)
                is ParcelMtopResult.SessionExpired -> {
                    nativeIdentityTickerJob?.cancel()
                    screen.value = latest.copy(
                        hasNativeSession = false,
                        nativeIdentityPhase = LOGIN_REQUIRED,
                        nativeIdentityMessage = result.reason,
                        nativeIdentity = NativeIdentityCodeState(),
                        scanCodeVisible = false,
                        inlineNotice = result.reason,
                    )
                }
                is ParcelMtopResult.RiskControlRequired -> {
                    // Attempt silent in-origin lib-mtop extraction first (handles x5sec/etSign transparently).
                    val nextToken = ++silentIdentityToken
                    pendingSilentIdentityToken = nextToken
                    screen.value = latest.copy(
                        nativeIdentityPhase = if (latest.nativeIdentity.isRenderable && silent) latest.nativeIdentityPhase else LOADING,
                        nativeIdentityMessage = "正在通过淘宝安全会话获取动态身份码…",
                        silentIdentityExtractionToken = nextToken,
                    )
                }
                is ParcelMtopResult.TransientFailure -> {
                    val keepLiveCode = silent && latest.nativeIdentity.isRenderable &&
                        nowEpochMillis() < latest.nativeIdentity.expiresAtEpochMillis
                    if (!keepLiveCode) {
                        val nextToken = ++silentIdentityToken
                        pendingSilentIdentityToken = nextToken
                        screen.value = latest.copy(
                            nativeIdentityPhase = LOADING,
                            nativeIdentityMessage = "正在通过隔离会话重试获取身份码…",
                            silentIdentityExtractionToken = nextToken,
                        )
                    }
                }
            }
        }
    }

    internal fun handleSilentResult(event: ParcelUiEvent.ReportSilentIdentityResult) {
        if (pendingSilentIdentityToken != event.token) return
        pendingSilentIdentityToken = null
        val latest = screen.value as? Content ?: return
        if (!foregroundActive || latest.isLoggingOutOfficialSession ||
            latest.activeTab != ParcelTab.IDENTITY_CODE || latest.identityDisplayMode != NATIVE
        ) {
            return
        }
        val parsedResult: ParcelMtopResult<NativeIdentityPayload> = when {
            !event.rawMtopJson.isNullOrBlank() ->
                DefaultParcelMtopClient.parseRawIdentityJson(event.rawMtopJson, nowEpochMillis())
            event.failure == ParcelSilentExtractFailure.LOGIN_REQUIRED ->
                ParcelMtopResult.SessionExpired("淘宝登录会话已失效，请重新登录")
            event.failure == ParcelSilentExtractFailure.RISK_CONTROL ->
                ParcelMtopResult.RiskControlRequired("触发淘宝安全验证，请点击完成验证后自动恢复")
            else ->
                ParcelMtopResult.TransientFailure("网络连接异常，请检查网络或代理后重试")
        }
        when (parsedResult) {
            is ParcelMtopResult.Success -> applyNativeIdentitySuccess(latest, parsedResult.value)
            is ParcelMtopResult.SessionExpired -> {
                nativeIdentityTickerJob?.cancel()
                screen.value = latest.copy(
                    hasNativeSession = false,
                    nativeIdentityPhase = LOGIN_REQUIRED,
                    nativeIdentityMessage = parsedResult.reason,
                    nativeIdentity = NativeIdentityCodeState(),
                    scanCodeVisible = false,
                    inlineNotice = parsedResult.reason,
                )
            }
            is ParcelMtopResult.RiskControlRequired -> {
                nativeIdentityTickerJob?.cancel()
                screen.value = latest.copy(
                    nativeIdentityPhase = RISK_CONTROL_FALLBACK,
                    nativeIdentityMessage = parsedResult.reason,
                    nativeIdentity = NativeIdentityCodeState(),
                    scanCodeVisible = false,
                    inlineNotice = parsedResult.reason,
                )
            }
            is ParcelMtopResult.TransientFailure -> {
                nativeIdentityTickerJob?.cancel()
                screen.value = latest.copy(
                    nativeIdentityPhase = ERROR_FALLBACK,
                    nativeIdentityMessage = parsedResult.reason,
                    nativeIdentity = NativeIdentityCodeState(),
                    scanCodeVisible = false,
                    inlineError = parsedResult.reason,
                )
            }
        }
    }

    private fun applyNativeIdentitySuccess(latest: Content, payload: NativeIdentityPayload) {
        val now = nowEpochMillis()
        val remaining = ((payload.expiresAtEpochMillis - now) / 1_000L).toInt()
        if (remaining <= 0) {
            // Safety invariant: never render an expired identity code.
            nativeIdentityTickerJob?.cancel()
            screen.value = latest.copy(
                nativeIdentityPhase = EXPIRED,
                nativeIdentityMessage = "动态身份码已过期，请点击刷新获取新码",
                nativeIdentity = NativeIdentityCodeState(isExpired = true),
                scanCodeVisible = false,
            )
            return
        }
        val codeState = NativeIdentityCodeState(
            codeValue = payload.code,
            expiresAtEpochMillis = payload.expiresAtEpochMillis,
            remainingSeconds = remaining,
            refreshIntervalSeconds = payload.refreshIntervalSeconds,
            isExpired = false,
            isExpanded = latest.nativeIdentity.isExpanded,
            lastSyncedAtEpochMillis = payload.fetchedAtEpochMillis,
        )
        screen.value = latest.copy(
            hasNativeSession = true,
            identityDisplayMode = NATIVE,
            nativeIdentityPhase = ParcelNativeIdentityPhase.READY,
            nativeIdentityMessage = null,
            nativeIdentity = codeState,
            scanCodeVisible = true,
            inlineError = null,
        )
        runCatching { repository.setHint(true) }
        startNativeIdentityTicker(payload.expiresAtEpochMillis)
    }

    private fun startNativeIdentityTicker(expiresAtEpochMillis: Long) {
        nativeIdentityTickerJob?.cancel()
        nativeIdentityTickerJob = scope.launch {
            var proactiveRefreshDispatched = false
            while (true) {
                delay(1_000L)
                val latest = screen.value as? Content ?: return@launch
                if (!foregroundActive || latest.isLoggingOutOfficialSession ||
                    latest.identityDisplayMode != NATIVE || latest.activeTab != ParcelTab.IDENTITY_CODE
                ) {
                    return@launch
                }
                val remaining = ((expiresAtEpochMillis - nowEpochMillis()) / 1_000L).toInt()
                if (remaining <= 0) {
                    // Hard safety invariant: immediately erase expired code value from state.
                    screen.value = latest.copy(
                        nativeIdentityPhase = EXPIRED,
                        nativeIdentityMessage = "动态身份码已过期，正在获取新码…",
                        nativeIdentity = NativeIdentityCodeState(isExpired = true),
                        scanCodeVisible = false,
                    )
                    fetch(silent = false)
                    return@launch
                }
                screen.value = latest.copy(
                    nativeIdentity = latest.nativeIdentity.copy(
                        remainingSeconds = remaining,
                        isExpired = false,
                    ),
                    scanCodeVisible = latest.nativeIdentity.codeValue.isNotBlank(),
                )
                if (!proactiveRefreshDispatched && remaining <= PROACTIVE_REFRESH_THRESHOLD_SECONDS) {
                    proactiveRefreshDispatched = true
                    fetch(silent = true)
                }
            }
        }
    }

    internal fun stop() {
        nativeIdentityFetchJob?.cancel()
        nativeIdentityFetchJob = null
        nativeIdentityTickerJob?.cancel()
        nativeIdentityTickerJob = null
        pendingSilentIdentityToken = null
    }

    internal fun computeScanVisibility(
        activeTab: ParcelTab,
        displayMode: ParcelIdentityDisplayMode,
        nativePhase: ParcelNativeIdentityPhase,
        nativeCode: NativeIdentityCodeState,
        webPhase: ParcelWebSessionPhase,
        webVisible: Boolean,
    ): Boolean {
        if (!foregroundActive || activeTab != ParcelTab.IDENTITY_CODE) return false
        return when (displayMode) {
            NATIVE -> nativePhase == ParcelNativeIdentityPhase.READY && nativeCode.isRenderable
            H5_FALLBACK -> webPhase == READY && webVisible
        }
    }
}
