import Foundation

/// Wire-compatible DTOs matching KMP `ExamCountdownWidgetSnapshot` JSON v1
/// (`docs/grade-alerts-exam-widget-contracts.md`).
/// Compiled into both `UJSBox` and `UJSBoxWidgets` without linking `UJSBoxShared`.
struct ExamCountdownWidgetExamDTO: Codable, Hashable, Sendable, Identifiable {
    let examId: String
    let courseName: String
    let examTimeText: String
    let dateIso: String?
    let startText: String?
    let endText: String?
    let startEpochSeconds: Int64?
    let endEpochSeconds: Int64?
    let location: String
    let seatNumber: String
    let termLabel: String
    let isTimeParsed: Bool

    var id: String { "\(examId)-\(startEpochSeconds ?? -1)" }
}

struct ExamCountdownWidgetHolidayDTO: Codable, Hashable, Sendable {
    let title: String
    let subtitle: String
    let targetDateIso: String?
    let daysRemaining: Int?
}

struct ExamCountdownWidgetSnapshotDTO: Codable, Hashable, Sendable {
    let schemaVersion: Int
    let generatedAtEpochSeconds: Int64
    let termLabel: String
    let weekStatusLabel: String
    let upcomingExams: [ExamCountdownWidgetExamDTO]
    let unscheduledExamCount: Int
    let fallbackNextCourse: TimetableWidgetCourseDTO?
    let fallbackNextCourseDayLabel: String?
    let holidayCountdown: ExamCountdownWidgetHolidayDTO?
}

enum ExamWidgetPhase: Sendable, Equatable {
    case ongoing
    case upcoming
}

struct ExamWidgetResolvedItem: Sendable, Equatable {
    let exam: ExamCountdownWidgetExamDTO
    let phase: ExamWidgetPhase
    let countdownText: String
    let liveTimerRange: ClosedRange<Date>?
}

struct ExamWidgetResolution: Sendable, Equatable {
    let nextExam: ExamWidgetResolvedItem?
    let remainingExams: [ExamCountdownWidgetExamDTO]
    let unscheduledExamCount: Int
    let fallbackCourse: TimetableWidgetCourseDTO?
    let fallbackCourseDayLabel: String?
    let holidayTitle: String?
    let holidaySubtitle: String?
    let holidayDaysRemaining: Int?
    let termLabel: String
    let weekStatusLabel: String
}

/// SideStore/AltStore-aware shared container bridge for non-secret Exam Countdown widget snapshots.
enum ExamCountdownWidgetBridge {
    static let examWidgetKind = "UJSBoxExamCountdownWidget"

    private static let snapshotFileName = "ujsbox_exam_widget_v1.json"
    private static let shanghaiTimeZone = TimeZone(identifier: "Asia/Shanghai") ?? .current

    private static func snapshotFileURL(in baseDirectory: URL) -> URL {
        baseDirectory
            .appendingPathComponent("Library", isDirectory: true)
            .appendingPathComponent("Caches", isDirectory: true)
            .appendingPathComponent(snapshotFileName, isDirectory: false)
    }

    #if !UJSBOX_WIDGET_EXTENSION
    private static func hostAppFallbackURL() -> URL? {
        FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first?
            .appendingPathComponent(snapshotFileName, isDirectory: false)
    }
    #endif

    /// Saves UTF-8 JSON v1 snapshot. Returns true if the stored payload changed.
    @discardableResult
    static func saveSnapshotJson(_ rawJson: String) -> Bool {
        guard let data = rawJson.data(using: .utf8),
              decodeSnapshot(from: data) != nil else {
            return false
        }
        var changed = false
        let resolved = TimetableWidgetBridge.resolveContainer()
        if let containerUrl = resolved.url {
            let fileUrl = snapshotFileURL(in: containerUrl)
            changed = writeIfChanged(data, to: fileUrl) || changed
        }
        #if !UJSBOX_WIDGET_EXTENSION
        if let fallbackUrl = hostAppFallbackURL() {
            changed = writeIfChanged(data, to: fallbackUrl) || changed
        }
        #endif
        return changed
    }

    @discardableResult
    static func clearSnapshot() -> Bool {
        let fm = FileManager.default
        var removed = false
        if let containerUrl = TimetableWidgetBridge.resolveContainer().url {
            let fileUrl = snapshotFileURL(in: containerUrl)
            if fm.fileExists(atPath: fileUrl.path) {
                try? fm.removeItem(at: fileUrl)
                removed = true
            }
        }
        #if !UJSBOX_WIDGET_EXTENSION
        if let fallbackUrl = hostAppFallbackURL(), fm.fileExists(atPath: fallbackUrl.path) {
            try? fm.removeItem(at: fallbackUrl)
            removed = true
        }
        #endif
        return removed
    }

    static func loadSnapshot() -> ExamCountdownWidgetSnapshotDTO? {
        if let containerUrl = TimetableWidgetBridge.resolveContainer().url {
            let fileUrl = snapshotFileURL(in: containerUrl)
            if let data = try? Data(contentsOf: fileUrl),
               let decoded = decodeSnapshot(from: data) {
                return decoded
            }
        }
        #if !UJSBOX_WIDGET_EXTENSION
        if let fallbackUrl = hostAppFallbackURL(),
           let data = try? Data(contentsOf: fallbackUrl),
           let decoded = decodeSnapshot(from: data) {
            return decoded
        }
        #endif
        return nil
    }

    static func decodeSnapshot(from data: Data) -> ExamCountdownWidgetSnapshotDTO? {
        guard !data.isEmpty else { return nil }
        guard let snapshot = try? JSONDecoder().decode(ExamCountdownWidgetSnapshotDTO.self, from: data),
              snapshot.schemaVersion == 1,
              snapshot.upcomingExams.count <= 12,
              snapshot.unscheduledExamCount >= 0 else {
            return nil
        }
        let examsValid = snapshot.upcomingExams.allSatisfy { exam in
            guard exam.isTimeParsed,
                  let start = exam.startEpochSeconds,
                  let end = exam.endEpochSeconds else {
                return false
            }
            return end > start
        }
        guard examsValid else { return nil }
        if let course = snapshot.fallbackNextCourse, course.endEpochSeconds <= course.startEpochSeconds {
            return nil
        }
        return snapshot
    }

    private static func writeIfChanged(_ data: Data, to fileUrl: URL) -> Bool {
        let fm = FileManager.default
        if let existing = try? Data(contentsOf: fileUrl), existing == data {
            return false
        }
        let parent = fileUrl.deletingLastPathComponent()
        try? fm.createDirectory(at: parent, withIntermediateDirectories: true)
        do {
            try data.write(to: fileUrl, options: [.atomic])
            return true
        } catch {
            return false
        }
    }

    // MARK: - Resolution & Timeline Boundaries

    static func resolve(snapshot: ExamCountdownWidgetSnapshotDTO, at date: Date) -> ExamWidgetResolution {
        let nowSec = Int64(date.timeIntervalSince1970)
        let remaining = snapshot.upcomingExams.filter { exam in
            guard let end = exam.endEpochSeconds else { return false }
            return end > nowSec
        }

        let nextExam: ExamWidgetResolvedItem? = remaining.first.flatMap { exam in
            guard let start = exam.startEpochSeconds, let end = exam.endEpochSeconds else { return nil }
            let startDate = Date(timeIntervalSince1970: TimeInterval(start))
            let endDate = Date(timeIntervalSince1970: TimeInterval(end))
            if nowSec >= start && nowSec < end {
                return ExamWidgetResolvedItem(
                    exam: exam,
                    phase: .ongoing,
                    countdownText: "正在考试",
                    liveTimerRange: min(startDate, date)...endDate
                )
            }
            let diff = max(0, start - nowSec)
            let countdown = formatCountdown(secondsRemaining: diff)
            let liveRange: ClosedRange<Date>? = diff <= 24 * 3600 ? (date...startDate) : nil
            return ExamWidgetResolvedItem(
                exam: exam,
                phase: .upcoming,
                countdownText: countdown,
                liveTimerRange: liveRange
            )
        }

        let activeFallbackCourse = snapshot.fallbackNextCourse.flatMap { course in
            course.endEpochSeconds > nowSec ? course : nil
        }
        let fallbackDayLabel: String? = activeFallbackCourse.map { course in
            let todayIso = TimetableWidgetBridge.shanghaiDateComponents(for: date).dateIso
            let tomorrowIso = TimetableWidgetBridge.shanghaiDateComponents(for: date.addingTimeInterval(86_400)).dateIso
            let courseIso = TimetableWidgetBridge.shanghaiDateComponents(
                for: Date(timeIntervalSince1970: TimeInterval(course.startEpochSeconds))
            ).dateIso
            if courseIso == todayIso { return "今日" }
            if courseIso == tomorrowIso { return "明日" }
            return snapshot.fallbackNextCourseDayLabel ?? "下节"
        }

        let holidayDays = recomputeHolidayDays(
            targetDateIso: snapshot.holidayCountdown?.targetDateIso,
            fallbackDays: snapshot.holidayCountdown?.daysRemaining,
            at: date
        )

        return ExamWidgetResolution(
            nextExam: nextExam,
            remainingExams: remaining,
            unscheduledExamCount: snapshot.unscheduledExamCount,
            fallbackCourse: activeFallbackCourse,
            fallbackCourseDayLabel: fallbackDayLabel,
            holidayTitle: snapshot.holidayCountdown?.title,
            holidaySubtitle: snapshot.holidayCountdown?.subtitle,
            holidayDaysRemaining: holidayDays,
            termLabel: snapshot.termLabel,
            weekStatusLabel: snapshot.weekStatusLabel
        )
    }

    static func timelineTransitionDates(for snapshot: ExamCountdownWidgetSnapshotDTO, startingAt now: Date) -> [Date] {
        let nowSec = Int64(now.timeIntervalSince1970)
        var timestamps = Set<Int64>()
        for exam in snapshot.upcomingExams {
            if let start = exam.startEpochSeconds, start > nowSec {
                timestamps.insert(start + 1)
                let delta = start - nowSec
                if delta > 3_600 && delta <= 86_400 {
                    timestamps.insert(nowSec + 3_600)
                }
            }
            if let end = exam.endEpochSeconds, end > nowSec {
                timestamps.insert(end + 1)
            }
        }
        if let course = snapshot.fallbackNextCourse {
            if course.startEpochSeconds > nowSec { timestamps.insert(course.startEpochSeconds + 1) }
            if course.endEpochSeconds > nowSec { timestamps.insert(course.endEpochSeconds + 1) }
        }
        let nextMidnight = TimetableWidgetBridge.nextShanghaiMidnight(after: now)
        timestamps.insert(Int64(nextMidnight.timeIntervalSince1970))
        return [now] + timestamps.sorted().prefix(24).map { Date(timeIntervalSince1970: TimeInterval($0)) }
    }

    private static func formatCountdown(secondsRemaining: Int64) -> String {
        let totalMinutes = max(1, (secondsRemaining + 59) / 60)
        let days = totalMinutes / (24 * 60)
        let hours = (totalMinutes % (24 * 60)) / 60
        let minutes = totalMinutes % 60
        if days > 0 {
            return hours > 0 ? "剩 \(days) 天 \(hours) 小时" : "剩 \(days) 天"
        }
        if hours > 0 {
            return minutes > 0 ? "剩 \(hours) 小时 \(minutes) 分" : "剩 \(hours) 小时"
        }
        return "剩 \(minutes) 分钟"
    }

    private static func recomputeHolidayDays(
        targetDateIso: String?,
        fallbackDays: Int?,
        at date: Date
    ) -> Int? {
        guard let targetDateIso else { return fallbackDays }
        let parts = targetDateIso.split(separator: "-")
        guard parts.count == 3,
              let year = Int(parts[0]),
              let month = Int(parts[1]),
              let day = Int(parts[2]) else {
            return fallbackDays
        }
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = shanghaiTimeZone
        let todayStart = calendar.startOfDay(for: date)
        var targetComps = DateComponents()
        targetComps.year = year
        targetComps.month = month
        targetComps.day = day
        guard let targetDate = calendar.date(from: targetComps) else { return fallbackDays }
        let days = calendar.dateComponents([.day], from: todayStart, to: targetDate).day
        return days.map { max(0, $0) } ?? fallbackDays
    }
}
