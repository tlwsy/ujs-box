import SwiftUI
@preconcurrency import UJSBoxShared

enum StudyDateFormatting {
    static let campusTimeZone = TimeZone(identifier: "Asia/Shanghai") ?? .current

    static var campusCalendar: Calendar {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = campusTimeZone
        return calendar
    }

    static func todayIso(now: Date = Date()) -> String {
        formatIsoDate(now)
    }

    static func relativeDateLabel(_ dateIso: String, now: Date = Date()) -> String {
        guard let target = parseIsoDate(dateIso) else { return dateIso }
        let calendar = campusCalendar
        let startToday = calendar.startOfDay(for: now)
        let startTarget = calendar.startOfDay(for: target)
        let days = calendar.dateComponents([.day], from: startToday, to: startTarget).day
        switch days {
        case 0: return "今天"
        case 1: return "明天"
        case 2: return "后天"
        default: return shortMonthDay(dateIso)
        }
    }

    static func updatedClock(_ epochMillis: KotlinLong?) -> String? {
        guard let epochMillis else { return nil }
        let date = Date(timeIntervalSince1970: TimeInterval(epochMillis.int64Value) / 1000.0)
        let formatter = DateFormatter()
        formatter.calendar = Calendar(identifier: .gregorian)
        formatter.timeZone = campusTimeZone
        formatter.locale = Locale(identifier: "zh_CN")
        formatter.dateFormat = "HH:mm"
        return formatter.string(from: date)
    }

    static func shortMonthDay(_ dateIso: String) -> String {
        guard let date = parseIsoDate(dateIso) else { return dateIso }
        let formatter = DateFormatter()
        formatter.calendar = Calendar(identifier: .gregorian)
        formatter.timeZone = campusTimeZone
        formatter.locale = Locale(identifier: "zh_CN")
        formatter.dateFormat = "M月d日"
        return formatter.string(from: date)
    }

    static func parseIsoDate(_ dateIso: String) -> Date? {
        let formatter = DateFormatter()
        formatter.calendar = Calendar(identifier: .gregorian)
        formatter.timeZone = campusTimeZone
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "yyyy-MM-dd"
        return formatter.date(from: dateIso)
    }

    static func formatIsoDate(_ date: Date) -> String {
        let formatter = DateFormatter()
        formatter.calendar = Calendar(identifier: .gregorian)
        formatter.timeZone = campusTimeZone
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "yyyy-MM-dd"
        return formatter.string(from: date)
    }

    static func monthOf(_ dateIso: String) -> Int32 {
        guard let date = parseIsoDate(dateIso) else {
            return UjsClassSchedule.shared.currentShanghaiMonth()
        }
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = campusTimeZone
        return Int32(calendar.component(.month, from: date))
    }

    static func weekdayLabel(_ weekday: Int32) -> String {
        switch weekday {
        case 1: "周一"
        case 2: "周二"
        case 3: "周三"
        case 4: "周四"
        case 5: "周五"
        case 6: "周六"
        case 7: "周日"
        default: ""
        }
    }

    static func compactPeriods(_ periods: [KotlinInt]) -> String {
        let sorted = periods.map(\.intValue).sorted()
        guard let first = sorted.first else { return "未选节次" }
        var ranges: [String] = []
        var start = first
        var prev = first
        for value in sorted.dropFirst() {
            if value == prev + 1 {
                prev = value
            } else {
                ranges.append(start == prev ? "\(start)" : "\(start)-\(prev)")
                start = value
                prev = value
            }
        }
        ranges.append(start == prev ? "\(start)" : "\(start)-\(prev)")
        return "第 \(ranges.joined(separator: "、")) 节"
    }
}
