import SwiftUI
@preconcurrency import UJSBoxShared

struct CardPaymentCodeSheet: View {
    let paymentCode: PaymentCodeUiState
    let onSelectMethod: (String) -> Void
    let onRefresh: () -> Void
    let onDismiss: () -> Void

    private var readyState: PaymentCodeUiStateReady? {
        if case .ready(let value) = onEnum(of: paymentCode) { return value }
        return nil
    }

    var body: some View {
        UjsDynamicCodeSheet(
            title: "校园卡付款码",
            state: mappedState,
            securityHint: "付款码仅限本人实时消费使用，不缓存、不记录日志；切到后台将立即隐藏并失效。",
            onRefresh: onRefresh,
            onDismiss: onDismiss
        ) {
            if let ready = readyState, ready.methods.count > 1 {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: UjsSpacing.sm) {
                        ForEach(ready.methods, id: \.id) { method in
                            Button {
                                onSelectMethod(method.id)
                            } label: {
                                Text(method.name)
                                    .frame(minHeight: UjsTouchTarget.minimum)
                            }
                            .buttonStyle(.bordered)
                            .tint(method.id == ready.selectedMethodId ? .accentColor : .secondary)
                            .buttonBorderShape(.capsule)
                        }
                    }
                }
            }
        }
    }

    private var mappedState: UjsDynamicCodeDisplayState {
        switch onEnum(of: paymentCode) {
        case .hidden:
            return .hidden
        case .loading:
            return .loading(message: "正在获取实时付款码…")
        case .ready(let value):
            return .ready(
                codeValue: value.codeValue,
                subtitle: value.methodName,
                remainingSeconds: Int(value.remainingSeconds),
                totalSeconds: Int(value.totalSeconds)
            )
        case .expired(let value):
            return .expired(reason: value.reason)
        case .error(let value):
            return .error(value.error)
        }
    }
}

struct CardDormPickerSheet: View {
    let picker: DormPickerUiState
    let onSelectOption: (String) -> Void
    let onPreviousLevel: () -> Void
    let onDismiss: () -> Void

    private let stepTitles = ["选择校区", "选择区域", "选择楼栋", "选择房间"]

    var body: some View {
        NavigationStack {
            Group {
                if picker.isLoading {
                    UjsLoadingSkeletonView(count: 3)
                } else if let err = picker.error {
                    UjsErrorStateView(error: err, retryLabel: picker.level > 0 ? "返回上一级" : "关闭") {
                        if picker.level > 0 { onPreviousLevel() } else { onDismiss() }
                    }
                } else if picker.options.isEmpty {
                    UjsEmptyStateView(
                        systemImage: "bolt.slash",
                        title: "暂无可选宿舍",
                        description: "当前层级未返回宿舍列表，请返回上一级重新选择。",
                        actionTitle: picker.level > 0 ? "返回上一级" : nil,
                        onAction: picker.level > 0 ? onPreviousLevel : nil
                    )
                } else {
                    List {
                        if !picker.selected.isEmpty {
                            Section {
                                Text(picker.selected.map(\.name).joined(separator: " · "))
                                    .font(.footnote)
                                    .foregroundStyle(.tint)
                            }
                        }
                        Section {
                            ForEach(picker.options, id: \.id) { option in
                                Button {
                                    onSelectOption(option.id)
                                } label: {
                                    HStack {
                                        Text(option.name)
                                            .foregroundStyle(.primary)
                                        Spacer()
                                        Image(systemName: "chevron.forward")
                                            .font(.caption)
                                            .foregroundStyle(.tertiary)
                                    }
                                    .frame(minHeight: UjsTouchTarget.minimum)
                                }
                            }
                        }
                    }
                }
            }
            .navigationTitle(stepTitles.indices.contains(Int(picker.level)) ? stepTitles[Int(picker.level)] : "选择宿舍")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                if picker.level > 0 {
                    ToolbarItem(placement: .topBarLeading) {
                        Button("上一级") { onPreviousLevel() }
                    }
                }
                ToolbarItem(placement: .cancellationAction) {
                    Button("关闭") { onDismiss() }
                }
            }
        }
    }
}

struct CardBalanceAlertSheet: View {
    @Environment(\.dismiss) private var dismiss
    @State private var enabled: Bool
    @State private var thresholdText: String
    let originalFen: Int64
    let onSave: (Bool, Int64) -> Void

    init(enabled: Bool, thresholdFen: Int64, onSave: @escaping (Bool, Int64) -> Void) {
        _enabled = State(initialValue: enabled)
        _thresholdText = State(initialValue: cardFormatYuan(thresholdFen))
        self.originalFen = thresholdFen
        self.onSave = onSave
    }

    private var parsedFen: Int64? {
        guard let value = Double(thresholdText.trimmingCharacters(in: .whitespaces)),
              value > 0, value <= 10000 else { return nil }
        return Int64((value * 100.0).rounded())
    }

    var body: some View {
        NavigationStack {
            Form {
                Toggle("开启低余额提醒", isOn: $enabled)
                TextField("提醒阈值（元）", text: $thresholdText)
                    .keyboardType(.decimalPad)
                    .disabled(!enabled)
            }
            .navigationTitle("低余额提醒")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") {
                        onSave(enabled, parsedFen ?? originalFen)
                    }
                    .disabled(enabled && parsedFen == nil)
                }
            }
        }
    }
}

struct CardElectricityAlertSheet: View {
    @Environment(\.dismiss) private var dismiss
    @State private var enabled: Bool
    @State private var thresholdText: String
    let originalKwh: Double
    let onSave: (Bool, Double) -> Void

    init(enabled: Bool, thresholdKwh: Double, onSave: @escaping (Bool, Double) -> Void) {
        _enabled = State(initialValue: enabled)
        _thresholdText = State(initialValue: cardFormatKwh(thresholdKwh))
        self.originalKwh = thresholdKwh
        self.onSave = onSave
    }

    private var parsedKwh: Double? {
        guard let value = Double(thresholdText.trimmingCharacters(in: .whitespaces)),
              value > 0, value <= 5000 else { return nil }
        return value
    }

    var body: some View {
        NavigationStack {
            Form {
                Toggle("开启低电量提醒", isOn: $enabled)
                TextField("提醒阈值（kWh）", text: $thresholdText)
                    .keyboardType(.decimalPad)
                    .disabled(!enabled)
            }
            .navigationTitle("低电量提醒")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") {
                        onSave(enabled, parsedKwh ?? originalKwh)
                    }
                    .disabled(enabled && parsedKwh == nil)
                }
            }
        }
    }
}
