package com.ujsbox.feature.academic

import com.ujsbox.core.common.*
import com.ujsbox.core.storage.*
import com.ujsbox.schoolauth.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlin.time.Clock

private const val ZF_ROOT = "http://jwxt.ujs.edu.cn/"
private fun timetableUrl(code: String) = "${ZF_ROOT}kbcx/xskbcx_cxXsgrkb.html?gnmkdm=$code"
private fun gradesUrlsFor(code: String) = listOf("${ZF_ROOT}cjcx/cjcx_cxDgXscj.html?doType=query&gnmkdm=$code",
    "${ZF_ROOT}cjcx/cjcx_cxXsgrcj.html?doType=query&gnmkdm=$code")
private fun examsUrlsFor(code: String) = listOf("${ZF_ROOT}kwgl/kscx_cxXsksxxIndex.html?doType=query&gnmkdm=$code",
    "${ZF_ROOT}kwgl/kwgl_cxXsksxx.html?doType=query&gnmkdm=$code")
private fun auditIndexUrlFor(code: String, path: String? = null): String {
    val cleanPath = path?.trimStart('/')?.ifBlank { null } ?: "xsxy/xsxyqk_cxXsxyqkIndex.html"
    return "${ZF_ROOT}$cleanPath?gnmkdm=$code&layout=default"
}
private fun auditOtherCoursesUrlsFor(code: String) = listOf(
    "${ZF_ROOT}xsxy/xsxyqk_cxJxzxjhxfyqKcxx.html?gnmkdm=$code",
)
private fun indexUrl(path: String?, code: String?) = if (path == null || code == null) null
    else "${ZF_ROOT.trimEnd('/')}$path?gnmkdm=$code&layout=default"

data class AcademicEndpointsConfig(
    val timetableUrls: List<String> = listOf(timetableUrl("N2151"), timetableUrl("N253508"),
        "${ZF_ROOT}kbcx/kbcx_cxXsgrkb.html?doType=query&gnmkdm=N253508"),
    val gradesUrls: List<String> = gradesUrlsFor("N305005"),
    val examsUrls: List<String> = examsUrlsFor("N358105"),
    val ssoEntryUrl: String? = "${ZF_ROOT}sso/jziotlogin",
    val auditIndexUrls: List<String> = listOf(auditIndexUrlFor("N105515")),
    val auditOtherCoursesUrls: List<String> = auditOtherCoursesUrlsFor("N105515"),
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
    suspend fun cachedAllGrades(): GradeBookSnapshot? = null
    suspend fun refreshAllGrades(ignoreVpnConflict: Boolean = false): GradeBookSnapshot = GradeBookSnapshot(emptyList())
    suspend fun refreshGradesForWatch(ignoreVpnConflict: Boolean = false): GradeBookSnapshot =
        refreshAllGrades(ignoreVpnConflict)
}

class DefaultAcademicRepository(private val client: CampusSessionClient, private val cache: NamespacedCacheStore,
    private val endpoints: AcademicEndpointsConfig = AcademicEndpointsConfig(),
    private val diagnostics: DiagnosticLogStore? = null) : AcademicRepository {
    override val cacheScope get() = client.cacheScope
    override val sessionState get() = client.sessionState
    private fun key(scope: String, term: AcademicTerm) = "snapshot.v1.$scope.${term.academicYear}.${term.semesterCode}"
    private fun allGradesKey(scope: String) = "grades.all.v1.$scope"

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
        if (cacheScope.first() != scope || scope != null && (scope == "global" || !scope.matches(Regex("[A-Za-z0-9_-]{1,128}")))) expired()
        try {
            block().also { if (cacheScope.value != scope) expired() }
        } catch (_: IllegalArgumentException) {
            throw CampusFailure(DomainError.ParseFailure("无法读取课表设置"))
        }
    }

    internal val gradeWatchStore = object : GradeWatchStore {
        override suspend fun read(scope: String): GradeWatchAccount = settings(scope) {
            val prefs = cache.read(StorageNamespace.ACADEMIC, "grade_watch.settings.v1.$scope")?.let {
                require(it.length <= 4096)
                timetableJson.decodeFromString<GradeWatchSettings>(it)
            } ?: GradeWatchSettings()
            val data = cache.read(StorageNamespace.ACADEMIC, "grade_watch.state.v1.$scope")?.let {
                require(it.length <= MAX_WATCH_LENGTH)
                timetableJson.decodeFromString<GradeWatchData>(it).bounded()
            } ?: GradeWatchData()
            GradeWatchAccount(scope, prefs, data)
        }

        override suspend fun save(account: GradeWatchAccount, saveSettings: Boolean): Unit = settings(account.scope) {
            val raw = timetableJson.encodeToString(account.data)
            require(raw.length <= MAX_WATCH_LENGTH)
            cache.write(StorageNamespace.ACADEMIC, "grade_watch.state.v1.${account.scope}", raw)
            if (saveSettings) cache.write(StorageNamespace.ACADEMIC, "grade_watch.settings.v1.${account.scope}",
                timetableJson.encodeToString(account.settings))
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

    override suspend fun cached(term: AcademicTerm): AcademicSnapshot? =
        cacheScope.first()?.let { cachedForScope(it, term) }

    internal suspend fun cachedForScope(scope: String, term: AcademicTerm): AcademicSnapshot? = withContext(Dispatchers.Default) {
        if (scope != cacheScope.value) return@withContext null
        cache.read(StorageNamespace.ACADEMIC, key(scope, term))?.let {
            try { Json.decodeFromString<AcademicSnapshot>(it).takeIf { entry -> entry.term == term && cacheScope.value == scope } }
            catch (_: SerializationException) { throw CampusFailure(DomainError.ParseFailure("无法读取教务缓存")) }
        }
    }

    override suspend fun cachedAllGrades(): GradeBookSnapshot? = withContext(Dispatchers.Default) {
        val scope = cacheScope.first() ?: return@withContext null
        cache.read(StorageNamespace.ACADEMIC, allGradesKey(scope))?.let {
            try {
                Json.decodeFromString<GradeBookSnapshot>(it).takeIf { cacheScope.value == scope }
            } catch (_: SerializationException) {
                throw CampusFailure(DomainError.ParseFailure("无法读取成绩缓存"))
            }
        }
    }

    override suspend fun refresh(term: AcademicTerm, ignoreVpnConflict: Boolean): AcademicSnapshot = withContext(Dispatchers.Default) {
        val scope = cacheScope.first() ?: expired()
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

    override suspend fun refreshAllGrades(ignoreVpnConflict: Boolean): GradeBookSnapshot =
        refreshGradeBook(ignoreVpnConflict, syncAudit = true)

    override suspend fun refreshGradesForWatch(ignoreVpnConflict: Boolean): GradeBookSnapshot =
        refreshGradeBook(ignoreVpnConflict, syncAudit = false)

    private suspend fun refreshGradeBook(ignoreVpnConflict: Boolean, syncAudit: Boolean) = withContext(Dispatchers.Default) {
        val scope = cacheScope.first() ?: expired()
        val mode = client.networkMode.value
        try {
            loadAllGrades(scope, ignoreVpnConflict, syncAudit)
        } catch (e: CampusFailure) {
            if (e.error !is DomainError.AuthExpired || cacheScope.value != scope || client.networkMode.value != mode) throw e
            client.revalidateSession(scope, mode, ignoreVpnConflict)
            if (cacheScope.value != scope || client.networkMode.value != mode) expired()
            loadAllGrades(scope, ignoreVpnConflict, syncAudit)
        }
    }

    private suspend fun bootstrapMenu(scope: String, ignoreVpnConflict: Boolean): DiscoveredAcademicMenu {
        val menu = endpoints.ssoEntryUrl?.let { url ->
            val sso = client.get(url, ignoreVpnConflict)
            diagnostics?.record(
                "Academic",
                "bootstrap ${sanitizeUrlForLog(sso.finalUrl)} status=${sso.statusCode} requiresLogin=${sso.requiresLogin}",
                if (sso.statusCode in 200..299) DiagnosticLogLevel.INFO else DiagnosticLogLevel.WARN,
            )
            if (sso.needsAuthentication || cacheScope.value != scope) expired()
            if (sso.statusCode >= 500) throw CampusFailure(DomainError.HttpFailure(sso.statusCode, "教务认证服务暂不可用"))
            if (sso.statusCode in 200..299) ZfAcademicParser.parseMenuGnmkdm(sso.body) else null
        } ?: DiscoveredAcademicMenu()
        if (menu.timetableCode != null || menu.gradesCode != null || menu.examsCode != null || menu.auditCode != null) {
            diagnostics?.record(
                "Academic",
                "menu codes timetable=${menu.timetableCode ?: "-"} grades=${menu.gradesCode ?: "-"} exams=${menu.examsCode ?: "-"} audit=${menu.auditCode ?: "-"}",
            )
        }
        return menu
    }

    private suspend fun probeGradeIndex(
        menu: DiscoveredAcademicMenu, scope: String, ignoreVpnConflict: Boolean,
    ): GradeEvaluationNotice? = withTimeoutOrNull(3_000L) {
        val code = menu.gradesCode ?: "N305005"
        val candidates = listOfNotNull(
            indexUrl(menu.gradesIndexPath, code),
            indexUrl("/cjcx/cjcx_cxXscjIndex.html", code),
            indexUrl("/cjcx/cjcx_cxDgXscj.html", code),
        ).distinct()
        for (url in candidates) {
            if (cacheScope.value != scope) expired()
            try {
                val response = client.get(url, ignoreVpnConflict)
                if (response.needsAuthentication || cacheScope.value != scope) expired()
                if (response.statusCode in 200..299 || response.statusCode == 403) {
                    val notice = ZfAcademicParser.parseGradeEvaluationNotice(response.body)
                    if (notice != null || response.statusCode in 200..299 && response.body.isNotBlank()) {
                        return@withTimeoutOrNull notice
                    }
                }
            } catch (e: CampusFailure) {
                if (e.error is DomainError.AuthExpired || e.error is DomainError.VpnConflict) throw e
                diagnostics?.record("Academic", "grade index unavailable", DiagnosticLogLevel.WARN)
            }
        }
        null
    }

    private suspend fun loadAllGrades(scope: String, ignoreVpnConflict: Boolean, syncAudit: Boolean): GradeBookSnapshot {
        val menu = bootstrapMenu(scope, ignoreVpnConflict)
        // The probe also primes the grade query. Never issue a second index GET after a parse failure.
        var notice = probeGradeIndex(menu, scope, ignoreVpnConflict)
        suspend fun fetchAllPages(url: String): List<GradeItem> {
            val grades = mutableListOf<GradeItem>()
            var page = 1
            var count = 1
            while (page <= count) {
                if (cacheScope.value != scope) expired()
                val response = client.postForm(url, ZfAcademicParser.allGradesPageQuery(page), ignoreVpnConflict)
                if (response.needsAuthentication || cacheScope.value != scope) expired()
                val status = response.statusCode
                if (status in 200..299 || status == 403) {
                    ZfAcademicParser.parseGradeEvaluationNotice(response.body)?.let { found ->
                        notice = GradeEvaluationNotice(
                            affectedTerms = (notice?.affectedTerms.orEmpty() + found.affectedTerms)
                                .distinct().take(ZfAcademicParser.MAX_EVALUATION_TERMS),
                            queryBlocked = notice?.queryBlocked == true || found.queryBlocked,
                        )
                    }
                }
                try {
                    if (status !in 200..299) throw CampusFailure(DomainError.HttpFailure(status, "教务服务暂不可用"))
                    grades.addAll(ZfAcademicParser.parseGrades(response.body, ""))
                    if (page == 1) count = ZfAcademicParser.pageCount(response.body)
                } catch (e: CampusFailure) {
                    if (notice != null && (e.error is DomainError.ParseFailure || status == 403)) {
                        // A blocked later page invalidates the entire paginated result.
                        notice = notice?.copy(queryBlocked = true)
                        return emptyList()
                    }
                    if (retryCandidate(e)) diagnostics?.record("Academic", "grade query status=$status page=$page", DiagnosticLogLevel.WARN)
                    throw e
                }
                page++
            }
            return grades
        }
        val gradesUrls = (menu.gradesCode?.let(::gradesUrlsFor).orEmpty() + endpoints.gradesUrls).distinct()
        var lastFailure: CampusFailure = CampusFailure(DomainError.ParseFailure("缺少教务成绩接口地址"))
        var rawGrades: List<GradeItem>? = null
        for (url in gradesUrls) {
            try {
                rawGrades = fetchAllPages(url)
                break
            } catch (e: CampusFailure) {
                if (!retryCandidate(e)) throw e
                lastFailure = e
            }
        }
        val fetchedGrades = rawGrades ?: throw lastFailure
        if (cacheScope.value != scope) expired()
        val cached = if (notice == null && syncAudit) null else try {
            cachedAllGrades()?.takeIf { !syncAudit || it.grades.isNotEmpty() }
        } catch (e: CampusFailure) {
            if (e.error !is DomainError.ParseFailure) throw e
            null
        }
        if (cacheScope.value != scope) expired()
        val snapshot = if (notice != null && fetchedGrades.isEmpty()) {
            // A fully cached response must still tell both the tab and the monitor the query was empty.
            cached?.takeIf { it.grades.isNotEmpty() }?.copy(
                evaluationNotice = notice?.copy(queryBlocked = true, preservedCachedGrades = true),
            )
                ?: GradeBookSnapshot(emptyList(), evaluationNotice = notice)
        } else {
            val (outsidePlanIds, auditSource) = if (syncAudit) fetchAuditOtherCourseIds(menu, scope, ignoreVpnConflict)
                else cached?.outsidePlanCourseKeys.orEmpty() to
                    (cached?.auditSource ?: AuditClassificationSource.FALLBACK_KEYWORD_ONLY)
            val tagged = GradeGpaCalculator.ensureRecordKeys(fetchedGrades.map { item ->
                if (item.courseId.trim() in outsidePlanIds) item.copy(isOutsidePlanOther = true) else item
            })
            val fresh = GradeBookSnapshot(
                grades = tagged,
                auditSource = auditSource,
                outsidePlanCourseKeys = outsidePlanIds,
                updatedAtEpochMillis = Clock.System.now().toEpochMilliseconds(),
                evaluationNotice = notice,
            )
            if (cached == null) fresh else fresh.retainBlockedGrades(cached)
        }
        if (cacheScope.value != scope) expired()
        cache.write(StorageNamespace.ACADEMIC, allGradesKey(scope), Json.encodeToString(snapshot))
        if (cacheScope.value != scope) expired()
        diagnostics?.record(
            "Academic",
            "allGrades count=${snapshot.grades.size} audit=${snapshot.auditSource.name} otherCount=${snapshot.outsidePlanCourseKeys.size} " +
                "evaluation=${notice != null} preserved=${snapshot.evaluationNotice?.preservedCachedGrades == true}",
        )
        return snapshot
    }

    private fun GradeBookSnapshot.retainBlockedGrades(cached: GradeBookSnapshot): GradeBookSnapshot {
        val notice = evaluationNotice ?: return this
        val affected = notice.affectedTerms.mapNotNull(ZfAcademicParser::evaluationTermLabel).toSet()
        if (affected.isEmpty()) return this
        val keys = grades.mapTo(mutableSetOf()) { it.recordKey }
        // Assign keys to legacy records only. Renumbering duplicate nonblank keys would
        // turn an already fetched record into a new attempt and inflate GPA totals.
        val seen = mutableSetOf<String>()
        val cachedGrades = cached.grades.filter { it.recordKey.isBlank() || seen.add(it.recordKey) }
        val missing = GradeGpaCalculator.ensureRecordKeys(cachedGrades).filter { item ->
            val term = GradeGpaCalculator.resolveTerm(item)
            (term.label in affected || ZfAcademicParser.evaluationTermLabel(item.termLabel) in affected) &&
                keys.add(item.recordKey)
        }
        if (missing.isEmpty()) return this
        return copy(
            grades = grades + missing,
            outsidePlanCourseKeys = outsidePlanCourseKeys + missing.filter { it.isOutsidePlanOther }.map { it.courseId },
            updatedAtEpochMillis = cached.updatedAtEpochMillis,
            evaluationNotice = notice.copy(preservedCachedGrades = true),
        )
    }

    private suspend fun fetchAuditOtherCourseIds(
        menu: DiscoveredAcademicMenu,
        scope: String,
        ignoreVpnConflict: Boolean,
    ): Pair<Set<String>, AuditClassificationSource> {
        val indexUrls = (listOfNotNull(menu.auditCode?.let { auditIndexUrlFor(it, menu.auditIndexPath) }) +
            endpoints.auditIndexUrls).distinct()
        val dataUrls = (menu.auditCode?.let(::auditOtherCoursesUrlsFor).orEmpty() +
            endpoints.auditOtherCoursesUrls).distinct()
        if (indexUrls.isEmpty() || dataUrls.isEmpty()) {
            return emptySet<String>() to AuditClassificationSource.FALLBACK_KEYWORD_ONLY
        }
        try {
            var params: Map<String, String>? = null
            for (indexUrl in indexUrls) {
                if (cacheScope.value != scope) expired()
                val res = client.get(indexUrl, ignoreVpnConflict)
                if (res.needsAuthentication || cacheScope.value != scope) expired()
                if (res.statusCode in 200..299) {
                    params = ZfAcademicParser.parseAcademicAuditOtherCourseParams(res.body)
                    if (params != null) break
                }
            }
            val formParams = params ?: run {
                diagnostics?.record("Academic", "audit index params unavailable; fallback to keyword", DiagnosticLogLevel.WARN)
                return emptySet<String>() to AuditClassificationSource.FALLBACK_KEYWORD_ONLY
            }
            for (dataUrl in dataUrls) {
                if (cacheScope.value != scope) expired()
                val res = client.postForm(dataUrl, formParams, ignoreVpnConflict)
                if (res.needsAuthentication || cacheScope.value != scope) expired()
                if (res.statusCode !in 200..299) {
                    diagnostics?.record("Academic", "${sanitizeUrlForLog(dataUrl)} status=${res.statusCode}", DiagnosticLogLevel.WARN)
                    continue
                }
                val ids = ZfAcademicParser.parseAuditOtherCourseIds(res.body)
                return ids to AuditClassificationSource.ACADEMIC_AUDIT_SYNCED
            }
        } catch (e: CampusFailure) {
            if (e.error is DomainError.AuthExpired || e.error is DomainError.VpnConflict) throw e
            diagnostics?.record("Academic", "audit other-courses degraded: ${e.error::class.simpleName}", DiagnosticLogLevel.WARN)
        }
        return emptySet<String>() to AuditClassificationSource.FALLBACK_KEYWORD_ONLY
    }

    private suspend fun loadSnapshot(term: AcademicTerm, scope: String, ignoreVpnConflict: Boolean): AcademicSnapshot {
        val menu = bootstrapMenu(scope, ignoreVpnConflict)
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
        val message = when (client.sessionState.value) {
            CampusAuthSessionState.Authenticated -> "教务系统仍需验证，请从校园门户打开本科教务系统"
            CampusAuthSessionState.Expired -> CAMPUS_SESSION_EXPIRED_NOTICE
            CampusAuthSessionState.SignedOut -> "请重新登录统一身份认证"
        }
        throw CampusFailure(DomainError.AuthExpired(message))
    }
}
