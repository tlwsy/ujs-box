package com.ujsbox.feature.academic

import com.ujsbox.core.common.DomainError

sealed interface GradesScope {
    data object All : GradesScope
    data class AcademicYear(val year: Int, val label: String) : GradesScope
    data class Term(val year: Int, val semesterCode: String, val label: String) : GradesScope
}

data class GradesScopeOption(
    val scope: GradesScope,
    val label: String,
    val courseCount: Int,
)

enum class GpaAttemptPolicy {
    FIRST_ATTEMPT,
    HIGHEST_GRADE,
    ALL_ATTEMPTS,
}

enum class GradeFilterPreset {
    ALL,
    EXCLUDE_OTHER,
    EXCLUDE_OTHER_AND_SCHOOL_ELECTIVE,
    ONLY_OTHER,
    ONLY_SCHOOL_ELECTIVE,
    ONLY_FAILED,
}

enum class GradeSortMode {
    TERM_DESC,
    GRADE_POINT_DESC,
    CREDIT_DESC,
}

enum class CustomGpaPreset {
    SELECT_ALL,
    CLEAR_ALL,
    EXCLUDE_OTHER,
    EXCLUDE_OTHER_AND_SCHOOL_ELECTIVE,
}

data class GpaMetrics(
    val gpa: Double? = null,
    val totalCredits: Double = 0.0,
    val countedCourseCount: Int = 0,
    val excludedNoGpaCount: Int = 0,
    val weightedAverage: Double? = null,
    val numericCourseCount: Int = 0,
)

data class AutoGpaSummary(
    val allCourses: GpaMetrics = GpaMetrics(),
    val excludingOther: GpaMetrics = GpaMetrics(),
    val excludingOtherAndSchoolElective: GpaMetrics = GpaMetrics(),
    val earnedCredits: Double = 0.0,
)

data class DisplayedGradeItem(
    val item: GradeItem,
    val recordKey: String,
    val effectiveIsOutsidePlanOther: Boolean,
    val effectiveIsSchoolElective: Boolean,
    val isEligibleForGpa: Boolean,
    val isCountedInPolicy: Boolean,
    val isSelectedForCustomGpa: Boolean,
    val statusNote: String? = null,
    val isNewlyReleased: Boolean = false,
)

data class GradeTermGroup(
    val groupKey: String,
    val termLabel: String,
    val summary: GpaMetrics,
    val items: List<DisplayedGradeItem>,
)

data class GradesUiState(
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val isOfflineCached: Boolean = false,
    val cachedAtEpochMillis: Long? = null,
    val error: DomainError? = null,
    val vpnConflict: DomainError.VpnConflict? = null,
    val inlineNotice: String? = null,
    val auditSource: AuditClassificationSource = AuditClassificationSource.FALLBACK_KEYWORD_ONLY,
    val selectedScope: GradesScope = GradesScope.All,
    val availableScopes: List<GradesScopeOption> = listOf(GradesScopeOption(GradesScope.All, "本科全部", 0)),
    val attemptPolicy: GpaAttemptPolicy = GpaAttemptPolicy.FIRST_ATTEMPT,
    val filterPreset: GradeFilterPreset = GradeFilterPreset.ALL,
    val sortMode: GradeSortMode = GradeSortMode.TERM_DESC,
    val searchQuery: String = "",
    val autoSummary: AutoGpaSummary = AutoGpaSummary(),
    val isCustomGpaMode: Boolean = false,
    val customSummary: GpaMetrics = GpaMetrics(),
    val groupedItems: List<GradeTermGroup> = emptyList(),
    val totalCountInScope: Int = 0,
    val filteredCount: Int = 0,
    val totalAllGradesCount: Int = 0,
    val evaluationNotice: GradeEvaluationNotice? = null,
    val gradeWatch: GradeWatchUiState = GradeWatchUiState(),
) {
    val selectedScopeLabel: String
        get() = when (selectedScope) {
            GradesScope.All -> "本科全部"
            is GradesScope.AcademicYear -> selectedScope.label
            is GradesScope.Term -> selectedScope.label
        }

    val hasActiveControlsOverride: Boolean
        get() = attemptPolicy != GpaAttemptPolicy.FIRST_ATTEMPT ||
            filterPreset != GradeFilterPreset.ALL ||
            sortMode != GradeSortMode.TERM_DESC
}

object GradeGpaCalculator {
    private val schoolElectiveKeywords = listOf("校选", "公选", "任选")
    private val fallbackOtherKeywords = listOf("其他", "其它", "计划外")
    private val retakeKeywords = listOf("补考", "重修", "再修", "清考")
    private val termYearPattern = Regex("""(19\d{2}|20\d{2})\s*[-–~]\s*(19\d{2}|20\d{2})""")

    fun isSchoolElectiveNature(courseNature: String): Boolean {
        val normalized = courseNature.trim()
        if (normalized.isEmpty()) return false
        return schoolElectiveKeywords.any { normalized.contains(it) }
    }

    fun isEffectiveSchoolElective(item: GradeItem): Boolean =
        item.isSchoolElective || isSchoolElectiveNature(item.courseNature)

    fun isEffectiveOutsidePlanOther(
        item: GradeItem,
        auditSource: AuditClassificationSource,
    ): Boolean {
        if (item.isOutsidePlanOther) return true
        if (auditSource == AuditClassificationSource.FALLBACK_KEYWORD_ONLY) {
            val nature = item.courseNature.trim()
            val category = item.courseCategory.trim()
            return fallbackOtherKeywords.any { kw -> nature.contains(kw) || category.contains(kw) }
        }
        return false
    }

    fun isEligibleForGpa(item: GradeItem): Boolean =
        !item.isInvalidated &&
            item.credit.isFinite() &&
            item.credit > 0.0 &&
            item.gradePoint != null &&
            item.gradePoint.isFinite()

    fun isRetakeOrMakeup(examNature: String): Boolean {
        val normalized = examNature.trim()
        return normalized.isNotEmpty() && retakeKeywords.any { normalized.contains(it) }
    }

    fun normalizeSemesterCode(rawCode: String, rawLabel: String = ""): String? {
        val code = rawCode.trim()
        val label = rawLabel.trim()
        return when (code) {
            "3" -> "3"
            "12" -> "12"
            "16" -> "16"
            "1" -> "3"
            "2" -> "12"
            else -> when {
                label == "1" || label.contains("一") -> "3"
                label == "2" || label.contains("二") -> "12"
                label == "3" || label.contains("三") || label.contains("短") || label.contains("暑") -> "16"
                else -> null
            }
        }
    }

    fun semesterDisplayName(semesterCode: String): String = when (semesterCode) {
        "3" -> "第一学期"
        "12" -> "第二学期"
        "16" -> "第三学期"
        else -> semesterCode
    }

    fun formatTermLabel(academicYear: Int?, semesterCode: String?, fallback: String): String {
        if (academicYear != null && semesterCode != null) {
            return "$academicYear-${academicYear + 1} ${semesterDisplayName(semesterCode)}"
        }
        if (academicYear != null) return "$academicYear-${academicYear + 1}学年"
        return fallback.trim()
    }

    internal data class ResolvedTerm(
        val year: Int?,
        val semesterCode: String?,
        val label: String,
    )

    internal fun resolveTerm(item: GradeItem): ResolvedTerm {
        var year = item.academicYear
        var code = item.semesterCode?.let { normalizeSemesterCode(it) }
        val rawLabel = item.termLabel.trim()
        if (year == null && rawLabel.isNotEmpty()) {
            year = termYearPattern.find(rawLabel)?.groupValues?.getOrNull(1)?.toIntOrNull()
        }
        if (code == null && rawLabel.isNotEmpty()) {
            val suffix = rawLabel.substringAfter(' ', rawLabel)
            code = normalizeSemesterCode("", suffix)
        }
        val label = formatTermLabel(year, code, rawLabel.ifBlank { "未分学期" })
        return ResolvedTerm(year, code, label)
    }

    fun ensureRecordKeys(grades: List<GradeItem>): List<GradeItem> {
        val seen = mutableMapOf<String, Int>()
        return grades.map { item ->
            // Older snapshots used the score as a fallback for a missing teaching-class ID.
            // Migrate before projecting links or comparing attempts, including duplicate suffixes.
            val legacy = item.recordKey.substringBeforeLast('#', item.recordKey)
            val key = if (legacy.count { it == '|' } == 3 && legacy.substringAfterLast('|') == item.scoreText.trim())
                legacy.substringBeforeLast('|') + "|" else item.recordKey
            val base = key.ifBlank {
                val resolved = resolveTerm(item)
                val termPart = if (resolved.year != null && resolved.semesterCode != null) {
                    "${resolved.year}-${resolved.semesterCode}"
                } else {
                    resolved.label
                }
                val idPart = item.courseId.ifBlank { item.courseName }.trim()
                "$idPart|$termPart|${item.examNature.trim()}|"
            }
            val count = (seen[base] ?: 0) + 1
            seen[base] = count
            val unique = if (count == 1) base else "$base#$count"
            if (unique == item.recordKey) item else item.copy(recordKey = unique)
        }
    }

    fun buildAvailableScopes(grades: List<GradeItem>): List<GradesScopeOption> {
        val result = mutableListOf(
            GradesScopeOption(GradesScope.All, "本科全部", grades.size),
        )
        val byYear = mutableMapOf<Int, Int>()
        val byTerm = mutableMapOf<Pair<Int, String>, Int>()
        for (item in grades) {
            val resolved = resolveTerm(item)
            val y = resolved.year ?: continue
            byYear[y] = (byYear[y] ?: 0) + 1
            val s = resolved.semesterCode ?: continue
            val key = y to s
            byTerm[key] = (byTerm[key] ?: 0) + 1
        }
        for (year in byYear.keys.sortedDescending()) {
            val yearLabel = "$year-${year + 1}学年"
            result += GradesScopeOption(
                scope = GradesScope.AcademicYear(year, yearLabel),
                label = yearLabel,
                courseCount = byYear.getValue(year),
            )
            val termsInYear = byTerm.keys
                .filter { it.first == year }
                .sortedByDescending { semesterOrder(it.second) }
            for ((_, code) in termsInYear) {
                val termLabel = "$year-${year + 1} ${semesterDisplayName(code)}"
                result += GradesScopeOption(
                    scope = GradesScope.Term(year, code, termLabel),
                    label = termLabel,
                    courseCount = byTerm.getValue(year to code),
                )
            }
        }
        return result
    }

    fun filterByScope(grades: List<GradeItem>, scope: GradesScope): List<GradeItem> = when (scope) {
        GradesScope.All -> grades
        is GradesScope.AcademicYear -> grades.filter { resolveTerm(it).year == scope.year }
        is GradesScope.Term -> grades.filter {
            val r = resolveTerm(it)
            r.year == scope.year && r.semesterCode == scope.semesterCode
        }
    }

    fun selectCountedRecordKeys(
        scopedGrades: List<GradeItem>,
        policy: GpaAttemptPolicy,
    ): Set<String> {
        val eligible = scopedGrades.withIndex().filter { isEligibleForGpa(it.value) }
        if (eligible.isEmpty()) return emptySet()
        if (policy == GpaAttemptPolicy.ALL_ATTEMPTS) {
            return eligible.map { it.value.recordKey }.toSet()
        }
        val grouped = eligible.groupBy { courseMergeKey(it.value) }
        val chosen = mutableSetOf<String>()
        for ((_, attempts) in grouped) {
            val winner = when (policy) {
                GpaAttemptPolicy.FIRST_ATTEMPT -> attempts.minWith(
                    compareBy<IndexedValue<GradeItem>>(
                        { if (isRetakeOrMakeup(it.value.examNature)) 1 else 0 },
                        { termAscSortKey(it.value) },
                        { it.index },
                    ),
                )
                GpaAttemptPolicy.HIGHEST_GRADE -> attempts.maxWith(
                    compareBy<IndexedValue<GradeItem>>(
                        { it.value.gradePoint ?: Double.NEGATIVE_INFINITY },
                        { it.value.scoreText.toDoubleOrNull() ?: Double.NEGATIVE_INFINITY },
                        { termAscSortKey(it.value) },
                        { -it.index },
                    ),
                )
                GpaAttemptPolicy.ALL_ATTEMPTS -> attempts.first()
            }
            chosen += winner.value.recordKey
        }
        return chosen
    }

    fun computeMetrics(
        items: List<GradeItem>,
        countedKeys: Set<String>,
    ): GpaMetrics {
        var weightedSum = 0.0
        var scoreSum = 0.0
        var numericCredits = 0.0
        var numericCount = 0
        var totalCredits = 0.0
        var countedCount = 0
        var excludedNoGpaCount = 0
        for (item in items) {
            if (!isEligibleForGpa(item)) {
                excludedNoGpaCount++
                continue
            }
            if (item.recordKey in countedKeys) {
                val gp = item.gradePoint ?: continue
                // Use exactly the selected attempts, but never convert letter grades or pass/fail
                // marks to percentages. They must not contribute to either side of this ratio.
                val score = item.scoreText.trim().toDoubleOrNull()
                if (score != null && score in 0.0..100.0) {
                    scoreSum += score * item.credit
                    numericCredits += item.credit
                    numericCount++
                }
                weightedSum += gp * item.credit
                totalCredits += item.credit
                countedCount++
            }
        }
        val gpa = if (totalCredits > 0.0 && countedCount > 0) weightedSum / totalCredits else null
        return GpaMetrics(
            gpa = gpa,
            totalCredits = totalCredits,
            countedCourseCount = countedCount,
            excludedNoGpaCount = excludedNoGpaCount,
            weightedAverage = if (numericCredits > 0.0) (scoreSum / numericCredits).takeIf(Double::isFinite) else null,
            numericCourseCount = numericCount,
        )
    }

    fun computeAutoSummary(
        scopedGrades: List<GradeItem>,
        auditSource: AuditClassificationSource,
        policy: GpaAttemptPolicy,
    ): AutoGpaSummary {
        val allCounted = selectCountedRecordKeys(scopedGrades, policy)
        val nonOther = scopedGrades.filterNot { isEffectiveOutsidePlanOther(it, auditSource) }
        val nonOtherCounted = selectCountedRecordKeys(nonOther, policy)
        val coreOnly = nonOther.filterNot { isEffectiveSchoolElective(it) }
        val coreCounted = selectCountedRecordKeys(coreOnly, policy)
        // Earned credits are independent of the GPA policy: include pass/fail courses, count a
        // successful retake once and never give credit for an invalidated or failed attempt.
        val earnedCredits = scopedGrades.asSequence()
            .filter { it.isPassed && !it.isInvalidated && it.credit.isFinite() && it.credit > 0.0 }
            .groupBy(::courseMergeKey)
            .values.sumOf { passes -> passes.minBy(::termAscSortKey).credit }
        return AutoGpaSummary(
            earnedCredits = earnedCredits,
            allCourses = computeMetrics(scopedGrades, allCounted),
            excludingOther = computeMetrics(nonOther, nonOtherCounted),
            excludingOtherAndSchoolElective = computeMetrics(coreOnly, coreCounted),
        )
    }

    fun buildCustomPresetKeys(
        scopedGrades: List<GradeItem>,
        auditSource: AuditClassificationSource,
        policy: GpaAttemptPolicy,
        preset: CustomGpaPreset,
    ): Set<String> = when (preset) {
        CustomGpaPreset.CLEAR_ALL -> emptySet()
        CustomGpaPreset.SELECT_ALL -> selectCountedRecordKeys(scopedGrades, policy)
        CustomGpaPreset.EXCLUDE_OTHER -> selectCountedRecordKeys(
            scopedGrades.filterNot { isEffectiveOutsidePlanOther(it, auditSource) },
            policy,
        )
        CustomGpaPreset.EXCLUDE_OTHER_AND_SCHOOL_ELECTIVE -> selectCountedRecordKeys(
            scopedGrades.filterNot {
                isEffectiveOutsidePlanOther(it, auditSource) || isEffectiveSchoolElective(it)
            },
            policy,
        )
    }

    fun projectState(
        allGradesRaw: List<GradeItem>,
        auditSource: AuditClassificationSource,
        selectedScope: GradesScope,
        attemptPolicy: GpaAttemptPolicy,
        filterPreset: GradeFilterPreset,
        sortMode: GradeSortMode,
        searchQuery: String,
        isCustomGpaMode: Boolean,
        customSelectedKeys: Set<String>,
        isLoading: Boolean = false,
        isRefreshing: Boolean = false,
        isOfflineCached: Boolean = false,
        cachedAtEpochMillis: Long? = null,
        error: DomainError? = null,
        vpnConflict: DomainError.VpnConflict? = null,
        inlineNotice: String? = null,
        evaluationNotice: GradeEvaluationNotice? = null,
        gradeWatch: GradeWatchUiState = GradeWatchUiState(),
    ): GradesUiState {
        val unseen = gradeWatch.status.unseenNewGradeKeys.toSet()
        val allGrades = ensureRecordKeys(allGradesRaw)
        val availableScopes = buildAvailableScopes(allGrades)
        val effectiveScope = if (availableScopes.any { it.scope == selectedScope }) {
            selectedScope
        } else {
            GradesScope.All
        }
        val scopedGrades = filterByScope(allGrades, effectiveScope)
        val countedInScope = selectCountedRecordKeys(scopedGrades, attemptPolicy)
        val autoSummary = computeAutoSummary(scopedGrades, auditSource, attemptPolicy)
        val effectiveCustomKeys = if (isCustomGpaMode) {
            val eligibleKeys = scopedGrades.filter(::isEligibleForGpa).map { it.recordKey }.toSet()
            customSelectedKeys.intersect(eligibleKeys)
        } else {
            emptySet()
        }
        val customSummary = if (isCustomGpaMode) {
            computeMetrics(scopedGrades, effectiveCustomKeys)
        } else {
            GpaMetrics()
        }

        val trimmedQuery = searchQuery.trim()
        val displayed = scopedGrades.mapNotNull { item ->
            val isOther = isEffectiveOutsidePlanOther(item, auditSource)
            val isSchoolElective = isEffectiveSchoolElective(item)
            val matchesFilter = when (filterPreset) {
                GradeFilterPreset.ALL -> true
                GradeFilterPreset.EXCLUDE_OTHER -> !isOther
                GradeFilterPreset.EXCLUDE_OTHER_AND_SCHOOL_ELECTIVE -> !isOther && !isSchoolElective
                GradeFilterPreset.ONLY_OTHER -> isOther
                GradeFilterPreset.ONLY_SCHOOL_ELECTIVE -> isSchoolElective
                GradeFilterPreset.ONLY_FAILED -> !item.isPassed
            }
            if (!matchesFilter) return@mapNotNull null
            if (trimmedQuery.isNotEmpty() && !matchesSearch(item, trimmedQuery)) return@mapNotNull null

            val eligible = isEligibleForGpa(item)
            val counted = eligible && item.recordKey in countedInScope
            val note = when {
                item.isInvalidated -> "成绩已作废，不计入 GPA"
                !eligible -> "不计绩点"
                !counted && attemptPolicy == GpaAttemptPolicy.FIRST_ATTEMPT -> "首考口径未计入（已计首次考试）"
                !counted && attemptPolicy == GpaAttemptPolicy.HIGHEST_GRADE -> "最高口径未计入（已计更高成绩）"
                else -> null
            }
            DisplayedGradeItem(
                item = item,
                recordKey = item.recordKey,
                effectiveIsOutsidePlanOther = isOther,
                effectiveIsSchoolElective = isSchoolElective,
                isEligibleForGpa = eligible,
                isCountedInPolicy = counted,
                isSelectedForCustomGpa = isCustomGpaMode && eligible && item.recordKey in effectiveCustomKeys,
                statusNote = note,
                isNewlyReleased = item.recordKey in unseen,
            )
        }

        val groups = buildGroups(displayed, sortMode, attemptPolicy)
        return GradesUiState(
            isLoading = isLoading,
            isRefreshing = isRefreshing,
            isOfflineCached = isOfflineCached,
            cachedAtEpochMillis = cachedAtEpochMillis,
            error = error,
            vpnConflict = vpnConflict,
            inlineNotice = inlineNotice,
            evaluationNotice = evaluationNotice,
            gradeWatch = gradeWatch,
            auditSource = auditSource,
            selectedScope = effectiveScope,
            availableScopes = availableScopes,
            attemptPolicy = attemptPolicy,
            filterPreset = filterPreset,
            sortMode = sortMode,
            searchQuery = searchQuery,
            autoSummary = autoSummary,
            isCustomGpaMode = isCustomGpaMode,
            customSummary = customSummary,
            groupedItems = groups,
            totalCountInScope = scopedGrades.size,
            filteredCount = displayed.size,
            totalAllGradesCount = allGrades.size,
        )
    }

    private fun buildGroups(
        displayed: List<DisplayedGradeItem>,
        sortMode: GradeSortMode,
        attemptPolicy: GpaAttemptPolicy,
    ): List<GradeTermGroup> {
        if (displayed.isEmpty()) return emptyList()
        return when (sortMode) {
            GradeSortMode.TERM_DESC -> {
                data class TermBucketKey(
                    val year: Int?,
                    val semesterCode: String?,
                    val label: String,
                )
                val grouped = displayed.groupBy { row ->
                    val resolved = resolveTerm(row.item)
                    TermBucketKey(resolved.year, resolved.semesterCode, resolved.label)
                }
                grouped.entries
                    .sortedWith(
                        compareByDescending<Map.Entry<TermBucketKey, List<DisplayedGradeItem>>> {
                            it.key.year ?: Int.MIN_VALUE
                        }.thenByDescending {
                            semesterOrder(it.key.semesterCode)
                        }.thenBy { it.key.label },
                    )
                    .map { (key, rows) ->
                        val rawItems = rows.map { it.item }
                        val termCounted = selectCountedRecordKeys(rawItems, attemptPolicy)
                        val groupKey = if (key.year != null && key.semesterCode != null) {
                            "${key.year}-${key.semesterCode}"
                        } else {
                            key.label
                        }
                        GradeTermGroup(
                            groupKey = groupKey,
                            termLabel = key.label,
                            summary = computeMetrics(rawItems, termCounted),
                            items = rows,
                        )
                    }
            }

            GradeSortMode.GRADE_POINT_DESC -> {
                val sorted = displayed.sortedWith(
                    compareByDescending<DisplayedGradeItem> { it.item.gradePoint ?: Double.NEGATIVE_INFINITY }
                        .thenByDescending { it.item.credit }
                        .thenBy { it.item.courseName },
                )
                val rawItems = sorted.map { it.item }
                listOf(
                    GradeTermGroup(
                        groupKey = "sorted_gp",
                        termLabel = "按绩点从高到低",
                        summary = computeMetrics(rawItems, selectCountedRecordKeys(rawItems, attemptPolicy)),
                        items = sorted,
                    ),
                )
            }

            GradeSortMode.CREDIT_DESC -> {
                val sorted = displayed.sortedWith(
                    compareByDescending<DisplayedGradeItem> { it.item.credit }
                        .thenByDescending { it.item.gradePoint ?: Double.NEGATIVE_INFINITY }
                        .thenBy { it.item.courseName },
                )
                val rawItems = sorted.map { it.item }
                listOf(
                    GradeTermGroup(
                        groupKey = "sorted_credit",
                        termLabel = "按学分从高到低",
                        summary = computeMetrics(rawItems, selectCountedRecordKeys(rawItems, attemptPolicy)),
                        items = sorted,
                    ),
                )
            }
        }
    }

    private fun matchesSearch(item: GradeItem, query: String): Boolean =
        item.courseName.contains(query, ignoreCase = true) ||
            item.courseId.contains(query, ignoreCase = true) ||
            item.courseNature.contains(query, ignoreCase = true) ||
            item.courseCategory.contains(query, ignoreCase = true) ||
            item.termLabel.contains(query, ignoreCase = true)

    private fun courseMergeKey(item: GradeItem): String {
        val id = item.courseId.trim()
        return if (id.isNotEmpty()) "id:${id.lowercase()}" else "name:${item.courseName.trim().lowercase()}"
    }

    private fun semesterOrder(code: String?): Int = when (code) {
        "3" -> 1
        "12" -> 2
        "16" -> 3
        else -> 0
    }

    private fun termAscSortKey(item: GradeItem): Int {
        val r = resolveTerm(item)
        val year = r.year ?: 9999
        val sem = when (r.semesterCode) {
            "3" -> 1
            "12" -> 2
            "16" -> 3
            else -> 9
        }
        return year * 10 + sem
    }
}
