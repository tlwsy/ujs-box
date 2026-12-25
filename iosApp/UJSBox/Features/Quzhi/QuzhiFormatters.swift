import Foundation
@preconcurrency import UJSBoxShared

enum QuzhiFormatters {
    static func formatDuration(_ seconds: Int64) -> String {
        let safe = max(0, seconds)
        let mins = safe / 60
        let secs = safe % 60
        return String(format: "%02lld:%02lld", mins, secs)
    }

    static func formatCharge(_ chargeFen: Int64) -> String {
        let safe = max(0, chargeFen)
        return String(format: "¥%lld.%02lld", safe / 100, safe % 100)
    }

    static func maskOrderId(_ orderId: String) -> String {
        let clean = orderId.trimmingCharacters(in: .whitespacesAndNewlines)
        return clean.count > 4 ? "••••\(clean.suffix(4))" : "••••"
    }
}

enum QuzhiPresentation {
    static func stopTriggerTitle(_ trigger: WaterStopTrigger) -> String {
        switch trigger {
        case .appButton: return "App 按钮停水"
        case .devicePhysicalButton: return "机身物理按键停水"
        case .unknown: return "未知停水来源"
        }
    }
}
