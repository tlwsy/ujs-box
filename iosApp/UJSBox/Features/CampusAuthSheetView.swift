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
    @State private var showManualLoginWhenSaved = false
    @State private var draftStudentId = ""
    @State private var draftPassword = ""
    @State private var draftPasswordOwner = ""
    @State private var draftShowPassword = false
    @State private var feedbackTrigger = 0

    init(promptDismissedForSession: Binding<Bool> = .constant(false)) {
        _promptDismissedForSession = promptDismissedForSession
    }

    private var isAuthenticated: Bool {
        guard let uiState else { return false }
        if case .authenticated = onEnum(of: uiState) { return true }
        return false
    }

    private var autoLoginModal: CampusAutoLoginModal? {
        guard activeWebLogin == nil, !showCredentialEditor else { return nil }
        return CampusAutoLoginPresentation.activeModal(
            authState: uiState,
            autoLogin: autoLogin,
            promptDismissedForSession: promptDismissedForSession
        )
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
                            let challengeOwner = normalizedStudentId(challenge.studentId)
                            CampusCaptchaRequiredSection(
                                challenge: challenge,
                                password: boundDraftPasswordBinding(for: challengeOwner),
                                onHidePassword: { draftShowPassword = false },
                                onSubmit: { secret, code in
                                    guard !challengeOwner.isEmpty,
                                          draftPasswordOwner == challengeOwner,
                                          secret == draftPassword else { return }
                                    feedbackTrigger += 1
                                    session.campusAuthViewModel.onEvent(
                                        event: CampusAuthUiEventSubmitLogin(
                                            studentId: challengeOwner,
                                            password: secret,
                                            rememberAccount: true,
                                            captchaCode: code
                                        )
                                    )
                                },
                                onOpenWebLogin: openWebLogin
                            )
                        case .sliderCaptchaRequired(let challenge):
                            CampusSliderCaptchaSection(
                                challenge: challenge,
                                onOpenWebLogin: openWebLogin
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
                            let showInlineLogin = !autoLogin.hasSavedCredentials || autoLogin.isAutoLoginPaused || showManualLoginWhenSaved
                            VStack(spacing: UjsSpacing.md) {
                                if showInlineLogin {
                                    HStack(alignment: .center, spacing: UjsSpacing.md) {
                                        Image(systemName: "exclamationmark.triangle.fill")
                                            .foregroundStyle(UjsSemanticColors.dangerTint)
                                        Text(domainErrorMessage(err.error))
                                            .font(.subheadline)
                                            .foregroundStyle(.primary)
                                            .frame(maxWidth: .infinity, alignment: .leading)
                                    }
                                    .padding(UjsSpacing.lg)
                                    .background(
                                        UjsSemanticColors.dangerTint.opacity(0.14),
                                        in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                                    )

                                    CampusNativeLoginSection(
                                        studentId: draftStudentIdBinding,
                                        password: boundDraftPasswordBinding(for: normalizedStudentId(draftStudentId)),
                                        showPassword: boundShowPasswordBinding(for: normalizedStudentId(draftStudentId)),
                                        disabled: autoLogin.isAutoLoggingIn,
                                        onSubmit: submitNativeDraftLogin,
                                        onOpenWebLogin: openWebLogin
                                    )
                                } else {
                                    UjsErrorStateView(
                                        error: err.error,
                                        retryLabel: "一键自动登录"
                                    ) {
                                        triggerAutoLogin()
                                    }

                                    Button {
                                        feedbackTrigger += 1
                                        showManualLoginWhenSaved = true
                                    } label: {
                                        Text("账号密码登录")
                                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                                    }
                                    .buttonStyle(.bordered)
                                    .buttonBorderShape(.capsule)

                                    Button {
                                        openWebLogin()
                                    } label: {
                                        Text("打开统一身份认证网页登录")
                                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                                    }
                                    .buttonStyle(.bordered)
                                    .buttonBorderShape(.capsule)

                                    Button {
                                        feedbackTrigger += 1
                                        session.campusAuthViewModel.onEvent(event: CampusAuthUiEventRefreshSession.shared)
                                    } label: {
                                        Text("重试会话检查")
                                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                                    }
                                    .buttonStyle(.bordered)
                                    .buttonBorderShape(.capsule)
                                }

                                if autoLogin.hasSavedCredentials {
                                    autoLoginSettingsCard(showFailureBanner: true)
                                }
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
                if next.isAutoLoginPaused {
                    showManualLoginWhenSaved = true
                } else if !next.hasSavedCredentials {
                    showManualLoginWhenSaved = false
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
                            studentId: "",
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
        .sheet(item: Binding<CampusAutoLoginModal?>(
            get: { autoLoginModal },
            set: { _ in }
        )) { modal in
            switch modal {
            case .pendingSave(let item):
                CampusPendingCredentialSaveSheet(
                    item: item,
                    isBusy: autoLogin.isAutoLoggingIn,
                    onConfirm: { promptId, enableAutoLogin in
                        feedbackTrigger += 1
                        session.campusAuthViewModel.onEvent(
                            event: CampusAuthUiEventConfirmPendingAutoLoginSave(
                                promptId: promptId,
                                enableAutoLogin: enableAutoLogin
                            )
                        )
                    },
                    onDiscard: { promptId in
                        session.campusAuthViewModel.onEvent(
                            event: CampusAuthUiEventDiscardPendingAutoLoginSave(promptId: promptId)
                        )
                    }
                )
            case .manualSetup:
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
        }
        .sensoryFeedback(.impact(weight: .light), trigger: feedbackTrigger)
        .onDisappear {
            clearDraftPassword()
        }
    }

    private func normalizedStudentId(_ raw: String) -> String {
        raw.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private func clearDraftPassword() {
        draftPassword = ""
        draftPasswordOwner = ""
        draftShowPassword = false
    }

    private func updateDraftStudentId(_ next: String) {
        let nextOwner = normalizedStudentId(next)
        if !draftPassword.isEmpty && draftPasswordOwner != nextOwner {
            clearDraftPassword()
        }
        draftStudentId = next
    }

    private var draftStudentIdBinding: Binding<String> {
        Binding(
            get: { draftStudentId },
            set: { updateDraftStudentId($0) }
        )
    }

    private func boundDraftPasswordBinding(for owner: String) -> Binding<String> {
        Binding(
            get: { draftPasswordOwner == owner ? draftPassword : "" },
            set: { next in
                draftPassword = next
                draftPasswordOwner = next.isEmpty ? "" : owner
                if next.isEmpty {
                    draftShowPassword = false
                }
            }
        )
    }

    private func boundShowPasswordBinding(for owner: String) -> Binding<Bool> {
        Binding(
            get: { draftPasswordOwner == owner && !draftPassword.isEmpty && draftShowPassword },
            set: { next in
                draftShowPassword = (draftPasswordOwner == owner && !draftPassword.isEmpty) ? next : false
            }
        )
    }

    private func submitNativeDraftLogin(studentId: String, password: String) {
        let owner = normalizedStudentId(studentId)
        guard !owner.isEmpty, draftPasswordOwner == owner, password == draftPassword else { return }
        feedbackTrigger += 1
        session.campusAuthViewModel.onEvent(
            event: CampusAuthUiEventSubmitLogin(
                studentId: owner,
                password: password,
                rememberAccount: true,
                captchaCode: nil
            )
        )
    }

    private func triggerAutoLogin() {
        feedbackTrigger += 1
        clearDraftPassword()
        session.campusAuthViewModel.onEvent(event: CampusAuthUiEventTriggerAutoLogin.shared)
    }

    private func openWebLogin() {
        feedbackTrigger += 1
        clearDraftPassword()
        session.campusAuthViewModel.onEvent(
            event: CampusAuthUiEventOpenWebLogin(
                studentId: "",
                rememberAccount: true
            )
        )
    }

    private var networkModePicker: some View {
        let currentMode = activeMode(from: uiState)
        let isSliderVerifying: Bool = {
            guard let uiState, case .sliderCaptchaRequired(let slider) = onEnum(of: uiState) else { return false }
            return slider.isVerifying
        }()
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
        .disabled(autoLogin.isAutoLoggingIn || isSliderVerifying)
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
                    triggerAutoLogin()
                } label: {
                    Text("一键自动登录")
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton(prominent: true)

                if showManualLoginWhenSaved || autoLogin.isAutoLoginPaused {
                    CampusNativeLoginSection(
                        studentId: draftStudentIdBinding,
                        password: boundDraftPasswordBinding(for: normalizedStudentId(draftStudentId)),
                        showPassword: boundShowPasswordBinding(for: normalizedStudentId(draftStudentId)),
                        disabled: autoLogin.isAutoLoggingIn,
                        onSubmit: submitNativeDraftLogin,
                        onOpenWebLogin: openWebLogin
                    )
                } else {
                    Button {
                        feedbackTrigger += 1
                        showManualLoginWhenSaved = true
                    } label: {
                        Text("账号密码登录")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .ujsGlassButton(prominent: false)

                    Button {
                        openWebLogin()
                    } label: {
                        Text("打开统一身份认证网页登录")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .ujsGlassButton(prominent: false)
                }
            } else {
                CampusNativeLoginSection(
                    studentId: draftStudentIdBinding,
                    password: boundDraftPasswordBinding(for: normalizedStudentId(draftStudentId)),
                    showPassword: boundShowPasswordBinding(for: normalizedStudentId(draftStudentId)),
                    disabled: autoLogin.isAutoLoggingIn,
                    onSubmit: submitNativeDraftLogin,
                    onOpenWebLogin: openWebLogin
                )
            }

            if autoLogin.hasSavedCredentials {
                autoLoginSettingsCard(showFailureBanner: !noticeIncludesFailure)
            }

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
                draftStudentId = ""
                clearDraftPassword()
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
        let prefill = CampusAutoLoginPresentation.prefillStudentId(from: state)
        if normalizedStudentId(draftStudentId).isEmpty && !prefill.isEmpty {
            updateDraftStudentId(prefill)
        }
        switch onEnum(of: state) {
        case .webLoginRequired(let page):
            clearDraftPassword()
            activeWebLogin = WebLoginPresentation(challenge: page)
        case .captchaRequired(let challenge):
            let challengeOwner = normalizedStudentId(challenge.studentId)
            if !draftPassword.isEmpty && draftPasswordOwner != challengeOwner {
                clearDraftPassword()
            }
            activeWebLogin = nil
        case .authenticated:
            clearDraftPassword()
            activeWebLogin = nil
            showManualLoginWhenSaved = false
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
        case .sliderCaptchaRequired(let v): return v.networkMode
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

private struct CampusNativeLoginSection: View {
    @Binding var studentId: String
    @Binding var password: String
    @Binding var showPassword: Bool
    let disabled: Bool
    let onSubmit: (String, String) -> Void
    let onOpenWebLogin: () -> Void

    private var trimmedStudentId: String {
        studentId.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private var canSubmit: Bool {
        !disabled && !trimmedStudentId.isEmpty && !password.isEmpty
    }

    private func submitCredentials() {
        guard canSubmit else { return }
        let id = trimmedStudentId
        let secret = password
        showPassword = false
        onSubmit(id, secret)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.md) {
            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                Text("学号 / 统一认证账号")
                    .font(.subheadline.weight(.medium))
                TextField("请输入学号", text: $studentId)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .keyboardType(.asciiCapable)
                    .textContentType(.username)
                    .submitLabel(.next)
                    .disabled(disabled)
                    .padding(UjsSpacing.md)
                    .background(
                        UjsSemanticColors.surfaceTertiary,
                        in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                    )
            }

            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                Text("统一身份认证密码")
                    .font(.subheadline.weight(.medium))
                HStack(spacing: UjsSpacing.sm) {
                    Group {
                        if showPassword {
                            TextField("请输入密码", text: $password)
                        } else {
                            SecureField("请输入密码", text: $password)
                        }
                    }
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .textContentType(.password)
                    .submitLabel(.go)
                    .disabled(disabled)
                    .onSubmit { submitCredentials() }

                    Button {
                        showPassword.toggle()
                    } label: {
                        Image(systemName: showPassword ? "eye.slash" : "eye")
                            .foregroundStyle(.secondary)
                            .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(showPassword ? "隐藏密码" : "显示密码")
                }
                .padding(.leading, UjsSpacing.md)
                .padding(.trailing, UjsSpacing.xs)
                .background(
                    UjsSemanticColors.surfaceTertiary,
                    in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                )
            }

            Button {
                submitCredentials()
            } label: {
                Text("登录")
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
            }
            .ujsGlassButton(prominent: true)
            .disabled(!canSubmit)

            Button {
                onOpenWebLogin()
            } label: {
                Text("改用官方网页登录")
                    .font(.subheadline)
                    .foregroundStyle(.tint)
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
            }
            .buttonStyle(.plain)
            .disabled(disabled)
        }
        .padding(UjsSpacing.lg)
        .background(
            UjsSemanticColors.surfaceSecondary,
            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
        )
    }
}

private struct CampusSliderCaptchaSection: View {
    @Environment(UjsSession.self) private var session
    let challenge: CampusAuthUiStateSliderCaptchaRequired
    let onOpenWebLogin: () -> Void

    @State private var backgroundImage: UIImage?
    @State private var pieceImage: UIImage?
    @State private var loadCompleted = false
    @State private var dragFraction: CGFloat = 0
    @State private var gestureChallengeId: String?
    @State private var isDragging = false

    private var hasImages: Bool {
        backgroundImage != nil && pieceImage != nil
    }

    private var interactive: Bool {
        !challenge.isVerifying && hasImages
    }

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.md) {
            HStack(spacing: UjsSpacing.sm) {
                Text(challenge.message.isEmpty ? "请拖动滑块完成验证" : challenge.message)
                    .font(.headline)
                    .frame(maxWidth: .infinity, alignment: .leading)

                Button {
                    session.campusAuthViewModel.onEvent(event: CampusAuthUiEventRefreshSliderCaptcha.shared)
                } label: {
                    Image(systemName: "arrow.clockwise")
                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                }
                .buttonStyle(.plain)
                .disabled(challenge.isVerifying)
                .accessibilityLabel("刷新滑块")
            }

            if challenge.isVerifying {
                ProgressView()
                    .frame(maxWidth: .infinity, alignment: .center)
            }

            if let bg = backgroundImage, let piece = pieceImage, bg.size.width > 0, bg.size.height > 0 {
                let bgAspect = bg.size.width / bg.size.height
                let pieceWidthRatio = min(max(piece.size.width / bg.size.width, 0.05), 0.95)

                VStack(spacing: UjsSpacing.md) {
                    GeometryReader { proxy in
                        let canvasWidth = proxy.size.width
                        let maxPieceOffset = max(0, canvasWidth * (1 - pieceWidthRatio))
                        let pieceOffset = min(max(dragFraction * maxPieceOffset, 0), maxPieceOffset)

                        ZStack(alignment: .leading) {
                            Image(uiImage: bg)
                                .resizable()
                                .frame(width: canvasWidth, height: proxy.size.height)
                                .accessibilityLabel("滑块验证背景图")

                            Image(uiImage: piece)
                                .resizable()
                                .frame(width: canvasWidth * pieceWidthRatio, height: proxy.size.height)
                                .offset(x: pieceOffset)
                                .accessibilityLabel("滑块拼图")
                        }
                        .clipShape(RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous))
                    }
                    .aspectRatio(bgAspect, contentMode: .fit)

                    GeometryReader { proxy in
                        let trackWidth = proxy.size.width
                        let thumbSize = UjsTouchTarget.minimum
                        let maxThumbTravel = max(1, trackWidth - thumbSize)
                        let maxPieceOffset = max(0, trackWidth * (1 - pieceWidthRatio))
                        let currentThumbOffset = min(max(dragFraction * maxThumbTravel, 0), maxThumbTravel)

                        ZStack(alignment: .leading) {
                            Capsule()
                                .fill(UjsSemanticColors.surfaceTertiary)

                            Capsule()
                                .fill(Color.accentColor.opacity(0.22))
                                .frame(width: currentThumbOffset + thumbSize / 2)

                            if !isDragging && dragFraction == 0 {
                                Text(challenge.isVerifying ? "正在校验…" : "向右拖动滑块拼合缺口")
                                    .font(.subheadline)
                                    .foregroundStyle(.secondary)
                                    .frame(maxWidth: .infinity)
                            }

                            Circle()
                                .fill(interactive ? Color.accentColor : UjsSemanticColors.surfaceSecondary)
                                .frame(width: thumbSize, height: thumbSize)
                                .overlay {
                                    Image(systemName: "chevron.right")
                                        .font(.headline)
                                        .foregroundStyle(interactive ? Color.white : Color.secondary)
                                }
                                .offset(x: currentThumbOffset)
                        }
                        .contentShape(Capsule())
                        .gesture(
                            DragGesture(minimumDistance: 2)
                                .onChanged { value in
                                    guard interactive, maxPieceOffset > 0 else { return }
                                    if gestureChallengeId == nil {
                                        gestureChallengeId = challenge.challengeId
                                        isDragging = true
                                    }
                                    let clampedPiece = min(max(value.translation.width, 0), maxPieceOffset)
                                    dragFraction = clampedPiece / maxPieceOffset
                                }
                                .onEnded { value in
                                    isDragging = false
                                    guard interactive, maxPieceOffset > 0, let startId = gestureChallengeId else {
                                        gestureChallengeId = nil
                                        return
                                    }
                                    gestureChallengeId = nil
                                    let clampedPiece = min(max(value.translation.width, 0), maxPieceOffset)
                                    if clampedPiece < 2 {
                                        dragFraction = 0
                                        return
                                    }
                                    dragFraction = clampedPiece / maxPieceOffset
                                    let moveLength = CampusAutoLoginPresentation.sliderMoveLength(
                                        pieceOffset: clampedPiece,
                                        displayBackgroundWidth: trackWidth
                                    )
                                    session.campusAuthViewModel.onEvent(
                                        event: CampusAuthUiEventSubmitSliderCaptcha(
                                            challengeId: startId,
                                            moveLength: moveLength
                                        )
                                    )
                                }
                        )
                    }
                    .frame(height: UjsTouchTarget.minimum)
                }
            } else if !loadCompleted {
                UjsLoadingSkeletonView(count: 2)
            } else {
                Text("滑块图片加载失败，可点击刷新重试或改用官方网页登录。")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }

            HStack(spacing: UjsSpacing.sm) {
                Button {
                    session.campusAuthViewModel.onEvent(event: CampusAuthUiEventCancelSliderCaptcha.shared)
                } label: {
                    Text("取消")
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton(prominent: false)

                Button {
                    onOpenWebLogin()
                } label: {
                    Text("改用官方网页登录")
                        .font(.subheadline)
                        .foregroundStyle(.tint)
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                }
                .buttonStyle(.plain)
                .disabled(challenge.isVerifying)
            }
        }
        .padding(UjsSpacing.lg)
        .background(
            UjsSemanticColors.surfaceSecondary,
            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
        )
        .task(id: challenge.challengeId) {
            backgroundImage = nil
            pieceImage = nil
            loadCompleted = false
            dragFraction = 0
            gestureChallengeId = nil
            isDragging = false
            let expectedId = challenge.challengeId
            if let images = try? await session.campusAuthViewModel.loadSliderCaptchaImages(),
               !Task.isCancelled,
               images.challengeId == expectedId {
                let bgData = FeedbackAttachmentBridge.data(from: images.backgroundPng)
                let pieceData = FeedbackAttachmentBridge.data(from: images.piecePng)
                if let bg = UIImage(data: bgData), let piece = UIImage(data: pieceData),
                   bg.size.width > 0, bg.size.height > 0, piece.size.width > 0, piece.size.height > 0 {
                    backgroundImage = bg
                    pieceImage = piece
                }
            }
            if !Task.isCancelled {
                loadCompleted = true
            }
        }
    }
}

private struct CampusCaptchaRequiredSection: View {
    @Environment(UjsSession.self) private var session
    let challenge: CampusAuthUiStateCaptchaRequired
    @Binding var password: String
    let onHidePassword: () -> Void
    let onSubmit: (String, String) -> Void
    let onOpenWebLogin: () -> Void

    @State private var captchaImage: UIImage?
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
                    onHidePassword()
                    captchaCode = ""
                    onSubmit(secret, trimmedCode)
                } label: {
                    Text("提交验证码登录")
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton(prominent: true)
                .disabled(password.isEmpty || trimmedCode.isEmpty)
            }

            Button {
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
