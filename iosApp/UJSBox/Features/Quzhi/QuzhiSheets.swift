import SwiftUI
@preconcurrency import UJSBoxShared

struct QuzhiLoginSheetView: View {
    enum LoginMethod: Int, CaseIterable {
        case sms
        case password

        var title: String {
            switch self {
            case .sms: return "短信登录（推荐）"
            case .password: return "密码登录"
            }
        }
    }

    @Environment(\.dismiss) private var dismiss
    let accountState: QuzhiAccountState?
    let onRequestSmsCode: (String) -> Void
    let onLoginWithSms: (String, String) -> Void
    let onLoginWithPassword: (String, String) -> Void

    @State private var method: LoginMethod = .sms
    @State private var phone = ""
    @State private var smsCode = ""
    @State private var password = ""
    @State private var cooldownSeconds = 0

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Picker("登录方式", selection: $method) {
                        ForEach(LoginMethod.allCases, id: \.self) { option in
                            Text(option.title).tag(option)
                        }
                    }
                    .pickerStyle(.segmented)
                }

                if let accountState {
                    switch onEnum(of: accountState) {
                    case .smsCodeSent(let sent):
                        Section {
                            Label("验证码已发送至 \(sent.maskedPhone)", systemImage: "checkmark.circle.fill")
                                .foregroundStyle(UjsSemanticColors.successTint)
                                .monospacedDigit()
                        }
                    case .error(let err):
                        Section {
                            Text(domainErrorMessage(err.error))
                                .foregroundStyle(UjsSemanticColors.dangerTint)
                        }
                    default:
                        EmptyView()
                    }
                }

                Section("趣智账号") {
                    TextField("11 位绑定手机号", text: $phone)
                        .keyboardType(.phonePad)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .monospacedDigit()
                        .onChange(of: phone) { _, next in
                            let filtered = String(next.filter(\.isNumber).prefix(11))
                            if filtered != next {
                                phone = filtered
                            }
                        }

                    if method == .sms {
                        HStack(spacing: UjsSpacing.sm) {
                            TextField("6 位短信验证码", text: $smsCode)
                                .keyboardType(.numberPad)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                                .monospacedDigit()
                                .onChange(of: smsCode) { _, next in
                                    let filtered = String(next.filter(\.isNumber).prefix(6))
                                    if filtered != next {
                                        smsCode = filtered
                                    }
                                }

                            Button {
                                cooldownSeconds = 60
                                onRequestSmsCode(trimmedPhone)
                            } label: {
                                Text(cooldownSeconds > 0 ? "\(cooldownSeconds)s" : "获取验证码")
                                    .monospacedDigit()
                                    .frame(minHeight: UjsTouchTarget.minimum)
                            }
                            .buttonStyle(.bordered)
                            .buttonBorderShape(.capsule)
                            .disabled(!isPhoneValid || cooldownSeconds > 0)
                        }
                    } else {
                        SecureField("趣智密码", text: $password)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                    }
                }

                Section {
                    if method == .sms {
                        Button {
                            onLoginWithSms(trimmedPhone, smsCode.trimmingCharacters(in: .whitespacesAndNewlines))
                        } label: {
                            Text("验证码登录")
                                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                        }
                        .disabled(!isPhoneValid || smsCode.trimmingCharacters(in: .whitespacesAndNewlines).count < 4)
                    } else {
                        Button {
                            let submittedPassword = password
                            password = ""
                            onLoginWithPassword(trimmedPhone, submittedPassword)
                        } label: {
                            Text("登录趣智")
                                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                        }
                        .disabled(!isPhoneValid || password.isEmpty)
                    }
                } footer: {
                    Text("凭据仅经由系统 Keychain 加密保存在 QUZHI 命名空间，与校内认证及胖乖生活完全隔离。")
                }
            }
            .navigationTitle("登录趣智校园")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
            }
            .task(id: cooldownSeconds) {
                guard cooldownSeconds > 0 else { return }
                try? await Task.sleep(for: .seconds(1))
                if !Task.isCancelled && cooldownSeconds > 0 {
                    cooldownSeconds -= 1
                }
            }
        }
    }

    private var trimmedPhone: String {
        phone.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private var isPhoneValid: Bool {
        trimmedPhone.count == 11 && trimmedPhone.allSatisfy(\.isNumber)
    }
}

struct QuzhiStartConfirmationSheet: View {
    @Environment(\.dismiss) private var dismiss
    let device: String
    let deviceName: String
    let confirm: () -> Void
    @State private var submitted = false

    init(device: String, deviceName: String = "", confirm: @escaping () -> Void) {
        self.device = device
        self.deviceName = deviceName
        self.confirm = confirm
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: UjsSpacing.lg) {
                HStack(spacing: UjsSpacing.md) {
                    Image(systemName: "drop.fill")
                        .font(.title2)
                        .foregroundStyle(.tint)
                    VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                        Text(deviceName.isEmpty ? device : deviceName)
                            .font(.headline)
                        if !deviceName.isEmpty {
                            Text(device)
                                .font(.caption)
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                        }
                    }
                }
                Button {
                    guard !submitted else { return }
                    submitted = true
                    confirm()
                } label: {
                    Text("开启出水").frame(maxWidth: .infinity, minHeight: UjsTouchTarget.waterPrimary)
                }
                .disabled(submitted)
                .buttonStyle(.borderedProminent).buttonBorderShape(.capsule)
                Button(role: .cancel) { dismiss() } label: {
                    Text("取消").frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                }
            }
            .padding(UjsSpacing.xl)
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }
}
