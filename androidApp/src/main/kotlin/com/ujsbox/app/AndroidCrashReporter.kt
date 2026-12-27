package com.ujsbox.app

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import com.ujsbox.core.common.BreadcrumbSink
import com.ujsbox.core.common.CrashReport
import com.ujsbox.core.common.CrashReportFormatter
import com.ujsbox.core.common.CrashReportSanitizer
import com.ujsbox.core.common.DiagnosticLogStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.UUID
import kotlin.math.abs

internal data class HistoricalExitSnapshot(
    val timestampMillis: Long,
    val title: String,
    val summary: String,
    val trace: String,
)

/**
 * Local-only Android crash reporter and rolling sanitized breadcrumb recorder.
 * Never uploads crash data automatically and never stores raw credentials, tokens, coordinates,
 * free-form exception messages, or payment strings.
 */
internal class AndroidCrashReporter internal constructor(
    private val directory: File,
    private val appVersion: String,
    private val osVersion: String,
    private val exitReasonsProvider: () -> List<HistoricalExitSnapshot> = { emptyList() },
) : BreadcrumbSink {
    private val ioLock = Any()
    private val breadcrumbsFile = File(directory, "breadcrumbs.log")
    private val previousBreadcrumbsFile = File(directory, "breadcrumbs_prev.log")
    private val reportsFile = File(directory, "crash_reports.json")
    private val lastExitFile = File(directory, "last_exit_timestamp.txt")

    private val _reports = MutableStateFlow<List<CrashReport>>(emptyList())
    val reports: StateFlow<List<CrashReport>> = _reports.asStateFlow()

    private val _unacknowledgedCrash = MutableStateFlow<CrashReport?>(null)
    val unacknowledgedCrash: StateFlow<CrashReport?> = _unacknowledgedCrash.asStateFlow()

    private var installed = false
    private var previousHandler: Thread.UncaughtExceptionHandler? = null

    fun install() {
        synchronized(ioLock) {
            if (installed) return
            installed = true
            directory.mkdirs()

            val previousBreadcrumbs = rotateBreadcrumbsLocked()
            val loaded = loadReportsLocked().toMutableList()
            val changed = ingestHistoricalExitsLocked(loaded, previousBreadcrumbs)
            if (changed) {
                loaded.sortByDescending { it.timestampEpochMillis }
                val trimmed = loaded.take(MAX_STORED_REPORTS)
                saveReportsLocked(trimmed)
                publishLocked(trimmed)
            } else {
                publishLocked(loaded)
            }

            previousHandler = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                try {
                    recordUncaughtThrowable(thread.name, throwable)
                } catch (_: Throwable) {
                    // Never suppress the platform crash handler if local capture fails.
                }
                previousHandler?.uncaughtException(thread, throwable)
            }
        }
    }

    fun attachBreadcrumbSink(store: DiagnosticLogStore) {
        store.setBreadcrumbSink(this)
    }

    override fun onEntry(line: String) {
        val safeLine = CrashReportSanitizer.sanitizeLine(line)
        if (safeLine.isBlank()) return
        synchronized(ioLock) {
            directory.mkdirs()
            val existing = if (breadcrumbsFile.exists()) {
                runCatching { breadcrumbsFile.readLines(Charsets.UTF_8) }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            val updated = (existing + safeLine).takeLast(MAX_BREADCRUMB_LINES)
            runCatching {
                breadcrumbsFile.writeText(updated.joinToString("\n") + "\n", Charsets.UTF_8)
            }
        }
    }

    internal fun recordUncaughtThrowable(
        threadName: String,
        throwable: Throwable,
        nowMillis: Long = System.currentTimeMillis(),
    ): CrashReport = synchronized(ioLock) {
        directory.mkdirs()
        val breadcrumbs = runCatching {
            if (breadcrumbsFile.exists()) breadcrumbsFile.readText(Charsets.UTF_8) else ""
        }.getOrDefault("")
        val typeName = throwable::class.java.simpleName.ifBlank { throwable::class.java.name }
        val topFrame = throwable.stackTrace.firstOrNull()?.toString()
        val summary = buildString {
            append("Thread=")
            append(threadName)
            append(" · ")
            append(throwable::class.java.name)
            if (!topFrame.isNullOrBlank()) {
                append(" @ ")
                append(topFrame)
            }
        }
        val report = CrashReport.sanitized(
            id = makeSafeReportId("and-unc", nowMillis),
            timestampEpochMillis = nowMillis,
            platform = "Android",
            appVersion = appVersion,
            osVersion = osVersion,
            source = "uncaught_exception",
            title = typeName,
            summary = summary,
            stackTrace = formatStructuralStackTrace(throwable),
            breadcrumbs = breadcrumbs,
            acknowledged = false,
        )
        val merged = (listOf(report) + loadReportsLocked())
            .distinctBy { it.id }
            .sortedByDescending { it.timestampEpochMillis }
            .take(MAX_STORED_REPORTS)
        saveReportsLocked(merged)
        publishLocked(merged)
        report
    }

    fun acknowledge(reportId: String) {
        synchronized(ioLock) {
            val updated = _reports.value.map { item ->
                if (item.id == reportId) item.copy(acknowledged = true) else item
            }
            saveReportsLocked(updated)
            publishLocked(updated)
        }
    }

    fun clearAll() {
        synchronized(ioLock) {
            saveReportsLocked(emptyList())
            publishLocked(emptyList())
        }
    }

    fun markdown(report: CrashReport): String = CrashReportFormatter.formatMarkdown(report)

    fun githubIssueUrl(report: CrashReport): String =
        CrashReportFormatter.buildGitHubIssueUrl(report, CrashReportFormatter.DEFAULT_GITHUB_REPO)

    private fun rotateBreadcrumbsLocked(): String {
        val previous = if (breadcrumbsFile.exists()) {
            runCatching { breadcrumbsFile.readText(Charsets.UTF_8) }.getOrDefault("")
        } else {
            ""
        }
        if (previous.isNotBlank()) {
            runCatching { previousBreadcrumbsFile.writeText(previous, Charsets.UTF_8) }
        }
        runCatching { breadcrumbsFile.writeText("", Charsets.UTF_8) }
        return previous
    }

    private fun loadReportsLocked(): List<CrashReport> {
        if (!reportsFile.exists()) return emptyList()
        val raw = runCatching { reportsFile.readText(Charsets.UTF_8) }.getOrDefault("")
        if (raw.isBlank()) return emptyList()
        return CrashReportFormatter.decodeJson(raw)
    }

    private fun saveReportsLocked(list: List<CrashReport>) {
        directory.mkdirs()
        runCatching {
            reportsFile.writeText(CrashReportFormatter.encodeJson(list.take(MAX_STORED_REPORTS)), Charsets.UTF_8)
        }
    }

    private fun publishLocked(list: List<CrashReport>) {
        _reports.value = list
        _unacknowledgedCrash.value = list.firstOrNull { !it.acknowledged }
    }

    private fun ingestHistoricalExitsLocked(
        reports: MutableList<CrashReport>,
        previousBreadcrumbs: String,
    ): Boolean {
        val lastTimestamp = if (lastExitFile.exists()) {
            runCatching { lastExitFile.readText(Charsets.UTF_8).trim().toLong() }.getOrDefault(0L)
        } else {
            0L
        }
        val exits = runCatching { exitReasonsProvider() }.getOrDefault(emptyList())
        if (exits.isEmpty()) return false

        var maxSeen = lastTimestamp
        var changed = false
        for (exit in exits) {
            if (exit.timestampMillis > maxSeen) maxSeen = exit.timestampMillis
            if (exit.timestampMillis <= lastTimestamp) continue
            val alreadyCaptured = reports.any { existing ->
                abs(existing.timestampEpochMillis - exit.timestampMillis) <= DUPLICATE_WINDOW_MS
            }
            if (alreadyCaptured) continue
            val report = CrashReport.sanitized(
                id = makeSafeReportId("and-ext", exit.timestampMillis),
                timestampEpochMillis = exit.timestampMillis,
                platform = "Android",
                appVersion = appVersion,
                osVersion = osVersion,
                source = "app_exit_info",
                title = exit.title,
                summary = exit.summary,
                stackTrace = exit.trace,
                breadcrumbs = previousBreadcrumbs,
                acknowledged = false,
            )
            reports.add(0, report)
            changed = true
        }
        if (maxSeen > lastTimestamp) {
            runCatching { lastExitFile.writeText(maxSeen.toString(), Charsets.UTF_8) }
        }
        return changed
    }

    companion object {
        private const val MAX_BREADCRUMB_LINES = 80
        private const val MAX_STORED_REPORTS = 10
        private const val DUPLICATE_WINDOW_MS = 10_000L
        private const val MAX_EXIT_TRACE_BYTES = 8192
        private const val MAX_CAUSE_DEPTH = 5
        private const val MAX_FRAMES_PER_THROWABLE = 40

        /**
         * Generates segmented hex IDs that never contain 9+ consecutive decimal digits,
         * preventing `CrashReportSanitizer` from collapsing distinct crash IDs into `[REDACTED]`.
         */
        internal fun makeSafeReportId(prefix: String, epochMillis: Long): String {
            val hex = (epochMillis and 0x0000_FFFF_FFFF_FFFFL).toString(16).padStart(12, '0')
            val suffix = UUID.randomUUID().toString().substring(0, 8).lowercase()
            return "$prefix-${hex.substring(0, 4)}-${hex.substring(4, 8)}-${hex.substring(8, 12)}-$suffix"
        }

        /**
         * Emits only exception class names and stack frames without free-form `Throwable.message`
         * strings so arbitrary runtime payloads (coordinates, unlabelled tokens) can never leak.
         */
        internal fun formatStructuralStackTrace(root: Throwable): String = buildString {
            var current: Throwable? = root
            var depth = 0
            val seen = HashSet<Throwable>()
            while (current != null && depth < MAX_CAUSE_DEPTH && seen.add(current)) {
                if (depth > 0) appendLine("Caused by: ${current::class.java.name}")
                else appendLine(current::class.java.name)
                val frames = current.stackTrace
                val limit = minOf(frames.size, MAX_FRAMES_PER_THROWABLE)
                for (i in 0 until limit) {
                    appendLine("\tat ${frames[i]}")
                }
                if (frames.size > limit) {
                    appendLine("\t... ${frames.size - limit} more")
                }
                current = current.cause
                depth += 1
            }
        }.trimEnd()

        fun create(context: Context): AndroidCrashReporter {
            val appContext = context.applicationContext
            val dir = File(appContext.filesDir, "diagnostics")
            val appVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
            val osVersion = "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
            return AndroidCrashReporter(
                directory = dir,
                appVersion = appVersion,
                osVersion = osVersion,
                exitReasonsProvider = { readHistoricalExits(appContext) },
            )
        }

        private fun readHistoricalExits(context: Context): List<HistoricalExitSnapshot> {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
            val manager = context.getSystemService(ActivityManager::class.java) ?: return emptyList()
            val reasons = runCatching {
                manager.getHistoricalProcessExitReasons(context.packageName, 0, 5)
            }.getOrDefault(emptyList())
            return reasons.mapNotNull { info ->
                val title = when (info.reason) {
                    ApplicationExitInfo.REASON_CRASH -> "Process Crash"
                    ApplicationExitInfo.REASON_CRASH_NATIVE -> "Native Crash (SIG${info.status})"
                    ApplicationExitInfo.REASON_ANR -> "Application Not Responding (ANR)"
                    else -> return@mapNotNull null
                }
                // REASON_CRASH_NATIVE traceInputStream is a binary protobuf tombstone, not UTF-8 text.
                val trace = if (info.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) {
                    "native_exit reason=${info.reason} signal=${info.status}"
                } else {
                    runCatching {
                        info.traceInputStream?.use { stream ->
                            val buffer = ByteArray(MAX_EXIT_TRACE_BYTES)
                            val count = stream.read(buffer)
                            if (count > 0) String(buffer, 0, count, Charsets.UTF_8) else ""
                        }.orEmpty()
                    }.getOrDefault("")
                }
                HistoricalExitSnapshot(
                    timestampMillis = info.timestamp,
                    title = title,
                    summary = "进程异常退出 (reason=${info.reason}, status=${info.status})",
                    trace = trace,
                )
            }
        }
    }
}
