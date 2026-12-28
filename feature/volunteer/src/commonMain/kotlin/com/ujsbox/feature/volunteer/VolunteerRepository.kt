package com.ujsbox.feature.volunteer

import com.ujsbox.core.common.DomainError
import com.ujsbox.core.storage.SecureStorage
import com.ujsbox.core.storage.StorageNamespace
import com.ujsbox.schoolauth.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock

private const val APP_ID = "5540818782588524"
private const val EHALL = "http://ehall.ujs.edu.cn"
private const val APP = "$EHALL/appShow?appId=$APP_ID"
private const val CONFIG = "$EHALL/xsfw/sys/swpubapp/indexmenu/getAppConfig.do?appId=$APP_ID&appName=xgzyfwapp"
private const val RECORDS = "$EHALL/xsfw/sys/xgzyfwapp/modules/zyzxx2/cyhdxxcxbg.do"
private const val CACHE_KEY = "volunteer.v1"
private val namespace = StorageNamespace.VOLUNTEER

internal data class VolunteerSession(val scope: String?, val auth: CampusAuthSessionState, val mode: CampusNetworkMode, val offline: Boolean = false) {
    val active: Boolean get() = !scope.isNullOrBlank() && auth == CampusAuthSessionState.Authenticated
    override fun toString() = "VolunteerSession(active=$active, mode=$mode)"
}

internal data class VolunteerSnapshot(val activities: List<VolunteerActivity>, val summary: VolunteerSummary)

// One atomic secure record: a scope change cannot leave the previous goal attached to new data.
@Serializable
private data class VolunteerCache(
    val owner: String,
    val goal: Int = 4000,
    val synced: Long = 0,
    val activities: List<VolunteerActivity> = emptyList(),
) {
    fun snapshot(fromCache: Boolean) = VolunteerSnapshot(activities,
        VolunteerSummaryCalculator.calculate(activities, goal, synced, fromCache))
    override fun toString() = "VolunteerCache([REDACTED])"
}

internal interface VolunteerRepository {
    suspend fun sessions(): Flow<VolunteerSession>
    fun currentSession(): VolunteerSession
    suspend fun restore(session: VolunteerSession, signedOut: Boolean): VolunteerSnapshot?
    suspend fun updateGoal(session: VolunteerSession, target: Int)
    suspend fun refresh(session: VolunteerSession, ignore: Boolean): VolunteerSnapshot
}

internal class DefaultVolunteerRepository(
    private val client: CampusSessionClient,
    private val storage: SecureStorage,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : VolunteerRepository {
    private val cacheLock = Mutex()
    override suspend fun sessions() = withContext(dispatcher) {
        combine(client.cacheScope, client.sessionState, client.networkMode, client.offlineAccess) { _, _, _, _ ->
            currentSession()
        }.distinctUntilChanged()
    }

    override fun currentSession() = VolunteerSession(client.cacheScope.value, client.sessionState.value, client.networkMode.value, client.offlineAccess.value)

    private suspend fun checkSession(expected: VolunteerSession) {
        currentCoroutineContext().ensureActive()
        if (expected != currentSession()) volunteerLoginRequired()
    }

    override suspend fun restore(session: VolunteerSession, signedOut: Boolean): VolunteerSnapshot? = withContext(dispatcher) {
        cacheLock.withLock {
            checkSession(session)
            // During cold start school-auth initially reports SignedOut, but may still be restoring
            // an existing scope. Do not publish that scope's data until login is confirmed.
            if (session.scope.isNullOrBlank() || signedOut || session.auth == CampusAuthSessionState.Expired) {
                storage.clear(namespace)
                return@withLock null
            }
            val cached = read(session.scope)
            checkSession(session)
            if ((session.active || session.offline) && cached.synced > 0) cached.snapshot(fromCache = true) else null
        }
    }

    private suspend fun read(scope: String): VolunteerCache {
        val raw = storage.read(namespace, CACHE_KEY) ?: return VolunteerCache(scope)
        val cache = try {
            Json.decodeFromString<VolunteerCache>(raw)
        } catch (e: IllegalArgumentException) {
            storage.clear(namespace)
            throw CampusFailure(DomainError.ParseFailure("志愿服务缓存损坏，请重新同步"))
        }
        if (cache.owner != scope) {
            storage.clear(namespace)
            return VolunteerCache(scope)
        }
        return cache
    }

    private suspend fun write(session: VolunteerSession, cache: VolunteerCache) {
        val encoded = Json.encodeToString(cache)
        checkSession(session)
        storage.write(namespace, CACHE_KEY, encoded)
        // The account can change while Keychain / Keystore is blocking this dispatcher.
        if (client.cacheScope.value != cache.owner) storage.clear(namespace)
        checkSession(session)
    }

    override suspend fun updateGoal(session: VolunteerSession, target: Int) = withContext(dispatcher) {
        cacheLock.withLock {
            checkSession(session)
            if (!session.active) volunteerLoginRequired()
            val cache = read(checkNotNull(session.scope))
            write(session, cache.copy(goal = target))
        }
    }

    override suspend fun refresh(session: VolunteerSession, ignore: Boolean): VolunteerSnapshot = withContext(dispatcher) {
        if (!session.active) volunteerLoginRequired()
        val scope = checkNotNull(session.scope)
        val activities = try {
            fetchAll(session, ignore)
        } catch (e: CampusFailure) {
            if (e.error !is DomainError.AuthExpired) throw e
            checkSession(session)
            client.revalidateSession(scope, session.mode, ignore)
            // Replay the entire read once, never append a new session's pages to an older prefix.
            fetchAll(session, ignore)
        }
        cacheLock.withLock {
            checkSession(session)
            val updated = read(scope).copy(activities = activities, synced = Clock.System.now().toEpochMilliseconds())
            val snapshot = updated.snapshot(fromCache = false)
            write(session, updated)
            snapshot
        }
    }

    private suspend fun fetchAll(session: VolunteerSession, ignore: Boolean): List<VolunteerActivity> {
        suspend fun request(block: suspend () -> CampusResponse): String {
            checkSession(session)
            val response = block()
            checkSession(session)
            if (response.needsAuthentication || response.finalUrl.substringBefore('?').trimEnd('/').endsWith("/cas/login")) {
                volunteerLoginRequired()
            }
            if (response.statusCode !in 200..299) {
                throw CampusFailure(DomainError.HttpFailure(response.statusCode, "志愿服务暂不可用"))
            }
            return response.body
        }
        request { client.get(APP, ignore) }
        request { client.get(CONFIG, ignore) }
        val parser = VolunteerResponseParser()
        val activities = mutableListOf<VolunteerActivity>()
        // Bound malformed feeds even when the server keeps increasing totalSize.
        for (number in 1..1000) {
            val form = mapOf("pageSize" to "100", "pageNumber" to number.toString())
            val body = request { client.postForm(RECORDS, form, ignore) }
            val page = parser.parse(body, number)
            activities.addAll(page.rows)
            if (page.rows.isEmpty() || activities.size >= page.totalSize) return activities.toList()
        }
        malformedVolunteerData()
    }
}
