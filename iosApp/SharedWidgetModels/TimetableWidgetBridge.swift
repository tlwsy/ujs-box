import Foundation

/// Wire-compatible DTOs matching KMP `TimetableWidgetSnapshot` JSON v1 (`docs/timetable-phase-2-contracts.md`).
/// Compiled into both `UJSBox` and `UJSBoxWidgets` without linking `UJSBoxShared`.
struct TimetableWidgetCourseDTO: Codable, Hashable, Sendable, Identifiable {
    let courseId: String
    let displayTitle: String
    let fullTitle: String
    let room: String
    let periodLabel: String
    let firstPeriod: Int
    let periodCount: Int
    let startEpochSeconds: Int64
    let endEpochSeconds: Int64
    let startText: String
    let endText: String
    let staggerBadge: String?
    let transitionHintLabel: String?
    let toneIndex: Int
    let isExam: Bool
    let isCancelled: Bool
    let note: String?

    var id: String { "\(courseId)-\(firstPeriod)-\(startEpochSeconds)" }
}

struct TimetableWidgetWeekMiniDTO: Codable, Hashable, Sendable, Identifiable {
    let courseId: String
    let weekday: Int
    let firstPeriod: Int
    let periodCount: Int
    let displayTitle: String
    let room: String
    let startText: String
    let toneIndex: Int
    let isExam: Bool

    var id: String { "\(weekday)-\(firstPeriod)-\(courseId)" }
}

struct TimetableWidgetSnapshotDTO: Codable, Hashable, Sendable {
    let schemaVersion: Int
    let generatedAtEpochSeconds: Int64
    let termLabel: String
    let currentWeek: Int?
    let weekStatusLabel: String
    let todayDateIso: String
    let todayWeekday: Int
    let todayHolidayBadge: String?
    let tomorrowDateIso: String
    let tomorrowWeekday: Int
    let tomorrowHolidayBadge: String?
    let todayItems: [TimetableWidgetCourseDTO]
    let tomorrowPreviewItems: [TimetableWidgetCourseDTO]
    let weekCompactItems: [TimetableWidgetWeekMiniDTO]
}

enum TimetableWidgetDisplayMode: Sendable, Equatable {
    case ongoing
    case upcoming
    case tomorrowPreview
    case allFinished
    case noClassToday
    case staleNeedSync
}

struct TimetableWidgetDayResolution: Sendable, Equatable {
    let mode: TimetableWidgetDisplayMode
    let statusBadge: String
    let headerSubtitle: String
    let holidayBadge: String?
    let focusItem: TimetableWidgetCourseDTO?
    let listItems: [TimetableWidgetCourseDTO]
    let remainingCount: Int
    let highlightWeekday: Int
}

enum TimetableWidgetContainerStatus: Sendable, Equatable {
    case available(groupId: String, source: String)
    case unavailable
}

/// SideStore/AltStore-aware shared container bridge for non-secret timetable widget snapshots.
enum TimetableWidgetBridge {
    static let todayWidgetKind = "UJSBoxTimetableTodayWidget"
    static let weekWidgetKind = "UJSBoxTimetableWeekWidget"

    private static let snapshotFileName = "ujsbox_timetable_widget_v1.json"
    private static let defaultAppGroupId = "group.com.ujsbox.app"
    private static let shanghaiTimeZone = TimeZone(identifier: "Asia/Shanghai") ?? .current

    /// Resolves the active App Group container dynamically so SideStore/AltStore TeamID remapping works cleanly.
    static func resolveContainer() -> (url: URL?, status: TimetableWidgetContainerStatus) {
        let fm = FileManager.default
        var seen = Set<String>()
        var candidates: [(id: String, source: String)] = []

        func appendCandidate(_ raw: String?, source: String) {
            guard let trimmed = raw?.trimmingCharacters(in: .whitespacesAndNewlines),
                  !trimmed.isEmpty,
                  seen.insert(trimmed).inserted else { return }
            candidates.append((trimmed, source))
        }

        // 1. ALTAppGroups injected or declared in Info.plist (SideStore / AltStore convention)
        if let altGroups = Bundle.main.object(forInfoDictionaryKey: "ALTAppGroups") as? [String] {
            for group in altGroups {
                appendCandidate(group, source: "ALTAppGroups")
            }
        }

        // 2. Runtime Bundle ID derived group (handles SideStore TeamID-suffixed bundle IDs)
        if let bundleId = Bundle.main.bundleIdentifier, !bundleId.isEmpty {
            let mainBundleId: String
            if bundleId.hasSuffix(".widgets") {
                mainBundleId = String(bundleId.dropLast(".widgets".count))
            } else {
                mainBundleId = bundleId
            }
            if !mainBundleId.isEmpty {
                appendCandidate("group.\(mainBundleId)", source: "BundleID")
            }
        }

        // 3. Explicit UJSBoxAppGroupID in Info.plist
        appendCandidate(
            Bundle.main.object(forInfoDictionaryKey: "UJSBoxAppGroupID") as? String,
            source: "InfoPlist"
        )

        // 4. Standard default App Group fallback
        appendCandidate(defaultAppGroupId, source: "Default")

        for candidate in candidates {
            if let containerUrl = fm.containerURL(forSecurityApplicationGroupIdentifier: candidate.id) {
                return (containerUrl, .available(groupId: candidate.id, source: candidate.source))
            }
        }
        return (nil, .unavailable)
    }

    static func containerStatus() -> TimetableWidgetContainerStatus {
        resolveContainer().status
    }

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
        let resolved = resolveContainer()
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

    /// Removes stored snapshot on sign-out or confirmed empty active term. Returns true if a file was removed.
    @discardableResult
    static func clearSnapshot() -> Bool {
        let fm = FileManager.default
        var removed = false
        if let containerUrl = resolveContainer().url {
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

    static func loadSnapshot() -> TimetableWidgetSnapshotDTO? {
        if let containerUrl = resolveContainer().url {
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

    static func decodeSnapshot(from data: Data) -> TimetableWidgetSnapshotDTO? {
        guard !data.isEmpty else { return nil }
        guard let snapshot = try? JSONDecoder().decode(TimetableWidgetSnapshotDTO.self, from: data),
              snapshot.schemaVersion == 1 else {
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

    // MARK: - Shanghai Date & Day Resolution (shared by WidgetKit & Shortcuts AppIntent)

    static func shanghaiDateComponents(for date: Date) -> (dateIso: String, weekday: Int, hour: Int) {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = shanghaiTimeZone
        let comps = calendar.dateComponents([.year, .month, .day, .weekday, .hour], from: date)
        let year = comps.year ?? 2026
        let month = comps.month ?? 1
        let day = comps.day ?? 1
        let iso = String(format: "%04d-%02d-%02d", year, month, day)
        // Foundation Sunday = 1 -> ISO Monday = 1 ... Sunday = 7
        let foundationWeekday = comps.weekday ?? 2
        let isoWeekday = foundationWeekday == 1 ? 7 : (foundationWeekday - 1)
        return (iso, isoWeekday, comps.hour ?? 0)
    }

    static func nextShanghaiMidnight(after date: Date) -> Date {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = shanghaiTimeZone
        let startOfToday = calendar.startOfDay(for: date)
        let nextDay = calendar.date(byAdding: .day, value: 1, to: startOfToday) ?? date.addingTimeInterval(3600)
        return nextDay.addingTimeInterval(15)
    }

    static func resolveDay(snapshot: TimetableWidgetSnapshotDTO, at date: Date) -> TimetableWidgetDayResolution {
        let nowSec = Int64(date.timeIntervalSince1970)
        let shanghai = shanghaiDateComponents(for: date)

        let effectiveToday: [TimetableWidgetCourseDTO]
        let effectiveTomorrow: [TimetableWidgetCourseDTO]
        let holidayBadge: String?
        let isStale: Bool

        if shanghai.dateIso == snapshot.todayDateIso {
            effectiveToday = snapshot.todayItems
            effectiveTomorrow = snapshot.tomorrowPreviewItems
            holidayBadge = snapshot.todayHolidayBadge
            isStale = false
        } else if shanghai.dateIso == snapshot.tomorrowDateIso {
            effectiveToday = snapshot.tomorrowPreviewItems
            effectiveTomorrow = []
            holidayBadge = snapshot.tomorrowHolidayBadge
            isStale = false
        } else {
            effectiveToday = []
            effectiveTomorrow = []
            holidayBadge = nil
            isStale = true
        }

        if isStale {
            return TimetableWidgetDayResolution(
                mode: .staleNeedSync,
                statusBadge: "轻触刷新",
                headerSubtitle: snapshot.weekStatusLabel,
                holidayBadge: nil,
                focusItem: nil,
                listItems: [],
                remainingCount: 0,
                highlightWeekday: shanghai.weekday
            )
        }

        let activeToday = effectiveToday.filter { !$0.isCancelled }
        let activeTomorrow = effectiveTomorrow.filter { !$0.isCancelled }
        let ongoing = activeToday.first { nowSec >= $0.startEpochSeconds && nowSec <= $0.endEpochSeconds }
        let upcoming = activeToday.filter { $0.startEpochSeconds > nowSec }
        let remaining = (ongoing.map { [$0] } ?? []) + upcoming

        if let ongoing {
            return TimetableWidgetDayResolution(
                mode: .ongoing,
                statusBadge: "正在上课",
                headerSubtitle: "\(snapshot.weekStatusLabel) · 今日剩 \(remaining.count) 节",
                holidayBadge: holidayBadge,
                focusItem: ongoing,
                listItems: remaining,
                remainingCount: remaining.count,
                highlightWeekday: shanghai.weekday
            )
        }

        if let nextCourse = upcoming.first {
            return TimetableWidgetDayResolution(
                mode: .upcoming,
                statusBadge: "下节课程",
                headerSubtitle: "\(snapshot.weekStatusLabel) · 今日剩 \(upcoming.count) 节",
                holidayBadge: holidayBadge,
                focusItem: nextCourse,
                listItems: upcoming,
                remainingCount: upcoming.count,
                highlightWeekday: shanghai.weekday
            )
        }

        let shouldPreviewTomorrow = !activeTomorrow.isEmpty && (!activeToday.isEmpty || shanghai.hour >= 18)
        if shouldPreviewTomorrow, let firstTomorrow = activeTomorrow.first {
            return TimetableWidgetDayResolution(
                mode: .tomorrowPreview,
                statusBadge: "明日预告",
                headerSubtitle: "\(snapshot.weekStatusLabel) · 明日 \(activeTomorrow.count) 节",
                holidayBadge: snapshot.tomorrowHolidayBadge,
                focusItem: firstTomorrow,
                listItems: activeTomorrow,
                remainingCount: activeTomorrow.count,
                highlightWeekday: shanghai.weekday
            )
        }

        if !activeToday.isEmpty {
            return TimetableWidgetDayResolution(
                mode: .allFinished,
                statusBadge: "今日已结课",
                headerSubtitle: "\(snapshot.weekStatusLabel) · 共 \(activeToday.count) 节",
                holidayBadge: holidayBadge,
                focusItem: nil,
                listItems: [],
                remainingCount: 0,
                highlightWeekday: shanghai.weekday
            )
        }

        return TimetableWidgetDayResolution(
            mode: .noClassToday,
            statusBadge: "今日无课",
            headerSubtitle: snapshot.weekStatusLabel,
            holidayBadge: holidayBadge,
            focusItem: nil,
            listItems: [],
            remainingCount: 0,
            highlightWeekday: shanghai.weekday
        )
    }

    static func timelineTransitionDates(for snapshot: TimetableWidgetSnapshotDTO, startingAt now: Date) -> [Date] {
        let nowSec = Int64(now.timeIntervalSince1970)
        var timestamps = Set<Int64>()
        for item in snapshot.todayItems + snapshot.tomorrowPreviewItems {
            if item.startEpochSeconds > nowSec {
                timestamps.insert(item.startEpochSeconds + 1)
            }
            if item.endEpochSeconds > nowSec {
                timestamps.insert(item.endEpochSeconds + 1)
            }
        }
        let nextMidnight = nextShanghaiMidnight(after: now)
        timestamps.insert(Int64(nextMidnight.timeIntervalSince1970))
        // Also schedule an 18:00 Shanghai boundary for free-day -> evening tomorrow preview switch.
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = shanghaiTimeZone
        if let sixPm = calendar.date(bySettingHour: 18, minute: 0, second: 5, of: now), sixPm > now {
            timestamps.insert(Int64(sixPm.timeIntervalSince1970))
        }
        return [now] + timestamps.sorted().prefix(24).map { Date(timeIntervalSince1970: TimeInterval($0)) }
    }
}
