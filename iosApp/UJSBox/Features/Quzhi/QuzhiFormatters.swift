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
    private static let maxLiveDisplaySeconds: Int64 = 2 * 60 * 60

    static func deviceTitle(_ session: WaterSessionSnapshot) -> String {
        let trimmed = session.deviceName.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? "设备 \(session.deviceId)" : trimmed
    }

    static func channelTitle(_ channel: WaterChannel) -> String {
        switch channel {
        case .bleFallback: return "BLE 弱网兜底"
        default: return "4G 云端主通道"
        }
    }

    static func liveElapsedSeconds(_ session: WaterSessionSnapshot, at date: Date) -> Int64 {
        let base = max(0, session.elapsedSeconds)
        guard session.startedAtEpochMillis > 0 else { return base }
        let nowMillis = Int64(date.timeIntervalSince1970 * 1000.0)
        let derived = min(maxLiveDisplaySeconds, max(0, (nowMillis - session.startedAtEpochMillis) / 1000))
        return max(base, derived)
    }

    static func stopTriggerTitle(_ trigger: WaterStopTrigger) -> String {
        switch trigger {
        case .appButton: return "App 按钮停水"
        case .devicePhysicalButton: return "机身物理按键停水"
        case .unknown: return "未知停水来源"
        }
    }
}
