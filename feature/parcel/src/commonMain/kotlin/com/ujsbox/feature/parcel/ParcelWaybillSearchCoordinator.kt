package com.ujsbox.feature.parcel

import com.ujsbox.feature.parcel.ParcelUiState.Content
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

internal class ParcelWaybillSearchCoordinator(
    private val scope: CoroutineScope,
    private val screen: MutableStateFlow<ParcelUiState>,
    private val repository: ParcelRepository,
    private val nativeGateway: ParcelNativeGateway,
    private val nowEpochMillis: () -> Long,
    private val stopNativeIdentityWork: () -> Unit,
) {
    private var waybillSearchJob: Job? = null
    private var silentWaybillToken = 0L
    private var pendingSilentWaybillToken: Long? = null
    private var pendingSilentWaybillQuery: String = ""

    internal fun cancelSearch() {
        waybillSearchJob?.cancel()
    }

    internal fun invalidateSilentResult(clearQuery: Boolean) {
        pendingSilentWaybillToken = null
        if (clearQuery) pendingSilentWaybillQuery = ""
    }

    internal fun search(rawInput: String) {
        val before = screen.value as? Content ?: return
        if (before.isLoggingOutOfficialSession) return
        val clean = ParcelWaybillParser.extractWaybillNo(rawInput)
        if (clean.isEmpty()) {
            screen.value = before.copy(
                activeTab = ParcelTab.PICKUP_CODES,
                waybillSearch = before.waybillSearch.copy(
                    query = rawInput.trim().take(128),
                    phase = ParcelWaybillSearchPhase.ERROR,
                    message = "未识别到有效运单号，请检查输入或粘贴完整快递单号",
                    result = null,
                ),
            )
            return
        }
        if (nativeGateway === NoOpParcelNativeGateway) {
            screen.value = before.copy(
                activeTab = ParcelTab.PICKUP_CODES,
                waybillSearch = before.waybillSearch.copy(
                    query = clean,
                    phase = ParcelWaybillSearchPhase.LOGIN_REQUIRED,
                    message = "登录淘宝账号后即可查询全网运单物流与驿站到站状态",
                    result = null,
                ),
            )
            return
        }
        waybillSearchJob?.cancel()
        pendingSilentWaybillToken = null
        pendingSilentWaybillQuery = clean
        if (before.activeTab != ParcelTab.PICKUP_CODES) {
            stopNativeIdentityWork()
        }
        runCatching { repository.recordRecentWaybill(clean) }
        val updated = screen.value as? Content ?: before
        screen.value = updated.copy(
            activeTab = ParcelTab.PICKUP_CODES,
            nativeIdentity = NativeIdentityCodeState(),
            scanCodeVisible = false,
            inlineError = null,
            waybillSearch = updated.waybillSearch.copy(
                query = clean,
                phase = ParcelWaybillSearchPhase.SEARCHING,
                message = "正在查询运单 $clean 的物流与到站状态…",
                result = null,
            ),
        )
        waybillSearchJob = scope.launch {
            val result = try {
                nativeGateway.searchWaybill(clean)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ParcelMtopResult.TransientFailure("运单查询网络异常，正在通过隔离会话重试…")
            }
            val latest = screen.value as? Content ?: return@launch
            if (latest.isLoggingOutOfficialSession) return@launch
            when (result) {
                is ParcelMtopResult.Success -> applyWaybillSearchSuccess(latest, clean, result.value)
                is ParcelMtopResult.SessionExpired -> {
                    screen.value = latest.copy(
                        hasNativeSession = false,
                        waybillSearch = latest.waybillSearch.copy(
                            query = clean,
                            phase = ParcelWaybillSearchPhase.LOGIN_REQUIRED,
                            message = result.reason,
                            result = null,
                        ),
                    )
                }
                is ParcelMtopResult.RiskControlRequired, is ParcelMtopResult.TransientFailure -> {
                    val nextToken = ++silentWaybillToken
                    pendingSilentWaybillToken = nextToken
                    pendingSilentWaybillQuery = clean
                    screen.value = latest.copy(
                        silentWaybillExtractionToken = nextToken,
                        silentWaybillQuery = clean,
                        waybillSearch = latest.waybillSearch.copy(
                            query = clean,
                            phase = ParcelWaybillSearchPhase.SEARCHING,
                            message = "正在通过淘宝安全会话查询运单物流…",
                        ),
                    )
                }
            }
        }
    }

    internal fun handleSilentResult(event: ParcelUiEvent.ReportSilentWaybillResult) {
        if (pendingSilentWaybillToken != event.token) return
        pendingSilentWaybillToken = null
        val requestedQuery = pendingSilentWaybillQuery
        val latest = screen.value as? Content ?: return
        if (latest.isLoggingOutOfficialSession) return

        val parsed: ParcelMtopResult<WaybillSearchResult?> = when {
            !event.rawMtopJson.isNullOrBlank() ->
                DefaultParcelMtopClient.parseRawWaybillJson(event.rawMtopJson, requestedQuery, nowEpochMillis())
            event.failure == ParcelSilentExtractFailure.LOGIN_REQUIRED ->
                ParcelMtopResult.SessionExpired("淘宝登录会话已失效，请重新登录后再查运单")
            event.failure == ParcelSilentExtractFailure.RISK_CONTROL ->
                ParcelMtopResult.RiskControlRequired("触发淘宝安全验证，完成后自动恢复查单")
            else ->
                ParcelMtopResult.TransientFailure("查询运单失败，请检查网络后重试")
        }
        when (parsed) {
            is ParcelMtopResult.Success -> applyWaybillSearchSuccess(latest, requestedQuery, parsed.value)
            is ParcelMtopResult.SessionExpired -> {
                screen.value = latest.copy(
                    hasNativeSession = false,
                    waybillSearch = latest.waybillSearch.copy(
                        phase = ParcelWaybillSearchPhase.LOGIN_REQUIRED,
                        message = parsed.reason,
                        result = null,
                    ),
                )
            }
            is ParcelMtopResult.RiskControlRequired -> {
                screen.value = latest.copy(
                    waybillSearch = latest.waybillSearch.copy(
                        phase = ParcelWaybillSearchPhase.RISK_CONTROL,
                        message = parsed.reason,
                        result = null,
                    ),
                )
            }
            is ParcelMtopResult.TransientFailure -> {
                screen.value = latest.copy(
                    waybillSearch = latest.waybillSearch.copy(
                        phase = ParcelWaybillSearchPhase.ERROR,
                        message = parsed.reason,
                        result = null,
                    ),
                )
            }
        }
    }

    private fun applyWaybillSearchSuccess(
        latest: Content,
        requestedWaybill: String,
        result: WaybillSearchResult?,
    ) {
        if (result == null) {
            screen.value = latest.copy(
                hasNativeSession = true,
                waybillSearch = latest.waybillSearch.copy(
                    query = requestedWaybill,
                    phase = ParcelWaybillSearchPhase.NOT_FOUND,
                    message = "未查到运单 $requestedWaybill 的物流或驿站记录，可能暂未揽收或单号有误",
                    result = null,
                ),
            )
            return
        }
        runCatching { repository.upsertFromWaybillSearch(result, nowEpochMillis()) }
        val refreshed = screen.value as? Content ?: latest
        val notice = when {
            result.stationParcel != null && !result.isPickedUp ->
                "已到站并加入待取列表：${result.stationParcel.stationName} · ${result.stationParcel.pickupCode}"
            result.isPickedUp ->
                "运单 ${result.waybillNo} 状态：${result.statusLabel}"
            else ->
                "已加入在途快递：${result.courier} · ${result.statusLabel}"
        }
        screen.value = refreshed.copy(
            hasNativeSession = true,
            showPickedUp = refreshed.showPickedUp || result.isPickedUp,
            inlineError = null,
            inlineNotice = notice,
            waybillSearch = refreshed.waybillSearch.copy(
                query = "",
                phase = ParcelWaybillSearchPhase.IDLE,
                message = null,
                result = result,
            ),
        )
    }
}
