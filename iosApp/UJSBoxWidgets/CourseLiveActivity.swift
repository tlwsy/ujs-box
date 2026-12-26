import ActivityKit
import SwiftUI
import WidgetKit

struct CourseLiveActivityWidget: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: CourseLiveActivityAttributes.self) { context in
            VStack(alignment: .leading, spacing: 8) {
                HStack(alignment: .top, spacing: 12) {
                    VStack(alignment: .leading, spacing: 4) {
                        HStack(spacing: 8) {
                            Text(context.state.courseTitle)
                                .font(.headline)
                                .lineLimit(1)
                            if context.state.isExam {
                                Text("考试")
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(Color.red)
                                    .padding(.horizontal, 8)
                                    .padding(.vertical, 4)
                                    .background(Color.red.opacity(0.14), in: Capsule())
                            } else if let badge = context.state.staggerBadge, !badge.isEmpty {
                                Text(badge)
                                    .font(.caption2.weight(.semibold))
                                    .monospacedDigit()
                                    .foregroundStyle(Color.accentColor)
                                    .padding(.horizontal, 8)
                                    .padding(.vertical, 4)
                                    .background(Color.accentColor.opacity(0.14), in: Capsule())
                            }
                        }
                        Text([
                            context.state.room.isEmpty ? "地点待定" : context.state.room,
                            context.state.seatNumber.flatMap { $0.isEmpty ? nil : "座位 \($0)" },
                            context.state.timeRangeText ?? context.state.periodLabel,
                        ].compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: " · "))
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .monospacedDigit()
                            .lineLimit(1)
                    }
                    Spacer(minLength: 8)
                    VStack(alignment: .trailing, spacing: 4) {
                        Text(countdownTitle(for: context.state))
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                        Text(timerInterval: countdownRange(for: context.state), countsDown: true)
                            .font(.title3.weight(.semibold))
                            .monospacedDigit()
                            .foregroundStyle(context.state.isExam ? Color.red : (context.state.isOngoing ? Color.accentColor : Color.primary))
                    }
                }
                if let hint = context.state.transitionHint, !hint.isEmpty {
                    Label(hint, systemImage: "figure.walk")
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }
            .padding()
            .widgetURL(URL(string: context.state.isExam ? "ujsbox://academic?tab=exams" : "ujsbox://academic"))
        } dynamicIsland: { context in
            DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    Label(context.state.courseTitle, systemImage: context.state.isExam ? "checklist" : "calendar")
                        .font(.headline)
                        .lineLimit(1)
                }
                DynamicIslandExpandedRegion(.trailing) {
                    VStack(alignment: .trailing, spacing: 4) {
                        Text(countdownTitle(for: context.state))
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                        Text(timerInterval: countdownRange(for: context.state), countsDown: true)
                            .font(.headline)
                            .monospacedDigit()
                    }
                }
                DynamicIslandExpandedRegion(.bottom) {
                    VStack(alignment: .leading, spacing: 4) {
                        HStack(spacing: 8) {
                            Text([
                                (context.state.isExam ? "考场：" : "教室：") + (context.state.room.isEmpty ? "待定" : context.state.room),
                                context.state.seatNumber.flatMap { $0.isEmpty ? nil : "座位 \($0)" },
                            ].compactMap { $0 }.joined(separator: " · "))
                                .font(.caption)
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                            Spacer(minLength: 4)
                            Text(
                                [context.state.timeRangeText ?? context.state.periodLabel, context.state.staggerBadge]
                                    .compactMap { $0 }
                                    .filter { !$0.isEmpty }
                                    .joined(separator: " ")
                            )
                                .font(.caption)
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                        if let hint = context.state.transitionHint, !hint.isEmpty {
                            Label(hint, systemImage: "figure.walk")
                                .font(.caption2)
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                    }
                }
            } compactLeading: {
                Image(systemName: context.state.isExam ? "checklist" : "calendar")
            } compactTrailing: {
                Text(timerInterval: countdownRange(for: context.state), countsDown: true)
                    .monospacedDigit()
                    .frame(maxWidth: 56)
            } minimal: {
                Image(systemName: context.state.isExam ? "checklist" : "calendar")
            }
            .widgetURL(URL(string: context.state.isExam ? "ujsbox://academic?tab=exams" : "ujsbox://academic"))
        }
    }

    private func countdownTitle(for state: CourseLiveActivityAttributes.ContentState) -> String {
        if state.isExam {
            return state.isOngoing ? "距交卷" : "距开考"
        }
        return state.isOngoing ? "距下课" : "距上课"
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
