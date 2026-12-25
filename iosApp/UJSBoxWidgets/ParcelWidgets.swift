import SwiftUI
import WidgetKit

// MARK: - Timeline Entry & Provider

struct ParcelWidgetEntry: TimelineEntry, Sendable {
    let date: Date
    let snapshot: ParcelWidgetSnapshotDTO?
}

struct ParcelWidgetProvider: TimelineProvider {
    func placeholder(in context: Context) -> ParcelWidgetEntry {
        ParcelWidgetEntry(date: .now, snapshot: Self.sampleSnapshot)
    }

    func getSnapshot(in context: Context, completion: @escaping (ParcelWidgetEntry) -> Void) {
        if context.isPreview {
            completion(ParcelWidgetEntry(date: .now, snapshot: ParcelWidgetBridge.loadSnapshot() ?? Self.sampleSnapshot))
            return
        }
        completion(ParcelWidgetEntry(date: .now, snapshot: ParcelWidgetBridge.loadSnapshot()))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<ParcelWidgetEntry>) -> Void) {
        let now = Date.now
        guard let snapshot = ParcelWidgetBridge.loadSnapshot() else {
            let entry = ParcelWidgetEntry(date: now, snapshot: nil)
            completion(Timeline(entries: [entry], policy: .after(now.addingTimeInterval(3600))))
            return
        }
        let dates = ParcelWidgetBridge.timelineTransitionDates(for: snapshot, startingAt: now)
        let entries = dates.map { ParcelWidgetEntry(date: $0, snapshot: snapshot) }
        completion(Timeline(entries: entries, policy: .after(now.addingTimeInterval(3600 * 6))))
    }

    private static var sampleSnapshot: ParcelWidgetSnapshotDTO {
        let nowMs = Int64(Date.now.timeIntervalSince1970 * 1_000)
        return ParcelWidgetSnapshotDTO(
            schemaVersion: 1,
            generatedAtEpochMillis: nowMs,
            pendingCount: 2,
            inTransitCount: 1,
            soonCount: 0,
            overdueCount: 0,
            isMaintenance: false,
            pendingItems: [
                ParcelWidgetItemDTO(
                    id: "preview-1",
                    pickupCode: "101-4-7005",
                    stationName: "京江楼菜鸟驿站",
                    courier: "京东快递",
                    shelfOrLocker: "4层",
                    arrivedAtEpochMillis: nowMs - 3_600_000 * 4,
                    isInTransit: false,
                    transitStatusLabel: ""
                ),
                ParcelWidgetItemDTO(
                    id: "preview-2",
                    pickupCode: "12-23-5679",
                    stationName: "西山菜鸟驿站",
                    courier: "顺丰速运",
                    shelfOrLocker: "",
                    arrivedAtEpochMillis: nowMs - 3_600_000 * 20,
                    isInTransit: false,
                    transitStatusLabel: ""
                ),
            ],
            inTransitItems: [
                ParcelWidgetItemDTO(
                    id: "preview-3",
                    pickupCode: "845981",
                    stationName: "",
                    courier: "中通快递",
                    shelfOrLocker: "",
                    arrivedAtEpochMillis: nowMs - 3_600_000,
                    isInTransit: true,
                    transitStatusLabel: "派送中"
                ),
            ]
        )
    }
}

// MARK: - Widget Definition

struct ParcelPickupWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: ParcelWidgetBridge.pickupWidgetKind, provider: ParcelWidgetProvider()) { entry in
            ParcelPickupWidgetView(entry: entry)
                .containerBackground(.fill.tertiary, for: .widget)
                .widgetURL(URL(string: "ujsbox://parcel"))
        }
        .configurationDisplayName("驿站取件")
        .description("桌面与锁屏速览待取件取件码、滞留预警与在途快递，轻触直达动态身份码。")
        .supportedFamilies([.systemSmall, .systemMedium, .accessoryRectangular, .accessoryInline])
    }
}

// MARK: - Views

private struct ParcelPickupWidgetView: View {
    @Environment(\.widgetFamily) private var family
    let entry: ParcelWidgetEntry

    private var resolution: ParcelWidgetResolution? {
        guard let snapshot = entry.snapshot else { return nil }
        return ParcelWidgetBridge.resolve(snapshot: snapshot, at: entry.date)
    }

    var body: some View {
        switch family {
        case .accessoryInline:
            inlineView
        case .accessoryRectangular:
            rectangularView
        case .systemSmall:
            smallView
        default:
            mediumView
        }
    }

    @ViewBuilder
    private var inlineView: some View {
        if let res = resolution {
            if res.isMaintenance {
                Label("驿站取件维护中", systemImage: "shippingbox")
            } else if let first = res.pendingItems.first {
                let prefix = res.overdueCount > 0 ? "滞留 " : ""
                Label("\(prefix)\(first.item.pickupCode) · 共\(res.pendingCount)件", systemImage: "shippingbox.fill")
            } else if res.inTransitCount > 0 {
                Label("\(res.inTransitCount) 件快递在途", systemImage: "shippingbox")
            } else {
                Label("暂无待取件", systemImage: "shippingbox")
            }
        } else {
            Label("UJS Box 取件", systemImage: "shippingbox")
        }
    }

    @ViewBuilder
    private var rectangularView: some View {
        if let res = resolution, let first = res.pendingItems.first {
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 4) {
                    Text(res.overdueCount > 0 ? "滞留预警 · \(res.pendingCount)件待取" : "待取 \(res.pendingCount) 件")
                        .font(.caption2.weight(.semibold))
                        .monospacedDigit()
                }
                .foregroundStyle(.secondary)
                .lineLimit(1)

                Text(first.item.pickupCode)
                    .font(.headline)
                    .monospacedDigit()
                    .lineLimit(1)

                Text(first.item.stationName.isEmpty ? "校园驿站" : first.item.stationName)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        } else if let res = resolution, let transit = res.inTransitItems.first {
            VStack(alignment: .leading, spacing: 4) {
                Text("在途 \(res.inTransitCount) 件")
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(.secondary)
                Text(transit.transitStatusLabel.isEmpty ? "运输中" : transit.transitStatusLabel)
                    .font(.headline)
                    .lineLimit(1)
                Text(transit.courier.isEmpty ? "快递追踪中" : transit.courier)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        } else {
            VStack(alignment: .leading, spacing: 4) {
                Text("UJS Box 驿站取件")
                    .font(.headline)
                Text("暂无待取件 · 轻触打开")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    @ViewBuilder
    private var smallView: some View {
        if let res = resolution {
            VStack(alignment: .leading, spacing: 8) {
                ParcelWidgetBadge(
                    text: badgeText(for: res),
                    isAlert: !res.isMaintenance && res.overdueCount > 0
                )

                if res.isMaintenance {
                    Spacer(minLength: 0)
                    Text("驿站取件维护中，轻触查看公告。")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .lineLimit(3)
                } else if let first = res.pendingItems.first {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(first.item.pickupCode)
                            .font(.title3.bold())
                            .monospacedDigit()
                            .foregroundStyle(first.urgency == .overdue ? Color.red : .primary)
                            .lineLimit(1)
                            .minimumScaleFactor(0.8)

                        Text(first.item.stationName.isEmpty ? "校园驿站" : first.item.stationName)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(2)
                    }

                    Spacer(minLength: 0)

                    let footer = [
                        first.item.courier.isEmpty ? nil : first.item.courier,
                        res.pendingCount > 1 ? "共 \(res.pendingCount) 件" : (res.inTransitCount > 0 ? "\(res.inTransitCount) 在途" : nil),
                    ].compactMap { $0 }.joined(separator: " · ")

                    Text(footer.isEmpty ? "轻触查看全部" : footer)
                        .font(.caption2)
                        .monospacedDigit()
                        .foregroundStyle(Color.accentColor)
                        .lineLimit(1)
                } else if let transit = res.inTransitItems.first {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(transit.transitStatusLabel.isEmpty ? "运输中" : transit.transitStatusLabel)
                            .font(.headline)
                            .lineLimit(1)
                        Text(transit.courier.isEmpty ? "物流追踪中" : transit.courier)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(2)
                    }
                    Spacer(minLength: 0)
                    Text("轻触刷新物流")
                        .font(.caption2)
                        .foregroundStyle(Color.accentColor)
                } else {
                    Spacer(minLength: 0)
                    Text("暂无待取件")
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(.secondary)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        } else {
            emptyPlaceholder
        }
    }

    @ViewBuilder
    private var mediumView: some View {
        if let res = resolution {
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 8) {
                    ParcelWidgetBadge(
                        text: badgeText(for: res),
                        isAlert: !res.isMaintenance && res.overdueCount > 0
                    )
                    if !res.isMaintenance {
                        let subtitle = res.pendingCount > 0 && res.inTransitCount > 0
                            ? "\(res.inTransitCount) 件在途"
                            : (res.soonCount > 0 ? "\(res.soonCount) 件超48h" : "江大校园驿站")
                        Text(subtitle)
                            .font(.caption)
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                    Spacer(minLength: 4)
                    if !res.isMaintenance, let identityURL = URL(string: "ujsbox://parcel?tab=identity") {
                        Link(destination: identityURL) {
                            Label("身份码", systemImage: "qrcode")
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(Color.accentColor)
                                .padding(.horizontal, 8)
                                .padding(.vertical, 4)
                                .background(Color.accentColor.opacity(0.14), in: Capsule())
                        }
                    }
                }

                if res.isMaintenance {
                    Spacer(minLength: 0)
                    Text("驿站取件维护中，轻触查看公告或打开官方页面。")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .lineLimit(2)
                    Spacer(minLength: 0)
                } else if !res.pendingItems.isEmpty {
                    VStack(spacing: 8) {
                        ForEach(Array(res.pendingItems.prefix(2))) { resolved in
                            ParcelWidgetCodeRow(resolved: resolved)
                        }
                    }
                    if res.pendingCount > 2 {
                        Text("还有 \(res.pendingCount - 2) 件待取包裹 · 轻触查看全部")
                            .font(.caption2)
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                } else if !res.inTransitItems.isEmpty {
                    VStack(spacing: 8) {
                        ForEach(Array(res.inTransitItems.prefix(2))) { item in
                            ParcelWidgetTransitRow(item: item)
                        }
                    }
                } else {
                    Spacer(minLength: 0)
                    Text("暂无待取件")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                    Spacer(minLength: 0)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        } else {
            emptyPlaceholder
        }
    }

    private var emptyPlaceholder: some View {
        VStack(alignment: .leading, spacing: 8) {
            Label("UJS Box 驿站取件", systemImage: "shippingbox")
                .font(.headline)
                .foregroundStyle(Color.accentColor)
            Text("暂无待取件")
                .font(.caption)
                .foregroundStyle(.secondary)
                .lineLimit(1)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .center)
    }

    private func badgeText(for res: ParcelWidgetResolution) -> String {
        if res.isMaintenance { return "维护中" }
        if res.overdueCount > 0 { return "滞留 \(res.overdueCount) 件" }
        if res.pendingCount > 0 { return "待取 \(res.pendingCount) 件" }
        if res.inTransitCount > 0 { return "在途 \(res.inTransitCount) 件" }
        return "驿站取件"
    }
}

private struct ParcelWidgetBadge: View {
    let text: String
    let isAlert: Bool

    var body: some View {
        Text(text)
            .font(.caption2.weight(.semibold))
            .monospacedDigit()
            .foregroundStyle(isAlert ? Color.white : Color.accentColor)
            .padding(.horizontal, 8)
            .padding(.vertical, 4)
            .background(
                isAlert ? Color.red : Color.accentColor.opacity(0.14),
                in: Capsule()
            )
            .lineLimit(1)
    }
}

private struct ParcelWidgetCodeRow: View {
    let resolved: ParcelWidgetResolvedItem

    var body: some View {
        let isOverdue = resolved.urgency == .overdue
        let accent: Color = isOverdue ? .red : (resolved.urgency == .soon ? .orange : Color.accentColor)
        HStack(spacing: 8) {
            Text(resolved.item.pickupCode)
                .font(.subheadline.bold())
                .monospacedDigit()
                .foregroundStyle(isOverdue ? Color.red : .primary)
                .lineLimit(1)

            let meta = [resolved.item.stationName, resolved.item.courier, resolved.item.shelfOrLocker]
                .filter { !$0.isEmpty }
                .joined(separator: " · ")
            Text(meta.isEmpty ? "待取包裹" : meta)
                .font(.caption)
                .foregroundStyle(.secondary)
                .lineLimit(1)
                .frame(maxWidth: .infinity, alignment: .leading)

            if resolved.urgency != .normal {
                Text(isOverdue ? "滞留" : "48h+")
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(accent)
            }
        }
        .padding(.horizontal, 8)
        .padding(.vertical, 8)
        .background(
            isOverdue ? Color.red.opacity(0.12) : Color.secondary.opacity(0.10),
            in: RoundedRectangle(cornerRadius: 8, style: .continuous)
        )
    }
}

private struct ParcelWidgetTransitRow: View {
    let item: ParcelWidgetItemDTO

    var body: some View {
        HStack(spacing: 8) {
            Text(item.transitStatusLabel.isEmpty ? "在途" : item.transitStatusLabel)
                .font(.caption.weight(.semibold))
                .foregroundStyle(Color.accentColor)
                .lineLimit(1)

            let meta = [
                item.courier.isEmpty ? nil : item.courier,
                item.pickupCode.isEmpty ? nil : "尾号 \(item.pickupCode)",
            ].compactMap { $0 }.joined(separator: " · ")
            Text(meta.isEmpty ? "快递追踪中" : meta)
                .font(.caption)
                .monospacedDigit()
                .foregroundStyle(.secondary)
                .lineLimit(1)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.horizontal, 8)
        .padding(.vertical, 8)
        .background(
            Color.secondary.opacity(0.10),
            in: RoundedRectangle(cornerRadius: 8, style: .continuous)
        )
    }
}
