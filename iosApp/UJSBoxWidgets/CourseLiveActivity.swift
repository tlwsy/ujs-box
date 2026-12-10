import ActivityKit
import SwiftUI
import WidgetKit

struct CourseLiveActivityAttributes: ActivityAttributes {
    struct ContentState: Codable, Hashable, Sendable {
        var courseTitle: String
        var room: String
        var startTime: Date
        var endTime: Date
    }

    var semesterLabel: String
}

struct CourseLiveActivityWidget: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: CourseLiveActivityAttributes.self) { context in
            HStack {
                VStack(alignment: .leading, spacing: 4) {
                    Text(context.state.courseTitle)
                        .font(.headline)
                    Text(context.state.room)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
                Spacer()
                Text(timerInterval: context.state.startTime...context.state.endTime, countsDown: true)
                    .font(.title3.weight(.semibold))
                    .monospacedDigit()
            }
            .padding()
        } dynamicIsland: { context in
            DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    Label(context.state.courseTitle, systemImage: "calendar")
                        .font(.headline)
                }
                DynamicIslandExpandedRegion(.trailing) {
                    Text(timerInterval: context.state.startTime...context.state.endTime, countsDown: true)
                        .font(.headline)
                        .monospacedDigit()
                }
                DynamicIslandExpandedRegion(.bottom) {
                    Text("教室：\(context.state.room)")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            } compactLeading: {
                Image(systemName: "calendar")
            } compactTrailing: {
                Text(timerInterval: context.state.startTime...context.state.endTime, countsDown: true)
                    .monospacedDigit()
                    .frame(maxWidth: 56)
            } minimal: {
                Image(systemName: "calendar")
            }
        }
    }
}
