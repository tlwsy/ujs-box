import SwiftUI
@preconcurrency import UJSBoxShared

struct PangguaiSmsLoginSheetView: View {
    @Environment(\.dismiss) private var dismiss
    let authState: PangguaiAuthState?
    let onSendCode: (String) -> Void
    let onVerifyLogin: (String, String) -> Void

    @State private var phone = ""
    @State private var smsCode = ""

    var body: some View {
        NavigationStack {
            Form {
                if let authState {
                    switch onEnum(of: authState) {
                    case .codeSent:
                        Section {
                            Text("短信验证码已发送，请查收并输入。")
                                .foregroundStyle(.tint)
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

                Section("胖乖账号") {
                    HStack {
                        TextField("手机号", text: $phone)
                            .keyboardType(.phonePad)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .monospacedDigit()

                        Button {
                            onSendCode(phone.trimmingCharacters(in: .whitespacesAndNewlines))
                        } label: {
                            Text("发验证码")
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .buttonStyle(.bordered)
                        .buttonBorderShape(.capsule)
                        .disabled(phone.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    }

                    TextField("短信验证码", text: $smsCode)
                        .keyboardType(.numberPad)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .monospacedDigit()
                }

                Section {
                    Button {
                        let cleanPhone = phone.trimmingCharacters(in: .whitespacesAndNewlines)
                        let cleanCode = smsCode.trimmingCharacters(in: .whitespacesAndNewlines)
                        smsCode = ""
                        onVerifyLogin(cleanPhone, cleanCode)
                    } label: {
                        Text("确认登录胖乖")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .disabled(
                        phone.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ||
                        smsCode.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                    )
                } footer: {
                    Text("验证码仅用于登录胖乖生活，不会保存。登录凭证加密保存在本机。")
                }
            }
            .navigationTitle("胖乖生活短信登录")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
            }
        }
    }
}
