import SwiftUI
@preconcurrency import UJSBoxShared

struct CardBillsPaneView: View {
    let content: CardUiStateContent
    let model: CardViewModel
    let onFeedback: () -> Void
    var onLogin: (() -> Void)? = nil

    var body: some View {
        let recentMonths = CardPresentation.recentYearMonths(count: 6)

        VStack(alignment: .leading, spacing: UjsSpacing.md) {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: UjsSpacing.sm) {
                    ForEach([BillDirectionFilter.all, .expense, .income], id: \.self) { filter in
                        Button {
                            onFeedback()
                            model.onEvent(event: CardUiEventSetBillFilter(filter: filter, month: content.billMonth))
                        } label: {
                            Text(CardPresentation.billFilterLabel(filter))
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .buttonStyle(.bordered)
                        .tint(content.billFilter == filter ? .accentColor : .secondary)
                        .buttonBorderShape(.capsule)
                    }
                }
            }

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: UjsSpacing.sm) {
                    Button {
                        onFeedback()
                        model.onEvent(event: CardUiEventSetBillFilter(filter: content.billFilter, month: nil))
                    } label: {
                        Text("全部月份")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                    .buttonStyle(.bordered)
                    .tint(content.billMonth == nil ? .accentColor : .secondary)
                    .buttonBorderShape(.capsule)

                    ForEach(recentMonths, id: \.self) { month in
                        Button {
                            onFeedback()
                            model.onEvent(event: CardUiEventSetBillFilter(filter: content.billFilter, month: month))
                        } label: {
                            Text(month)
                                .monospacedDigit()
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .buttonStyle(.bordered)
                        .tint(content.billMonth == month ? .accentColor : .secondary)
                        .buttonBorderShape(.capsule)
                    }
                }
            }

            if content.billsLoading && content.bills.isEmpty {
                UjsLoadingSkeletonView(count: 3)
            } else if let error = content.billsError, content.bills.isEmpty {
                let isAuth: Bool = {
                    if case .authExpired = onEnum(of: error) { return onLogin != nil }
                    return false
                }()
                UjsErrorStateView(error: error, retryLabel: isAuth ? "重新登录" : "重试") {
                    if isAuth {
                        onLogin?()
                    } else {
                        model.onEvent(event: CardUiEventSetBillFilter(filter: content.billFilter, month: content.billMonth))
                    }
                }
            } else if content.bills.isEmpty {
                UjsEmptyStateView(
                    systemImage: "list.bullet.rectangle",
                    title: "当前筛选下暂无账单",
                    description: "可以切换收支方向或月份条件查看历史记录。",
                    actionTitle: "重置筛选"
                ) {
                    model.onEvent(event: CardUiEventSetBillFilter(filter: .all, month: nil))
                }
            } else {
                VStack(spacing: 0) {
                    ForEach(Array(content.bills.enumerated()), id: \.offset) { idx, bill in
                        if idx > 0 { Divider().padding(.horizontal, UjsSpacing.lg) }
                        CardBillRow(bill: bill)
                    }
                }
                .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))

                if let error = content.billsError {
                    HStack {
                        Text(domainErrorMessage(error))
                            .font(.footnote)
                            .foregroundStyle(UjsSemanticColors.dangerTint)
                        Spacer()
                        Button {
                            if content.billsPage <= 0 {
                                model.onEvent(event: CardUiEventSetBillFilter(filter: content.billFilter, month: content.billMonth))
                            } else {
                                model.onEvent(event: CardUiEventLoadMoreBills.shared)
                            }
                        } label: {
                            Text("重试")
                                .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                        }
                    }
                    .padding(UjsSpacing.md)
                    .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
                }

                if content.hasMoreBills {
                    Button {
                        onFeedback()
                        model.onEvent(event: CardUiEventLoadMoreBills.shared)
                    } label: {
                        Text(content.billsLoading ? "正在加载更多…" : "加载更多账单")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .buttonStyle(.bordered)
                    .buttonBorderShape(.capsule)
                    .disabled(content.billsLoading)
                }
            }
        }
    }
}

struct CardBillRow: View {
    let bill: CardBill

    var body: some View {
        HStack(spacing: UjsSpacing.md) {
            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                Text(bill.title.isEmpty ? "校园卡交易" : bill.title)
                    .font(.body)
                    .lineLimit(1)
                let meta = [bill.time, bill.payment.isEmpty ? bill.category : bill.payment]
                    .filter { !$0.isEmpty }
                    .joined(separator: " · ")
                if !meta.isEmpty {
                    Text(meta)
                        .font(.footnote)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }
            Spacer(minLength: 0)
            VStack(alignment: .trailing, spacing: UjsSpacing.xs) {
                Text(formattedAmount)
                    .font(.headline)
                    .monospacedDigit()
                    .foregroundStyle(bill.direction == .income ? UjsSemanticColors.successTint : .primary)
                    .privacySensitive()
                if let bal = bill.balanceFen {
                    Text("余额 ¥\(cardFormatYuan(bal.int64Value))")
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                        .privacySensitive()
                }
            }
        }
        .padding(.horizontal, UjsSpacing.lg)
        .padding(.vertical, UjsSpacing.md)
    }

    private var formattedAmount: String {
        guard let fen = bill.amountFen else { return "—" }
        let prefix: String = switch bill.direction {
        case .income: "+"
        case .expense: "−"
        case .all: ""
        }
        return "\(prefix)¥\(cardFormatYuan(abs(fen.int64Value)))"
    }
}
