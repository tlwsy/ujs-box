import ActivityKit
import AppIntents
import SwiftUI
import WidgetKit

struct BusLiveActivityAttributes: ActivityAttributes {
    struct ContentState: Codable, Hashable, Sendable {
        var lineNumber: String
        var directionLabel: String
        var stopsAway: Int
        var etaMinutes: Int
    }

    var lineId: String
}

/// Read-only status refresh intent allowed on Lock Screen / Dynamic Island per DESIGN.md §3.3.
struct RefreshBusLiveActivityIntent: LiveActivityIntent {
    static let title: LocalizedStringResource = "刷新实时公交"

    @Parameter(title: "线路")
    var lineId: String

    init() {
        self.lineId = ""
    }

    init(lineId: String) {
        self.lineId = lineId
    }

    func perform() async throws -> some IntentResult {
        // Phase 4 will trigger shared read-only bus polling and push an ActivityContent update.
        return .result()
    }
}

struct BusLiveActivityWidget: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: BusLiveActivityAttributes.self) { context in
            HStack {
                VStack(alignment: .leading, spacing: 4) {
                    Text("\(context.state.lineNumber) 路 · \(context.state.directionLabel)")
                        .font(.headline)
                        .monospacedDigit()
                    Text("距 \(context.state.stopsAway) 站 · 约 \(context.state.etaMinutes) 分钟")
                        .font(.subheadline)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                }
                Spacer()
                Button(intent: RefreshBusLiveActivityIntent(lineId: context.attributes.lineId)) {
                    Image(systemName: "arrow.clockwise")
                }
                .accessibilityLabel("刷新实时公交")
            }
            .padding()
            .widgetURL(URL(string: "ujsbox://bus"))
        } dynamicIsland: { context in
            DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    Text("\(context.state.lineNumber) 路")
                        .font(.headline)
                        .monospacedDigit()
                }
                DynamicIslandExpandedRegion(.trailing) {
                    Text("约 \(context.state.etaMinutes) 分")
                        .font(.headline)
                        .monospacedDigit()
                }
                DynamicIslandExpandedRegion(.bottom) {
                    HStack {
                        Text("开往 \(context.state.directionLabel) · 距 \(context.state.stopsAway) 站")
                            .font(.caption)
                            .monospacedDigit()
                        Spacer()
                        Button(intent: RefreshBusLiveActivityIntent(lineId: context.attributes.lineId)) {
                            Image(systemName: "arrow.clockwise")
                        }
                        .accessibilityLabel("刷新实时公交")
                    }
                }
            } compactLeading: {
                Text(context.state.lineNumber)
                    .monospacedDigit()
            } compactTrailing: {
                Text("\(context.state.etaMinutes)m")
                    .monospacedDigit()
            } minimal: {
                Image(systemName: "bus")
            }
            .widgetURL(URL(string: "ujsbox://bus"))
        }
    }
}
