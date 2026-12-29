package com.ujsbox.feature.card

import com.ujsbox.core.common.DomainError
import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import com.ujsbox.schoolauth.*
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import kotlin.io.encoding.Base64
import kotlin.time.Clock

internal data class Owner(val scope: String, val mode: CampusNetworkMode, val revision: Long = 0)

@Serializable
internal data class CardCache(
    val summary: CardSummary? = null, val syncedAt: Long? = null, val recent: List<CardBill> = emptyList(),
    val balanceEnabled: Boolean = true, val balanceThreshold: Long = 2000,
    val electricityEnabled: Boolean = true, val electricityThreshold: Double = 15.0,
    val dorm: DormBinding? = null, val history: MeterHistory = MeterHistory(),
) {
    fun electricity() = ElectricityUiState(boundDorm = dorm, remainingKwh = history.readings.lastOrNull()?.kwh,
        estimatedDaysRemaining = history.estimate(), lastCheckedEpochMillis = history.lastCheckedAt,
        lowElectricityThresholdKwh = electricityThreshold, alertsEnabled = electricityEnabled)
    fun content() = summary?.let {
        CardUiState.Content(listOf(it), it, alertsEnabled = balanceEnabled, lowBalanceThresholdFen = balanceThreshold,
            lastSyncedEpochMillis = syncedAt, isFromCache = true, bills = recent, electricity = electricity())
    }
}

// Only the issuer can authenticate a bearer. Reject malformed or stale JWTs locally before contacting it.
internal fun validToken(value: String, requireJwt: Boolean = false): String? {
    val token = if (value.startsWith("bearer ", true)) value.drop(7) else value
    if (token.length !in 8..16384 || !token.matches(Regex("[A-Za-z0-9._~+/-]+=*"))) return null
    if ('.' !in token) return token.takeUnless { requireJwt }
    val parts = token.split('.')
    if (parts.size != 3 || parts.any { it.isEmpty() }) return null
    return try {
        val decoder = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT_OPTIONAL)
        fun decode(index: Int) = Json.parseToJsonElement(decoder.decode(parts[index]).decodeToString()) as? JsonObject
        val algorithm = decode(0)?.str("alg") ?: return null
        if (algorithm.isBlank() || algorithm.equals("none", true)) return null
        val claims = decode(1) ?: return null
        if ("exp" in claims && (claims.str("exp").toLongOrNull() ?: 0) <= Clock.System.now().epochSeconds) null else token
    } catch (_: IllegalArgumentException) { null }
}

internal fun exchangeToken(response: CampusResponse): String? {
    if (response.statusCode !in 200..299 || response.requiresLogin || !CardNavigationPolicy.isCardOrigin(response.finalUrl)) return null
    val url = Url(response.finalUrl)
    val keys = listOf("access_token", "synjones-auth", "userToken")
    val body = try { Json.parseToJsonElement(response.body) as? JsonObject } catch (_: IllegalArgumentException) { null }
    val fragment = parseQueryString(url.fragment.substringAfter('?'))
    val candidates = listOfNotNull(response.serviceAuthorization) + keys.flatMap {
        listOfNotNull(url.parameters[it], fragment[it], body?.str(it), (body?.get("data") as? JsonObject)?.str(it))
    }
    return candidates.mapNotNull { validToken(it, true) }.distinct().singleOrNull()
}

class CardRepository(
    internal val session: CampusSessionClient, private val client: IsolatedHttpClient,
    private val secure: SecureStorage, private val cache: NamespacedCacheStore,
    private val signals: PlatformNetworkSignalProvider,
) {
    init { require(client.namespace == NetworkNamespace.CARD && client.cookies is CampusFeatureCookies) }
    private val cookies = client.cookies as CampusFeatureCookies
    private val ns = StorageNamespace.CARD
    private val mutex = Mutex()
    private val tokenKey = "bearer.v1"
    private val cacheOwner = "owner.v1"
    private val revision = MutableStateFlow(0L)
    private val revokedOwner = MutableStateFlow<Owner?>(null)
    internal fun requiresAuthorization(owner: Owner) = revokedOwner.value == owner
    suspend fun signOut() {
        mutex.withLock {
            revokedOwner.value = owner()?.copy(revision = revision.value + 1)
            revision.value++
            secure.clear(ns)
            cache.clear(ns)
        }
        cookies.invalidate()
    }

    internal fun owner(): Owner? {
        if (session.sessionState.value != CampusAuthSessionState.Authenticated) return null
        return session.cacheScope.value?.let { Owner(it, session.networkMode.value, revision.value) }
    }
    internal val owners get() = combine(session.sessionState, session.cacheScope, session.networkMode, revision) { _, _, _, _ ->
        owner()
    }.distinctUntilChanged()
    internal fun check(owner: Owner) {
        if (owner != owner()) {
            if (session.sessionState.value == CampusAuthSessionState.Expired)
                throw CampusFailure(DomainError.AuthExpired(CAMPUS_SESSION_EXPIRED_NOTICE))
            expired()
        }
    }

    // Run independently of screen lifetime. A cold start may still be restoring the same private scope.
    suspend fun monitorSession() = withContext(Dispatchers.Default) {
        var active = false
        combine(session.sessionState, session.cacheScope, session.networkMode) { _, _, _ -> Unit }.collect {
            val current = owner()
            val scope = session.cacheScope.value
            val clear = scope == null || session.sessionState.value == CampusAuthSessionState.Expired || active && current == null
            active = current != null
            try {
                mutex.withLock {
                    if (scope != session.cacheScope.value || current != owner()) return@withLock
                    val saved = secure.read(ns, tokenKey)
                    if (saved != null && (clear || saved.substringBefore('\n') != scope ||
                            validToken(saved.substringAfter('\n', "")) == null)) secure.delete(ns, tokenKey)
                    if (clear || cache.read(ns, cacheOwner)?.let { it != scope } == true) cache.clear(ns)
                }
                if (clear) cookies.invalidate()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { storageFailed.value = true }
        }
    }
    private val storageFailed = MutableStateFlow(false)
    internal suspend fun stored(owner: Owner): CardCache = withContext(Dispatchers.Default) {
        mutex.withLock {
            check(owner)
            if (storageFailed.value) throw CampusFailure(DomainError.Unknown("无法安全清理校园卡数据"))
            val raw = cache.read(ns, "summary.v1." + owner.scope) ?: return@withLock CardCache()
            try { Json.decodeFromString<CardCache>(raw) }
            catch (_: IllegalArgumentException) {
                cache.clear(ns)
                CardCache()
            }
        }
    }
    internal suspend fun update(owner: Owner, change: (CardCache) -> CardCache): CardCache = withContext(Dispatchers.Default) {
        mutex.withLock {
            check(owner)
            val key = "summary.v1." + owner.scope
            val previous = cache.read(ns, key)?.let { Json.decodeFromString<CardCache>(it) } ?: CardCache()
            val next = change(previous)
            if (cache.read(ns, cacheOwner) != owner.scope) {
                cache.clear(ns)
                cache.write(ns, cacheOwner, owner.scope)
            }
            cache.write(ns, key, Json.encodeToString(next))
            next
        }
    }

    internal suspend fun connect(owner: Owner, ignore: Boolean, supplied: String? = null): CardApi =
        withContext(Dispatchers.Default) {
            check(owner)
            val stored = mutex.withLock {
                check(owner)
                val saved = secure.read(ns, tokenKey)
                val token = saved?.takeIf { it.substringBefore('\n') == owner.scope }
                    ?.let { validToken(it.substringAfter('\n', "")) }
                if (saved != null && token == null) secure.delete(ns, tokenKey)
                token
            }
            val token = when {
                supplied != null -> validToken(supplied) ?: expired()
                stored != null -> stored
                else -> {
                    val result = session.get(LOGIN, ignore)
                    if (result.statusCode >= 500) throw CampusFailure(DomainError.HttpFailure(result.statusCode, "校园卡登录暂不可用"))
                    exchangeToken(result) ?: expired()
                }
            }
            mutex.withLock {
                check(owner)
                if (stored != token) secure.write(ns, tokenKey, owner.scope + "\n" + token)
                revokedOwner.value = null
            }
            CardApi(this@CardRepository, client, owner, token, signals, ignore)
        }

    internal suspend fun invalidate(owner: Owner, token: String) = withContext(NonCancellable + Dispatchers.Default) {
        mutex.withLock {
            if (secure.read(ns, tokenKey) == owner.scope + "\n" + token) {
                secure.delete(ns, tokenKey)
                cookies.invalidate()
            }
        }
    }

    internal suspend fun webPlan(owner: Owner): CardWebAuthPlan {
        check(owner)
        val login = session.resolveTargetUrl(LOGIN)
        val vpn = Url(login).host == GATEWAY
        val urls = listOf(login, session.resolveTargetUrl("https://pass.ujs.edu.cn/cas/login"),
            session.resolveTargetUrl("$YKT/plat/"))
        if (urls.any { !CardNavigationPolicy.isAllowedAuthUrl(it) }) invalid()
        val exported = urls.flatMap { url ->
            session.exportCookiesForUrl(url).filter { it.domain == Url(url).host && it.domain in authHosts }
        }.distinct()
        check(owner)
        return CardWebAuthPlan(login, vpn, exported)
    }
}
