package com.ujsbox.feature.parcel

import com.ujsbox.feature.parcel.ParcelUiState.Content
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

internal class ParcelOfficialSyncCoordinator(
    private val scope: CoroutineScope,
    private val screen: MutableStateFlow<ParcelUiState>,
    private val repository: ParcelRepository,
    private val nativeGateway: ParcelNativeGateway,
    private val nowEpochMillis: () -> Long,
) {
    private var officialSyncJob: Job? = null
    private var inTransitRefreshJob: Job? = null
    private var silentParcelsToken = 0L
    private var pendingSilentParcelsToken: Long? = null
    private var pendingSilentParcelsIsManual = false

    internal fun cancelSync() {
        officialSyncJob?.cancel()
        inTransitRefreshJob?.cancel()
    }

    internal fun invalidateSilentResult() {
        pendingSilentParcelsToken = null
    }

    internal fun sync(silent: Boolean) {
        if (nativeGateway === NoOpParcelNativeGateway) return
        val before = screen.value as? Content ?: return
        if (before.isLoggingOutOfficialSession) return
        cancelSync()
        pendingSilentParcelsToken = null
        pendingSilentParcelsIsManual = !silent
        screen.value = before.copy(
            officialSyncPhase = ParcelOfficialSyncPhase.SYNCING,
            officialSyncMessage = "正在同步待取包裹（含京东入站）…",
        )
        officialSyncJob = scope.launch {
            val result = try {
                nativeGateway.fetchPendingParcels()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ParcelMtopResult.TransientFailure("同步官方包裹失败，正在通过隔离会话重试…")
            }
            ensureActive()
            val latest = screen.value as? Content ?: return@launch
            if (latest.isLoggingOutOfficialSession) return@launch
            when (result) {
                is ParcelMtopResult.Success -> applyOfficialParcelsSuccess(latest, result.value, silent)
                is ParcelMtopResult.SessionExpired -> {
                    screen.value = latest.copy(
                        hasNativeSession = false,
                        officialSyncPhase = ParcelOfficialSyncPhase.LOGIN_REQUIRED,
                        officialSyncMessage = result.reason,
                        inlineNotice = if (silent) latest.inlineNotice else result.reason,
                    )
                }
                is ParcelMtopResult.RiskControlRequired, is ParcelMtopResult.TransientFailure -> {
                    // Silently fall back to in-origin lib-mtop extraction so user never has to open a webpage.
                    val nextToken = ++silentParcelsToken
                    pendingSilentParcelsToken = nextToken
                    screen.value = latest.copy(
                        officialSyncPhase = ParcelOfficialSyncPhase.SYNCING,
                        officialSyncMessage = "正在提取官方待取包裹…",
                        silentParcelsExtractionToken = nextToken,
                    )
                }
            }
        }
    }

    internal fun handleSilentResult(event: ParcelUiEvent.ReportSilentParcelsResult) {
        if (pendingSilentParcelsToken != event.token) return
        pendingSilentParcelsToken = null
        val silent = !pendingSilentParcelsIsManual
        val latest = screen.value as? Content ?: return
        if (latest.isLoggingOutOfficialSession) return

        val parsedResult: ParcelMtopResult<List<OfficialParcelItem>> = when {
            !event.rawMtopJson.isNullOrBlank() ->
                DefaultParcelMtopClient.parseRawParcelsJson(event.rawMtopJson, nowEpochMillis())
            event.failure == ParcelSilentExtractFailure.LOGIN_REQUIRED ->
                ParcelMtopResult.SessionExpired("淘宝登录会话已失效，请重新登录")
            event.failure == ParcelSilentExtractFailure.RISK_CONTROL ->
                ParcelMtopResult.RiskControlRequired("触发淘宝安全验证，请在身份码页完成验证后重试")
            else ->
                ParcelMtopResult.TransientFailure("同步官方待取包裹失败，请检查网络后重试")
        }
        when (parsedResult) {
            is ParcelMtopResult.Success -> applyOfficialParcelsSuccess(latest, parsedResult.value, silent)
            is ParcelMtopResult.SessionExpired -> {
                screen.value = latest.copy(
                    hasNativeSession = false,
                    officialSyncPhase = ParcelOfficialSyncPhase.LOGIN_REQUIRED,
                    officialSyncMessage = parsedResult.reason,
                    inlineNotice = if (silent) latest.inlineNotice else parsedResult.reason,
                )
            }
            is ParcelMtopResult.RiskControlRequired -> {
                screen.value = latest.copy(
                    officialSyncPhase = ParcelOfficialSyncPhase.ERROR,
                    officialSyncMessage = parsedResult.reason,
                    inlineNotice = if (silent) latest.inlineNotice else parsedResult.reason,
                )
            }
            is ParcelMtopResult.TransientFailure -> {
                screen.value = latest.copy(
                    officialSyncPhase = ParcelOfficialSyncPhase.ERROR,
                    officialSyncMessage = parsedResult.reason,
                    inlineError = if (silent) latest.inlineError else parsedResult.reason,
                )
            }
        }
    }

    private fun applyOfficialParcelsSuccess(
        latest: Content,
        items: List<OfficialParcelItem>,
        silent: Boolean,
    ) {
        try {
            repository.replaceOfficialParcels(items)
            repository.setHint(true)
            val refreshed = screen.value as? Content ?: return
            val now = nowEpochMillis()
            val count = items.size
            screen.value = refreshed.copy(
                hasNativeSession = true,
                officialSyncPhase = ParcelOfficialSyncPhase.READY,
                officialSyncMessage = if (count == 0) "已同步，当前驿站无待取包裹" else "已自动提取 $count 件官方待取包裹",
                lastOfficialSyncEpochMillis = now,
                inlineError = null,
                inlineNotice = if (silent) refreshed.inlineNotice else "已同步 $count 件官方待取包裹",
            )
            // Also refresh any tracked IN_TRANSIT waybills so arrived packages upgrade automatically.
            if (!silent && refreshed.inTransitParcels.isNotEmpty()) {
                refreshInTransitWaybillsAsync(refreshed.inTransitParcels.map { it.waybillNo })
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            screen.value = latest.copy(
                officialSyncPhase = ParcelOfficialSyncPhase.ERROR,
                officialSyncMessage = "同步结果保存失败，请重试",
            )
        }
    }

    private fun refreshInTransitWaybillsAsync(waybills: List<String>) {
        inTransitRefreshJob?.cancel()
        val unique = waybills.filter { it.isNotBlank() }.distinct().take(6)
        if (unique.isEmpty()) return
        inTransitRefreshJob = scope.launch {
            for (wb in unique) {
                ensureActive()
                val current = screen.value as? Content ?: return@launch
                if (current.isLoggingOutOfficialSession) return@launch
                try {
                    val res = nativeGateway.searchWaybill(wb)
                    if (res !is ParcelMtopResult.Success || res.value == null) continue
                    // A gateway may finish a request even after logout or a newer sync cancelled us.
                    ensureActive()
                    val latest = screen.value as? Content ?: return@launch
                    if (latest.isLoggingOutOfficialSession) return@launch
                    repository.upsertFromWaybillSearch(res.value, nowEpochMillis())
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Keep the previous snapshot for this waybill and try the next one.
                    continue
                }
            }
        }
    }
}
