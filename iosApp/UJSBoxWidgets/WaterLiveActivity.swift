import ActivityKit
import SwiftUI
import WidgetKit

struct WaterLiveActivityWidget: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: WaterLiveActivityAttributes.self) { context in
            HStack {
                VStack(alignment: .leading, spacing: 4) {
                    HStack(spacing: 8) {
                        Label(context.state.channelLabel, systemImage: leadingSymbol(for: context.state))
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(statusColor(for: context.state))
                        Text("· \(context.state.phaseLabel)")
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.secondary)
                    }
                    Text(subtitleText(for: context.state))
                        .font(.caption)
                        .foregroundStyle(context.state.isUnsettledWarning ? Color.orange : Color.secondary)
                        .lineLimit(2)
                }
                Spacer()
                trailingMetric(for: context.state)
            }
            .padding()
            .widgetURL(URL(string: "ujsbox://water"))
        } dynamicIsland: { context in
            DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    Label(context.state.channelLabel, systemImage: leadingSymbol(for: context.state))
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(statusColor(for: context.state))
                }
                DynamicIslandExpandedRegion(.trailing) {
                    trailingMetric(for: context.state)
                }
                DynamicIslandExpandedRegion(.bottom) {
                    HStack {
                        Text(expandedBottomText(for: context.state))
                            .font(.caption)
                            .foregroundStyle(context.state.isUnsettledWarning ? Color.orange : Color.secondary)
                            .lineLimit(1)
                        Spacer()
                        if !context.state.chargeText.isEmpty {
                            Text(context.state.chargeText)
                                .font(.caption.weight(.semibold))
                                .monospacedDigit()
                        }
                    }
                }
            } compactLeading: {
                Image(systemName: leadingSymbol(for: context.state))
                    .foregroundStyle(statusColor(for: context.state))
            } compactTrailing: {
                if context.state.isSettled {
                    Text(context.state.chargeText)
                        .font(.caption2.weight(.semibold))
                        .monospacedDigit()
                } else if context.state.isSettling {
                    Text("结算中")
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(.secondary)
                } else if let frozen = context.state.frozenDurationText {
                    Text(frozen)
                        .font(.caption2.weight(.semibold))
                        .monospacedDigit()
                } else {
                    Text(timerInterval: min(context.state.startedAt, Date())...Date.distantFuture, countsDown: false)
                        .monospacedDigit()
                        .frame(maxWidth: 52)
                }
            } minimal: {
                Image(systemName: leadingSymbol(for: context.state))
                    .foregroundStyle(statusColor(for: context.state))
            }
            .widgetURL(URL(string: "ujsbox://water"))
        }
    }

    @ViewBuilder
    private func trailingMetric(for state: WaterLiveActivityAttributes.ContentState) -> some View {
        if state.isSettled {
            VStack(alignment: .trailing, spacing: 4) {
                Text("已结算")
                    .font(.caption2)
                    .foregroundStyle(Color.green)
                Text(state.chargeText)
                    .font(.headline)
                    .monospacedDigit()
            }
        } else if state.isSettling {
            VStack(alignment: .trailing, spacing: 4) {
                Text("结算中…")
                    .font(.caption2.weight(.medium))
                    .foregroundStyle(.secondary)
                if let frozen = state.frozenDurationText {
                    Text(frozen)
                        .font(.headline)
                        .monospacedDigit()
                }
            }
        } else if let frozen = state.frozenDurationText {
            VStack(alignment: .trailing, spacing: 4) {
                Text(frozen)
                    .font(.headline)
                    .monospacedDigit()
                if !state.chargeText.isEmpty {
                    Text(state.chargeText)
                        .font(.caption2)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                }
            }
        } else {
            VStack(alignment: .trailing, spacing: 4) {
                Text(timerInterval: min(state.startedAt, Date())...Date.distantFuture, countsDown: false)
                    .font(.headline)
                    .monospacedDigit()
                if !state.chargeText.isEmpty {
                    Text(state.chargeText)
                        .font(.caption2)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                }
            }
        }
    }

    private func leadingSymbol(for state: WaterLiveActivityAttributes.ContentState) -> String {
        if state.isSettled { return "checkmark.seal" }
        if state.isUnsettledWarning { return "exclamationmark.triangle" }
        if state.isSettling { return "clock.arrow.circlepath" }
        return "drop.fill"
    }

    private func statusColor(for state: WaterLiveActivityAttributes.ContentState) -> Color {
        if state.isSettled { return .green }
        if state.isUnsettledWarning { return .orange }
        return .accentColor
    }

    private func subtitleText(for state: WaterLiveActivityAttributes.ContentState) -> String {
        if state.isSettled {
            return "设备 \(state.deviceId)\(state.stopTriggerLabel.map { " · \($0)" } ?? "")"
        }
        if state.isUnsettledWarning {
            return "存在未确认结算订单，点击打开 App 核对"
        }
        if state.isSettling {
            return "正在自动核对消费账单，完成后自动刷新"
        }
        return "设备 \(state.deviceId) · 点击打开控制盘（或按机身停止键）"
    }

    private func expandedBottomText(for state: WaterLiveActivityAttributes.ContentState) -> String {
        if state.isSettled {
            return state.stopTriggerLabel ?? "已完成控水结算"
        }
        if state.isUnsettledWarning {
            return "断联预警：请点击进入 App 完成订单核对"
        }
        if state.isSettling {
            return "正在自动核对消费账单…"
        }
        return "设备 \(state.deviceId) · 点击返回控水控制盘"
    }
}
