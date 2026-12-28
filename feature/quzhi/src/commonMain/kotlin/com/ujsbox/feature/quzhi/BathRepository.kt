package com.ujsbox.feature.quzhi

import com.ujsbox.core.common.DomainError
import com.ujsbox.core.network.IsolatedHttpClient
import com.ujsbox.core.storage.*
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.*
import kotlinx.serialization.json.Json
import kotlin.time.Clock

internal val logisticsNamespace = StorageNamespace.QUZHI_LOGISTICS

internal fun Exception.bathError(): DomainError = when (this) {
    is VendorError -> reason
    is TimeoutCancellationException, is HttpRequestTimeoutException, is ConnectTimeoutException, is SocketTimeoutException -> DomainError.Timeout
    is CancellationException -> throw this
    is SerializationException -> DomainError.ParseFailure("无法解析趣智数据")
    is IllegalStateException -> DomainError.Unknown("本机存储不可用，请重试")
    else -> DomainError.NetworkUnavailable
}

// Cache only non-secret status. A cached enabled flag is never a usable code.
@Serializable private class CachedBathCode(val status: BathCodeStatus, val synced: Long) {
    fun restore() = BathCode(if (status == BathCodeStatus.ENABLED) BathCodeStatus.CACHED_ENABLED else status,
        isFromCache = true, lastSyncedEpochMillis = synced)
}

class BathRepository(
    transport: IsolatedHttpClient,
    private val secure: SecureStorage,
    private val cache: NamespacedCacheStore,
    campus: QzxyCloudClient,
    accounts: QuzhiAccountRepository,
) {
    private val api = QzhqCloudClient(transport)
    internal val dryer = BathDryerRepository(campus, accounts)
    internal val logistics = MutableStateFlow(BathLogistics())
    internal val alerts = MutableStateFlow(BathAlerts())
    internal var clock: Clock = Clock.System
    private fun now() = clock.now().toEpochMilliseconds()
    private val ns = logisticsNamespace
    private val lock = Mutex()
    private var revision = 0L
    private var hydrated = false
    private var session: BathSession? = null

    internal suspend fun pause() = lock.withLock {
        revision++
        session = null
        hydrated = false
        logistics.value = BathLogistics()
    }

    private inline fun <reified T> cached(key: String): T? =
        cache.read(ns, key)?.takeUnless { it == "null" }?.let { Json.decodeFromString<T>(it) }

    private inline fun <reified T> save(key: String, value: T) = cache.write(ns, key, Json.encodeToString(value))

    internal suspend fun updateAlerts(settings: BathAlerts) = lock.withLock {
        if (settings.lowBalanceThresholdFen < 0) {
            logistics.value = logistics.value.copy(error = DomainError.Unknown("余额阈值不能为负数"))
            return@withLock
        }
        save("alerts", settings)
        alerts.value = settings
    }

    private fun restore(auth: BathSession, id: String, projects: List<BathProject>): BathLogistics {
        val code = cached<CachedBathCode>("status.$id")?.restore() ?: BathCode()
        val ledger = cached<BathLedger>("ledger.$id")?.copy(isFromCache = true) ?: BathLedger()
        return BathLogistics(BathAccountStatus.SIGNED_IN, auth.phone.take(3) + "****" + auth.phone.takeLast(4),
            projects, id, code, ledger, busy = true)
    }

    private suspend fun hydrate() {
        if (hydrated) return
        alerts.value = cached<BathAlerts>("alerts") ?: BathAlerts()
        session = secure.read(ns, "account")?.let { Json.decodeFromString<BathSession>(it) }
        session?.let { auth ->
            val projects = cached<List<BathProject>>("projects").orEmpty()
            val id = cached<String>("selected")?.takeIf { key -> projects.any { it.projectId == key } } ?: auth.homeProjectId
            logistics.value = restore(auth, id, projects).copy(busy = false)
        }
        hydrated = true
    }

    private fun clearCache() {
        cache.clear(ns)
        save("alerts", alerts.value)
    }

    private suspend fun invalidate(error: DomainError.AuthExpired?) {
        revision++
        session = null
        logistics.value = if (error == null) BathLogistics() else BathLogistics(BathAccountStatus.EXPIRED, error = error)
        if (error == null) secure.clear(ns) else secure.delete(ns, "account")
        clearCache()
    }

    private inner class Request(val version: Long) {
        suspend fun <T> commit(block: suspend () -> T): T = lock.withLock {
            if (revision != version) throw CancellationException("Superseded logistics request")
            block()
        }

        suspend fun update(transform: (BathLogistics) -> BathLogistics) = commit {
            logistics.value = transform(logistics.value)
        }

        suspend fun attempt(action: suspend () -> Unit) {
            try {
                action()
            } catch (e: Exception) {
                val error = e.bathError()
                if (error is DomainError.AuthExpired) throw e
                update { it.copy(error = error) }
            }
        }

        suspend fun login(phone: String, credential: String, sms: Boolean) {
            if (!phone.asciiDigits(11) || credential.isBlank() || (sms && !credential.asciiDigits(6)))
                throw VendorError(DomainError.Unknown("请检查手机号和密码或六位验证码"))
            val auth = api.login(phone, credential, sms)
            commit {
                clearCache()
                secure.write(ns, "account", Json.encodeToString(auth))
                session = auth
                logistics.value = restore(auth, auth.homeProjectId, emptyList())
            }
            refresh(auth)
        }

        suspend fun refresh(auth: BathSession) {
            attempt {
                val projects = api.projects(auth)
                commit {
                    val current = logistics.value
                    val id = current.selectedProjectId?.takeIf { key -> projects.any { it.projectId == key } }
                        ?: auth.homeProjectId
                    save("projects", projects)
                    save("selected", id)
                    logistics.value = restore(auth, id, projects)
                }
            }
            val id = commit { logistics.value.selectedProjectId ?: auth.homeProjectId }
            attempt { fetchCode(auth, id) }
            attempt { fetchBills(auth, id, 1) }
        }

        suspend fun fetchCode(auth: BathSession, id: String, expected: String? = null, toggle: Boolean? = null) {
            val reply = api.code(auth, id)
            commit {
                val key = BathCodePolicy.prefixKey(auth.phone, id)
                val random = reply.random
                val full = random?.takeIf { it.asciiDigits(8) }
                val mismatch = expected != null && full != null && !full.startsWith(expected)
                if (random == null || (!random.asciiDigits(3) && full == null) || mismatch) secure.delete(ns, key)
                else if (full != null) secure.write(ns, key, full.take(5))
                else if (expected != null && random.asciiDigits(3)) secure.write(ns, key, expected)
                val synced = now()
                val result = BathCodePolicy.resolve(random, reply.enabled, secure.read(ns, key), synced)
                val error = when {
                    mismatch || (expected != null && result.status == BathCodeStatus.UNSET) ||
                        (toggle != null && reply.enabled != toggle) -> DomainError.Unknown("服务端尚未确认变更，请刷新核对")
                    result.status == BathCodeStatus.INVALID -> DomainError.ParseFailure("洗浴使用码格式异常")
                    else -> logistics.value.error
                }
                val code = if (mismatch) BathCode(BathCodeStatus.INVALID, lastSyncedEpochMillis = synced) else result
                logistics.value = logistics.value.copy(code = code, error = error)
                save("status.$id", CachedBathCode(code.status, synced))
            }
        }

        suspend fun fetchBills(auth: BathSession, id: String, page: Int) {
            val batch = api.bills(auth, id, page, now())
            commit {
                val old = logistics.value.ledger
                val ledger = if (page == 1) batch else old.copy(
                    bills = old.bills + batch.bills, page = page, hasMore = batch.hasMore,
                )
                if (page == 1) save("ledger.$id", ledger)
                logistics.value = logistics.value.copy(ledger = ledger)
            }
        }

        suspend fun changeCode(auth: BathSession, id: String, prefix: String?, enabled: Boolean?) {
            if (prefix != null && !BathCodePolicy.validPrefix(prefix))
                throw VendorError(DomainError.Unknown("请输入五位数字，避免三位连续相同、递增或递减"))
            // Invalidate before sending. A process death or timeout cannot resurrect an old prefix.
            commit {
                logistics.value = logistics.value.copy(code = BathCode())
                cache.write(ns, "status.$id", "null")
                if (prefix != null) secure.delete(ns, BathCodePolicy.prefixKey(auth.phone, id))
            }
            var accepted = false
            attempt {
                if (prefix != null) api.setPrefix(auth, id, prefix) else api.toggle(auth, id, checkNotNull(enabled))
                accepted = true
            }
            commit { Unit }
            fetchCode(auth, id, prefix.takeIf { accepted }, enabled.takeIf { accepted })
        }

        suspend fun dispatch(event: BathUiEvent) {
            when (event) {
                is BathUiEvent.LoginWithPassword -> return login(event.phone, event.password, false)
                is BathUiEvent.LoginWithSms -> return login(event.phone, event.smsCode, true)
                is BathUiEvent.RequestSmsCode -> {
                    if (!event.phone.asciiDigits(11)) throw VendorError(DomainError.Unknown("请输入十一位手机号"))
                    api.requestSms(event.phone)
                    return update { it.copy(smsSent = true) }
                }
                else -> Unit
            }
            val auth = commit { session } ?: return
            val current = commit { logistics.value }
            val id = current.selectedProjectId ?: auth.homeProjectId
            when (event) {
                BathUiEvent.LoadInitial, BathUiEvent.Refresh -> refresh(auth)
                is BathUiEvent.SelectProject -> {
                    if (current.projects.none { it.projectId == event.projectId }) return
                    commit {
                        save("selected", event.projectId)
                        logistics.value = restore(auth, event.projectId, current.projects)
                    }
                    attempt { fetchCode(auth, event.projectId) }
                    attempt { fetchBills(auth, event.projectId, 1) }
                }
                is BathUiEvent.SaveLocalPrefix -> {
                    val code = current.code
                    if (!event.prefix.asciiDigits(5) || code.status != BathCodeStatus.NEEDS_PREFIX ||
                        code.suffix == null || code.isFromCache) throw VendorError(DomainError.Unknown("请先刷新，再补录已有的五位数字"))
                    commit {
                        secure.write(ns, BathCodePolicy.prefixKey(auth.phone, id), event.prefix)
                        logistics.value = current.copy(code = BathCodePolicy.resolve(code.suffix, true, event.prefix,
                            checkNotNull(code.lastSyncedEpochMillis)))
                    }
                }
                is BathUiEvent.SetPrefix -> changeCode(auth, id, event.prefix, null)
                is BathUiEvent.SetBathEnabled -> changeCode(auth, id, null, event.enabled)
                BathUiEvent.LoadMoreBills -> if (current.ledger.hasMore && !current.ledger.isFromCache)
                    fetchBills(auth, id, current.ledger.page + 1)
                else -> Unit
            }
        }
    }

    suspend fun signOutLogistics(resetPreferences: Boolean) {
        lock.withLock {
            if (!resetPreferences) alerts.value = cached<BathAlerts>("alerts") ?: BathAlerts()
            else alerts.value = BathAlerts()
            invalidate(null)
        }
        if (resetPreferences) dryer.clear()
    }

    internal suspend fun handle(event: BathUiEvent) {
        val request = lock.withLock {
            hydrate()
            if (event == BathUiEvent.SignOutLogistics) return invalidate(null)
            val old = logistics.value
            if (old.busy && event !is BathUiEvent.LoginWithSms && event !is BathUiEvent.LoginWithPassword) return
            val auth = session
            val base = if ((event == BathUiEvent.Refresh || event == BathUiEvent.LoadInitial) && auth != null)
                restore(auth, old.selectedProjectId ?: auth.homeProjectId, old.projects) else old
            logistics.value = base.copy(busy = true, error = null, smsSent = false)
            Request(++revision)
        }
        try {
            request.dispatch(event)
        } catch (e: Exception) {
            val error = e.bathError()
            request.commit {
                if (error is DomainError.AuthExpired) invalidate(error)
                else logistics.value = logistics.value.copy(error = error)
            }
        } finally {
            withContext(NonCancellable) {
                lock.withLock {
                    if (revision == request.version) logistics.value = logistics.value.copy(busy = false)
                }
            }
        }
    }
}
