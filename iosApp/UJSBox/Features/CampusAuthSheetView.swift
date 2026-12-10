import SwiftUI
import UIKit
@preconcurrency import UJSBoxShared

struct CampusAuthSheetView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(UjsSession.self) private var session

    @State private var uiState: CampusAuthUiState?
    @State private var studentId = ""
    @State private var password = ""
    @State private var rememberAccount = true
    @State private var captchaCode = ""
    @State private var showCaptchaPasswordField = false
    @State private var captchaReloadNonce = 0
    @State private var captchaImage: UIImage?
    @State private var feedbackTrigger = 0

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: UjsSpacing.lg) {
                    networkModePicker

                    if let current = uiState {
                        switch onEnum(of: current) {
                        case .signedOut(let signedOut):
                            signedOutSection(signedOut)
                        case .signingIn(let signingIn):
                            signingInSection(signingIn)
                        case .captchaRequired(let challenge):
                            captchaSection(challenge)
                        case .authenticated(let auth):
                            authenticatedSection(auth)
                        case .vpnConflict(let conflict):
                            UjsVpnConflictStateView(
                                error: conflict.error,
                                onRetry: {
                                    feedbackTrigger += 1
                                    session.campusAuthViewModel.onEvent(event: CampusAuthUiEventRetryAfterVpnConflict.shared)
                                },
                                onIgnoreAndContinue: {
                                    feedbackTrigger += 1
                                    session.campusAuthViewModel.onEvent(event: CampusAuthUiEventIgnoreVpnConflictAndRetry.shared)
                                }
                            )
                        case .error(let err):
                            UjsErrorStateView(error: err.error) {
                                feedbackTrigger += 1
                                session.campusAuthViewModel.onEvent(event: CampusAuthUiEventRefreshSession.shared)
                            }
                        }
                    } else {
                        UjsLoadingSkeletonView(count: 2)
                    }
                }
                .padding(UjsSpacing.lg)
            }
            .navigationTitle("江苏大学统一身份认证")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
        .task {
            for await next in session.campusAuthViewModel.state {
                uiState = next
                syncFormFields(for: next)
            }
        }
        .task(id: captchaLoadKey) {
            guard let current = uiState,
                  case .captchaRequired = onEnum(of: current) else {
                captchaImage = nil
                return
            }
            if let raw = try? await session.campusAuthViewModel.loadCaptchaImage() {
                captchaImage = UIImage(data: dataFromKotlinByteArray(raw))
            } else {
                captchaImage = nil
            }
        }
        .sensoryFeedback(.impact(weight: .light), trigger: feedbackTrigger)
    }

    private var networkModePicker: some View {
        let currentMode = activeMode(from: uiState)
        return Picker(
            "网络通道",
            selection: Binding(
                get: { currentMode },
                set: { newMode in
                    guard newMode != currentMode else { return }
                    feedbackTrigger += 1
                    session.campusAuthViewModel.onEvent(event: CampusAuthUiEventSelectNetworkMode(mode: newMode))
                }
            )
        ) {
            Text("自动切换").tag(CampusNetworkMode.auto)
            Text("校内直连").tag(CampusNetworkMode.campusDirect)
            Text("WebVPN").tag(CampusNetworkMode.webvpn)
        }
        .pickerStyle(.segmented)
    }

    @ViewBuilder
    private func signedOutSection(_ signedOut: CampusAuthUiStateSignedOut) -> some View {
        VStack(alignment: .leading, spacing: UjsSpacing.md) {
            if let notice = signedOut.noticeMessage, !notice.isEmpty {
                Text(notice)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(UjsSpacing.md)
                    .background(
                        UjsSemanticColors.surfaceSecondary,
                        in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                    )
            }

            VStack(spacing: UjsSpacing.md) {
                TextField("学号", text: $studentId)
                    .keyboardType(.asciiCapableNumberPad)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .monospacedDigit()
                    .padding(UjsSpacing.md)
                    .frame(minHeight: UjsTouchTarget.minimum)
                    .background(
                        UjsSemanticColors.surfaceSecondary,
                        in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                    )

                SecureField("统一身份认证密码", text: $password)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .padding(UjsSpacing.md)
                    .frame(minHeight: UjsTouchTarget.minimum)
                    .background(
                        UjsSemanticColors.surfaceSecondary,
                        in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                    )

                Toggle("记住学号（下次自动填充）", isOn: $rememberAccount)
                    .frame(minHeight: UjsTouchTarget.minimum)
            }

            Button {
                feedbackTrigger += 1
                session.campusAuthViewModel.onEvent(
                    event: CampusAuthUiEventSubmitLogin(
                        studentId: studentId,
                        password: password,
                        rememberAccount: rememberAccount,
                        captchaCode: nil
                    )
                )
            } label: {
                Text("登录统一身份认证")
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
            }
            .buttonStyle(.borderedProminent)
            .buttonBorderShape(.capsule)
            .disabled(studentId.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || password.isEmpty)

            Label("凭据仅通过系统 Keychain 加密存于本机，直连学校 CAS/WebVPN，零第三方上传。", systemImage: "lock")
                .font(.footnote)
                .foregroundStyle(.secondary)
                .padding(UjsSpacing.md)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(
                    UjsSemanticColors.surfaceSecondary,
                    in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                )
        }
    }

    private func signingInSection(_ signingIn: CampusAuthUiStateSigningIn) -> some View {
        VStack(alignment: .leading, spacing: UjsSpacing.md) {
            HStack(spacing: UjsSpacing.md) {
                ProgressView()
                Text("正在连接 \(modeLabel(signingIn.networkMode))...")
                    .font(.headline)
            }
            Text("学号：\(signingIn.studentId)")
                .font(.subheadline)
                .monospacedDigit()
                .foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(UjsSpacing.lg)
        .background(
            UjsSemanticColors.surfaceSecondary,
            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
        )
    }

    private func captchaSection(_ challenge: CampusAuthUiStateCaptchaRequired) -> some View {
        VStack(alignment: .leading, spacing: UjsSpacing.md) {
            Text(challenge.message.isEmpty ? "请输入学校统一认证页面中的图形验证码" : challenge.message)
                .font(.body)

            HStack(spacing: UjsSpacing.md) {
                Group {
                    if let captchaImage {
                        Image(uiImage: captchaImage)
                            .resizable()
                            .scaledToFit()
                    } else {
                        Text("验证码预览不可用")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
                .frame(maxWidth: .infinity, minHeight: UjsSpacing.xxxl * 2, maxHeight: UjsSpacing.xxxl * 2)
                .background(
                    UjsSemanticColors.surfaceSecondary,
                    in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                )

                Button {
                    captchaReloadNonce += 1
                } label: {
                    Label("换一张", systemImage: "arrow.clockwise")
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
                .buttonStyle(.bordered)
                .buttonBorderShape(.capsule)
            }

            if showCaptchaPasswordField {
                SecureField("统一身份认证密码", text: $password)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .padding(UjsSpacing.md)
                    .frame(minHeight: UjsTouchTarget.minimum)
                    .background(
                        UjsSemanticColors.surfaceSecondary,
                        in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                    )
            }

            TextField("图形验证码", text: $captchaCode)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .padding(UjsSpacing.md)
                .frame(minHeight: UjsTouchTarget.minimum)
                .background(
                    UjsSemanticColors.surfaceSecondary,
                    in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                )

            Button {
                feedbackTrigger += 1
                let activeId = challenge.studentId.isEmpty ? studentId : challenge.studentId
                session.campusAuthViewModel.onEvent(
                    event: CampusAuthUiEventSubmitLogin(
                        studentId: activeId,
                        password: password,
                        rememberAccount: rememberAccount,
                        captchaCode: captchaCode
                    )
                )
            } label: {
                Text("提交验证码")
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
            }
            .buttonStyle(.borderedProminent)
            .buttonBorderShape(.capsule)
            .disabled(captchaCode.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || password.isEmpty)
        }
        .padding(UjsSpacing.lg)
        .background(
            UjsSemanticColors.surfaceSecondary,
            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
        )
    }

    private func authenticatedSection(_ auth: CampusAuthUiStateAuthenticated) -> some View {
        VStack(alignment: .leading, spacing: UjsSpacing.md) {
            VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                Label("已连接江苏大学统一身份认证", systemImage: "checkmark.seal.fill")
                    .font(.headline)
                    .foregroundStyle(UjsSemanticColors.successTint)

                Text("学号：\(auth.studentId)")
                    .font(.body)
                    .monospacedDigit()

                Text("当前网络通道：\(modeLabel(auth.networkMode))")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(UjsSpacing.lg)
            .background(
                UjsSemanticColors.successTint.opacity(0.14),
                in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
            )

            Button {
                feedbackTrigger += 1
                session.campusAuthViewModel.onEvent(event: CampusAuthUiEventRefreshSession.shared)
            } label: {
                Text("刷新会话状态")
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
            }
            .buttonStyle(.bordered)
            .buttonBorderShape(.capsule)

            Button(role: .destructive) {
                feedbackTrigger += 1
                session.campusAuthViewModel.onEvent(event: CampusAuthUiEventSignOut.shared)
            } label: {
                Text("退出校内登录")
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
            }
            .buttonStyle(.borderedProminent)
            .tint(UjsSemanticColors.dangerTint)
            .buttonBorderShape(.capsule)

            Text("仅清除校内鉴权域凭据与 Cookie，不影响第三方生活服务。")
                .font(.footnote)
                .foregroundStyle(.secondary)
        }
    }

    private var captchaLoadKey: String {
        guard let current = uiState,
              case .captchaRequired(let challenge) = onEnum(of: current) else {
            return "none"
        }
        return "\(challenge.captchaImageUrl ?? "preset")-\(captchaReloadNonce)"
    }

    private func syncFormFields(for state: CampusAuthUiState) {
        switch onEnum(of: state) {
        case .signedOut(let signedOut):
            if studentId.isEmpty && !signedOut.savedStudentId.isEmpty {
                studentId = signedOut.savedStudentId
            }
            password = ""
            showCaptchaPasswordField = false
            captchaCode = ""
        case .authenticated:
            password = ""
            showCaptchaPasswordField = false
            captchaCode = ""
        case .captchaRequired(let challenge):
            if studentId.isEmpty && !challenge.studentId.isEmpty {
                studentId = challenge.studentId
            }
            showCaptchaPasswordField = password.isEmpty
            captchaCode = ""
        default:
            break
        }
    }

    private func activeMode(from state: CampusAuthUiState?) -> CampusNetworkMode {
        guard let state else { return .auto }
        switch onEnum(of: state) {
        case .signedOut(let v): return v.networkMode
        case .signingIn(let v): return v.networkMode
        case .captchaRequired(let v): return v.networkMode
        case .authenticated(let v): return v.networkMode
        case .vpnConflict(let v): return v.networkMode
        case .error(let v): return v.networkMode
        }
    }

    private func modeLabel(_ mode: CampusNetworkMode) -> String {
        switch mode {
        case .auto: return "自动切换"
        case .campusDirect: return "校内直连"
        case .webvpn: return "WebVPN"
        }
    }

    private func dataFromKotlinByteArray(_ array: KotlinByteArray) -> Data {
        let size = Int(array.size)
        guard size > 0 else { return Data() }
        var bytes = [UInt8](repeating: 0, count: size)
        for idx in 0..<size {
            bytes[idx] = UInt8(bitPattern: array.get(index: Int32(idx)))
        }
        return Data(bytes)
    }
}
