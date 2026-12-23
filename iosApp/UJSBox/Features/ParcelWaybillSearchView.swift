import SwiftUI
import UIKit
@preconcurrency import UJSBoxShared

/// Inline waybill lookup card embedded directly inside the 取件码 tab.
/// Submitting a waybill automatically adds arrived parcels to the pending list or tracks in-transit parcels.
struct ParcelInlineWaybillSearchCard: View {
    let searchState: WaybillSearchState
    let hasNativeSession: Bool
    let isLoggingOut: Bool
    let onEvent: (ParcelUiEvent) -> Void
    let onOpenTaobaoAuth: (Bool) -> Void

    @FocusState private var queryFocused: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            Text("查快递 / 添加运单")
                .font(.headline)

            Text(
                hasNativeSession
                    ? "输入或粘贴运单号，已到站自动显示取件码，未到站自动加入在途快递。"
                    : "登录淘宝后输入运单号，自动查取件码或在途物流并加入列表。"
            )
            .font(.footnote)
            .foregroundStyle(.secondary)

            HStack(spacing: UjsSpacing.sm) {
                Image(systemName: "magnifyingglass")
                    .foregroundStyle(.secondary)

                TextField(
                    "输入运单号（支持京东/顺丰/三通一达等）",
                    text: Binding(
                        get: { searchState.query },
                        set: { onEvent(ParcelUiEventUpdateWaybillQuery(query: $0)) }
                    )
                )
                .textInputAutocapitalization(.characters)
                .autocorrectionDisabled()
                .submitLabel(.search)
                .focused($queryFocused)
                .onSubmit { submitQuery(searchState.query) }

                if !searchState.query.isEmpty {
                    Button {
                        onEvent(ParcelUiEventClearWaybillSearch.shared)
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                            .foregroundStyle(.secondary)
                            .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("清空运单号")
                }
            }
            .padding(.horizontal, UjsSpacing.md)
            .frame(minHeight: UjsTouchTarget.minimum)
            .background(
                UjsSemanticColors.surfaceSecondary,
                in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
            )

            HStack(spacing: UjsSpacing.sm) {
                Button {
                    pasteAndSearch()
                } label: {
                    Label("粘贴查单", systemImage: "doc.on.clipboard")
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton(prominent: false)
                .disabled(isLoggingOut || searchState.phase == .searching)

                Button {
                    submitQuery(searchState.query)
                } label: {
                    Label(
                        searchState.phase == .searching ? "查询中…" : "查询并添加",
                        systemImage: "magnifyingglass"
                    )
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton(prominent: true)
                .disabled(
                    searchState.query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ||
                        isLoggingOut ||
                        searchState.phase == .searching
                )
            }

            switch searchState.phase {
            case .searching:
                Text(searchState.message ?? "正在查询运单物流与到站状态…")
                    .font(.footnote)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
                UjsLoadingSkeletonView(count: 1)

            case .loginRequired:
                inlineBanner(
                    message: searchState.message ?? "需要登录淘宝账号后再查询运单",
                    isError: false,
                    actionTitle: "前往登录"
                ) {
                    onOpenTaobaoAuth(false)
                }

            case .riskControl:
                inlineBanner(
                    message: searchState.message ?? "触发淘宝安全验证，完成后自动恢复查单",
                    isError: false,
                    actionTitle: "去验证"
                ) {
                    onOpenTaobaoAuth(true)
                }

            case .notFound, .error:
                inlineBanner(
                    message: searchState.message ?? "暂未查到该运单记录，请核对单号后重试",
                    isError: searchState.phase == .error,
                    actionTitle: "重试"
                ) {
                    submitQuery(searchState.query)
                }

            case .idle, .result:
                EmptyView()
            }
        }
        .padding(UjsSpacing.lg)
        .background(Color(.systemBackground), in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
    }

    private func inlineBanner(
        message: String,
        isError: Bool,
        actionTitle: String,
        action: @escaping () -> Void
    ) -> some View {
        HStack(spacing: UjsSpacing.sm) {
            Text(message)
                .font(.footnote)
                .foregroundStyle(isError ? UjsSemanticColors.dangerTint : .secondary)
                .frame(maxWidth: .infinity, alignment: .leading)
            Button(actionTitle, action: action)
                .font(.footnote.weight(.semibold))
                .frame(minHeight: UjsTouchTarget.minimum)
        }
        .padding(.horizontal, UjsSpacing.md)
        .background(
            UjsSemanticColors.surfaceSecondary,
            in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
        )
    }

    private func submitQuery(_ raw: String) {
        queryFocused = false
        onEvent(ParcelUiEventSearchWaybill(waybillNo: raw))
    }

    private func pasteAndSearch() {
        let raw = UIPasteboard.general.string ?? ""
        let extracted = ParcelWaybillParser.shared.extractWaybillNo(raw: raw)
        if extracted.isEmpty {
            let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmed.isEmpty {
                onEvent(ParcelUiEventUpdateWaybillQuery(query: trimmed))
            }
        } else {
            onEvent(ParcelUiEventUpdateWaybillQuery(query: extracted))
            submitQuery(extracted)
        }
    }
}

struct ParcelInTransitCardView: View {
    let record: ParcelRecord
    let onRefresh: () -> Void
    let onDelete: () -> Void

    @State private var expanded = false

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            HStack(spacing: UjsSpacing.sm) {
                Text(record.courier.isEmpty ? "快递包裹" : record.courier)
                    .font(.headline)
                Spacer(minLength: 0)
                Text(record.transitStatusLabel.isEmpty ? "在途" : record.transitStatusLabel)
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.tint)
                    .padding(.horizontal, UjsSpacing.sm)
                    .padding(.vertical, UjsSpacing.xs)
                    .background(UjsSemanticColors.surfaceSecondary, in: Capsule())
            }

            if !record.waybillNo.isEmpty {
                Text("运单号 \(record.waybillNo)")
                    .font(.footnote)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }

            if let latest = record.traces.first {
                let text = latest.formatTime.isEmpty
                    ? (latest.detail.isEmpty ? latest.actionDesc : latest.detail)
                    : "\(latest.formatTime) · \(latest.detail.isEmpty ? latest.actionDesc : latest.detail)"
                Text(text)
                    .font(.footnote)
                    .monospacedDigit()
                    .lineLimit(expanded ? nil : 2)
            } else {
                Text("在途运输中，到达菜鸟驿站后点同步将自动更新取件码")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }

            if expanded && !record.traces.isEmpty {
                Divider()
                ParcelWaybillTimelineBlockView(traces: record.traces)
            }

            HStack(spacing: UjsSpacing.xs) {
                if !record.traces.isEmpty {
                    Button {
                        expanded.toggle()
                    } label: {
                        Label(
                            expanded ? "收起物流" : "查看物流 (\(record.traces.count))",
                            systemImage: expanded ? "chevron.up" : "chevron.down"
                        )
                        .font(.footnote.weight(.semibold))
                        .frame(minHeight: UjsTouchTarget.minimum)
                    }
                    .buttonStyle(.plain)
                }

                Spacer(minLength: 0)

                Button(action: onRefresh) {
                    Image(systemName: "arrow.clockwise")
                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                }
                .accessibilityLabel("刷新物流状态")

                Button {
                    UIPasteboard.general.string = record.waybillNo
                } label: {
                    Image(systemName: "doc.on.doc")
                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                }
                .accessibilityLabel("复制运单号")

                Button(role: .destructive, action: onDelete) {
                    Image(systemName: "trash")
                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                }
                .accessibilityLabel("删除在途记录")
            }
        }
        .padding(UjsSpacing.lg)
        .background(Color(.systemBackground), in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
    }
}

struct ParcelWaybillTimelineBlockView: View {
    let traces: [WaybillTraceNode]

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            ForEach(Array(traces.enumerated()), id: \.offset) { index, node in
                let isLatest = index == 0
                HStack(alignment: .top, spacing: UjsSpacing.md) {
                    VStack(spacing: UjsSpacing.xs) {
                        Circle()
                            .fill(isLatest ? Color.accentColor : Color(.separator))
                            .frame(
                                width: isLatest ? UjsSpacing.md : UjsSpacing.sm,
                                height: isLatest ? UjsSpacing.md : UjsSpacing.sm
                            )
                            .padding(.top, UjsSpacing.xs)
                        if index < traces.count - 1 {
                            Rectangle()
                                .fill(Color(.separator))
                                .frame(width: UjsSpacing.xs / 2, height: UjsSpacing.xl)
                        }
                    }

                    VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                        HStack(alignment: .firstTextBaseline, spacing: UjsSpacing.sm) {
                            Text(node.actionDesc)
                                .font(.footnote.weight(.semibold))
                                .foregroundStyle(isLatest ? Color.accentColor : Color.primary)
                            Spacer(minLength: 0)
                            if !node.formatTime.isEmpty {
                                Text(node.formatTime)
                                    .font(.caption)
                                    .monospacedDigit()
                                    .foregroundStyle(.secondary)
                            }
                        }
                        if !node.detail.isEmpty {
                            Text(node.detail)
                                .font(.footnote)
                                .foregroundStyle(isLatest ? .primary : .secondary)
                        }
                    }
                }
            }
        }
    }
}
