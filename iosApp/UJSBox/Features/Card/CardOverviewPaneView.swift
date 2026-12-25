import SwiftUI
@preconcurrency import UJSBoxShared

struct CardOverviewPaneView: View {
    let content: CardUiStateContent
    let model: CardViewModel
    let onOpenBalanceAlert: () -> Void
    let onFeedback: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.md) {
            if content.cards.count > 1 {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: UjsSpacing.sm) {
                        ForEach(content.cards, id: \.id) { card in
                            let selected = card.id == content.selectedCard.id
                            Button {
                                onFeedback()
                                model.onEvent(event: CardUiEventSelectCard(id: card.id))
                            } label: {
                                Text(card.name)
                                    .frame(minHeight: UjsTouchTarget.minimum)
                            }
                            .buttonStyle(.bordered)
                            .tint(selected ? .accentColor : .secondary)
                            .buttonBorderShape(.capsule)
                        }
                    }
                }
            }

            balanceCard
            dormSummaryCard
            recentBillsPreviewCard
        }
    }

    private var balanceCard: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.md) {
            HStack {
                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                    Text(content.selectedCard.name.isEmpty ? "校园卡" : content.selectedCard.name)
                        .font(.headline)
                    let identity = [content.selectedCard.maskedOwner, content.selectedCard.maskedNumber]
                        .filter { !$0.isEmpty }
                        .joined(separator: " · ")
                    if !identity.isEmpty {
                        Text(identity)
                            .font(.footnote)
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                    }
                }
                Spacer()
                Button {
                    onOpenBalanceAlert()
                } label: {
                    Image(systemName: "slider.horizontal.3")
                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                }
                .accessibilityLabel("低余额提醒设置")
            }

            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                Text("当前可用余额")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                Text(content.displayBalanceFen.map { "¥ \(cardFormatYuan($0.int64Value))" } ?? "—")
                    .font(.largeTitle.bold())
                    .monospacedDigit()
                    .privacySensitive()
            }

            HStack(spacing: UjsSpacing.sm) {
                if let elec = content.electronicBalanceFen {
                    subBalanceTile(title: "电子账户", amount: "¥ \(cardFormatYuan(elec.int64Value))")
                }
                if let phys = content.physicalBalanceFen {
                    let unsettledNote: String = {
                        if let unsettled = content.unsettledFen, unsettled.int64Value != 0 {
                            return "实体卡（含未结算 ¥\(cardFormatYuan(unsettled.int64Value))）"
                        }
                        return "实体卡"
                    }()
                    subBalanceTile(title: unsettledNote, amount: "¥ \(cardFormatYuan(phys.int64Value))")
                }
            }

            if content.isBlocked {
                Label("当前校园卡处于挂失或冻结状态，已禁用付款码。", systemImage: "exclamationmark.triangle")
                    .font(.footnote)
                    .foregroundStyle(UjsSemanticColors.dangerTint)
                    .padding(UjsSpacing.md)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(UjsSemanticColors.dangerTint.opacity(0.14), in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous))
            }

            if content.isLowBalance {
                Label("余额已低于预警阈值（¥ \(cardFormatYuan(content.lowBalanceThresholdFen))），建议及时充值。", systemImage: "bell.badge")
                    .font(.footnote)
                    .monospacedDigit()
                    .foregroundStyle(UjsSemanticColors.warningTint)
                    .padding(UjsSpacing.md)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(UjsSemanticColors.warningTint.opacity(0.14), in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous))
            }

            if let rules = content.cardRechargeRules {
                let parts = [
                    rules.minFen.map { "最低 ¥\(cardFormatYuan($0.int64Value))" },
                    rules.maxFen.map { "最高 ¥\(cardFormatYuan($0.int64Value))" },
                    rules.wholeYuanOnly ? "仅限整元" : nil
                ].compactMap { $0 }
                if !parts.isEmpty {
                    Text("充值限额：" + parts.joined(separator: " · "))
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                }
            }

            let meta = [
                content.isFromCache ? "本机缓存" : nil,
                content.lastSyncedEpochMillis.map { "更新于 \(CardPresentation.formatTimestamp($0.int64Value))" },
                content.inlineNotice?.isEmpty == false ? content.inlineNotice : nil
            ].compactMap { $0 }.joined(separator: " · ")
            if !meta.isEmpty {
                Text(meta)
                    .font(.caption)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
            }
        }
        .padding(UjsSpacing.lg)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
    }

    private func subBalanceTile(title: String, amount: String) -> some View {
        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
            Text(title)
                .font(.caption)
                .monospacedDigit()
                .foregroundStyle(.secondary)
                .lineLimit(1)
            Text(amount)
                .font(.subheadline.weight(.semibold))
                .monospacedDigit()
                .privacySensitive()
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(UjsSpacing.md)
        .background(UjsSemanticColors.surfaceSecondary, in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous))
    }

    private var dormSummaryCard: some View {
        let elec = content.electricity
        return Button {
            onFeedback()
            model.onEvent(event: CardUiEventSelectSection(section: .electricity))
            if elec.boundDorm == nil {
                model.onEvent(event: CardUiEventOpenDormPicker.shared)
            }
        } label: {
            HStack(spacing: UjsSpacing.md) {
                Image(systemName: "bolt.fill")
                    .font(.title3)
                    .foregroundStyle(elec.isLowElectricity ? UjsSemanticColors.warningTint : Color.accentColor)
                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                    Text(elec.boundDorm?.title ?? "宿舍电费")
                        .font(.subheadline.weight(.semibold))
                        .lineLimit(1)
                    if let dorm = elec.boundDorm, !dorm.title.isEmpty {
                        if let kwh = elec.remainingKwh {
                            let daysText = elec.estimatedDaysRemaining.map { " · 预计约 \(CardPresentation.formatDays($0.doubleValue)) 天" } ?? ""
                            let warn = elec.isLowElectricity ? " · 电量偏低" : ""
                            Text("剩余 \(cardFormatKwh(kwh.doubleValue)) kWh\(daysText)\(warn)")
                                .font(.footnote)
                                .monospacedDigit()
                                .foregroundStyle(elec.isLowElectricity ? UjsSemanticColors.warningTint : .secondary)
                        } else {
                            Text(elec.isLoading ? "正在查询剩余电量…" : "点击查看电费详情")
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                        }
                    } else {
                        Text("点击绑定宿舍，查询剩余电量并开启低电量提醒")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                }
                Spacer(minLength: 0)
                Image(systemName: "chevron.forward")
                    .font(.caption)
                    .foregroundStyle(.tertiary)
            }
            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
            .padding(UjsSpacing.lg)
            .background(
                elec.isLowElectricity ? UjsSemanticColors.warningTint.opacity(0.14) : Color(.systemBackground),
                in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
            )
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private var recentBillsPreviewCard: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            HStack {
                Text("近期账单")
                    .font(.headline)
                Spacer()
                Button("查看全部") {
                    onFeedback()
                    model.onEvent(event: CardUiEventSelectSection(section: .bills))
                }
                .font(.subheadline)
                .frame(minHeight: UjsTouchTarget.minimum)
            }

            if content.bills.isEmpty {
                Text(content.billsLoading ? "正在同步账单…" : "暂无近期交易记录")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .padding(UjsSpacing.lg)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
            } else {
                VStack(spacing: 0) {
                    ForEach(Array(content.bills.prefix(5).enumerated()), id: \.offset) { idx, bill in
                        if idx > 0 { Divider().padding(.horizontal, UjsSpacing.lg) }
                        CardBillRow(bill: bill)
                    }
                }
                .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
            }
        }
    }
}
