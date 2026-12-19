import ActivityKit
import AppIntents
import SwiftUI
import WidgetKit

struct BusLiveActivityWidget: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: BusLiveActivityAttributes.self) { context in
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 4) {
                    HStack(spacing: 8) {
                        Text(context.attributes.lineNumber)
                            .font(.headline)
                            .monospacedDigit()
                        if let stop = context.state.boardingStop {
                            Text("· \(stop)")
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                    }
                    Text(context.state.statusSummary)
                        .font(.subheadline.weight(.medium))
                        .monospacedDigit()
                        .foregroundStyle(statusForeground(for: context.state))
                        .lineLimit(1)
                    Text(lockScreenMetaText(for: context))
                        .font(.caption2)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
                Spacer(minLength: 4)
                HStack(spacing: 8) {
                    Button(
                        intent: RefreshBusLiveActivityIntent(
                            lineId: context.attributes.lineId,
                            boardingStop: context.state.boardingStop
                        )
                    ) {
                        Image(systemName: "arrow.clockwise")
                    }
                    .buttonStyle(.bordered)
                    .buttonBorderShape(.circle)
                    .accessibilityLabel("刷新实时公交")

                    Button(intent: EndBusLiveActivityIntent(lineId: context.attributes.lineId)) {
                        Image(systemName: "xmark")
                    }
                    .buttonStyle(.bordered)
                    .buttonBorderShape(.circle)
                    .accessibilityLabel("结束公交追踪")
                }
            }
            .padding()
            .widgetURL(URL(string: "ujsbox://bus"))
        } dynamicIsland: { context in
            DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    Text(context.attributes.lineNumber)
                        .font(.headline)
                        .monospacedDigit()
                }
                DynamicIslandExpandedRegion(.trailing) {
                    Text(trailingHeadline(for: context.state))
                        .font(.headline)
                        .monospacedDigit()
                        .foregroundStyle(statusForeground(for: context.state))
                }
                DynamicIslandExpandedRegion(.bottom) {
                    HStack(spacing: 8) {
                        VStack(alignment: .leading, spacing: 4) {
                            Text(context.state.statusSummary)
                                .font(.caption)
                                .monospacedDigit()
                                .lineLimit(1)
                            Text(expandedMetaText(for: context.state))
                                .font(.caption2)
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                        Spacer()
                        Button(
                            intent: RefreshBusLiveActivityIntent(
                                lineId: context.attributes.lineId,
                                boardingStop: context.state.boardingStop
                            )
                        ) {
                            Image(systemName: "arrow.clockwise")
                        }
                        .buttonStyle(.bordered)
                        .buttonBorderShape(.circle)
                        .accessibilityLabel("刷新实时公交")

                        Button(intent: EndBusLiveActivityIntent(lineId: context.attributes.lineId)) {
                            Image(systemName: "xmark")
                        }
                        .buttonStyle(.bordered)
                        .buttonBorderShape(.circle)
                        .accessibilityLabel("结束公交追踪")
                    }
                }
            } compactLeading: {
                Text(shortLineLabel(context.attributes.lineNumber))
                    .monospacedDigit()
            } compactTrailing: {
                Text(compactTrailingLabel(for: context.state))
                    .monospacedDigit()
            } minimal: {
                Image(systemName: "bus.fill")
            }
            .widgetURL(URL(string: "ujsbox://bus"))
        }
    }

    private func trailingHeadline(for state: BusLiveActivityAttributes.ContentState) -> String {
        if state.isArrivingSoon && state.isLive { return "即将进站" }
        if let eta = state.etaText { return eta }
        if state.isError { return "异常" }
        return state.isLive ? "实时" : "无实时"
    }

    private func compactTrailingLabel(for state: BusLiveActivityAttributes.ContentState) -> String {
        if state.isArrivingSoon && state.isLive { return "即到" }
        if let stops = state.stopsAway {
            return "\(stops)站"
        }
        if state.isError { return "!" }
        return state.isLive ? "在线" : "—"
    }

    private func statusForeground(for state: BusLiveActivityAttributes.ContentState) -> Color {
        if state.isError { return .orange }
        if state.isArrivingSoon && state.isLive { return .green }
        return state.isLive ? Color.accentColor : Color.secondary
    }

    private func lockScreenMetaText(for context: ActivityViewContext<BusLiveActivityAttributes>) -> String {
        var parts = ["更新于 \(context.state.updatedAtText)"]
        if let nextStop = context.state.nextStopName, !nextStop.isEmpty {
            parts.append("下一站 \(nextStop)")
        } else {
            parts.append(context.attributes.directionLabel)
        }
        return parts.joined(separator: " · ")
    }

    private func expandedMetaText(for state: BusLiveActivityAttributes.ContentState) -> String {
        var parts = ["更新于 \(state.updatedAtText)"]
        if let nextStop = state.nextStopName, !nextStop.isEmpty {
            parts.append("下一站 \(nextStop)")
        }
        if let stop = state.boardingStop {
            parts.append("本站 \(stop)")
        }
        return parts.joined(separator: " · ")
    }

    private func shortLineLabel(_ lineNumber: String) -> String {
        if lineNumber.hasPrefix("博学") { return "博学" }
        if lineNumber.hasPrefix("求是") { return "求是" }
        if lineNumber.hasPrefix("明德") { return "明德" }
        return String(lineNumber.prefix(2))
    }
}
