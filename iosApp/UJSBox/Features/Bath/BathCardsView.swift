import SwiftUI
@preconcurrency import UJSBoxShared

struct BathLogisticsCodeCardView: View {
    let logistics: BathLogistics
    let alerts: BathAlerts
    let onLogin: () -> Void
    let onSignOut: () -> Void
    let onRefresh: () -> Void
    let onSelectProject: (String) -> Void
    let onToggleEnabled: (Bool) -> Void
    let onSetPrefix: () -> Void
    let onSaveLocalPrefix: () -> Void
    let onCopyCode: () -> Void
    let onShowFullScreenCode: () -> Void

    private var selectedProject: BathProject? {
        logistics.projects.first { $0.projectId == logistics.selectedProjectId }
    }

    private var freshCode: String? {
        guard BathPresentation.isFreshDisplayableCode(
            account: logistics.account,
            code: logistics.code,
            busy: logistics.busy
        ) else { return nil }
        return logistics.code.fullCode
    }

    private var syncedText: String? {
        BathPresentation.formatSyncedTime(logistics.code.lastSyncedEpochMillis?.int64Value)
    }

    private var isLowBalance: Bool {
        guard alerts.alertsEnabled, let bal = logistics.ledger.balanceFen?.int64Value else { return false }
        return bal <= alerts.lowBalanceThresholdFen
    }

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.md) {
            HStack(spacing: UjsSpacing.sm) {
                Image(systemName: "shower")
                    .font(.title3)
                    .foregroundStyle(.tint)
                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                    Text("洗浴使用码")
                        .font(.headline)
                    let subtitle = [
                        "趣智后勤热水（独立账号）",
                        logistics.maskedPhone,
                    ].compactMap { $0 }.joined(separator: " · ")
                    Text(subtitle)
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                }
                Spacer(minLength: UjsSpacing.xs)
                BathAccountBadgeView(status: logistics.account)
            }

            if logistics.busy {
                ProgressView()
                    .frame(maxWidth: .infinity, alignment: .leading)
            }

            if logistics.account == .signedIn, !logistics.projects.isEmpty {
                HStack {
                    Text("洗浴分区")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                    Spacer()
                    Menu {
                        ForEach(logistics.projects, id: \.projectId) { project in
                            Button {
                                if project.projectId != logistics.selectedProjectId {
                                    onSelectProject(project.projectId)
                                }
                            } label: {
                                if project.projectId == logistics.selectedProjectId {
                                    Label(project.label, systemImage: "checkmark")
                                } else {
                                    Text(project.label)
                                }
                            }
                        }
                    } label: {
                        HStack(spacing: UjsSpacing.xs) {
                            Text(selectedProject?.label ?? "选择分区")
                                .lineLimit(1)
                            Image(systemName: "chevron.up.chevron.down")
                                .font(.caption)
                        }
                        .frame(minHeight: UjsTouchTarget.minimum)
                    }
                    .disabled(logistics.busy)
                }
            }

            if isLowBalance {
                Label(
                    "\(BathPresentation.balanceSourceLabel(logistics.ledger.balanceSource))偏低（\(BathPresentation.formatYuan(logistics.ledger.balanceFen?.int64Value))），低于提醒阈值 \(BathPresentation.formatYuan(alerts.lowBalanceThresholdFen))。",
                    systemImage: "exclamationmark.triangle.fill"
                )
                .font(.footnote)
                .monospacedDigit()
                .foregroundStyle(UjsSemanticColors.warningTint)
                .padding(UjsSpacing.md)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(
                    UjsSemanticColors.surfaceSecondary,
                    in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                )
            }

            if let error = logistics.error {
                Text(domainErrorMessage(error))
                    .font(.footnote)
                    .foregroundStyle(UjsSemanticColors.dangerTint)
                    .padding(UjsSpacing.md)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(
                        UjsSemanticColors.surfaceSecondary,
                        in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                    )
            }

            switch logistics.account {
            case .signedOut:
                Text("登录趣智后勤热水账号后，可按洗浴分区查看或设置 8 位洗浴使用码，与校内账号及趣智校园完全隔离。")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                Button(action: onLogin) {
                    Text("登录趣智后勤热水")
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton(prominent: true)

            case .expired:
                Text("趣智后勤登录状态已失效，已自动清除本地可见使用码，请重新登录后获取最新使用码。")
                    .font(.footnote)
                    .foregroundStyle(UjsSemanticColors.warningTint)
                Button(action: onLogin) {
                    Text("重新登录趣智后勤")
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton(prominent: true)

            case .signedIn:
                if let code = freshCode {
                    BathActiveCodeBoxView(
                        code: code,
                        caption: selectedProject.map { "\($0.label) · 实时同步" } ?? "实时同步",
                        syncedText: syncedText,
                        onCopy: onCopyCode,
                        onFullScreen: onShowFullScreenCode
                    )
                } else {
                    BathCodeStatusNoticeView(
                        status: logistics.code.status,
                        suffix: logistics.code.suffix,
                        isFromCache: logistics.code.isFromCache,
                        syncedText: syncedText,
                        isLogistics: true
                    )
                }

                logisticsActionButtons

                if logistics.code.status == .enabled ||
                    logistics.code.status == .disabled ||
                    logistics.code.status == .needsPrefix {
                    Divider()
                    Toggle(isOn: Binding(
                        get: { logistics.code.status != .disabled },
                        set: { onToggleEnabled($0) }
                    )) {
                        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                            Text("启用该分区洗浴使用码")
                                .font(.subheadline)
                            Text(logistics.code.status == .disabled
                                ? "当前已停用，开启后方可在浴室输码用水"
                                : "关闭后该分区使用码将暂时停用")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .disabled(logistics.busy)
                }

                HStack {
                    Spacer()
                    Button("退出后勤账号", role: .destructive, action: onSignOut)
                        .font(.subheadline)
                        .frame(minHeight: UjsTouchTarget.minimum)
                        .disabled(logistics.busy)
                }
            }
        }
        .padding(UjsSpacing.lg)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
    }

    @ViewBuilder
    private var logisticsActionButtons: some View {
        switch logistics.code.status {
        case .unset:
            Button(action: onSetPrefix) {
                Text("设置 5 位前缀")
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
            }
            .ujsGlassButton(prominent: true)
            .disabled(logistics.busy)

        case .needsPrefix:
            HStack(spacing: UjsSpacing.sm) {
                if !logistics.code.isFromCache, !(logistics.code.suffix?.isEmpty ?? true) {
                    Button(action: onSaveLocalPrefix) {
                        Text("补录已有前 5 位")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .ujsGlassButton(prominent: true)
                    .disabled(logistics.busy)
                }
                Button(action: onSetPrefix) {
                    Text("重设 5 位前缀")
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                }
                .buttonStyle(.bordered)
                .buttonBorderShape(.capsule)
                .disabled(logistics.busy)
            }

        case .enabled, .disabled:
            Button(action: onSetPrefix) {
                Text("修改前 5 位")
                    .frame(minHeight: UjsTouchTarget.minimum)
            }
            .buttonStyle(.bordered)
            .buttonBorderShape(.capsule)
            .disabled(logistics.busy)

        case .cachedEnabled, .unknown, .invalid:
            Button(action: onRefresh) {
                Text("刷新核对")
                    .frame(minHeight: UjsTouchTarget.minimum)
            }
            .buttonStyle(.bordered)
            .buttonBorderShape(.capsule)
            .disabled(logistics.busy)
        }
    }
}

struct BathDryerCodeCardView: View {
    let dryer: BathDryer
    let alerts: BathAlerts
    let onOpenQuzhiWater: () -> Void
    let onRefresh: () -> Void
    let onToggleEnabled: (Bool) -> Void
    let onOpenCandidateSheet: () -> Void
    let onCopyCode: () -> Void
    let onShowFullScreenCode: () -> Void

    private var freshCode: String? {
        guard BathPresentation.isFreshDisplayableCode(
            account: dryer.account,
            code: dryer.code,
            busy: dryer.busy
        ) else { return nil }
        return dryer.code.fullCode
    }

    private var syncedText: String? {
        BathPresentation.formatSyncedTime(dryer.code.lastSyncedEpochMillis?.int64Value)
    }

    private var isLowBalance: Bool {
        guard alerts.alertsEnabled, let bal = dryer.ledger.balanceFen?.int64Value else { return false }
        return bal <= alerts.lowBalanceThresholdFen
    }

    private var hasActiveCandidate: Bool {
        !(dryer.candidate?.isEmpty ?? true) && dryer.candidateSeconds > 0
    }

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.md) {
            HStack(spacing: UjsSpacing.sm) {
                Image(systemName: "wind")
                    .font(.title3)
                    .foregroundStyle(.tint)
                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                    Text("吹风机使用码")
                        .font(.headline)
                    Text("趣智校园体系 · 与胖乖吹风机及后勤账号独立")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                Spacer(minLength: UjsSpacing.xs)
                BathAccountBadgeView(status: dryer.account)
            }

            if dryer.busy {
                ProgressView()
                    .frame(maxWidth: .infinity, alignment: .leading)
            }

            if isLowBalance {
                Label(
                    "趣智校园钱包余额偏低（\(BathPresentation.formatYuan(dryer.ledger.balanceFen?.int64Value))），低于提醒阈值 \(BathPresentation.formatYuan(alerts.lowBalanceThresholdFen))。",
                    systemImage: "exclamationmark.triangle.fill"
                )
                .font(.footnote)
                .monospacedDigit()
                .foregroundStyle(UjsSemanticColors.warningTint)
                .padding(UjsSpacing.md)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(
                    UjsSemanticColors.surfaceSecondary,
                    in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                )
            }

            if let error = dryer.error {
                Text(domainErrorMessage(error))
                    .font(.footnote)
                    .foregroundStyle(UjsSemanticColors.dangerTint)
                    .padding(UjsSpacing.md)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(
                        UjsSemanticColors.surfaceSecondary,
                        in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                    )
            }

            switch dryer.account {
            case .signedOut, .expired:
                Text(dryer.account == .expired
                    ? "趣智校园登录已失效，请前往趣智饮水重新登录后查看吹风机使用码（非胖乖账号）。"
                    : "需登录趣智校园账号（与后勤热水账号独立）。已登录趣智饮水时会自动复用同一账号，区别于胖乖吹风机。")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                Button(action: onOpenQuzhiWater) {
                    Text("前往趣智饮水登录")
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                }
                .buttonStyle(.bordered)
                .buttonBorderShape(.capsule)

            case .signedIn:
                if let code = freshCode {
                    BathActiveCodeBoxView(
                        code: code,
                        caption: "趣智校园吹风机 · 实时同步",
                        syncedText: syncedText,
                        onCopy: onCopyCode,
                        onFullScreen: onShowFullScreenCode
                    )
                } else {
                    BathCodeStatusNoticeView(
                        status: dryer.code.status,
                        suffix: dryer.code.suffix,
                        isFromCache: dryer.code.isFromCache,
                        syncedText: syncedText,
                        isLogistics: false
                    )
                }

                HStack {
                    let remainText = dryer.remainTimes.map { "今日剩余 \($0.int32Value) 次" } ?? "今日剩余 — 次"
                    Text(remainText)
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                    Spacer()
                    Button(action: onOpenCandidateSheet) {
                        Text(hasActiveCandidate ? "查看候选码 (\(dryer.candidateSeconds)s)" : "更换使用码")
                            .monospacedDigit()
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                    .ujsGlassButton(prominent: false)
                    .disabled(dryer.busy)
                }

                if let warning = dryer.resetWarning, !warning.isEmpty {
                    Text(warning)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }

                if dryer.code.status == .enabled || dryer.code.status == .disabled {
                    Divider()
                    Toggle(isOn: Binding(
                        get: { dryer.code.status == .enabled },
                        set: { onToggleEnabled($0) }
                    )) {
                        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                            Text("启用吹风机使用码")
                                .font(.subheadline)
                            Text(dryer.code.status == .disabled
                                ? "当前已停用，开启后方可在吹风机使用"
                                : "仅控制趣智校园吹风机使用码")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .disabled(dryer.busy)
                }

                if dryer.code.status == .unknown || dryer.code.status == .cachedEnabled || dryer.code.status == .invalid {
                    Button(action: onRefresh) {
                        Text("刷新吹风机状态")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                    .buttonStyle(.bordered)
                    .buttonBorderShape(.capsule)
                    .disabled(dryer.busy)
                }
            }
        }
        .padding(UjsSpacing.lg)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
    }
}

private struct BathActiveCodeBoxView: View {
    let code: String
    let caption: String
    let syncedText: String?
    let onCopy: () -> Void
    let onFullScreen: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            Text(BathPresentation.formatCodeGrouped(code))
                .font(.system(.largeTitle, design: .monospaced).bold())
                .monospacedDigit()
                .privacySensitive()
            let meta = [caption, syncedText.map { "更新于 \($0)" }].compactMap { $0 }.joined(separator: " · ")
            Text(meta)
                .font(.caption)
                .monospacedDigit()
                .foregroundStyle(.secondary)
            HStack(spacing: UjsSpacing.sm) {
                Button(action: onFullScreen) {
                    Label("亮屏放大", systemImage: "qrcode")
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton(prominent: false)
                Button(action: onCopy) {
                    Label("复制 8 位码", systemImage: "doc.on.doc")
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                }
                .buttonStyle(.bordered)
                .buttonBorderShape(.capsule)
            }
        }
        .padding(UjsSpacing.lg)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            UjsSemanticColors.surfaceSecondary,
            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
        )
    }
}

private struct BathCodeStatusNoticeView: View {
    let status: BathCodeStatus
    let suffix: String?
    let isFromCache: Bool
    let syncedText: String?
    let isLogistics: Bool

    private var message: String {
        switch status {
        case .unknown:
            "暂未获取到最新使用码，请刷新同步。"
        case .unset:
            isLogistics ? "当前洗浴分区尚未设置使用码，请先设置 5 位自定义前缀。" : "尚未生成吹风机使用码。"
        case .disabled:
            "使用码已停用，请先开启后再使用。"
        case .needsPrefix:
            if !isFromCache, let suffix, !suffix.isEmpty {
                "服务端仅返回后 3 位后缀 \(suffix)。为保障准确不捏造前 5 位，请补录你曾设置的 5 位前缀或直接重设。"
            } else {
                "缺少该分区前 5 位前缀，请联网刷新后再补录或重设。"
            }
        case .cachedEnabled:
            "离线缓存状态：上次同步时使用码已开启，但弱网下无法确认最新码值，请联网刷新后使用。"
        case .invalid:
            "使用码格式异常或回查未确认，请刷新核对。"
        case .enabled:
            "当前使用码为离线缓存或正在更新，请联网刷新核对后再使用。"
        }
    }

    var body: some View {
        let isWarning = isFromCache || status == .invalid || status == .cachedEnabled
        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
            Text(message)
                .font(.subheadline)
                .foregroundStyle(isWarning ? UjsSemanticColors.warningTint : .secondary)
            let meta = [
                isFromCache ? "离线缓存" : nil,
                syncedText.map { "上次同步 \($0)" },
            ].compactMap { $0 }.joined(separator: " · ")
            if !meta.isEmpty {
                Text(meta)
                    .font(.caption)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
            }
        }
        .padding(UjsSpacing.md)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            UjsSemanticColors.surfaceSecondary,
            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
        )
    }
}

private struct BathAccountBadgeView: View {
    let status: BathAccountStatus

    var body: some View {
        let tint: Color = switch status {
        case .signedIn: UjsSemanticColors.successTint
        case .expired: UjsSemanticColors.warningTint
        case .signedOut: .secondary
        }
        Text(BathPresentation.accountStatusLabel(status))
            .font(.caption.weight(.semibold))
            .foregroundStyle(tint)
            .padding(.horizontal, UjsSpacing.sm)
            .padding(.vertical, UjsSpacing.xs)
            .background(UjsSemanticColors.surfaceSecondary, in: Capsule())
    }
}

struct BathBalanceSummaryCardView: View {
    let logistics: BathLogistics
    let dryer: BathDryer
    let alerts: BathAlerts
    let onOpenAlertSettings: () -> Void

    private var logisticsLow: Bool {
        guard alerts.alertsEnabled, let bal = logistics.ledger.balanceFen?.int64Value else { return false }
        return bal <= alerts.lowBalanceThresholdFen
    }

    private var campusLow: Bool {
        guard alerts.alertsEnabled, let bal = dryer.ledger.balanceFen?.int64Value else { return false }
        return bal <= alerts.lowBalanceThresholdFen
    }

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.md) {
            HStack {
                Text("账户余额与提醒")
                    .font(.headline)
                Spacer()
                Button(action: onOpenAlertSettings) {
                    Label(
                        alerts.alertsEnabled ? "阈值 \(BathPresentation.formatYuan(alerts.lowBalanceThresholdFen))" : "提醒已关",
                        systemImage: "slider.horizontal.3"
                    )
                    .font(.subheadline)
                    .monospacedDigit()
                    .frame(minHeight: UjsTouchTarget.minimum)
                }
            }

            HStack(spacing: UjsSpacing.md) {
                metricBox(
                    title: "趣智后勤",
                    subtitle: BathPresentation.balanceSourceLabel(logistics.ledger.balanceSource),
                    amount: BathPresentation.formatYuan(logistics.ledger.balanceFen?.int64Value),
                    meta: [
                        logistics.ledger.isFromCache ? "缓存" : nil,
                        BathPresentation.formatSyncedTime(logistics.ledger.lastSyncedEpochMillis?.int64Value),
                    ].compactMap { $0 }.joined(separator: " · "),
                    isWarning: logisticsLow
                )
                metricBox(
                    title: "趣智校园",
                    subtitle: BathPresentation.balanceSourceLabel(dryer.ledger.balanceSource),
                    amount: BathPresentation.formatYuan(dryer.ledger.balanceFen?.int64Value),
                    meta: [
                        dryer.ledger.isFromCache ? "缓存" : nil,
                        BathPresentation.formatSyncedTime(dryer.ledger.lastSyncedEpochMillis?.int64Value),
                    ].compactMap { $0 }.joined(separator: " · "),
                    isWarning: campusLow
                )
            }

            if logisticsLow || campusLow {
                Label(
                    "检测到账户余额低于 \(BathPresentation.formatYuan(alerts.lowBalanceThresholdFen))，建议及时充值以免影响洗浴或吹风。",
                    systemImage: "exclamationmark.triangle.fill"
                )
                .font(.footnote)
                .monospacedDigit()
                .foregroundStyle(UjsSemanticColors.warningTint)
            }
        }
        .padding(UjsSpacing.lg)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
    }

    private func metricBox(
        title: String,
        subtitle: String,
        amount: String,
        meta: String,
        isWarning: Bool
    ) -> some View {
        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
            Text(title)
                .font(.caption.weight(.semibold))
                .foregroundStyle(.secondary)
            Text(amount)
                .font(.title3.bold())
                .monospacedDigit()
                .foregroundStyle(isWarning ? UjsSemanticColors.warningTint : .primary)
                .privacySensitive()
            Text(subtitle)
                .font(.caption2)
                .foregroundStyle(.secondary)
            if !meta.isEmpty {
                Text(meta)
                    .font(.caption2)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
        }
        .padding(UjsSpacing.md)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            UjsSemanticColors.surfaceSecondary,
            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
        )
    }
}

struct BathBillRowView: View {
    let bill: BathBill

    var body: some View {
        let amount = bill.amountFen?.int64Value
        let isPositive = (amount ?? 0) > 0
        HStack(alignment: .center, spacing: UjsSpacing.md) {
            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                HStack(spacing: UjsSpacing.xs) {
                    Text(BathPresentation.sourceLabel(bill.source))
                        .font(.caption2.weight(.medium))
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, UjsSpacing.sm)
                        .padding(.vertical, UjsSpacing.xs)
                        .background(
                            UjsSemanticColors.surfaceSecondary,
                            in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                        )
                    Text(BathPresentation.billKindLabel(bill.kind))
                        .font(.subheadline.weight(.medium))
                        .lineLimit(1)
                }
                if !bill.description_.isEmpty {
                    Text(bill.description_)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(2)
                }
                Text(BathPresentation.formatBillTime(bill.time))
                    .font(.caption2)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
            }
            Spacer(minLength: UjsSpacing.xs)
            VStack(alignment: .trailing, spacing: UjsSpacing.xs) {
                Text(BathPresentation.formatSignedAmount(amount))
                    .font(.headline)
                    .monospacedDigit()
                    .foregroundStyle(isPositive ? UjsSemanticColors.successTint : .primary)
                    .privacySensitive()
                if let after = bill.afterMoneyFen?.int64Value {
                    Text("余 \(BathPresentation.formatYuan(after))")
                        .font(.caption2)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                        .privacySensitive()
                }
            }
        }
        .padding(.vertical, UjsSpacing.sm)
    }
}
