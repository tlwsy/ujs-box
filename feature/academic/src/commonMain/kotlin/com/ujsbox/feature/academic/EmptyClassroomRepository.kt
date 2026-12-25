package com.ujsbox.feature.academic

import com.ujsbox.core.common.*
import com.ujsbox.core.storage.NamespacedCacheStore
import com.ujsbox.core.storage.StorageNamespace
import com.ujsbox.schoolauth.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.number
import kotlinx.datetime.parseOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock

private const val ROOT = "http://jwxt.ujs.edu.cn"
private const val TTL = 600_000L
private val validScope = Regex("[A-Za-z0-9_-]{1,128}")
private fun millis() = Clock.System.now().toEpochMilliseconds()
private fun expired(): Nothing = throw CampusFailure(DomainError.AuthExpired("请重新登录统一身份认证"))

@Serializable
internal data class ClassroomSnapshot(
    val filter: EmptyClassroomFilterState,
    val rooms: List<EmptyClassroomItem>,
    val updated: Long?,
    val probed: Boolean,
    val warning: String? = null,
    val term: AcademicTerm? = null,
)

private data class Bootstrap(
    val scope: String, val mode: CampusNetworkMode, val time: Long, val code: String, val index: ClassroomIndex,
)

@Serializable
private data class ProbeKey(
    val term: String, val date: String, val week: Int, val weekday: Int,
    val campus: String, val building: String, val mask: String,
)

@Serializable
private data class Probe(val key: ProbeKey, val time: Long, val rooms: Set<String>)

internal fun EmptyClassroomItem.withAvailability(
    month: Int, remaining: List<IntRange>, probes: List<Set<String>>?,
): EmptyClassroomItem {
    var until = freeUntilPeriod
    var occupied: Int? = null
    if (probes != null) {
        for ((i, block) in remaining.withIndex()) {
            if (roomId !in probes[i]) {
                occupied = block.first
                break
            }
            until = block.last
        }
    }
    val end = UjsClassSchedule.slotForCourse(until, 1, name, month)?.endText
    val summary = when {
        probes == null -> "仅确认所选时段空闲"
        occupied == null -> "全天剩余时段空闲（至 $end）"
        until == freeUntilPeriod -> "仅本时段空闲（第 $occupied 节起可能有课）"
        else -> "连空至第 $until 节（$end）"
    }
    return copy(
        freeUntilPeriod = until, nextOccupiedPeriod = occupied, freeUntilClockText = end,
        isRemainingDayFree = probes != null && occupied == null, availabilitySummary = summary,
    )
}

class DefaultEmptyClassroomRepository(
    private val client: CampusSessionClient,
    private val academic: AcademicRepository,
    private val cache: NamespacedCacheStore,
    private val diagnostics: DiagnosticLogStore? = null,
) {
    internal val cacheScope get() = client.cacheScope
    internal val sessionState get() = client.sessionState
    private val parser = ZfEmptyClassroomParser
    private val lock = Mutex()
    private var bootstrap: Bootstrap? = null
    private var probeScope: String? = null
    private var recent = emptyList<Probe>()

    private fun checkScope(scope: String?) {
        if (scope != cacheScope.value || scope != null && (scope == "global" || !validScope.matches(scope))) expired()
    }

    private inline fun <reified T> read(scope: String?, key: String): T? {
        checkScope(scope)
        val raw = cache.read(StorageNamespace.ACADEMIC, key)
        checkScope(scope)
        if (raw == null) return null
        return try {
            Json.decodeFromString<T>(raw)
        } catch (_: IllegalArgumentException) {
            diagnostics?.record("Academic", "classroom cache count=0", DiagnosticLogLevel.WARN)
            null
        }.also { checkScope(scope) }
    }

    private suspend inline fun <reified T> write(scope: String?, key: String, data: T) {
        val raw = Json.encodeToString(data)
        currentCoroutineContext().ensureActive()
        checkScope(scope)
        cache.write(StorageNamespace.ACADEMIC, key, raw)
        checkScope(scope)
    }

    internal suspend fun favorites(scope: String?) = withContext(Dispatchers.Default) {
        read<Set<String>>(scope, "classroom.favorites.v1.${scope ?: "global"}").orEmpty()
    }

    internal suspend fun saveFavorites(scope: String?, ids: Set<String>) = withContext(Dispatchers.Default) {
        write(scope, "classroom.favorites.v1.${scope ?: "global"}", ids)
    }

    internal suspend fun last(scope: String) = withContext(Dispatchers.Default) {
        read<ClassroomSnapshot>(scope, "classroom.last.v1.$scope")?.takeIf {
            LocalDate.parseOrNull(it.filter.selectedDateIso) != null && it.filter.selectedPeriods.isNotEmpty() &&
                it.filter.selectedPeriods.all { p -> p in 1..11 }
        }
    }

    // Independent of the classroom request lock. Never refresh the academic session for a suggestion.
    internal suspend fun studyDay(scope: String, data: ClassroomSnapshot) = withContext(Dispatchers.Default) {
        val date = LocalDate.parse(data.filter.selectedDateIso)
        val term = data.term ?: AcademicTerm.current(date).takeIf { it.displayLabel == data.filter.termLabel }
            ?: return@withContext StudyRecommendationEngine.missing(date)
        fun checkAccount() {
            checkScope(scope)
            if (academic.cacheScope.value != scope) expired()
        }
        checkAccount()
        val snapshot = if (academic is DefaultAcademicRepository) academic.cachedForScope(scope, term) else academic.cached(term)
        checkAccount()
        if (snapshot == null || snapshot.term != term) return@withContext StudyRecommendationEngine.missing(date)
        val calendar = academic.readCalendar(scope, term) ?: UjsAcademicCalendar.defaultConfigFor(term)
        val overlay = academic.readOverlay(scope, term)
        val prefs = academic.readDisplayPrefs(scope)
        checkAccount()
        currentCoroutineContext().ensureActive()
        val projection = TimetableMerger.Projection(snapshot.courses, calendar, overlay, snapshot.exams, prefs)
        StudyRecommendationEngine.fromProjection(date, projection).also { checkAccount() }
    }

    internal suspend fun refresh(
        scope: String, requested: EmptyClassroomFilterState, ignore: Boolean,
    ): ClassroomSnapshot = withContext(Dispatchers.Default) {
        lock.withLock {
            val request = Request(scope, client.networkMode.value, ignore)
            try {
                request.load(requested)
            } catch (failure: CampusFailure) {
                if (failure.error !is DomainError.AuthExpired) throw failure
                request.checkSession()
                bootstrap = null
                client.revalidateSession(scope, request.mode, ignore)
                request.checkSession()
                request.load(requested)
            }
        }
    }

    private inner class Request(val scope: String, val mode: CampusNetworkMode, val ignore: Boolean) {
        fun checkSession() {
            checkScope(scope)
            if (client.networkMode.value != mode) expired()
        }

        private suspend fun response(url: String, form: Map<String, String>? = null): String {
            currentCoroutineContext().ensureActive()
            checkSession()
            val res = if (form == null) client.get(url, ignore) else client.postForm(url, form, ignore)
            checkSession()
            diagnostics?.record("Academic", "${sanitizeUrlForLog(url)} status=${res.statusCode}")
            if (res.needsAuthentication || res.requiresLogin) expired()
            parser.rejectLogin(res.body, res.finalUrl)
            if (res.statusCode !in 200..299) throw CampusFailure(DomainError.HttpFailure(res.statusCode, "教务服务暂不可用"))
            return res.body
        }

        private suspend fun index(): Bootstrap {
            bootstrap?.takeIf { it.scope == scope && it.mode == mode && millis() - it.time in 0 until TTL }?.let { return it }
            val menu = ZfAcademicParser.parseMenuGnmkdm(response("$ROOT/sso/jziotlogin"))
            val code = menu.classroomCode ?: "N2155"
            val path = menu.classroomIndexPath ?: "/cdjy/cdjy_cxKxcdIndex.html"
            val data = parser.parseIndex(response("$ROOT$path?gnmkdm=$code&layout=default"))
            return Bootstrap(scope, mode, millis(), code, data).also { bootstrap = it }
        }

        suspend fun load(requested: EmptyClassroomFilterState): ClassroomSnapshot {
            checkSession()
            val meta = index()
            val date = LocalDate.parse(requested.selectedDateIso)
            val term = meta.index.term ?: AcademicTerm.current(date)
            val calendar = academic.readCalendar(scope, term) ?: UjsAcademicCalendar.defaultConfigFor(term)
            checkSession()
            val selectedCampus = requested.selectedCampusId.ifEmpty { meta.index.defaultCampus }
            // Name-only fallback options are local filters, never send their labels as protocol identifiers.
            val campus = selectedCampus.takeUnless { id ->
                meta.index.campuses.none { it.id == id } && requested.campuses.any { it.id == id && it.name == id }
            }.orEmpty()
            val building = requested.selectedBuildingId.takeIf { id ->
                meta.index.buildings.any { it.id == id } ||
                    requested.buildings.any { it.id == id && it.name.filterNot(Char::isWhitespace) != id }
            }.orEmpty()
            val filter = requested.forCalendar(date, UjsAcademicCalendar.currentShanghaiDate(), term, calendar).copy(
                selectedCampusId = selectedCampus,
                campuses = (meta.index.campuses + requested.campuses).distinctBy { it.id },
                buildings = (meta.index.buildings + requested.buildings).distinctBy { it.id },
            )
            val week = filter.selectedWeek ?: return ClassroomSnapshot(filter, emptyList(), null, false, term = term)
            val weekday = filter.selectedWeekday
            val url = "$ROOT/cdjy/cdjy_cxKxcdlb.html?doType=query&gnmkdm=${meta.code}"
            var truncated = false
            suspend fun fetch(periods: List<Int>, followUp: Boolean = false): List<EmptyClassroomItem> {
                suspend fun page(n: Int): ClassroomPage {
                    val form = parser.query(term, week, weekday, periods, campus, building, n, millis())
                    return parser.parsePage(response(url, form), meta.index, campus, periods.max())
                }
                val first = page(1)
                if (first.totalPages > 10) {
                    if (followUp) throw CampusFailure(DomainError.ParseFailure("后续节次数据不完整"))
                    truncated = true
                }
                val rows = first.rooms.toMutableList()
                for (n in 2..minOf(first.totalPages, 10)) rows.addAll(page(n).rooms)
                diagnostics?.record("Academic", "classroom count=${rows.size}")
                return rows.distinctBy { it.roomId }
            }

            val primary = fetch(filter.selectedPeriods)
            val updated = millis()
            val last = filter.selectedPeriods.max()
            val remaining = remainingClassroomPeriods(last)
            val probes = try {
                if (primary.isEmpty()) null else remaining.map { block ->
                    val periods = block.toList()
                    val key = ProbeKey(calendar.termKey, filter.selectedDateIso, week, weekday, campus, building, parser.mask(periods))
                    probe(key) { fetch(periods, followUp = true).mapTo(mutableSetOf()) { it.roomId } }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                val error = (failure as? CampusFailure)?.error
                if (error is DomainError.AuthExpired || error is DomainError.VpnConflict) throw failure
                null
            }
            checkSession()
            val rooms = primary.map { it.withAvailability(date.month.number, remaining, probes) }
            val merged = filter.copy(
                campuses = (filter.campuses + rooms.filter { it.campusId.isNotBlank() }.map {
                    ClassroomFilterOption(it.campusId, it.campusName.ifBlank { it.campusId })
                }).distinctBy { it.id },
                buildings = (filter.buildings + rooms.map { ClassroomFilterOption(it.buildingId, it.buildingName) })
                    .distinctBy { it.id },
            )
            val warning = listOfNotNull(
                "结果较多，仅显示前 10 页".takeIf { truncated },
                "后续节次未确认，仅显示所选时段的空闲情况".takeIf { primary.isNotEmpty() && probes == null },
            ).joinToString("。").ifEmpty { null }
            val result = ClassroomSnapshot(merged, rooms, updated, probes != null, warning, term)
            // Personal search text and favorites are never copied into the query snapshot.
            write(scope, "classroom.last.v1.$scope", result.copy(filter = merged.copy(
                searchQuery = "", onlyFavoriteBuildings = false, minCapacity = null, favoriteBuildingIds = emptySet(),
            )))
            return result
        }

        private suspend fun probe(key: ProbeKey, fetch: suspend () -> Set<String>): Set<String> {
            checkSession()
            val storageKey = "classroom.probes.v1.$scope"
            if (probeScope != scope) {
                recent = read<List<Probe>>(scope, storageKey).orEmpty()
                probeScope = scope
            }
            val now = millis()
            recent = recent.filter { now - it.time in 0 until TTL }
            recent.find { it.key == key }?.let { return it.rooms }
            val rooms = fetch()
            checkSession()
            // The store has namespace-wide deletion only. Bound both disk and memory per account.
            recent = recent.takeLast(23) + Probe(key, now, rooms)
            write(scope, storageKey, recent)
            return rooms
        }
    }
}
