package com.ujsbox.app

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.ujsbox.feature.academic.CalendarExportResult
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed interface CalendarSyncOutcome {
    data class Success(
        val syncedCount: Int,
        val failedCount: Int,
        val calendarName: String,
    ) : CalendarSyncOutcome

    data object PermissionRequired : CalendarSyncOutcome
    data object EmptySchedule : CalendarSyncOutcome
    data class Error(val message: String) : CalendarSyncOutcome
}

sealed interface CalendarClearOutcome {
    data class Success(
        val removedEvents: Int,
        val calendarRemoved: Boolean,
    ) : CalendarClearOutcome

    data object PermissionRequired : CalendarClearOutcome
    data object NothingToClear : CalendarClearOutcome
    data class Error(val message: String) : CalendarClearOutcome
}

data class CalendarSyncMetadata(
    val hasDedicatedCalendar: Boolean,
    val lastSyncedCount: Int,
    val lastSyncedTerm: String?,
)

object AcademicCalendarBridge {
    private const val LOCAL_ACCOUNT_NAME = "com.ujsbox.app.timetable"
    private const val LOCAL_CALENDAR_NAME = "ujsbox_timetable_dedicated"
    private const val DEFAULT_CALENDAR_DISPLAY_NAME = "UJS Box 课表"
    private const val SHANGHAI_TZ = "Asia/Shanghai"
    private const val EXPORTS_SUBDIR = "exports"
    private const val PREFS_NAME = "ujs_academic_calendar_bridge"
    private const val KEY_CALENDAR_ID = "dedicated_calendar_id"
    private const val KEY_LAST_SYNCED_COUNT = "last_synced_count"
    private const val KEY_LAST_SYNCED_TERM = "last_synced_term"

    val requiredCalendarPermissions: Array<String> = arrayOf(
        Manifest.permission.READ_CALENDAR,
        Manifest.permission.WRITE_CALENDAR,
    )

    fun hasCalendarPermissions(context: Context): Boolean = requiredCalendarPermissions.all { permission ->
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }

    fun readSyncMetadata(context: Context): CalendarSyncMetadata {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val calId = prefs.getLong(KEY_CALENDAR_ID, -1L)
        return CalendarSyncMetadata(
            hasDedicatedCalendar = calId > 0L,
            lastSyncedCount = prefs.getInt(KEY_LAST_SYNCED_COUNT, 0),
            lastSyncedTerm = prefs.getString(KEY_LAST_SYNCED_TERM, null),
        )
    }

    fun shareIcsFile(context: Context, result: CalendarExportResult): Result<Unit> = runCatching {
        require(result.events.isNotEmpty() && result.icsContent.isNotBlank()) { "当前学期没有可导出的日程" }
        val exportDir = File(context.cacheDir, EXPORTS_SUBDIR).apply { mkdirs() }
        val safeFilename = sanitizeFilename(result.filename)
        // Clean up older temporary .ics files so cache storage never accumulates.
        exportDir.listFiles()?.forEach { existing ->
            if (existing.isFile && existing.extension.equals("ics", ignoreCase = true) && existing.name != safeFilename) {
                runCatching { existing.delete() }
            }
        }
        val outputFile = File(exportDir, safeFilename)
        outputFile.writeText(result.icsContent, Charsets.UTF_8)

        val authority = "${context.packageName}.fileprovider"
        val contentUri = FileProvider.getUriForFile(context, authority, outputFile)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/calendar"
            putExtra(Intent.EXTRA_STREAM, contentUri)
            putExtra(Intent.EXTRA_SUBJECT, "${result.calendarName} · ${result.termLabel}")
            clipData = ClipData.newRawUri(safeFilename, contentUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(sendIntent, "导出课表日历 (.ics)").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        context.startActivity(chooser)
    }

    fun sharePlainText(context: Context, subject: String, text: String): Result<Unit> = runCatching {
        require(text.isNotBlank()) { "分享内容为空" }
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        val chooser = Intent.createChooser(sendIntent, subject).apply {
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        context.startActivity(chooser)
    }

    suspend fun syncToDedicatedCalendar(
        context: Context,
        result: CalendarExportResult,
        calendarColorArgb: Int,
    ): CalendarSyncOutcome = withContext(Dispatchers.IO) {
        if (!hasCalendarPermissions(context)) {
            return@withContext CalendarSyncOutcome.PermissionRequired
        }
        if (result.events.isEmpty()) {
            return@withContext CalendarSyncOutcome.EmptySchedule
        }

        val appContext = context.applicationContext
        val resolver = appContext.contentResolver
        val displayName = result.calendarName.ifBlank { DEFAULT_CALENDAR_DISPLAY_NAME }

        try {
            val calendarId = findOrCreateDedicatedCalendar(
                context = appContext,
                displayName = displayName,
                calendarColorArgb = calendarColorArgb,
            ) ?: return@withContext CalendarSyncOutcome.Error("无法在系统日历中创建专属日历「$displayName」，建议改用导出 .ics 文件。")

            // Clean previous events exclusively inside our dedicated local calendar.
            resolver.delete(
                asSyncAdapter(CalendarContract.Events.CONTENT_URI),
                "${CalendarContract.Events.CALENDAR_ID} = ?",
                arrayOf(calendarId.toString()),
            )

            var synced = 0
            var failed = 0
            for (event in result.events) {
                val reminderMinutes = event.reminderMinutes?.takeIf { it > 0 }
                val values = ContentValues().apply {
                    put(CalendarContract.Events.CALENDAR_ID, calendarId)
                    put(CalendarContract.Events.TITLE, event.title)
                    put(CalendarContract.Events.EVENT_LOCATION, event.location)
                    put(CalendarContract.Events.DESCRIPTION, event.notes)
                    put(CalendarContract.Events.DTSTART, event.startEpochSeconds * 1000L)
                    put(CalendarContract.Events.DTEND, event.endEpochSeconds * 1000L)
                    put(CalendarContract.Events.EVENT_TIMEZONE, SHANGHAI_TZ)
                    put(CalendarContract.Events.HAS_ALARM, if (reminderMinutes != null) 1 else 0)
                }
                val insertedUri = runCatching {
                    resolver.insert(CalendarContract.Events.CONTENT_URI, values)
                }.getOrNull()
                val eventId = insertedUri?.let { runCatching { ContentUris.parseId(it) }.getOrNull() }
                if (eventId != null && eventId > 0L) {
                    synced++
                    if (reminderMinutes != null) {
                        val reminderValues = ContentValues().apply {
                            put(CalendarContract.Reminders.EVENT_ID, eventId)
                            put(CalendarContract.Reminders.MINUTES, reminderMinutes)
                            put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
                        }
                        runCatching { resolver.insert(CalendarContract.Reminders.CONTENT_URI, reminderValues) }
                    }
                } else {
                    failed++
                }
            }

            saveMetadata(
                context = appContext,
                calendarId = calendarId,
                syncedCount = synced,
                termLabel = result.termLabel,
            )
            CalendarSyncOutcome.Success(
                syncedCount = synced,
                failedCount = failed,
                calendarName = displayName,
            )
        } catch (_: SecurityException) {
            CalendarSyncOutcome.PermissionRequired
        } catch (_: Exception) {
            CalendarSyncOutcome.Error("写入系统日历失败，建议改用导出 .ics 文件手动导入。")
        }
    }

    suspend fun clearDedicatedCalendar(context: Context): CalendarClearOutcome = withContext(Dispatchers.IO) {
        if (!hasCalendarPermissions(context)) {
            return@withContext CalendarClearOutcome.PermissionRequired
        }
        val appContext = context.applicationContext
        val resolver = appContext.contentResolver
        try {
            val dedicatedIds = queryDedicatedCalendarIds(appContext)
            if (dedicatedIds.isEmpty()) {
                clearMetadata(appContext)
                return@withContext CalendarClearOutcome.NothingToClear
            }
            var removedEvents = 0
            var removedCalendars = 0
            for (calId in dedicatedIds) {
                removedEvents += resolver.delete(
                    asSyncAdapter(CalendarContract.Events.CONTENT_URI),
                    "${CalendarContract.Events.CALENDAR_ID} = ?",
                    arrayOf(calId.toString()),
                )
                removedCalendars += resolver.delete(
                    asSyncAdapter(CalendarContract.Calendars.CONTENT_URI),
                    "${CalendarContract.Calendars._ID} = ? AND ${CalendarContract.Calendars.ACCOUNT_NAME} = ? AND ${CalendarContract.Calendars.ACCOUNT_TYPE} = ?",
                    arrayOf(calId.toString(), LOCAL_ACCOUNT_NAME, CalendarContract.ACCOUNT_TYPE_LOCAL),
                )
            }
            clearMetadata(appContext)
            CalendarClearOutcome.Success(
                removedEvents = removedEvents,
                calendarRemoved = removedCalendars > 0,
            )
        } catch (_: SecurityException) {
            CalendarClearOutcome.PermissionRequired
        } catch (_: Exception) {
            CalendarClearOutcome.Error("清除专属日历失败，请在系统日历中检查或重试。")
        }
    }

    private fun queryDedicatedCalendarIds(context: Context): List<Long> {
        val ids = mutableListOf<Long>()
        val projection = arrayOf(CalendarContract.Calendars._ID)
        val selection = "${CalendarContract.Calendars.ACCOUNT_NAME} = ? AND ${CalendarContract.Calendars.ACCOUNT_TYPE} = ?"
        val selectionArgs = arrayOf(LOCAL_ACCOUNT_NAME, CalendarContract.ACCOUNT_TYPE_LOCAL)
        context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            null,
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getLong(0)
                if (id > 0L) ids.add(id)
            }
        }
        return ids
    }

    private fun findOrCreateDedicatedCalendar(
        context: Context,
        displayName: String,
        calendarColorArgb: Int,
    ): Long? {
        val existingIds = queryDedicatedCalendarIds(context)
        if (existingIds.isNotEmpty()) {
            val id = existingIds.first()
            val updateValues = ContentValues().apply {
                put(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, displayName)
                put(CalendarContract.Calendars.CALENDAR_COLOR, calendarColorArgb)
                put(CalendarContract.Calendars.VISIBLE, 1)
            }
            runCatching {
                context.contentResolver.update(
                    asSyncAdapter(CalendarContract.Calendars.CONTENT_URI),
                    updateValues,
                    "${CalendarContract.Calendars._ID} = ? AND ${CalendarContract.Calendars.ACCOUNT_NAME} = ? AND ${CalendarContract.Calendars.ACCOUNT_TYPE} = ?",
                    arrayOf(id.toString(), LOCAL_ACCOUNT_NAME, CalendarContract.ACCOUNT_TYPE_LOCAL),
                )
            }
            return id
        }

        val values = ContentValues().apply {
            put(CalendarContract.Calendars.ACCOUNT_NAME, LOCAL_ACCOUNT_NAME)
            put(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            put(CalendarContract.Calendars.NAME, LOCAL_CALENDAR_NAME)
            put(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, displayName)
            put(CalendarContract.Calendars.CALENDAR_COLOR, calendarColorArgb)
            put(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL, CalendarContract.Calendars.CAL_ACCESS_OWNER)
            put(CalendarContract.Calendars.OWNER_ACCOUNT, LOCAL_ACCOUNT_NAME)
            put(CalendarContract.Calendars.CALENDAR_TIME_ZONE, SHANGHAI_TZ)
            put(CalendarContract.Calendars.SYNC_EVENTS, 1)
            put(CalendarContract.Calendars.VISIBLE, 1)
        }
        val uri = context.contentResolver.insert(asSyncAdapter(CalendarContract.Calendars.CONTENT_URI), values)
        return uri?.let { runCatching { ContentUris.parseId(it) }.getOrNull() }?.takeIf { it > 0L }
    }

    private fun asSyncAdapter(uri: Uri): Uri = uri.buildUpon()
        .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
        .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, LOCAL_ACCOUNT_NAME)
        .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
        .build()

    private fun saveMetadata(context: Context, calendarId: Long, syncedCount: Int, termLabel: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putLong(KEY_CALENDAR_ID, calendarId)
            .putInt(KEY_LAST_SYNCED_COUNT, syncedCount)
            .putString(KEY_LAST_SYNCED_TERM, termLabel)
            .apply()
    }

    fun clearLocalExportFilesAndMetadata(context: Context) {
        val appContext = context.applicationContext
        val exportDir = File(appContext.cacheDir, EXPORTS_SUBDIR)
        if (exportDir.exists()) {
            runCatching { exportDir.deleteRecursively() }
        }
        clearMetadata(appContext)
    }

    private fun clearMetadata(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().apply()
    }

    private fun sanitizeFilename(raw: String): String {
        val cleaned = raw.trim().replace(Regex("[^A-Za-z0-9._-]"), "_")
        val base = cleaned.ifBlank { "ujsbox-timetable.ics" }
        return if (base.endsWith(".ics", ignoreCase = true)) base else "$base.ics"
    }
}
