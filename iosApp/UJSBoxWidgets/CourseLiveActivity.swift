import ActivityKit
import SwiftUI
import WidgetKit

struct CourseLiveActivityWidget: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: CourseLiveActivityAttributes.self) { context in
            HStack {
                VStack(alignment: .leading, spacing: 4) {
                    Text(context.state.courseTitle)
                        .font(.headline)
                        .lineLimit(1)
                    Text([
                        context.state.room.isEmpty ? "地点待定" : context.state.room,
                        context.state.periodLabel,
                    ].filter { !$0.isEmpty }.joined(separator: " · "))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .monospacedDigit()
                        .lineLimit(1)
                }
                Spacer()
                VStack(alignment: .trailing, spacing: 4) {
                    Text(context.state.isOngoing ? "距下课" : "距上课")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                    Text(timerInterval: countdownRange(for: context.state), countsDown: true)
                        .font(.title3.weight(.semibold))
                        .monospacedDigit()
                        .foregroundStyle(context.state.isOngoing ? Color.accentColor : Color.primary)
                }
            }
            .padding()
            .widgetURL(URL(string: "ujsbox://academic"))
        } dynamicIsland: { context in
            DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    Label(context.state.courseTitle, systemImage: "calendar")
                        .font(.headline)
                        .lineLimit(1)
                }
                DynamicIslandExpandedRegion(.trailing) {
                    VStack(alignment: .trailing, spacing: 4) {
                        Text(context.state.isOngoing ? "距下课" : "距上课")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                        Text(timerInterval: countdownRange(for: context.state), countsDown: true)
                            .font(.headline)
                            .monospacedDigit()
                    }
                }
                DynamicIslandExpandedRegion(.bottom) {
                    HStack {
                        Text("教室：\(context.state.room.isEmpty ? "待定" : context.state.room)")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        Spacer()
                        Text(context.state.periodLabel)
                            .font(.caption)
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                    }
                }
            } compactLeading: {
                Image(systemName: "calendar")
            } compactTrailing: {
                Text(timerInterval: countdownRange(for: context.state), countsDown: true)
                    .monospacedDigit()
                    .frame(maxWidth: 56)
            } minimal: {
                Image(systemName: "calendar")
            }
            .widgetURL(URL(string: "ujsbox://academic"))
        }
    }

    private func countdownRange(for state: CourseLiveActivityAttributes.ContentState) -> ClosedRange<Date> {
        if state.isOngoing {
            let start = min(state.startTime, state.endTime)
            let end = max(state.startTime, state.endTime)
            return start...end
        }
        let now = Date()
        return now...max(now, state.startTime)
    }
}
