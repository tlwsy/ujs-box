import Foundation
@preconcurrency import UJSBoxShared

func cardFormatYuan(_ fen: Int64) -> String {
    let negative = fen < 0
    let absFen = fen == Int64.min ? UInt64(Int64.max) + 1 : UInt64(abs(fen))
    let yuan = absFen / 100
    let cents = absFen % 100
    let formatted = String(format: "%llu.%02llu", yuan, cents)
    return negative ? "-\(formatted)" : formatted
}

func cardFormatKwh(_ kwh: Double) -> String {
    let rounded = (kwh * 10.0).rounded() / 10.0
    if rounded == Double(Int64(rounded)) {
        return "\(Int64(rounded))"
    }
    return String(format: "%.1f", rounded)
}

enum CardPresentation {
    static func formatDays(_ days: Double) -> String {
        let rounded = (days * 10.0).rounded() / 10.0
        if rounded >= 10 || rounded == Double(Int64(rounded)) {
            return "\(Int64(rounded.rounded()))"
        }
        return String(format: "%.1f", rounded)
    }

    static func formatTimestamp(_ epochMillis: Int64) -> String {
        let date = Date(timeIntervalSince1970: TimeInterval(epochMillis) / 1000.0)
        let formatter = DateFormatter()
        formatter.dateFormat = "MM-dd HH:mm"
        formatter.timeZone = TimeZone(identifier: "Asia/Shanghai")
        return formatter.string(from: date)
    }

    static func billFilterLabel(_ filter: BillDirectionFilter) -> String {
        switch filter {
        case .all: "全部"
        case .expense: "支出"
        case .income: "收入"
        }
    }

    static func recentYearMonths(count: Int) -> [String] {
        let cal = Calendar(identifier: .gregorian)
        let now = Date()
        let formatter = DateFormatter()
        formatter.dateFormat = "yyyy-MM"
        formatter.timeZone = TimeZone(identifier: "Asia/Shanghai")
        return (0..<count).compactMap { offset in
            cal.date(byAdding: .month, value: -offset, to: now).map { formatter.string(from: $0) }
        }
    }
}
