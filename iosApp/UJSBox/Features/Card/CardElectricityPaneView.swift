import SwiftUI
@preconcurrency import UJSBoxShared

struct CardElectricityPaneView: View {
    let content: CardUiStateContent
    let model: CardViewModel
    let actionsDisabled: Bool
    let onOpenRecharge: (CardRechargeKind) -> Void
    let onOpenElectricityAlert: () -> Void
    let onFeedback: () -> Void
    var onLogin: (() -> Void)? = nil

    var body: some View {
        let elec = content.electricity
        VStack(alignment: .leading, spacing: UjsSpacing.md) {
            if let dorm = elec.boundDorm {
                VStack(alignment: .leading, spacing: UjsSpacing.md) {
                    HStack {
                        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                            Text("已绑定宿舍")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                            Text(dorm.title)
                                .font(.headline)
                        }
                        Spacer()
                        Button {
                            onOpenElectricityAlert()
                        } label: {
                            Image(systemName: "slider.horizontal.3")
                                .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                        }
                        .accessibilityLabel("低电量提醒设置")
                    }

                    if elec.isLoading && elec.remainingKwh == nil {
                        UjsLoadingSkeletonView(count: 1)
                    } else {
                        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                            Text(elec.remainingKwh.map { "\(cardFormatKwh($0.doubleValue)) kWh" } ?? "—")
                                .font(.largeTitle.bold())
                                .monospacedDigit()
                                .privacySensitive()

                            let meta = [
                                elec.estimatedDaysRemaining.map { "按近期速率预计可用约 \(CardPresentation.formatDays($0.doubleValue)) 天" },
                                elec.lastCheckedEpochMillis.map { "更新于 \(CardPresentation.formatTimestamp($0.int64Value))" }
                            ].compactMap { $0 }.joined(separator: " · ")
                            if !meta.isEmpty {
                                Text(meta)
                                    .font(.footnote)
                                    .monospacedDigit()
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }

                    if elec.isLowElectricity {
                        Label("当前电量已低于预警阈值（\(cardFormatKwh(elec.lowElectricityThresholdKwh)) kWh），建议尽快购电避免断电。", systemImage: "bolt.trianglebadge.exclamationmark")
                            .font(.footnote)
                            .monospacedDigit()
                            .foregroundStyle(UjsSemanticColors.warningTint)
                            .padding(UjsSpacing.md)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .background(UjsSemanticColors.warningTint.opacity(0.14), in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous))
                    }

                    if let tip = elec.tip, !tip.isEmpty {
                        Text(tip)
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }

                    HStack(spacing: UjsSpacing.md) {
                        if !elec.rechargeBlocked {
                            Button {
                                onFeedback()
                                onOpenRecharge(.electricity)
                            } label: {
                                Label("电费充值", systemImage: "bolt")
                                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                            }
                            .buttonStyle(.borderedProminent)
                            .buttonBorderShape(.capsule)
                            .disabled(actionsDisabled)
                        }
                        Button {
                            onFeedback()
                            model.onEvent(event: CardUiEventRefreshElectricity.shared)
                        } label: {
                            Text("刷新电量")
                                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                        }
                        .buttonStyle(.bordered)
                        .buttonBorderShape(.capsule)
                        .disabled(elec.isLoading)
                    }

                    HStack(spacing: UjsSpacing.lg) {
                        Button("切换宿舍") {
                            onFeedback()
                            model.onEvent(event: CardUiEventOpenDormPicker.shared)
                        }
                        .frame(minHeight: UjsTouchTarget.minimum)
                        Button("解除绑定", role: .destructive) {
                            onFeedback()
                            model.onEvent(event: CardUiEventUnbindDorm.shared)
                        }
                        .frame(minHeight: UjsTouchTarget.minimum)
                    }
                    .font(.subheadline)
                }
                .padding(UjsSpacing.lg)
                .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))

                if let error = elec.error {
                    let isAuth: Bool = {
                        if case .authExpired = onEnum(of: error) { return onLogin != nil }
                        return false
                    }()
                    UjsErrorStateView(error: error, retryLabel: isAuth ? "重新登录" : "重试") {
                        if isAuth {
                            onLogin?()
                        } else {
                            model.onEvent(event: CardUiEventRefreshElectricity.shared)
                        }
                    }
                }

                if !elec.showDetails.isEmpty {
                    VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                        Text("学校电表信息")
                            .font(.headline)
                        ForEach(Array(elec.showDetails.enumerated()), id: \.offset) { _, detail in
                            HStack {
                                Text(detail.label)
                                    .font(.subheadline)
                                    .foregroundStyle(.secondary)
                                Spacer()
                                Text(detail.value)
                                    .font(.subheadline)
                                    .monospacedDigit()
                            }
                        }
                    }
                    .padding(UjsSpacing.lg)
                    .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
                }

                if let rules = elec.rules {
                    VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                        Text("购电说明")
                            .font(.headline)
                        let price = (elec.customPrice?.isEmpty == false ? elec.customPrice : nil) ?? rules.price
                        if !price.isEmpty {
                            Text("电价参考：¥\(price) / kWh")
                                .font(.footnote)
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                        }
                        if !rules.remark.isEmpty {
                            Text(rules.remark)
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .padding(UjsSpacing.lg)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
                }
            } else {
                UjsEmptyStateView(
                    systemImage: "bolt.slash",
                    title: "尚未绑定宿舍",
                    description: "选择校区、区域、楼栋与房间后即可实时查询剩余电量、估算可用天数并开启低电量提醒。",
                    actionTitle: "选择并绑定宿舍"
                ) {
                    onFeedback()
                    model.onEvent(event: CardUiEventOpenDormPicker.shared)
                }
            }
        }
    }
}
