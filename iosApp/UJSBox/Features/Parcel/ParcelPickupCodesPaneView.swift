import SwiftUI
import UIKit
@preconcurrency import UJSBoxShared

struct ParcelPickupCodesPaneView: View {
    @Environment(UjsSession.self) private var session
    let state: ParcelUiStateContent
    let onEvent: (ParcelUiEvent) -> Void
    let onOpenTaobaoAuth: (Bool) -> Void
    let onOpenSmsImport: () -> Void
    let onOpenAddManual: () -> Void
    let onEditRecord: (ParcelRecord) -> Void
    let onConfirmClearPickedUp: () -> Void

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: UjsSpacing.md) {
                ParcelInlineWaybillSearchCard(
                    searchState: state.waybillSearch,
                    hasNativeSession: state.hasNativeSession,
                    isLoggingOut: state.isLoggingOutOfficialSession,
                    onEvent: onEvent,
                    onOpenTaobaoAuth: onOpenTaobaoAuth
                )

                officialSyncBar(state)

                if state.stationGroups.isEmpty && state.inTransitParcels.isEmpty {
                    VStack(spacing: UjsSpacing.md) {
                        Image(systemName: "shippingbox")
                            .font(.largeTitle)
                            .foregroundStyle(.secondary)
                        Text("暂无待取件")
                            .font(.headline)
                            .foregroundStyle(.secondary)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, UjsSpacing.xxxl)
                    .background(
                        Color(.systemBackground),
                        in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                    )
                } else {
                    ForEach(state.stationGroups, id: \.stationName) { group in
                        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                            HStack {
                                Text(group.stationName.isEmpty ? "未分类驿站" : group.stationName)
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.tint)
                                Spacer()
                                Text("\(group.parcels.count) 件")
                                    .font(.caption)
                                    .monospacedDigit()
                                    .foregroundStyle(.secondary)
                            }
                            ForEach(group.parcels, id: \.id) { record in
                                ParcelRecordCardView(
                                    record: record,
                                    isPickedUp: false,
                                    onEvent: onEvent,
                                    onEdit: { onEditRecord(record) }
                                )
                            }
                        }
                    }

                    if !state.inTransitParcels.isEmpty {
                        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                            HStack {
                                Text("在途快递")
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.secondary)
                                Spacer()
                                Text("\(state.inTransitParcels.count) 件")
                                    .font(.caption)
                                    .monospacedDigit()
                                    .foregroundStyle(.secondary)
                            }
                            ForEach(state.inTransitParcels, id: \.id) { record in
                                ParcelInTransitCardView(
                                    record: record,
                                    onRefresh: {
                                        onEvent(ParcelUiEventSearchWaybill(waybillNo: record.waybillNo))
                                    },
                                    onDelete: {
                                        onEvent(ParcelUiEventDeleteParcel(id: record.id))
                                    }
                                )
                            }
                        }
                    }
                }

                if !state.pickedUpParcels.isEmpty {
                    VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                        HStack {
                            Button {
                                onEvent(ParcelUiEventToggleShowPickedUp.shared)
                            } label: {
                                Label(
                                    "已取历史 (\(state.pickedUpParcels.count))",
                                    systemImage: state.showPickedUp ? "chevron.up" : "chevron.down"
                                )
                                .font(.subheadline.weight(.semibold))
                                .monospacedDigit()
                                .frame(minHeight: UjsTouchTarget.minimum)
                            }
                            .buttonStyle(.plain)
                            Spacer()
                            if state.showPickedUp {
                                Button("清空已取", role: .destructive) {
                                    onConfirmClearPickedUp()
                                }
                                .frame(minHeight: UjsTouchTarget.minimum)
                            }
                        }

                        if state.showPickedUp {
                            ForEach(state.pickedUpParcels, id: \.id) { record in
                                ParcelRecordCardView(
                                    record: record,
                                    isPickedUp: true,
                                    onEvent: onEvent,
                                    onEdit: { onEditRecord(record) }
                                )
                            }
                        }
                    }
                }

                overdueReminderCard(state)
            }
            .padding(UjsSpacing.lg)
        }
    }

    @ViewBuilder
    private func officialSyncBar(_ state: ParcelUiStateContent) -> some View {
        HStack(spacing: UjsSpacing.xs) {
            Text(officialParcelsStatusLabel(state))
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(state.officialSyncPhase == .error ? UjsSemanticColors.dangerTint : .primary)
            Spacer(minLength: 0)
            if state.hasNativeSession {
                Button {
                    onEvent(ParcelUiEventSyncOfficialParcels.shared)
                } label: {
                    Label(state.officialSyncPhase == .syncing ? "同步中" : "同步", systemImage: "arrow.clockwise")
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton(prominent: false)
                .disabled(state.officialSyncPhase == .syncing || state.isLoggingOutOfficialSession)
            } else {
                Button {
                    onOpenTaobaoAuth(false)
                } label: {
                    Text("登录")
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton(prominent: false)
                .disabled(state.isLoggingOutOfficialSession)
            }
            Menu {
                Button("粘贴短信", systemImage: "doc.on.clipboard") {
                    onOpenSmsImport()
                }
                Button("手动添加", systemImage: "plus") {
                    onOpenAddManual()
                }
            } label: {
                Image(systemName: "ellipsis")
                    .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
            }
            .accessibilityLabel("更多添加方式")
        }
        .padding(.leading, UjsSpacing.lg)
        .padding(.trailing, UjsSpacing.xs)
        .padding(.vertical, UjsSpacing.sm)
        .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
    }

    @ViewBuilder
    private func overdueReminderCard(_ state: ParcelUiStateContent) -> some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            Toggle(
                isOn: Binding(
                    get: { state.overdueReminderEnabled },
                    set: { enabled in
                        if enabled {
                            Task {
                                _ = await ParcelNotifications.requestPermission()
                                session.parcelNotifications.retry()
                            }
                        }
                        onEvent(ParcelUiEventSetOverdueReminderEnabled(enabled: enabled))
                    }
                )
            ) {
                HStack(spacing: UjsSpacing.sm) {
                    Text("超时提醒")
                        .font(.subheadline.weight(.semibold))
                    Text("48h / 72h")
                        .font(.footnote)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                }
            }
            .frame(minHeight: UjsTouchTarget.minimum)

            if state.overdueReminderEnabled, let issue = session.parcelNotifications.issue {
                ParcelNotificationNotice(issue: issue) {
                    session.parcelNotifications.retry()
                }
            }
        }
        .padding(.horizontal, UjsSpacing.lg)
        .padding(.vertical, UjsSpacing.md)
        .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
    }

    private func officialParcelsStatusLabel(_ state: ParcelUiStateContent) -> String {
        switch state.officialSyncPhase {
        case .syncing: return "同步中…"
        case .ready: return "已同步"
        case .loginRequired: return "未登录淘宝"
        case .fallbackH5, .error: return "同步失败"
        case .idle: return state.hasNativeSession ? "官方包裹" : "未登录淘宝"
        }
    }
}

struct ParcelRecordCardView: View {
    let record: ParcelRecord
    let isPickedUp: Bool
    let onEvent: (ParcelUiEvent) -> Void
    let onEdit: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            HStack(alignment: .firstTextBaseline, spacing: UjsSpacing.sm) {
                Text(record.pickupCode)
                    .font(.title2.bold())
                    .monospacedDigit()
                Spacer(minLength: 0)
                if record.source == .officialSync || record.source == .waybillSearch {
                    Text(record.source == .officialSync ? "官方同步" : "运单查得")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.tint)
                        .padding(.horizontal, UjsSpacing.sm)
                        .padding(.vertical, UjsSpacing.xs)
                        .background(UjsSemanticColors.surfaceSecondary, in: Capsule())
                }
                if !isPickedUp && record.overdueLevel != .normal {
                    let isOverdue = record.overdueLevel == .overdue
                    Text(isOverdue ? "滞留预警 · 避免退回" : "已入库超 48 小时")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(isOverdue ? UjsSemanticColors.dangerTint : UjsSemanticColors.warningTint)
                }
            }

            let meta = [record.stationName, record.courier, record.shelfOrLocker, record.waybillNo]
                .filter { !$0.isEmpty }
                .joined(separator: " · ")
            if !meta.isEmpty {
                Text(meta)
                    .font(.subheadline)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
            }

            if let latest = record.traces.first {
                let traceText = latest.formatTime.isEmpty
                    ? (latest.detail.isEmpty ? latest.actionDesc : latest.detail)
                    : "\(latest.formatTime) · \(latest.detail.isEmpty ? latest.actionDesc : latest.detail)"
                Text(traceText)
                    .font(.footnote)
                    .monospacedDigit()
                    .lineLimit(2)
            }

            let timeText: String = {
                if isPickedUp, let pickedUpAt = record.pickedUpAtEpochMillis {
                    return "已取于 \(formatParcelTime(pickedUpAt.int64Value))"
                }
                return "登记于 \(formatParcelTime(record.arrivedAtEpochMillis))"
            }()
            Text(record.note.isEmpty ? timeText : "\(timeText) · \(record.note)")
                .font(.footnote)
                .monospacedDigit()
                .foregroundStyle(.secondary)

            if !record.traces.isEmpty {
                DisclosureGroup("查看物流轨迹 (\(record.traces.count))") {
                    ParcelWaybillTimelineBlockView(traces: record.traces)
                        .padding(.top, UjsSpacing.xs)
                }
                .font(.footnote.weight(.semibold))
            }

            HStack(spacing: UjsSpacing.xs) {
                Button {
                    if isPickedUp {
                        onEvent(ParcelUiEventRestorePending(id: record.id))
                    } else {
                        onEvent(ParcelUiEventMarkPickedUp(id: record.id))
                    }
                } label: {
                    Label(
                        isPickedUp ? "恢复待取" : "标记已取",
                        systemImage: isPickedUp ? "arrow.uturn.backward" : "checkmark.circle"
                    )
                    .frame(minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton(prominent: false)

                Spacer(minLength: 0)

                if !record.waybillNo.isEmpty {
                    Button {
                        onEvent(ParcelUiEventSearchWaybill(waybillNo: record.waybillNo))
                    } label: {
                        Image(systemName: "magnifyingglass")
                            .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                    }
                    .accessibilityLabel("查询运单物流")
                }

                Button {
                    UIPasteboard.general.string = record.pickupCode
                } label: {
                    Image(systemName: "doc.on.doc")
                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                }
                .accessibilityLabel("复制取件码")

                Button(action: onEdit) {
                    Image(systemName: "pencil")
                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                }
                .accessibilityLabel("编辑取件记录")

                Button(role: .destructive) {
                    onEvent(ParcelUiEventDeleteParcel(id: record.id))
                } label: {
                    Image(systemName: "trash")
                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                }
                .accessibilityLabel("删除取件记录")
            }
        }
        .padding(UjsSpacing.lg)
        .background(
            isPickedUp ? UjsSemanticColors.surfaceSecondary : Color(.systemBackground),
            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
        )
    }

    private func formatParcelTime(_ epochMillis: Int64) -> String {
        let date = Date(timeIntervalSince1970: Double(epochMillis) / 1000.0)
        return Self.timeFormatter.string(from: date)
    }

    private static let timeFormatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "zh_CN")
        formatter.dateFormat = "M月d日 HH:mm"
        return formatter
    }()
}
