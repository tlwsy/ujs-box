import SwiftUI
import UIKit
@preconcurrency import UJSBoxShared

private struct WebLoginPresentation: Identifiable {
    let id: String
    let challenge: CampusAuthUiStateWebLoginRequired

    init(challenge: CampusAuthUiStateWebLoginRequired) {
        self.id = "\(challenge.loginUrl)-\(challenge.viaWebVpn)"
        self.challenge = challenge
    }
}

struct CampusAuthSheetView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(UjsSession.self) private var session

    @Binding var promptDismissedForSession: Bool

    @State private var uiState: CampusAuthUiState?
    @State private var autoLogin: CampusAutoLoginStatus = CampusAutoLoginPresentation.emptyStatus()
    @State private var activeWebLogin: WebLoginPresentation?
    @State private var showCredentialEditor = false
    @State private var feedbackTrigger = 0

    init(promptDismissedForSession: Binding<Bool> = .constant(false)) {
        _promptDismissedForSession = promptDismissedForSession
    }

    private var isAuthenticated: Bool {
        guard let uiState else { return false }
        if case .authenticated = onEnum(of: uiState) { return true }
        return false
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: UjsSpacing.lg) {
                    networkModePicker

                    if autoLogin.isAutoLoggingIn {
                        autoLoggingInSection
                    } else if let current = uiState {
                        switch onEnum(of: current) {
                        case .signedOut(let signedOut):
                            signedOutSection(signedOut)
                        case .signingIn(let signingIn):
                            signingInSection(signingIn)
                        case .captchaRequired(let challenge):
                            CampusCaptchaRequiredSection(
                                challenge: challenge,
                                onOpenWebLogin: {
                                    feedbackTrigger += 1
                                    session.campusAuthViewModel.onEvent(
                                        event: CampusAuthUiEventOpenWebLogin(
                                            studentId: challenge.studentId,
                                            rememberAccount: true
                                        )
                                    )
                                }
                            )
                        case .webLoginRequired(let page):
                            webLoginSection(page)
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
                            VStack(spacing: UjsSpacing.md) {
                                UjsErrorStateView(
                                    error: err.error,
                                    retryLabel: autoLogin.hasSavedCredentials ? "一键自动登录" : "重新打开网页认证登录"
                                ) {
                                    feedbackTrigger += 1
                                    if autoLogin.hasSavedCredentials {
                                        session.campusAuthViewModel.onEvent(event: CampusAuthUiEventTriggerAutoLogin.shared)
                                    } else {
                                        session.campusAuthViewModel.onEvent(
                                            event: CampusAuthUiEventOpenWebLogin(
                                                studentId: "",
                                                rememberAccount: true
                                            )
                                        )
                                    }
                                }
                                if autoLogin.hasSavedCredentials {
                                    Button {
                                        feedbackTrigger += 1
                                        session.campusAuthViewModel.onEvent(
                                            event: CampusAuthUiEventOpenWebLogin(
                                                studentId: "",
                                                rememberAccount: true
                                            )
                                        )
                                    } label: {
                                        Text("打开统一身份认证网页登录")
                                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                                    }
                                    .buttonStyle(.bordered)
                                    .buttonBorderShape(.capsule)
                                }
                                Button {
                                    feedbackTrigger += 1
                                    session.campusAuthViewModel.onEvent(event: CampusAuthUiEventRefreshSession.shared)
                                } label: {
                                    Text("重试会话检查")
                                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                                }
                                .buttonStyle(.bordered)
                                .buttonBorderShape(.capsule)

                                autoLoginSettingsCard(showFailureBanner: true)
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
                syncPresentation(for: next)
            }
        }
        .task {
            for await next in session.campusAuthViewModel.autoLoginStatus {
                autoLogin = next
                if !next.shouldPromptSetup {
                    promptDismissedForSession = false
                }
            }
        }
        .fullScreenCover(item: $activeWebLogin) { item in
            CampusInteractiveWebLoginSheet(
                challenge: item.challenge,
                campusSessionClient: session.container.campusSessionClient,
                diagnosticLogStore: session.container.diagnosticLogStore,
                onComplete: { landingUrl, capturedCookies in
                    activeWebLogin = nil
                    session.campusAuthViewModel.onEvent(
                        event: CampusAuthUiEventCompleteWebLogin(
                            studentId: item.challenge.studentId.trimmingCharacters(in: .whitespacesAndNewlines),
                            rememberAccount: true,
                            viaWebVpn: item.challenge.viaWebVpn,
                            landingUrl: landingUrl,
                            cookies: capturedCookies
                        )
                    )
                },
                onCancel: {
                    activeWebLogin = nil
                    session.campusAuthViewModel.onEvent(event: CampusAuthUiEventCancelWebLogin.shared)
                }
            )
        }
        .sheet(isPresented: $showCredentialEditor) {
            CampusAutoLoginCredentialSheet(
                title: autoLogin.hasSavedCredentials ? "更新自动登录密码" : "保存自动登录密码",
                prefillStudentId: CampusAutoLoginPresentation.prefillStudentId(from: uiState),
                initialEnableSilent: autoLogin.hasSavedCredentials ? autoLogin.autoLoginEnabled : true,
                isAuthenticated: isAuthenticated,
                isBusy: autoLogin.isAutoLoggingIn,
                onSaveCredentials: { studentId, password, enableAutoLogin, triggerLoginIfNeeded in
                    session.campusAuthViewModel.onEvent(
                        event: CampusAuthUiEventSaveAutoLoginCredentials(
                            studentId: studentId,
                            password: password,
                            enableAutoLogin: enableAutoLogin,
                            triggerLoginIfNeeded: triggerLoginIfNeeded
                        )
                    )
                }
            )
        }
        .sheet(isPresented: Binding(
            get: {
                activeWebLogin == nil &&
                    !showCredentialEditor &&
                    !promptDismissedForSession &&
                    CampusAutoLoginPresentation.shouldPresentPrompt(
                        authState: uiState,
                        autoLogin: autoLogin
                    )
            },
            set: { _ in }
        )) {
            CampusAutoLoginPromptSheet(
                prefillStudentId: CampusAutoLoginPresentation.prefillStudentId(from: uiState),
                isAuthenticated: isAuthenticated,
                isBusy: autoLogin.isAutoLoggingIn,
                authError: CampusAutoLoginPresentation.authError(from: uiState),
                onSaveCredentials: { studentId, password, enableAutoLogin, triggerLoginIfNeeded in
                    session.campusAuthViewModel.onEvent(
                        event: CampusAuthUiEventSaveAutoLoginCredentials(
                            studentId: studentId,
                            password: password,
                            enableAutoLogin: enableAutoLogin,
                            triggerLoginIfNeeded: triggerLoginIfNeeded
                        )
                    )
                },
                onDismissPrompt: {
                    promptDismissedForSession = true
                    session.campusAuthViewModel.onEvent(event: CampusAuthUiEventDismissAutoLoginPrompt.shared)
                }
            )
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
        .disabled(autoLogin.isAutoLoggingIn)
    }

    private var autoLoggingInSection: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.md) {
            HStack(spacing: UjsSpacing.md) {
                ProgressView()
                Text("正在自动登录 \(modeLabel(activeMode(from: uiState)))…")
                    .font(.headline)
            }
            if !autoLogin.savedStudentIdHint.isEmpty {
                Text("已保存账号：\(autoLogin.savedStudentIdHint)")
                    .font(.subheadline)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(UjsSpacing.lg)
        .background(
            UjsSemanticColors.surfaceSecondary,
            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
        )
    }

    @ViewBuilder
    private func signedOutSection(_ signedOut: CampusAuthUiStateSignedOut) -> some View {
        let resolvedNotice: String? = {
            if let notice = signedOut.noticeMessage, !notice.isEmpty {
                return notice
            }
            return autoLogin.sessionKickedOut ? CampusAutoLoginPresentation.expiredNoticeFallback : nil
        }()
        let noticeIncludesFailure = resolvedNotice != nil &&
            (autoLogin.lastFailure?.userMessage).map { resolvedNotice?.contains($0) == true } == true

        VStack(alignment: .leading, spacing: UjsSpacing.md) {
            if let notice = resolvedNotice {
                Text(notice)
                    .font(.subheadline)
                    .foregroundStyle(.primary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(UjsSpacing.md)
                    .background(
                        UjsSemanticColors.surfaceSecondary,
                        in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                    )
            }

            if autoLogin.hasSavedCredentials {
                Button {
                    feedbackTrigger += 1
                    session.campusAuthViewModel.onEvent(event: CampusAuthUiEventTriggerAutoLogin.shared)
                } label: {
                    Text("一键自动登录")
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton(prominent: true)

                Button {
                    feedbackTrigger += 1
                    session.campusAuthViewModel.onEvent(
                        event: CampusAuthUiEventOpenWebLogin(
                            studentId: "",
                            rememberAccount: true
                        )
                    )
                } label: {
                    Text("打开统一身份认证网页登录")
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton(prominent: false)
            } else {
                if !autoLogin.hasLoggedInBefore {
                    Text("江苏大学统一身份认证采用滑动验证，请在官方网页中完成登录与滑块验证，成功后自动同步会话。")
                        .font(.body)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(UjsSpacing.lg)
                        .background(
                            UjsSemanticColors.surfaceSecondary,
                            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                        )
                }

                Button {
                    feedbackTrigger += 1
                    session.campusAuthViewModel.onEvent(
                        event: CampusAuthUiEventOpenWebLogin(
                            studentId: "",
                            rememberAccount: true
                        )
                    )
                } label: {
                    Text("打开统一身份认证网页登录")
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton(prominent: true)
            }

            autoLoginSettingsCard(showFailureBanner: !noticeIncludesFailure)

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
                Text("正在连接 \(modeLabel(signingIn.networkMode))…")
                    .font(.headline)
            }
            if !signingIn.studentId.isEmpty {
                Text("学号：\(signingIn.studentId)")
                    .font(.subheadline)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(UjsSpacing.lg)
        .background(
            UjsSemanticColors.surfaceSecondary,
            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
        )
    }

    private func webLoginSection(_ page: CampusAuthUiStateWebLoginRequired) -> some View {
        VStack(alignment: .leading, spacing: UjsSpacing.md) {
            Text(page.message.isEmpty ? "请在官方统一身份认证页面中完成滑块验证与登录。" : page.message)
                .font(.body)

            Button {
                feedbackTrigger += 1
                activeWebLogin = WebLoginPresentation(challenge: page)
            } label: {
                Text("打开官方滑动验证页")
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
            }
            .ujsGlassButton(prominent: true)

            Button {
                feedbackTrigger += 1
                session.campusAuthViewModel.onEvent(event: CampusAuthUiEventCancelWebLogin.shared)
            } label: {
                Text("取消")
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
            }
            .ujsGlassButton(prominent: false)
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

                Text("账号：\(auth.studentId)")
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

            autoLoginSettingsCard(showFailureBanner: true)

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

            Text("退出将清除校内凭据、已保存的自动登录密码、Cookie 与本机课表绑定（切换校内账号前请先退出），不影响第三方生活服务。")
                .font(.footnote)
                .foregroundStyle(.secondary)
        }
    }

    private func autoLoginSettingsCard(showFailureBanner: Bool) -> some View {
        CampusAutoLoginSettingsSection(
            autoLogin: autoLogin,
            showFailureBanner: showFailureBanner,
            onSetAutoLoginEnabled: { enabled in
                feedbackTrigger += 1
                session.campusAuthViewModel.onEvent(event: CampusAuthUiEventSetAutoLoginEnabled(enabled: enabled))
            },
            onOpenCredentialEditor: {
                showCredentialEditor = true
            },
            onClearCredentials: {
                feedbackTrigger += 1
                session.campusAuthViewModel.onEvent(event: CampusAuthUiEventClearSavedAutoLoginCredentials.shared)
            }
        )
    }

    private func syncPresentation(for state: CampusAuthUiState) {
        switch onEnum(of: state) {
        case .webLoginRequired(let page):
            activeWebLogin = WebLoginPresentation(challenge: page)
        default:
            activeWebLogin = nil
        }
    }

    private func activeMode(from state: CampusAuthUiState?) -> CampusNetworkMode {
        guard let state else { return .auto }
        switch onEnum(of: state) {
        case .signedOut(let v): return v.networkMode
        case .signingIn(let v): return v.networkMode
        case .captchaRequired(let v): return v.networkMode
        case .webLoginRequired(let v): return v.networkMode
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
}

private struct CampusCaptchaRequiredSection: View {
    @Environment(UjsSession.self) private var session
    let challenge: CampusAuthUiStateCaptchaRequired
    let onOpenWebLogin: () -> Void

    @State private var captchaImage: UIImage?
    @State private var password = ""
    @State private var captchaCode = ""

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.md) {
            Text(challenge.message.isEmpty ? "统一身份认证需要图形验证码，请输入验证码或改用官方网页登录。" : challenge.message)
                .font(.body)

            if let captchaImage {
                Image(uiImage: captchaImage)
                    .resizable()
                    .scaledToFit()
                    .frame(maxWidth: .infinity, maxHeight: UjsTouchTarget.minimum + UjsSpacing.lg)
                    .accessibilityLabel("统一认证图形验证码")
            }

            if !challenge.studentId.isEmpty {
                SecureField("请输入统一身份认证密码", text: $password)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .padding(UjsSpacing.md)
                    .background(
                        UjsSemanticColors.surfaceTertiary,
                        in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                    )

                TextField("请输入图形验证码", text: $captchaCode)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .keyboardType(.asciiCapable)
                    .padding(UjsSpacing.md)
                    .background(
                        UjsSemanticColors.surfaceTertiary,
                        in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                    )

                let trimmedCode = captchaCode.trimmingCharacters(in: .whitespacesAndNewlines)
                Button {
                    let secret = password
                    password = ""
                    captchaCode = ""
                    session.campusAuthViewModel.onEvent(
                        event: CampusAuthUiEventSubmitLogin(
                            studentId: challenge.studentId,
                            password: secret,
                            rememberAccount: true,
                            captchaCode: trimmedCode
                        )
                    )
                } label: {
                    Text("提交验证码登录")
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton(prominent: true)
                .disabled(password.isEmpty || trimmedCode.isEmpty)
            }

            Button {
                password = ""
                onOpenWebLogin()
            } label: {
                Text("改用官方网页登录")
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
            }
            .ujsGlassButton(prominent: false)
        }
        .padding(UjsSpacing.lg)
        .background(
            UjsSemanticColors.surfaceSecondary,
            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
        )
        .task(id: challenge.captchaImageUrl) {
            if let bytes = try? await session.campusAuthViewModel.loadCaptchaImage() {
                let data = FeedbackAttachmentBridge.data(from: bytes)
                captchaImage = UIImage(data: data)
            }
        }
        .onDisappear {
            password = ""
        }
    }
}

struct CampusConnectionIssue: View {
    @Environment(UjsSession.self) private var session
    let conflict: DomainErrorVpnConflict

    var body: some View {
        UjsVpnConflictStateView(error: conflict, onRetry: {
            session.campusAuthViewModel.onEvent(event: CampusAuthUiEventRetryAfterVpnConflict.shared)
        }, onIgnoreAndContinue: {
            session.campusAuthViewModel.onEvent(event: CampusAuthUiEventIgnoreVpnConflictAndRetry.shared)
        })
    }
}
