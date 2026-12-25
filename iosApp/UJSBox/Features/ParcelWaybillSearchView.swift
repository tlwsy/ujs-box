import SwiftUI
import UIKit
@preconcurrency import UJSBoxShared

/// Minimal single-bar waybill search input embedded at the top of the 取件码 tab.
struct ParcelInlineWaybillSearchCard: View {
    let searchState: WaybillSearchState
    let hasNativeSession: Bool
    let isLoggingOut: Bool
    let onEvent: (ParcelUiEvent) -> Void
    let onOpenTaobaoAuth: (Bool) -> Void

    @FocusState private var queryFocused: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            HStack(spacing: UjsSpacing.xs) {
                Button {
                    submitQuery(searchState.query)
                } label: {
                    Image(systemName: "magnifyingglass")
                        .foregroundStyle(.secondary)
                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                }
                .buttonStyle(.plain)
                .disabled(
                    searchState.query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ||
                        isLoggingOut ||
                        searchState.phase == .searching
                )
                .accessibilityLabel("查询运单")

                TextField(
                    "输入运单号",
                    text: Binding(
                        get: { searchState.query },
                        set: { onEvent(ParcelUiEventUpdateWaybillQuery(query: $0)) }
                    )
                )
                .textInputAutocapitalization(.characters)
                .autocorrectionDisabled()
                .submitLabel(.search)
                .disabled(isLoggingOut)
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
            .padding(.horizontal, UjsSpacing.xs)
            .frame(minHeight: UjsTouchTarget.minimum)
            .background(Color(.systemBackground), in: Capsule())

            switch searchState.phase {
            case .searching:
                UjsLoadingSkeletonView(count: 1)

            case .loginRequired:
                inlineBanner(
                    message: "需登录淘宝",
                    isError: false,
                    actionTitle: "登录"
                ) {
                    onOpenTaobaoAuth(false)
                }

            case .riskControl:
                inlineBanner(
                    message: "需安全验证",
                    isError: false,
                    actionTitle: "验证"
                ) {
                    onOpenTaobaoAuth(true)
                }

            case .notFound, .error:
                inlineBanner(
                    message: searchState.phase == .notFound ? "未查到运单" : "查询失败",
                    isError: searchState.phase == .error,
                    actionTitle: "重试"
                ) {
                    submitQuery(searchState.query)
                }

            case .idle, .result:
                EmptyView()
            }
        }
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
            Color(.systemBackground),
            in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
        )
    }

    private func submitQuery(_ raw: String) {
        guard !raw.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, !isLoggingOut else { return }
        queryFocused = false
        onEvent(ParcelUiEventSearchWaybill(waybillNo: raw))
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
                Text(record.courier.isEmpty ? "快递" : record.courier)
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
                Text(record.waybillNo)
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
                            expanded ? "收起" : "物流 (\(record.traces.count))",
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
                .accessibilityLabel("刷新物流")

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
                .accessibilityLabel("删除")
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
