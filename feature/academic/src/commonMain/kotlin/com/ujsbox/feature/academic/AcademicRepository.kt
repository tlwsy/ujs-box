package com.ujsbox.feature.academic

import com.ujsbox.core.common.*
import com.ujsbox.core.storage.*
import com.ujsbox.schoolauth.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlin.time.Clock

private const val ZF_ROOT = "http://jwxt.ujs.edu.cn/"
private fun timetableUrl(code: String) = "${ZF_ROOT}kbcx/xskbcx_cxXsgrkb.html?gnmkdm=$code"
private fun gradesUrlsFor(code: String) = listOf("${ZF_ROOT}cjcx/cjcx_cxDgXscj.html?doType=query&gnmkdm=$code",
    "${ZF_ROOT}cjcx/cjcx_cxXsgrcj.html?doType=query&gnmkdm=$code")
private fun examsUrlsFor(code: String) = listOf("${ZF_ROOT}kwgl/kscx_cxXsksxxIndex.html?doType=query&gnmkdm=$code",
    "${ZF_ROOT}kwgl/kwgl_cxXsksxx.html?doType=query&gnmkdm=$code")
private fun indexUrl(path: String?, code: String?) = if (path == null || code == null) null
    else "${ZF_ROOT.trimEnd('/')}$path?gnmkdm=$code&layout=default"

data class AcademicEndpointsConfig(
    val timetableUrls: List<String> = listOf(timetableUrl("N2151"), timetableUrl("N253508"),
        "${ZF_ROOT}kbcx/kbcx_cxXsgrkb.html?doType=query&gnmkdm=N253508"),
    val gradesUrls: List<String> = gradesUrlsFor("N305005"),
    val examsUrls: List<String> = examsUrlsFor("N358105"),
    val ssoEntryUrl: String? = "${ZF_ROOT}sso/jziotlogin",
) {
    constructor(timetableUrl: String, gradesUrl: String, examsUrl: String) : this(listOf(timetableUrl), listOf(gradesUrl), listOf(examsUrl))
}

private val defaultSessionState: StateFlow<CampusAuthSessionState> = MutableStateFlow(CampusAuthSessionState.Authenticated)

interface AcademicRepository {
    val sessionState: StateFlow<CampusAuthSessionState> get() = defaultSessionState
    val cacheScope: StateFlow<String?>
    suspend fun readCalendar(scope: String, term: AcademicTerm): TermCalendarConfig? = null
    suspend fun writeCalendar(scope: String, term: AcademicTerm, config: TermCalendarConfig) = Unit
    suspend fun resetCalendar(scope: String, term: AcademicTerm) = Unit
    suspend fun readDisplayPrefs(scope: String?): TimetableDisplayPrefs = TimetableDisplayPrefs()
    suspend fun writeDisplayPrefs(scope: String?, prefs: TimetableDisplayPrefs) = Unit
    suspend fun readReminderSettings(scope: String?): CourseReminderSettings = CourseReminderSettings()
    suspend fun writeReminderSettings(scope: String?, settings: CourseReminderSettings) = Unit
    suspend fun readOverlay(scope: String, term: AcademicTerm): TimetableOverlayStoreData = TimetableOverlayStoreData()
    suspend fun writeOverlay(scope: String, term: AcademicTerm, overlay: TimetableOverlayStoreData) = Unit
    suspend fun readFriendTimetables(scope: String, term: AcademicTerm): List<SharedTimetable> = emptyList()
    suspend fun writeFriendTimetables(scope: String, term: AcademicTerm, friends: List<SharedTimetable>) = Unit
    suspend fun cached(term: AcademicTerm): AcademicSnapshot?
    suspend fun refresh(term: AcademicTerm, ignoreVpnConflict: Boolean = false): AcademicSnapshot
}

class DefaultAcademicRepository(private val client: CampusSessionClient, private val cache: NamespacedCacheStore,
    private val endpoints: AcademicEndpointsConfig = AcademicEndpointsConfig(),
    private val diagnostics: DiagnosticLogStore? = null) : AcademicRepository {
    override val cacheScope get() = client.cacheScope
    override val sessionState get() = client.sessionState
    private fun key(scope: String, term: AcademicTerm) = "snapshot.v1.$scope.${term.academicYear}.${term.semesterCode}"

    private fun overlayKey(scope: String, term: AcademicTerm): String {
        require(term.academicYear in 1900..9998 && term.semesterCode in setOf("3", "12"))
        return "overlay.v1.$scope.${term.academicYear}.${term.semesterCode}"
    }
    private fun friendsKey(scope: String, term: AcademicTerm): String {
        require(term.academicYear in 1900..9998 && term.semesterCode in setOf("3", "12"))
        return "friends.v1.$scope.${term.academicYear}.${term.semesterCode}"
    }
    private fun calendarKey(scope: String, term: AcademicTerm) = "calendar.v1.$scope.${term.academicYear}.${term.semesterCode}"
    private fun remindersKey(scope: String?) = "reminders.v1.${scope ?: "global"}"
    private fun prefsKey(scope: String?) = "prefs.v1.${scope ?: "global"}"

    // The caller pins the original scope so queued writes cannot follow an account change.
    private suspend fun <T> settings(scope: String?, block: () -> T): T = withContext(Dispatchers.Default) {
        if (cacheScope.value != scope || scope != null && (scope == "global" || !scope.matches(Regex("[A-Za-z0-9_-]{1,128}")))) expired()
        try {
            block().also { if (cacheScope.value != scope) expired() }
        } catch (_: IllegalArgumentException) {
            throw CampusFailure(DomainError.ParseFailure("无法读取课表设置"))
        }
    }

    private fun validateCalendar(term: AcademicTerm, config: TermCalendarConfig) {
        if (config.termKey != UjsAcademicCalendar.termKeyFor(term) || config.totalWeeks !in 1..30 ||
            UjsAcademicCalendar.normalizeToMondayIso(config.firstMondayIso) != config.firstMondayIso
        ) throw CampusFailure(DomainError.ParseFailure("无效的学期校准信息"))
    }

    override suspend fun readCalendar(scope: String, term: AcademicTerm): TermCalendarConfig? = settings(scope) {
        val raw = cache.read(StorageNamespace.ACADEMIC, calendarKey(scope, term)) ?: return@settings null
        timetableJson.decodeFromString<TermCalendarConfig?>(raw)?.also { validateCalendar(term, it) }
    }

    override suspend fun writeCalendar(scope: String, term: AcademicTerm, config: TermCalendarConfig): Unit = settings(scope) {
        validateCalendar(term, config)
        cache.write(StorageNamespace.ACADEMIC, calendarKey(scope, term), timetableJson.encodeToString(config))
    }

    override suspend fun resetCalendar(scope: String, term: AcademicTerm): Unit = settings(scope) {
        // NamespacedCacheStore can only clear an entire namespace. Overwrite this key alone with JSON null.
        cache.write(StorageNamespace.ACADEMIC, calendarKey(scope, term), "null")
    }

    override suspend fun readDisplayPrefs(scope: String?): TimetableDisplayPrefs = settings(scope) {
        cache.read(StorageNamespace.ACADEMIC, prefsKey(scope))?.let { timetableJson.decodeFromString<TimetableDisplayPrefs>(it) }
            ?: TimetableDisplayPrefs()
    }

    override suspend fun writeDisplayPrefs(scope: String?, prefs: TimetableDisplayPrefs): Unit = settings(scope) {
        cache.write(StorageNamespace.ACADEMIC, prefsKey(scope), timetableJson.encodeToString(prefs))
    }

    override suspend fun readReminderSettings(scope: String?): CourseReminderSettings = settings(scope) {
        cache.read(StorageNamespace.ACADEMIC, remindersKey(scope))?.let {
            timetableJson.decodeFromString<CourseReminderSettings>(it).sanitized()
        } ?: CourseReminderSettings()
    }

    override suspend fun writeReminderSettings(scope: String?, settings: CourseReminderSettings): Unit = settings(scope) {
        cache.write(StorageNamespace.ACADEMIC, remindersKey(scope), timetableJson.encodeToString(settings.sanitized()))
    }

    override suspend fun readOverlay(scope: String, term: AcademicTerm): TimetableOverlayStoreData = settings(scope) {
        val raw = cache.read(StorageNamespace.ACADEMIC, overlayKey(scope, term)) ?: return@settings TimetableOverlayStoreData()
        require(raw.length <= 5_000_000)
        timetableJson.decodeFromString<TimetableOverlayStoreData>(raw).normalized()
    }

    override suspend fun writeOverlay(scope: String, term: AcademicTerm, overlay: TimetableOverlayStoreData): Unit = settings(scope) {
        val raw = timetableJson.encodeToString(overlay.normalized())
        require(raw.length <= 5_000_000)
        cache.write(StorageNamespace.ACADEMIC, overlayKey(scope, term), raw)
    }

    override suspend fun readFriendTimetables(scope: String, term: AcademicTerm): List<SharedTimetable> = settings(scope) {
        val raw = cache.read(StorageNamespace.ACADEMIC, friendsKey(scope, term)) ?: return@settings emptyList()
        require(raw.length <= 500_000)
        timetableJson.decodeFromString<FriendTimetableStoreData>(raw).sanitized().friends
    }

    override suspend fun writeFriendTimetables(
        scope: String, term: AcademicTerm, friends: List<SharedTimetable>,
    ): Unit = settings(scope) {
        val raw = timetableJson.encodeToString(FriendTimetableStoreData(friends = friends).sanitized())
        require(raw.length <= 500_000)
        cache.write(StorageNamespace.ACADEMIC, friendsKey(scope, term), raw)
    }

    override suspend fun cached(term: AcademicTerm): AcademicSnapshot? = withContext(Dispatchers.Default) {
        val scope = cacheScope.value ?: return@withContext null
        cache.read(StorageNamespace.ACADEMIC, key(scope, term))?.let {
            try { Json.decodeFromString<AcademicSnapshot>(it).takeIf { entry -> entry.term == term && cacheScope.value == scope } }
            catch (_: SerializationException) { throw CampusFailure(DomainError.ParseFailure("无法读取教务缓存")) }
        }
    }
    override suspend fun refresh(term: AcademicTerm, ignoreVpnConflict: Boolean): AcademicSnapshot = withContext(Dispatchers.Default) {
        val scope = cacheScope.value ?: expired()
        val mode = client.networkMode.value
        try {
            loadSnapshot(term, scope, ignoreVpnConflict)
        } catch (e: CampusFailure) {
            if (e.error !is DomainError.AuthExpired || cacheScope.value != scope || client.networkMode.value != mode) throw e
            // Only these read-only queries can be restarted. Never replay arbitrary forms in the HTTP client.
            client.revalidateSession(scope, mode, ignoreVpnConflict)
            if (cacheScope.value != scope || client.networkMode.value != mode) expired()
            loadSnapshot(term, scope, ignoreVpnConflict)
        }
    }
    private suspend fun loadSnapshot(term: AcademicTerm, scope: String, ignoreVpnConflict: Boolean): AcademicSnapshot {
        val menu = endpoints.ssoEntryUrl?.let { url ->
            val sso = client.get(url, ignoreVpnConflict)
            diagnostics?.record("Academic", "bootstrap ${sanitizeUrlForLog(sso.finalUrl)} status=${sso.statusCode} requiresLogin=${sso.requiresLogin}",
                if (sso.statusCode in 200..299) DiagnosticLogLevel.INFO else DiagnosticLogLevel.WARN)
            if (sso.needsAuthentication || cacheScope.value != scope) expired()
            if (sso.statusCode >= 500) throw CampusFailure(DomainError.HttpFailure(sso.statusCode, "教务认证服务暂不可用"))
            if (sso.statusCode in 200..299) ZfAcademicParser.parseMenuGnmkdm(sso.body) else null
        } ?: DiscoveredAcademicMenu()
        if (menu.timetableCode != null || menu.gradesCode != null || menu.examsCode != null) {
            diagnostics?.record("Academic", "menu codes timetable=${menu.timetableCode ?: "-"} grades=${menu.gradesCode ?: "-"} exams=${menu.examsCode ?: "-"}")
        }
        fun checkResponse(response: CampusResponse) {
            if (response.needsAuthentication || cacheScope.value != scope) expired()
            if (response.statusCode !in 200..299) throw CampusFailure(DomainError.HttpFailure(response.statusCode, "教务服务暂不可用"))
        }
        suspend fun <T> fetch(url: String, params: Map<String, String>, index: String?, parse: (String) -> T): T {
            suspend fun post(): CampusResponse {
                if (cacheScope.value != scope) expired()
                return client.postForm(url, params, ignoreVpnConflict)
            }
            fun read(response: CampusResponse): T {
                try {
                    checkResponse(response)
                    return parse(response.body)
                } catch (e: CampusFailure) {
                    if (retryCandidate(e)) diagnostics?.record("Academic", "${sanitizeUrlForLog(url)} status=${response.statusCode} keys=${diagnosticKeys(response.body)}", DiagnosticLogLevel.WARN)
                    throw e
                }
            }
            val response = post()
            try { return read(response) } catch (e: CampusFailure) {
                if (index == null || e.error !is DomainError.ParseFailure) throw e
                if (cacheScope.value != scope) expired()
                checkResponse(client.get(index, ignoreVpnConflict))
                return read(post())
            }
        }
        suspend fun <T> pages(url: String, index: String?, parse: (String, String) -> List<T>): List<T> {
            val (first, count) = fetch(url, ZfAcademicParser.pageQuery(term, 1), index) {
                parse(it, term.displayLabel) to ZfAcademicParser.pageCount(it)
            }
            return buildList {
                addAll(first)
                for (page in 2..count) addAll(fetch(url, ZfAcademicParser.pageQuery(term, page), null) { parse(it, term.displayLabel) })
            }
        }
        suspend fun <T> candidates(urls: List<String>, optional: Boolean, section: String, index: String?,
            load: suspend (String, String?) -> List<T>): List<T> {
            var failure = CampusFailure(DomainError.ParseFailure("缺少教务接口地址"))
            for ((position, url) in urls.distinct().withIndex()) {
                try { return load(url, index.takeIf { position == 0 }) } catch (e: CampusFailure) {
                    if (!retryCandidate(e)) throw e
                    failure = e
                }
            }
            if (!optional) throw failure
            diagnostics?.record("Academic", "$section 暂无可用接口", DiagnosticLogLevel.WARN)
            return emptyList()
        }
        val timetableUrls = listOfNotNull(menu.timetableCode?.let(::timetableUrl)) + endpoints.timetableUrls
        val gradesUrls = menu.gradesCode?.let(::gradesUrlsFor).orEmpty() + endpoints.gradesUrls
        val examsUrls = menu.examsCode?.let(::examsUrlsFor).orEmpty() + endpoints.examsUrls
        val courses = candidates(timetableUrls, false, "timetable", indexUrl(menu.timetableIndexPath, menu.timetableCode)) { url, index ->
            fetch(url, ZfAcademicParser.timetableQuery(term), index, ZfAcademicParser::parseTimetable)
        }
        val grades = candidates(gradesUrls, true, "grades", indexUrl(menu.gradesIndexPath, menu.gradesCode)) { url, index ->
            pages(url, index, ZfAcademicParser::parseGrades)
        }
        val exams = candidates(examsUrls, true, "exams", indexUrl(menu.examsIndexPath, menu.examsCode)) { url, index ->
            pages(url, index, ZfAcademicParser::parseExams)
        }
        val snapshot = AcademicSnapshot(term, courses, grades, exams, Clock.System.now().toEpochMilliseconds())
        if (cacheScope.value != scope) expired()
        cache.write(StorageNamespace.ACADEMIC, key(scope, term), Json.encodeToString(snapshot))
        diagnostics?.record("Academic", "term=${term.academicYear}-${term.semesterCode} courses=${courses.size} grades=${grades.size} exams=${exams.size}")
        return snapshot
    }
    private fun retryCandidate(e: CampusFailure) = when (val cause = e.error) {
        is DomainError.HttpFailure -> cause.statusCode in setOf(404, 405)
        is DomainError.ParseFailure -> true
        else -> false
    }
    // Unknown server-controlled field names can themselves contain personal data.
    private fun diagnosticKeys(body: String) = ZfAcademicParser.inspectTopLevelKeys(body) { key ->
        if (key in setOf("kbList", "items", "totalPage", "totalResult", "currentPage", "code", "message", "data")) key else "[other]"
    }
    private fun expired(): Nothing {
        val message = if (client.sessionState.value == CampusAuthSessionState.Authenticated)
            "教务系统仍需验证，请从校园门户打开本科教务系统" else "请重新登录统一身份认证"
        throw CampusFailure(DomainError.AuthExpired(message))
    }
}
