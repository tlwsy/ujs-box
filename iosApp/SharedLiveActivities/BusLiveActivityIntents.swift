import ActivityKit
import AppIntents
import Foundation
#if !UJSBOX_WIDGET_EXTENSION
@preconcurrency import UJSBoxShared
#endif

/// Read-only status refresh intent allowed on Lock Screen / Dynamic Island per DESIGN.md §3.3.
/// Runs inside the Host App process so the Widget Extension stays free of KMP networking.
struct RefreshBusLiveActivityIntent: LiveActivityIntent {
    static let title: LocalizedStringResource = "刷新实时公交"

    @Parameter(title: "线路")
    var lineId: String

    @Parameter(title: "候车站")
    var boardingStop: String?

    init() {
        self.lineId = ""
        self.boardingStop = nil
    }

    init(lineId: String, boardingStop: String? = nil) {
        self.lineId = lineId
        self.boardingStop = boardingStop
    }

    func perform() async throws -> some IntentResult {
        #if !UJSBOX_WIDGET_EXTENSION
        let trimmedLineId = lineId.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedLineId.isEmpty else { return .result() }
        let trimmedStop = boardingStop?.trimmingCharacters(in: .whitespacesAndNewlines)
        let activeStop = (trimmedStop?.isEmpty == false) ? trimmedStop : nil

        let snapshot = try await BusLiveActivityBridge.shared.fetchSnapshot(
            lineId: trimmedLineId,
            boardingStop: activeStop
        )
        let nextState = BusLiveActivityAttributes.ContentState(
            boardingStop: snapshot.boardingStop,
            stopsAway: snapshot.stopsAway?.intValue,
            etaText: snapshot.etaText,
            statusSummary: snapshot.statusSummary,
            updatedAtText: snapshot.updatedAtText,
            isLive: snapshot.isLive,
            isError: snapshot.isError,
            nextStopName: snapshot.nextStopName,
            isArrivingSoon: snapshot.isArrivingSoon
        )
        let content = ActivityContent(
            state: nextState,
            staleDate: Date().addingTimeInterval(90)
        )
        for activity in Activity<BusLiveActivityAttributes>.activities
            where activity.attributes.lineId == trimmedLineId {
            await activity.update(content)
        }
        #endif
        return .result()
    }
}

/// Ends the user-started bus tracking Live Activity directly from Lock Screen / Dynamic Island.
struct EndBusLiveActivityIntent: LiveActivityIntent {
    static let title: LocalizedStringResource = "结束公交追踪"

    @Parameter(title: "线路")
    var lineId: String

    init() {
        self.lineId = ""
    }

    init(lineId: String) {
        self.lineId = lineId
    }

    func perform() async throws -> some IntentResult {
        #if !UJSBOX_WIDGET_EXTENSION
        let trimmedLineId = lineId.trimmingCharacters(in: .whitespacesAndNewlines)
        for activity in Activity<BusLiveActivityAttributes>.activities
            where trimmedLineId.isEmpty || activity.attributes.lineId == trimmedLineId {
            await activity.end(nil, dismissalPolicy: .immediate)
        }
        #endif
        return .result()
    }
}
