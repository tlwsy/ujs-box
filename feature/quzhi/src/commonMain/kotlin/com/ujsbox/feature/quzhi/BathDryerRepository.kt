package com.ujsbox.feature.quzhi

import com.ujsbox.core.common.DomainError
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import kotlin.time.Clock

internal class DryerQuotaExhausted : Exception()

internal class BathDryerRepository(
    private val api: QzxyCloudClient,
    private val accounts: QuzhiAccountRepository,
) {
    private val path = "account/useCode/new"
    internal val revision = accounts.sessionRevision
    internal val state = MutableStateFlow(BathDryer())
    private val lock = Mutex()
    private var owner = -1L
    private var operation = 0L
    private var generating = false
    private var expiresAt = 0L
    internal var clock: Clock = Clock.System
    private fun now() = clock.now().toEpochMilliseconds()

    private fun BathDryer.withoutCandidate() = copy(candidate = null, candidateSeconds = 0)

    suspend fun clear() = lock.withLock {
        operation++
        generating = false
        expiresAt = 0
        state.value = BathDryer()
    }

    suspend fun tick() = lock.withLock {
        val old = state.value
        if (old.candidate == null) return@withLock
        val left = ((expiresAt - now() + 999) / 1000).toInt()
        state.value = if (left in 1..60 && owner == revision.value) old.copy(candidateSeconds = left)
            else old.withoutCandidate()
    }

    private fun JsonObject.flag(key: String): Boolean? = when (text(key)) {
        "1", "true" -> true
        "0", "false" -> false
        else -> null
    }

    private suspend fun code(session: LoginSession): BathDryer {
        val obj = api.get(path, session) as? JsonObject ?: invalidData()
        val raw = obj.text("useCode")
        val status = when {
            !obj.enabled() -> BathCodeStatus.DISABLED
            raw.isNullOrBlank() -> BathCodeStatus.UNSET
            raw.asciiDigits(8) -> BathCodeStatus.ENABLED
            else -> BathCodeStatus.INVALID
        }
        val code = BathCode(status, raw.takeIf { status == BathCodeStatus.ENABLED }, lastSyncedEpochMillis = now())
        return BathDryer(BathAccountStatus.SIGNED_IN, code = code,
            randomEnabled = obj.flag("useCodeRandom"), resetAllowed = obj.flag("resetAvailability"),
            resetWarning = obj.text("resetAvailabilityWarMark"), remainTimes = obj.text("remainTimes")?.toIntOrNull()?.coerceAtLeast(0),
            error = if (status == BathCodeStatus.INVALID) DomainError.ParseFailure("吹风使用码格式异常") else null)
    }

    private suspend fun refresh(auth: LoginSession, current: BathDryer): BathDryer {
        var result = try { code(auth) } catch (e: Exception) {
            val error = e.bathError()
            if (error is DomainError.AuthExpired) throw e
            current.copy(code = BathCode(), error = error)
        }
        val at = now()
        var ledger = BathLedger()
        try {
            val balance = BathBilling.wallet(api.get("account/wallet", auth))
            ledger = BathLedger(balanceFen = balance, balanceSource = BathBalanceSource.WALLET, lastSyncedEpochMillis = at)
        } catch (e: Exception) {
            val error = e.bathError()
            if (error is DomainError.AuthExpired) throw e
            result = result.copy(error = result.error ?: error)
        }
        try {
            val rows = api.get("order/query/account/bill/list", auth,
                mapOf("month" to waterMonth(at), "billRequestType" to "2"))
            ledger = ledger.copy(bills = BathBilling.campus(rows), lastSyncedEpochMillis = at)
        } catch (e: Exception) {
            val error = e.bathError()
            if (error is DomainError.AuthExpired) throw e
            result = result.copy(error = result.error ?: error)
        }
        return result.copy(ledger = ledger)
    }

    private suspend fun generate(auth: LoginSession, old: BathDryer): BathDryer {
        if (old.account != BathAccountStatus.SIGNED_IN || old.code.status == BathCodeStatus.UNKNOWN)
            throw VendorError(DomainError.Unknown("请先刷新吹风使用码"))
        if (old.resetAllowed == false) throw VendorError(DomainError.Unknown("当前不允许更换吹风使用码"))
        if (old.remainTimes == 0) throw DryerQuotaExhausted()
        val reply = api.post("$path/generate", auth, emptyMap())
        val obj = reply as? JsonObject
        val times = obj?.text("remainTimes")?.toIntOrNull()?.coerceAtLeast(0)
        val candidate = obj?.text("useCode") ?: obj?.text("useCodeRandom") ?: (reply as? JsonPrimitive)?.contentOrNull
        if (candidate == null && times == 0) throw DryerQuotaExhausted()
        if (candidate?.asciiDigits(8) != true) invalidData()
        return old.copy(candidate = candidate, candidateSeconds = 60, remainTimes = times ?: old.remainTimes)
    }

    private suspend fun change(auth: LoginSession, old: BathDryer, enabled: Boolean?): BathDryer {
        val candidate = old.candidate
        if (enabled == null && (candidate == null || expiresAt - now() !in 1..60_000L))
            return old.withoutCandidate().copy(error = DomainError.Unknown("候选码已过期，请重新生成"))
        var failure: DomainError? = null
        try {
            if (enabled == null) api.post("$path/set", auth, mapOf("useCode" to checkNotNull(candidate)))
            else api.post("$path/status/update", auth, mapOf("useCodeStatus" to if (enabled) "1" else "0"))
        } catch (e: Exception) {
            if (e is DryerQuotaExhausted) throw e
            failure = e.bathError()
            if (failure is DomainError.AuthExpired) throw e
        }
        val updated = code(auth)
        val verified = when (enabled) {
            null -> updated.code.fullCode == candidate
            true -> updated.code.status == BathCodeStatus.ENABLED
            false -> updated.code.status == BathCodeStatus.DISABLED
        }
        return updated.copy(ledger = old.ledger, error = failure ?: updated.error ?:
            if (verified) null else DomainError.Unknown("服务端尚未确认吹风使用码变更，请刷新核对"))
    }

    // A candidate is scoped to the exact campus login that created it, even for a same-phone re-login.
    suspend fun handle(event: BathUiEvent) {
        val version = revision.value
        val (request, old) = lock.withLock {
            if (version != revision.value) return
            if (owner != version) {
                owner = version
                generating = false
                state.value = BathDryer()
            }
            if (event == BathUiEvent.CancelDryerCode) {
                if (generating) {
                    operation++
                    generating = false
                    state.value = state.value.copy(busy = false)
                }
                expiresAt = 0
                state.value = state.value.withoutCandidate()
                return
            }
            if (state.value.busy) return
            generating = event == BathUiEvent.GenerateDryerCode
            val current = state.value.copy(error = null)
            state.value = current.withoutCandidate().copy(busy = true, code = if (generating) current.code else BathCode())
            ++operation to current
        }
        var result = state.value
        try {
            val auth = accounts.session()
            result = if (auth == null || version != revision.value) BathDryer() else when (event) {
                BathUiEvent.GenerateDryerCode -> generate(auth, old.withoutCandidate())
                BathUiEvent.ConfirmDryerCode -> change(auth, old, null)
                is BathUiEvent.SetDryerEnabled -> change(auth, old, event.enabled)
                else -> refresh(auth, BathDryer(BathAccountStatus.SIGNED_IN))
            }
        } catch (_: DryerQuotaExhausted) {
            result = result.copy(remainTimes = 0, error = DomainError.Unknown("当前无法换码或换码次数已用完"))
        } catch (e: Exception) {
            val error = e.bathError()
            result = if (error is DomainError.AuthExpired) BathDryer(BathAccountStatus.EXPIRED, error = error)
                else result.copy(error = error)
        } finally {
            withContext(NonCancellable) {
                lock.withLock {
                    if (operation == request && owner == version && revision.value == version) {
                        generating = false
                        expiresAt = if (result.candidate == null) 0L else now() + 60_000L
                        state.value = result.copy(busy = false)
                    }
                }
            }
        }
    }
}
