@preconcurrency import EventKit
import Foundation
@preconcurrency import UJSBoxShared

struct AcademicCalendarSyncMetadata: Sendable, Equatable {
    let hasDedicatedCalendar: Bool
    let lastSyncedCount: Int
    let lastSyncedTerm: String?
}

enum AcademicCalendarSyncOutcome: Sendable, Equatable {
    case success(syncedCount: Int, failedCount: Int, calendarName: String)
    case permissionDenied
    case emptySchedule
    case failure(String)
}

enum AcademicCalendarClearOutcome: Sendable, Equatable {
    case success(removedCalendar: Bool)
    case permissionDenied
    case nothingToClear
    case failure(String)
}

enum AcademicCalendarBridge {
    private static let defaultCalendarTitle = "UJS Box 课表"
    private static let shanghaiTimeZone = TimeZone(identifier: "Asia/Shanghai") ?? TimeZone(secondsFromGMT: 8 * 3600)!
    private static let exportsDirectoryName = "ujsbox_exports"
    private static let keyCalendarIdentifier = "ujs_academic_dedicated_calendar_id"
    private static let keyLastSyncedCount = "ujs_academic_dedicated_calendar_count"
    private static let keyLastSyncedTerm = "ujs_academic_dedicated_calendar_term"

    static func readSyncMetadata() -> AcademicCalendarSyncMetadata {
        let defaults = UserDefaults.standard
        let id = defaults.string(forKey: keyCalendarIdentifier)
        return AcademicCalendarSyncMetadata(
            hasDedicatedCalendar: id != nil && !(id?.isEmpty ?? true),
            lastSyncedCount: defaults.integer(forKey: keyLastSyncedCount),
            lastSyncedTerm: defaults.string(forKey: keyLastSyncedTerm)
        )
    }

    static func writeTemporaryIcsFile(result: CalendarExportResult) -> URL? {
        guard !result.events.isEmpty, !result.icsContent.isEmpty else { return nil }
        let fileManager = FileManager.default
        let exportDir = fileManager.temporaryDirectory.appendingPathComponent(exportsDirectoryName, isDirectory: true)
        do {
            try fileManager.createDirectory(at: exportDir, withIntermediateDirectories: true)
            let safeName = sanitizeFilename(result.filename)
            if let existing = try? fileManager.contentsOfDirectory(at: exportDir, includingPropertiesForKeys: nil) {
                for url in existing where url.pathExtension.lowercased() == "ics" && url.lastPathComponent != safeName {
                    try? fileManager.removeItem(at: url)
                }
            }
            let fileURL = exportDir.appendingPathComponent(safeName)
            guard let data = result.icsContent.data(using: .utf8) else { return nil }
            try data.write(to: fileURL, options: .atomic)
            return fileURL
        } catch {
            return nil
        }
    }

    @MainActor
    static func syncToDedicatedCalendar(result: CalendarExportResult) async -> AcademicCalendarSyncOutcome {
        guard !result.events.isEmpty else {
            return .emptySchedule
        }

        let store = EKEventStore()
        let granted: Bool
        do {
            granted = try await store.requestFullAccessToEvents()
        } catch {
            return .permissionDenied
        }
        guard granted else {
            return .permissionDenied
        }

        let displayName = result.calendarName.isEmpty ? defaultCalendarTitle : result.calendarName
        guard let calendar = findOrCreateDedicatedCalendar(in: store, title: displayName) else {
            return .failure("无法在 Apple 日历中创建独立日历「\(displayName)」，建议改用导出 .ics 文件。")
        }

        // Remove previous events exclusively inside our dedicated calendar.
        removeAllEvents(in: calendar, store: store, covering: result.events)

        var synced = 0
        var failed = 0
        for item in result.events {
            let event = EKEvent(eventStore: store)
            event.calendar = calendar
            event.title = item.title
            event.location = item.location.isEmpty ? nil : item.location
            event.notes = item.notes.isEmpty ? nil : item.notes
            event.startDate = Date(timeIntervalSince1970: TimeInterval(item.startEpochSeconds))
            event.endDate = Date(timeIntervalSince1970: TimeInterval(item.endEpochSeconds))
            event.timeZone = shanghaiTimeZone

            if let reminder = item.reminderMinutes?.int32Value, reminder > 0 {
                event.addAlarm(EKAlarm(relativeOffset: TimeInterval(-Int(reminder) * 60)))
            }

            do {
                try store.save(event, span: .thisEvent, commit: false)
                synced += 1
            } catch {
                failed += 1
            }
        }

        do {
            try store.commit()
        } catch {
            return .failure("提交 Apple 日历事件失败，建议改用导出 .ics 文件手动导入。")
        }

        let defaults = UserDefaults.standard
        defaults.set(calendar.calendarIdentifier, forKey: keyCalendarIdentifier)
        defaults.set(synced, forKey: keyLastSyncedCount)
        defaults.set(result.termLabel, forKey: keyLastSyncedTerm)

        return .success(syncedCount: synced, failedCount: failed, calendarName: displayName)
    }

    @MainActor
    static func clearDedicatedCalendar() async -> AcademicCalendarClearOutcome {
        let store = EKEventStore()
        let granted: Bool
        do {
            granted = try await store.requestFullAccessToEvents()
        } catch {
            return .permissionDenied
        }
        guard granted else {
            return .permissionDenied
        }

        let defaults = UserDefaults.standard
        let savedId = defaults.string(forKey: keyCalendarIdentifier)
        let defaultId = store.defaultCalendarForNewEvents?.calendarIdentifier

        let targetCalendar: EKCalendar?
        if let savedId, let found = store.calendar(withIdentifier: savedId), found.calendarIdentifier != defaultId {
            targetCalendar = found
        } else {
            targetCalendar = store.calendars(for: .event).first { cal in
                cal.title == defaultCalendarTitle &&
                    cal.allowsContentModifications &&
                    !cal.isImmutable &&
                    cal.calendarIdentifier != defaultId
            }
        }

        guard let calendar = targetCalendar else {
            clearMetadata()
            return .nothingToClear
        }

        do {
            try store.removeCalendar(calendar, commit: true)
            clearMetadata()
            return .success(removedCalendar: true)
        } catch {
            return .failure("移除独立日历「\(defaultCalendarTitle)」失败，可在系统日历 App 中手动取消勾选或删除。")
        }
    }

    @MainActor
    private static func findOrCreateDedicatedCalendar(in store: EKEventStore, title: String) -> EKCalendar? {
        let defaults = UserDefaults.standard
        let defaultId = store.defaultCalendarForNewEvents?.calendarIdentifier

        if let savedId = defaults.string(forKey: keyCalendarIdentifier),
           let existing = store.calendar(withIdentifier: savedId),
           existing.allowsContentModifications,
           existing.calendarIdentifier != defaultId {
            if existing.title != title {
                existing.title = title
                try? store.saveCalendar(existing, commit: true)
            }
            return existing
        }

        if let matched = store.calendars(for: .event).first(where: { cal in
            cal.title == title &&
                cal.allowsContentModifications &&
                !cal.isImmutable &&
                cal.calendarIdentifier != defaultId
        }) {
            defaults.set(matched.calendarIdentifier, forKey: keyCalendarIdentifier)
            return matched
        }

        guard let source = preferredWritableSource(in: store) else {
            return nil
        }

        let calendar = EKCalendar(for: .event, eventStore: store)
        calendar.title = title
        calendar.source = source
        do {
            try store.saveCalendar(calendar, commit: true)
            defaults.set(calendar.calendarIdentifier, forKey: keyCalendarIdentifier)
            return calendar
        } catch {
            return nil
        }
    }

    @MainActor
    private static func preferredWritableSource(in store: EKEventStore) -> EKSource? {
        if let defaultSource = store.defaultCalendarForNewEvents?.source,
           defaultSource.sourceType == .local || defaultSource.sourceType == .calDAV {
            return defaultSource
        }
        if let local = store.sources.first(where: { $0.sourceType == .local }) {
            return local
        }
        if let calDAV = store.sources.first(where: { $0.sourceType == .calDAV }) {
            return calDAV
        }
        return store.defaultCalendarForNewEvents?.source
    }

    @MainActor
    private static func removeAllEvents(
        in calendar: EKCalendar,
        store: EKEventStore,
        covering events: [CalendarExportEvent]
    ) {
        let now = Date()
        let earliestEpoch = events.map(\.startEpochSeconds).min()
        let latestEpoch = events.map(\.endEpochSeconds).max()
        let rangeStart = min(
            now.addingTimeInterval(-365 * 24 * 3600),
            earliestEpoch.map { Date(timeIntervalSince1970: TimeInterval($0)).addingTimeInterval(-180 * 24 * 3600) } ?? now
        )
        let rangeEnd = max(
            now.addingTimeInterval(365 * 24 * 3600),
            latestEpoch.map { Date(timeIntervalSince1970: TimeInterval($0)).addingTimeInterval(180 * 24 * 3600) } ?? now
        )

        // EventKit clamps predicateForEvents to 4 years per query; step in 2-year chunks safely.
        let chunkInterval: TimeInterval = 700 * 24 * 3600
        var cursor = rangeStart
        while cursor < rangeEnd {
            let next = min(cursor.addingTimeInterval(chunkInterval), rangeEnd)
            let predicate = store.predicateForEvents(withStart: cursor, end: next, calendars: [calendar])
            let existingEvents = store.events(matching: predicate)
            for existing in existingEvents {
                try? store.remove(existing, span: .thisEvent, commit: false)
            }
            cursor = next
        }
        try? store.commit()
    }

    static func clearLocalExportFilesAndMetadata() {
        let fileManager = FileManager.default
        let exportDir = fileManager.temporaryDirectory.appendingPathComponent(exportsDirectoryName, isDirectory: true)
        if fileManager.fileExists(atPath: exportDir.path) {
            try? fileManager.removeItem(at: exportDir)
        }
        clearMetadata()
    }

    private static func clearMetadata() {
        let defaults = UserDefaults.standard
        defaults.removeObject(forKey: keyCalendarIdentifier)
        defaults.removeObject(forKey: keyLastSyncedCount)
        defaults.removeObject(forKey: keyLastSyncedTerm)
    }

    private static func sanitizeFilename(_ raw: String) -> String {
        let allowed = CharacterSet(charactersIn: "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789._-")
        let cleaned = raw
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .unicodeScalars
            .map { allowed.contains($0) ? Character($0) : "_" }
        let base = cleaned.isEmpty ? "ujsbox-timetable.ics" : String(cleaned)
        return base.lowercased().hasSuffix(".ics") ? base : "\(base).ics"
    }
}
