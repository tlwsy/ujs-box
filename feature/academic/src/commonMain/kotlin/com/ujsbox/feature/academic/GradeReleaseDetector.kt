package com.ujsbox.feature.academic

import kotlinx.serialization.Serializable

internal const val MAX_WATCH_LENGTH = 1_000_000
private const val MAX_RECORDS = 600
private const val MAX_RECENT = 32

@Serializable
internal data class GradeWatchData(
    val status: GradeWatchStatus = GradeWatchStatus(),
    val knownFingerprints: Map<String, String> = emptyMap(),
    val notifiedFingerprints: Set<String> = emptySet(),
) {
    fun bounded() = copy(
        status = status.copy(
            unseenNewGradeKeys = status.unseenNewGradeKeys.distinct().take(MAX_RECORDS),
            recentNewGrades = status.recentNewGrades.take(MAX_RECENT),
        ),
        knownFingerprints = knownFingerprints.entries.take(MAX_RECORDS).associate { it.toPair() },
        notifiedFingerprints = notifiedFingerprints.toList().takeLast(MAX_RECORDS).toSet(),
    )
}

internal data class GradeWatchAccount(
    val scope: String,
    val settings: GradeWatchSettings = GradeWatchSettings(),
    val data: GradeWatchData = GradeWatchData(),
) {
    val status get() = data.status
    fun withStatus(status: GradeWatchStatus) = copy(data = data.copy(status = status))
}

internal interface GradeWatchStore {
    suspend fun read(scope: String): GradeWatchAccount
    suspend fun save(account: GradeWatchAccount, saveSettings: Boolean)
}

internal val GradeBookSnapshot.watchBlocked: Boolean get() = evaluationNotice?.let {
    it.queryBlocked || grades.isEmpty()
} == true

internal object GradeReleaseDetector {
    private val pending = setOf("", "-", "--", "—", "待定", "待公布", "待发布", "未公布", "未发布", "未出分",
        "未录入", "暂无", "暂无成绩", "待录入", "待评定", "待出分", "成绩待定", "未评定", "未登分",
        "待审核", "未审核", "pending", "tbd", "null")

    data class Diff(val data: GradeWatchData, val items: List<GradeReleaseItem>)

    fun detect(previous: GradeWatchData, book: GradeBookSnapshot, now: Long): Diff {
        val status = previous.status
        if (book.watchBlocked) return Diff(previous.copy(status = status.copy(
            phase = GradeWatchPhase.EVALUATION_BLOCKED, lastErrorMessage = "请完成教学评价后再查询成绩",
        )), emptyList())

        // Bound the input before diffing so identical oversized transcripts do not rotate the baseline.
        val rows = GradeGpaCalculator.ensureRecordKeys(book.grades).sortedWith(
            compareByDescending<GradeItem> { it.academicYear }.thenByDescending { it.semesterCode?.toIntOrNull() }
                .thenBy { it.recordKey },
        ).take(MAX_RECORDS)
        val known = linkedMapOf<String, String>()
        val notified = previous.notifiedFingerprints.toMutableSet()
        val releases = mutableListOf<GradeReleaseItem>()
        for (grade in rows) {
            val key = grade.recordKey
            val score = grade.scoreText.trim()
            val fingerprint = "${score.length}:$score|${grade.gradePoint}|${grade.isPassed}|${grade.isInvalidated}"
            known[key] = fingerprint
            if (grade.isInvalidated || score.lowercase() in pending) continue
            val before = previous.knownFingerprints[key]
            if (before == fingerprint) continue
            val identity = "${key.length}:$key|$fingerprint"
            // Historical published scores are also consumed, so a rollback cannot re-alert.
            if (!notified.add(identity) || !status.baselineInitialized) continue
            releases += GradeReleaseItem(
                key, grade.courseId, grade.courseName, grade.termLabel, grade.credit, score,
                grade.gradePoint, grade.isPassed, isScoreUpdate = before != null, detectedAtEpochMillis = now,
            )
        }
        // Keep missing records for temporary omissions, after records present in the latest response.
        previous.knownFingerprints.forEach { (key, value) -> if (key !in known) known[key] = value }
        val updated = status.copy(
            phase = GradeWatchPhase.ACTIVE, baselineInitialized = true, lastErrorMessage = null,
            sessionExpiredNotified = false,
            unseenNewGradeKeys = releases.map { it.recordKey } + status.unseenNewGradeKeys,
            recentNewGrades = (releases + status.recentNewGrades).distinctBy { it.recordKey },
        )
        return Diff(GradeWatchData(updated, known, notified).bounded(), releases)
    }
}

internal object GradeAlertNotificationBuilder {
    private const val GRADES = "ujsbox://academic?tab=grades&"
    private const val HEX = "0123456789ABCDEF"

    private fun encodeKey(key: String) = buildString {
        for (byte in key.encodeToByteArray()) {
            val n = byte.toInt() and 255
            val c = n.toChar()
            if (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "-._~") append(c)
            else append('%').append(HEX[n shr 4]).append(HEX[n and 15])
        }
    }

    fun expired() = GradeAlertNotification(
        "grades:reauth", "出分提醒已暂停", "校园登录已过期，轻触重新登录", GRADES + "reauth=1", isSessionExpired = true,
    )

    fun grades(items: List<GradeReleaseItem>, showScore: Boolean): GradeAlertNotification {
        val first = items.first()
        val n = items.size
        val body = when {
            !showScore && n == 1 -> "《${first.courseName}》成绩已公布，轻触查看详情"
            !showScore -> "《${first.courseName}》等 $n 门课程已出分，轻触查看"
            n == 1 -> "《${first.courseName}》：${first.scoreText}" + (first.gradePoint?.let { "（绩点 $it）" } ?: "")
            else -> items.take(2).joinToString("、") { "《${it.courseName}》：${it.scoreText}" } + "等 $n 门"
        }
        val highlight = if (n == 1) encodeKey(first.recordKey) else "unseen"
        return GradeAlertNotification(
            "grades:${first.detectedAtEpochMillis}", if (n == 1) "新成绩发布" else "新发布 $n 门成绩",
            body, GRADES + "highlight=" + highlight, highlightedRecordKeys = items.map { it.recordKey },
        )
    }
}
