import ActivityKit
import SwiftUI
import WidgetKit

struct WaterLiveActivityAttributes: ActivityAttributes {
    struct ContentState: Codable, Hashable, Sendable {
        var deviceId: String
        var channelLabel: String
        var startedAt: Date
        var isUnsettledWarning: Bool
    }

    var orderId: String
}

struct WaterLiveActivityWidget: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: WaterLiveActivityAttributes.self) { context in
            HStack {
                VStack(alignment: .leading, spacing: 4) {
                    Label(context.state.channelLabel, systemImage: "drop.fill")
                        .font(.subheadline.weight(.semibold))
                    Text(context.state.isUnsettledWarning ? "存在未确认结算订单，点击核对" : "点击打开控水操作盘（或按机身停止键）")
                        .font(.caption)
                        .foregroundStyle(context.state.isUnsettledWarning ? Color.orange : Color.secondary)
                }
                Spacer()
                Text(timerInterval: context.state.startedAt...Date.distantFuture, countsDown: false)
                    .font(.headline)
                    .monospacedDigit()
            }
            .padding()
            .widgetURL(URL(string: "ujsbox://water"))
        } dynamicIsland: { context in
            DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    Label(context.state.channelLabel, systemImage: "drop.fill")
                        .font(.subheadline.weight(.semibold))
                }
                DynamicIslandExpandedRegion(.trailing) {
                    Text(timerInterval: context.state.startedAt...Date.distantFuture, countsDown: false)
                        .font(.headline)
                        .monospacedDigit()
                }
                DynamicIslandExpandedRegion(.bottom) {
                    Text(context.state.isUnsettledWarning ? "弱网断联预警：请打开 App 完成订单核对" : "设备 \(context.state.deviceId) 出水中 · 点击返回控制盘")
                        .font(.caption)
                }
            } compactLeading: {
                Image(systemName: context.state.isUnsettledWarning ? "exclamationmark.triangle" : "drop.fill")
            } compactTrailing: {
                Text(timerInterval: context.state.startedAt...Date.distantFuture, countsDown: false)
                    .monospacedDigit()
                    .frame(maxWidth: 52)
            } minimal: {
                Image(systemName: "drop.fill")
            }
            .widgetURL(URL(string: "ujsbox://water"))
        }
    }
}
