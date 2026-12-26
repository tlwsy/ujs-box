package com.ujsbox.feature.academic

import com.ujsbox.core.common.DomainError
import com.ujsbox.schoolauth.CampusFailure
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil

internal object GradeWatchSchedule {
    private suspend fun <T> optionalCache(read: suspend () -> T?): T? = try {
        read()
    } catch (e: CampusFailure) {
        if (e.error !is DomainError.ParseFailure) throw e
        null // Corrupt calendar or exam caches must not block a fresh grades query.
    }

    suspend fun project(repo: AcademicRepository, account: GradeWatchAccount, now: Long): GradeWatchAccount {
        val date = UjsAcademicCalendar.currentShanghaiDate(now / 1000)
        val term = AcademicTerm.current(date)
        val config = optionalCache { repo.readCalendar(account.scope, term) } ?: UjsAcademicCalendar.defaultConfigFor(term)
        fun peak(calendar: TermCalendarConfig) = when (val week = UjsAcademicCalendar.resolveWeekStatus(calendar, date)) {
            is CalendarWeekStatus.InTerm -> week.week > calendar.totalWeeks - 4
            is CalendarWeekStatus.AfterTerm -> calendar.lastTeachingDay().daysUntil(date) in 1..21
            is CalendarWeekStatus.BeforeTerm -> false
        }
        // AcademicTerm.current rolls to spring on February 1, sometimes still within fall grading.
        val previous = if (term.semesterCode == "12") AcademicTerm.forSemester(term.academicYear, "3")
            else AcademicTerm.forSemester(term.academicYear - 1, "12")
        val isPeak = peak(config) || optionalCache { repo.cached(term) }?.exams.orEmpty().any { exam ->
            val time = ZfExamTimeParser.parse(exam.examTimeText) ?: return@any false
            date.daysUntil(LocalDate.parse(time.dateIso)) in -14..7
        } || (UjsAcademicCalendar.resolveWeekStatus(config, date) is CalendarWeekStatus.BeforeTerm &&
            peak(optionalCache { repo.readCalendar(account.scope, previous) } ?: UjsAcademicCalendar.defaultConfigFor(previous)))
        val minutes = when (account.settings.cadence) {
            GradeWatchCadence.SMART -> if (isPeak) 60 else 360
            GradeWatchCadence.MINUTES_30 -> 30
            GradeWatchCadence.HOURS_1 -> 60
            GradeWatchCadence.HOURS_3 -> 180
            GradeWatchCadence.HOURS_6 -> 360
        }
        val next = account.status.lastCheckedAtEpochMillis?.plus(minutes * 60_000L)
        return account.withStatus(account.status.copy(effectiveIntervalMinutes = minutes, isPeakSeason = isPeak,
            nextRecommendedCheckAtEpochMillis = next))
    }

    fun skip(account: GradeWatchAccount, source: GradeWatchCheckSource, force: Boolean, now: Long): Boolean {
        val minute = UjsClassSchedule.currentShanghaiMinuteOfDay(now / 1000)
        if (source == GradeWatchCheckSource.BACKGROUND && account.settings.quietHoursEnabled &&
            minute !in 420 until 1380) return true
        val last = account.status.lastCheckedAtEpochMillis ?: return false
        val interval = if (force) 30 else account.status.effectiveIntervalMinutes
        return now - last < interval.coerceAtLeast(30) * 60_000L
    }
}
