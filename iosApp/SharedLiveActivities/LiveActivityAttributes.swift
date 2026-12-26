import ActivityKit
import Foundation

struct CourseLiveActivityAttributes: ActivityAttributes, Sendable {
    struct ContentState: Codable, Hashable, Sendable {
        var courseTitle: String
        var room: String
        var periodLabel: String
        var startTime: Date
        var endTime: Date
        var isOngoing: Bool
        var timeRangeText: String? = nil
        var staggerBadge: String? = nil
        var transitionHint: String? = nil
        var isExam: Bool = false
        var seatNumber: String? = nil
    }

    var courseId: String
    var semesterLabel: String
}

struct WaterLiveActivityAttributes: ActivityAttributes, Sendable {
    struct ContentState: Codable, Hashable, Sendable {
        var deviceId: String
        var channelLabel: String
        var phaseLabel: String
        var startedAt: Date
        var chargeText: String
        var isUnsettledWarning: Bool
        var isSettled: Bool
        var stopTriggerLabel: String?
        var isSettling: Bool = false
        var frozenDurationText: String? = nil
    }

    var orderId: String
}

struct BusLiveActivityAttributes: ActivityAttributes, Sendable {
    struct ContentState: Codable, Hashable, Sendable {
        var boardingStop: String?
        var stopsAway: Int?
        var etaText: String?
        var statusSummary: String
        var updatedAtText: String
        var isLive: Bool
        var isError: Bool
        var nextStopName: String? = nil
        var isArrivingSoon: Bool = false
    }

    var lineId: String
    var lineNumber: String
    var directionLabel: String
}
