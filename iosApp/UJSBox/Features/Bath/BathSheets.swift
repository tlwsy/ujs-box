import CoreImage
import CoreImage.CIFilterBuiltins
import SwiftUI
import UIKit
@preconcurrency import UJSBoxShared

struct BathLogisticsLoginSheet: View {
    let logistics: BathLogistics
    let onRequestSmsCode: (String) -> Void
    let onLoginWithSms: (String, String) -> Void
    let onLoginWithPassword: (String, String) -> Void
    let onDismiss: () -> Void

    @State private var loginTab = 0
    @State private var phone = ""
    @State private var smsCode = ""
    @State private var password = ""
    @State private var cooldown = 0

    private var normalizedPhone: String {
        phone.filter { $0 >= "0" && $0 <= "9" }
    }

    private var phoneValid: Bool {
        normalizedPhone.count == 11
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Picker("登录方式", selection: $loginTab) {
                        Text("短信登录").tag(0)
                        Text("密码登录").tag(1)
                    }
                    .pickerStyle(.segmented)
                    .onChange(of: loginTab) { _, _ in
                        clearSecrets()
                    }
                }

                if logistics.smsSent {
                    Section {
                        Label("短信验证码已发送，请输入 6 位验证码登录。", systemImage: "checkmark.circle.fill")
                            .font(.footnote)
                            .foregroundStyle(UjsSemanticColors.successTint)
                    }
                }

                if let error = logistics.error {
                    Section {
                        Text(domainErrorMessage(error))
                            .font(.footnote)
                            .foregroundStyle(UjsSemanticColors.dangerTint)
                    }
                }

                Section("趣智后勤账号") {
                    TextField("11 位绑定手机号", text: $phone)
                        .keyboardType(.numberPad)
                        .textContentType(.telephoneNumber)
                        .disabled(logistics.busy)
                        .onChange(of: phone) { _, next in
                            let filtered = String(next.filter { $0 >= "0" && $0 <= "9" }.prefix(11))
                            if filtered != next { phone = filtered }
                        }

                    if loginTab == 0 {
                        HStack {
                            TextField("6 位短信验证码", text: $smsCode)
                                .keyboardType(.numberPad)
                                .textContentType(.oneTimeCode)
                                .disabled(logistics.busy)
                                .onChange(of: smsCode) { _, next in
                                    let filtered = String(next.filter { $0 >= "0" && $0 <= "9" }.prefix(6))
                                    if filtered != next { smsCode = filtered }
                                }
                            Button {
                                cooldown = 60
                                onRequestSmsCode(normalizedPhone)
                            } label: {
                                Text(cooldown > 0 ? "\(cooldown)s" : "获取验证码")
                                    .monospacedDigit()
                            }
                            .disabled(logistics.busy || !phoneValid || cooldown > 0)
                        }
                    } else {
                        SecureField("后勤账号密码", text: $password)
                            .textContentType(.password)
                            .disabled(logistics.busy)
                    }
                }

                Section {
                    Button {
                        if loginTab == 0 {
                            let code = smsCode
                            clearSecrets()
                            onLoginWithSms(normalizedPhone, code)
                        } else {
                            let pwd = password
                            clearSecrets()
                            onLoginWithPassword(normalizedPhone, pwd)
                        }
                    } label: {
                        Text(logistics.busy ? "正在登录…" : "登录趣智后勤")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .disabled(logistics.busy || !phoneValid || (loginTab == 0 ? smsCode.count != 6 : password.isEmpty))
                } footer: {
                    Text("凭据仅经由系统 Keychain 加密保存在独立的 QUZHI_LOGISTICS 命名空间，不与校内账号、趣智校园或胖乖互通。")
                }
            }
            .navigationTitle("登录趣智后勤热水")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") {
                        clearSecrets()
                        onDismiss()
                    }
                }
            }
        }
        .task(id: cooldown) {
            guard cooldown > 0 else { return }
            try? await Task.sleep(for: .seconds(1))
            if !Task.isCancelled && cooldown > 0 {
                cooldown -= 1
            }
        }
        .onDisappear {
            clearSecrets()
        }
    }

    private func clearSecrets() {
        smsCode = ""
        password = ""
    }
}

struct BathPrefixEditorSheet: View {
    let localOnly: Bool
    let projectLabel: String
    let suffix: String?
    let busy: Bool
    let onSubmit: (String) -> Void
    let onDismiss: () -> Void

    @State private var prefix = ""
    @State private var confirmPrefix = ""
    @State private var errorMsg: String?

    var body: some View {
        NavigationStack {
            Form {
                if !projectLabel.isEmpty {
                    Section {
                        LabeledContent("洗浴分区", value: projectLabel)
                    }
                }

                Section {
                    TextField("5 位数字前缀", text: $prefix)
                        .keyboardType(.numberPad)
                        .disabled(busy)
                        .onChange(of: prefix) { _, next in
                            let filtered = String(next.filter { $0 >= "0" && $0 <= "9" }.prefix(5))
                            if filtered != next { prefix = filtered }
                            errorMsg = nil
                        }
                    if !localOnly {
                        TextField("再次输入确认", text: $confirmPrefix)
                            .keyboardType(.numberPad)
                            .disabled(busy)
                            .onChange(of: confirmPrefix) { _, next in
                                let filtered = String(next.filter { $0 >= "0" && $0 <= "9" }.prefix(5))
                                if filtered != next { confirmPrefix = filtered }
                                errorMsg = nil
                            }
                    }
                } footer: {
                    if localOnly {
                        let suffixText = suffix.map { "当前后缀为 \($0)。" } ?? ""
                        Text("\(suffixText)仅将你之前设置过的前 5 位加密保存到本机，不修改服务端配置。")
                    } else {
                        Text("需为 5 位半角数字，且不能包含 3 位连续相同、递增或递减数字（如 111、123、321）。")
                    }
                }

                if let errorMsg {
                    Section {
                        Text(errorMsg)
                            .font(.footnote)
                            .foregroundStyle(UjsSemanticColors.dangerTint)
                    }
                }

                Section {
                    Button {
                        let validation: String? = if localOnly {
                            prefix.count == 5 ? nil : "请输入 5 位数字"
                        } else {
                            BathPresentation.validatePrefix(prefix, confirm: confirmPrefix)
                        }
                        if let validation {
                            errorMsg = validation
                        } else {
                            let value = prefix
                            prefix = ""
                            confirmPrefix = ""
                            onSubmit(value)
                        }
                    } label: {
                        Text(busy ? "正在提交…" : (localOnly ? "保存到本机" : "提交保存"))
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .disabled(busy)
                }
            }
            .navigationTitle(localOnly ? "补录已有前 5 位" : "设置洗浴使用码")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") {
                        prefix = ""
                        confirmPrefix = ""
                        onDismiss()
                    }
                    .disabled(busy)
                }
            }
        }
        .onDisappear {
            prefix = ""
            confirmPrefix = ""
        }
    }
}

struct BathDryerCandidateSheet: View {
    let dryer: BathDryer
    let onGenerate: () -> Void
    let onConfirm: () -> Void
    let onDismiss: () -> Void

    private var hasCandidate: Bool {
        !(dryer.candidate?.isEmpty ?? true) && dryer.candidateSeconds > 0
    }

    private var blockedReason: String? {
        if dryer.resetAllowed?.boolValue == false {
            if let warning = dryer.resetWarning, !warning.isEmpty { return warning }
            return "今日暂不可更换吹风机使用码"
        }
        if dryer.remainTimes?.int32Value == 0 {
            return "今日换码次数已用完，请明天再试"
        }
        return nil
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: UjsSpacing.lg) {
                    HStack {
                        Text("今日剩余次数")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                        Spacer()
                        Text(dryer.remainTimes.map { "\($0.int32Value) 次" } ?? "—")
                            .font(.subheadline.weight(.semibold))
                            .monospacedDigit()
                    }

                    Text("仅预览候选码不会影响当前生效使用码；点击「确认替换」后才会在趣智校园服务端生效（候选码不支持直接复制）。")
                        .font(.footnote)
                        .foregroundStyle(.secondary)

                    if let error = dryer.error {
                        Text(domainErrorMessage(error))
                            .font(.footnote)
                            .foregroundStyle(UjsSemanticColors.dangerTint)
                    }

                    if hasCandidate, let candidate = dryer.candidate {
                        VStack(spacing: UjsSpacing.sm) {
                            Text("候选使用码（未生效）")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                            Text(BathPresentation.formatCodeGrouped(candidate))
                                .font(.system(.largeTitle, design: .monospaced).bold())
                                .monospacedDigit()
                                .privacySensitive()
                            HStack {
                                Text("预览有效期")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                Spacer()
                                Text("\(dryer.candidateSeconds) 秒")
                                    .font(.caption.weight(.semibold))
                                    .monospacedDigit()
                                    .foregroundStyle(.tint)
                            }
                            ProgressView(value: min(max(Double(dryer.candidateSeconds) / 60.0, 0), 1))
                        }
                        .padding(UjsSpacing.lg)
                        .frame(maxWidth: .infinity)
                        .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
                    } else {
                        Text(blockedReason ?? "点击下方「生成候选码」预览新使用码。")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .padding(UjsSpacing.lg)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
                    }

                    if let blockedReason, hasCandidate {
                        Text("\(blockedReason)；当前候选码仍在有效期内，可继续点击「确认替换」。")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }

                    HStack(spacing: UjsSpacing.sm) {
                        Button(action: onGenerate) {
                            Text(hasCandidate ? "换一个" : "生成候选码")
                                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                        }
                        .buttonStyle(.bordered)
                        .buttonBorderShape(.capsule)
                        .disabled(dryer.busy || blockedReason != nil)

                        Button(action: onConfirm) {
                            Text(dryer.busy ? "提交中…" : "确认替换")
                                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                        }
                        .ujsGlassButton(prominent: true)
                        .disabled(dryer.busy || !hasCandidate)
                    }
                }
                .padding(UjsSpacing.lg)
            }
            .background(UjsSemanticColors.surfaceGrouped)
            .navigationTitle("更换吹风机使用码")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("关闭", action: onDismiss)
                }
            }
        }
    }
}

struct BathAlertSettingsSheet: View {
    let alerts: BathAlerts
    let onSave: (Bool, Int64) -> Void
    let onDismiss: () -> Void

    @State private var enabled: Bool
    @State private var yuanText: String
    @State private var errorMsg: String?

    private let presets: [Int64] = [500, 1000, 2000, 3000]

    init(alerts: BathAlerts, onSave: @escaping (Bool, Int64) -> Void, onDismiss: @escaping () -> Void) {
        self.alerts = alerts
        self.onSave = onSave
        self.onDismiss = onDismiss
        _enabled = State(initialValue: alerts.alertsEnabled)
        let fen = alerts.lowBalanceThresholdFen
        let initial = fen % 100 == 0 ? "\(fen / 100)" : String(format: "%.2f", Double(fen) / 100.0)
        _yuanText = State(initialValue: initial)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Toggle("开启低余额提醒", isOn: $enabled)
                } footer: {
                    Text("趣智后勤或趣智校园任一已知余额低于阈值时，在首页卡片与本页高亮提醒。")
                }

                Section("快捷阈值") {
                    HStack(spacing: UjsSpacing.sm) {
                        ForEach(presets, id: \.self) { fen in
                            let label = BathPresentation.formatYuan(fen)
                            Button(label) {
                                yuanText = "\(fen / 100)"
                                errorMsg = nil
                            }
                            .buttonStyle(.bordered)
                            .buttonBorderShape(.capsule)
                            .disabled(!enabled)
                        }
                    }
                    TextField("自定义金额（元）", text: $yuanText)
                        .keyboardType(.decimalPad)
                        .disabled(!enabled)
                }

                if let errorMsg {
                    Section {
                        Text(errorMsg)
                            .font(.footnote)
                            .foregroundStyle(UjsSemanticColors.dangerTint)
                    }
                }
            }
            .navigationTitle("余额不足提醒")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消", action: onDismiss)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") {
                        if !enabled {
                            onSave(false, alerts.lowBalanceThresholdFen)
                            onDismiss()
                            return
                        }
                        let trimmed = yuanText.trimmingCharacters(in: .whitespaces)
                        guard let parsed = Double(trimmed), parsed.isFinite, parsed >= 0, parsed <= 10_000 else {
                            errorMsg = "请输入 0 到 10000 之间的有效金额"
                            return
                        }
                        let fen = Int64((parsed * 100.0).rounded())
                        onSave(true, fen)
                        onDismiss()
                    }
                }
            }
        }
    }
}

struct BathFullScreenCodeSheet: View {
    @Environment(\.scenePhase) private var scenePhase

    let title: String
    let subtitle: String
    let codeValue: String
    let onCopy: () -> Void
    let onDismiss: () -> Void

    @State private var renderGeneration: UInt64 = 0
    @State private var qrImage: UIImage?
    @State private var savedBrightness: CGFloat?

    private var isForeground: Bool { scenePhase == .active }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: UjsSpacing.lg) {
                    if !isForeground {
                        VStack(spacing: UjsSpacing.md) {
                            Image(systemName: "lock.fill")
                                .font(.largeTitle)
                                .foregroundStyle(.tint)
                            Text("已隐藏使用码")
                                .font(.headline)
                            Text("返回前台后继续展示当前有效使用码。")
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                        }
                        .frame(maxWidth: .infinity)
                        .padding(UjsSpacing.xxxl)
                        .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
                    } else {
                        VStack(spacing: UjsSpacing.lg) {
                            Text(subtitle)
                                .font(.headline)

                            VStack(spacing: UjsSpacing.lg) {
                                Text(BathPresentation.formatCodeGrouped(codeValue))
                                    .font(.system(.largeTitle, design: .monospaced).bold())
                                    .monospacedDigit()
                                    .foregroundStyle(UjsSemanticColors.scanCodeForeground)

                                Group {
                                    if let qrImage {
                                        Image(uiImage: qrImage)
                                            .interpolation(.none)
                                            .resizable()
                                            .scaledToFit()
                                    } else {
                                        ProgressView()
                                    }
                                }
                                .frame(width: UjsSpacing.xxxl * 7, height: UjsSpacing.xxxl * 7)
                            }
                            .padding(UjsSpacing.xl)
                            .frame(maxWidth: .infinity)
                            .background(
                                UjsSemanticColors.scanCodeBackground,
                                in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                            )
                            .privacySensitive()

                            Button(action: onCopy) {
                                Label("复制 8 位使用码", systemImage: "doc.on.doc")
                                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                            }
                            .buttonStyle(.bordered)
                            .buttonBorderShape(.capsule)
                        }
                        .padding(UjsSpacing.lg)
                        .background(.background, in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
                    }

                    Label("已开启隐私遮挡与自动提亮，切到后台或关闭后将立即隐藏使用码并恢复原亮度。", systemImage: "lock")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(UjsSpacing.md)
                        .background(
                            UjsSemanticColors.surfaceSecondary,
                            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                        )
                }
                .padding(UjsSpacing.lg)
            }
            .background(UjsSemanticColors.surfaceGrouped)
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("关闭", action: onDismiss)
                }
            }
        }
        .onAppear {
            if isForeground { boostBrightness() }
        }
        .onDisappear {
            renderGeneration &+= 1
            qrImage = nil
            restoreBrightness()
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active {
                boostBrightness()
            } else {
                renderGeneration &+= 1
                qrImage = nil
                restoreBrightness()
            }
        }
        .task(id: isForeground ? codeValue : "") {
            renderGeneration &+= 1
            let target = renderGeneration
            qrImage = nil
            guard isForeground, !codeValue.isEmpty else { return }
            let payload = codeValue
            let rendered = await Task.detached(priority: .userInitiated) {
                BathQrRenderer.render(payload)
            }.value
            guard !Task.isCancelled, isForeground, renderGeneration == target else { return }
            qrImage = rendered
        }
    }

    private func boostBrightness() {
        guard let screen = currentScreen() else { return }
        if savedBrightness == nil { savedBrightness = screen.brightness }
        if screen.brightness < 0.92 { screen.brightness = 0.92 }
    }

    private func restoreBrightness() {
        guard let previous = savedBrightness, let screen = currentScreen() else { return }
        screen.brightness = previous
        savedBrightness = nil
    }

    private func currentScreen() -> UIScreen? {
        UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .first { $0.activationState == .foregroundActive }?.screen
            ?? UIApplication.shared.connectedScenes
                .compactMap { $0 as? UIWindowScene }
                .first?.screen
    }
}

private enum BathQrRenderer {
    static func render(_ payload: String) -> UIImage? {
        guard let data = payload.data(using: .utf8) else { return nil }
        let filter = CIFilter.qrCodeGenerator()
        filter.message = data
        filter.correctionLevel = "M"
        guard let output = filter.outputImage else { return nil }
        let scaled = output.transformed(by: CGAffineTransform(scaleX: 10, y: 10))
        let context = CIContext()
        guard let cgImage = context.createCGImage(scaled, from: scaled.extent) else { return nil }
        return UIImage(cgImage: cgImage)
    }
}
