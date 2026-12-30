import SwiftUI
@preconcurrency import UJSBoxShared

struct PendingAutoLoginSaveItem: Identifiable, Equatable, Sendable {
    let id: String
    let studentIdHint: String
    let isUpdate: Bool

    init(promptId: String, studentIdHint: String, isUpdate: Bool) {
        self.id = promptId
        self.studentIdHint = studentIdHint
        self.isUpdate = isUpdate
    }

    init(_ pending: PendingAutoLoginSave) {
        self.id = pending.promptId
        self.studentIdHint = pending.studentIdHint
        self.isUpdate = pending.isUpdate
    }
}

enum CampusAutoLoginModal: Identifiable, Equatable, Sendable {
    case pendingSave(PendingAutoLoginSaveItem)
    case manualSetup

    var id: String {
        switch self {
        case .pendingSave(let item):
            return "pending:\(item.id)"
        case .manualSetup:
            return "manual-setup"
        }
    }
}

enum CampusAutoLoginPresentation {
    static let countdownSeconds = 3
    static let anonymousWebAccountLabel = "校内已认证账号"
    static let expiredNoticeFallback =
        "校内认证已过期，可能是你在其他设备或网页登录后，学校让本设备下线。本地数据未丢失，请重新认证。"

    static func emptyStatus() -> CampusAutoLoginStatus {
        CampusAutoLoginStatus(
            hasLoggedInBefore: false,
            hasSavedCredentials: false,
            savedStudentIdHint: "",
            autoLoginEnabled: false,
            isAutoLoggingIn: false,
            shouldPromptSetup: false,
            sessionKickedOut: false,
            isAutoLoginPaused: false,
            lastFailure: nil,
            pendingCredentialSave: nil
        )
    }

    static func pendingCredentialSave(
        authState: CampusAuthUiState?,
        autoLogin: CampusAutoLoginStatus
    ) -> PendingAutoLoginSaveItem? {
        guard !autoLogin.isAutoLoggingIn,
              let pending = autoLogin.pendingCredentialSave,
              let authState,
              case .authenticated = onEnum(of: authState) else {
            return nil
        }
        return PendingAutoLoginSaveItem(pending)
    }

    static func shouldPresentPrompt(
        authState: CampusAuthUiState?,
        autoLogin: CampusAutoLoginStatus
    ) -> Bool {
        guard autoLogin.shouldPromptSetup,
              autoLogin.pendingCredentialSave == nil,
              !autoLogin.isAutoLoggingIn else {
            return false
        }
        guard let authState else { return true }
        switch onEnum(of: authState) {
        case .signingIn, .webLoginRequired, .captchaRequired, .sliderCaptchaRequired:
            return false
        case .signedOut, .authenticated, .vpnConflict, .error:
            return true
        }
    }

    static func activeModal(
        authState: CampusAuthUiState?,
        autoLogin: CampusAutoLoginStatus,
        promptDismissedForSession: Bool
    ) -> CampusAutoLoginModal? {
        if let pending = pendingCredentialSave(authState: authState, autoLogin: autoLogin) {
            return .pendingSave(pending)
        }
        if !promptDismissedForSession && shouldPresentPrompt(authState: authState, autoLogin: autoLogin) {
            return .manualSetup
        }
        return nil
    }

    static func interactiveChallengeKey(from authState: CampusAuthUiState?) -> String? {
        guard let authState else { return nil }
        switch onEnum(of: authState) {
        case .webLoginRequired(let page):
            return "web:\(page.loginUrl):\(page.viaWebVpn)"
        case .captchaRequired(let challenge):
            return "captcha:\(challenge.studentId):\(challenge.captchaImageUrl ?? "")"
        case .sliderCaptchaRequired(let challenge):
            return "slider:\(challenge.challengeId)"
        default:
            return nil
        }
    }

    static func sliderMoveLength(pieceOffset: CGFloat, displayBackgroundWidth: CGFloat) -> Int32 {
        guard displayBackgroundWidth > 0 else { return 0 }
        let scaled = ((pieceOffset * 280.0) / displayBackgroundWidth).rounded()
        let clamped = min(max(Int(scaled), 0), 278)
        return Int32(clamped)
    }

    static func signedOutNotice(from authState: CampusAuthUiState?) -> String? {
        guard let authState else { return nil }
        if case .signedOut(let signedOut) = onEnum(of: authState),
           let notice = signedOut.noticeMessage?.trimmingCharacters(in: .whitespacesAndNewlines),
           !notice.isEmpty {
            return notice
        }
        return nil
    }

    static func authError(from authState: CampusAuthUiState?) -> DomainError? {
        guard let authState else { return nil }
        if case .error(let err) = onEnum(of: authState) {
            return err.error
        }
        return nil
    }

    static func prefillStudentId(from authState: CampusAuthUiState?) -> String {
        guard let authState else { return "" }
        let raw: String
        switch onEnum(of: authState) {
        case .authenticated(let value):
            raw = value.studentId
        case .signedOut(let value):
            raw = value.savedStudentId
        case .captchaRequired(let value):
            raw = value.studentId
        case .sliderCaptchaRequired(let value):
            raw = value.studentId
        default:
            raw = ""
        }
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, trimmed != anonymousWebAccountLabel, !trimmed.hasPrefix("*") else {
            return ""
        }
        return trimmed
    }
}

struct CampusPendingCredentialSaveSheet: View {
    let item: PendingAutoLoginSaveItem
    let isBusy: Bool
    let onConfirm: (String, Bool) -> Void
    let onDiscard: (String) -> Void

    @State private var remainingSeconds = CampusAutoLoginPresentation.countdownSeconds
    @State private var enableSilentAutoLogin = true
    @State private var decided = false

    private var interactive: Bool {
        !isBusy && !decided
    }

    private var canClose: Bool {
        remainingSeconds == 0 && interactive
    }

    private var confirmTitle: String {
        if item.isUpdate {
            return enableSilentAutoLogin ? "更新并开启" : "仅更新密码"
        }
        return enableSilentAutoLogin ? "保存并开启" : "仅保存密码"
    }

    var body: some View {
        let promptId = item.id
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: UjsSpacing.lg) {
                    if !item.isUpdate {
                        Text("江苏大学统一身份认证限制单端登录，在其他设备或网页登录后本机会被踢下线（本地课表与缓存不会丢失）。保存后可在下线时自动重登。")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }

                    VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                        HStack {
                            Text("学号")
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                            Spacer()
                            Text(item.studentIdHint)
                                .font(.body)
                                .monospacedDigit()
                        }
                        Divider()
                        HStack {
                            Text("密码")
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                            Spacer()
                            Text("••••••••")
                                .font(.body)
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(UjsSpacing.lg)
                    .background(
                        UjsSemanticColors.surfaceSecondary,
                        in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                    )

                    Toggle(isOn: $enableSilentAutoLogin) {
                        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                            Text("下线时后台静默自动登录")
                                .font(.body)
                            Text("关闭后仍可点击按钮一键自动登录")
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .disabled(!interactive)
                    .padding(UjsSpacing.md)
                    .background(
                        UjsSemanticColors.surfaceSecondary,
                        in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                    )

                    Label("凭据仅经系统 Keychain（仅限本机）加密存储，不上传、不进日志或备份。", systemImage: "lock")
                        .font(.footnote)
                        .foregroundStyle(.secondary)

                    VStack(spacing: UjsSpacing.sm) {
                        Button {
                            guard !decided else { return }
                            decided = true
                            onConfirm(promptId, enableSilentAutoLogin)
                        } label: {
                            Text(confirmTitle)
                                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                        }
                        .ujsGlassButton(prominent: true)
                        .disabled(!interactive)

                        Button {
                            guard canClose else { return }
                            decided = true
                            onDiscard(promptId)
                        } label: {
                            Text(remainingSeconds > 0 ? "暂不保存 (\(remainingSeconds)s)" : "暂不保存")
                                .monospacedDigit()
                                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                        }
                        .ujsGlassButton(prominent: false)
                        .disabled(!canClose)
                    }
                }
                .padding(UjsSpacing.lg)
            }
            .navigationTitle(item.isUpdate ? "更新自动登录密码" : "保存自动登录密码")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button {
                        guard canClose else { return }
                        decided = true
                        onDiscard(promptId)
                    } label: {
                        Text(remainingSeconds > 0 ? "关闭 (\(remainingSeconds)s)" : "关闭")
                            .monospacedDigit()
                    }
                    .disabled(!canClose)
                }
            }
        }
        .interactiveDismissDisabled(!canClose)
        .task(id: item.id) {
            remainingSeconds = CampusAutoLoginPresentation.countdownSeconds
            enableSilentAutoLogin = true
            decided = false
            while remainingSeconds > 0 && !Task.isCancelled {
                do {
                    try await Task.sleep(for: .seconds(1))
                } catch {
                    return
                }
                if remainingSeconds > 0 {
                    remainingSeconds -= 1
                }
            }
        }
        .onDisappear {
            guard !decided else { return }
            decided = true
            onDiscard(promptId)
        }
    }
}

struct CampusAutoLoginPromptSheet: View {
    let prefillStudentId: String
    let isAuthenticated: Bool
    let isBusy: Bool
    let authError: DomainError?
    let onSaveCredentials: (String, String, Bool, Bool) -> Void
    let onDismissPrompt: () -> Void

    @State private var remainingSeconds = CampusAutoLoginPresentation.countdownSeconds
    @State private var editingCredentials = false
    @State private var studentId: String
    @State private var password = ""
    @State private var showPassword = false
    @State private var enableSilentAutoLogin = true
    @State private var isSubmitting = false
    @State private var saveAttemptId = 0
    @State private var actionError: String?

    init(
        prefillStudentId: String,
        isAuthenticated: Bool,
        isBusy: Bool,
        authError: DomainError? = nil,
        onSaveCredentials: @escaping (String, String, Bool, Bool) -> Void,
        onDismissPrompt: @escaping () -> Void
    ) {
        self.prefillStudentId = prefillStudentId
        self.isAuthenticated = isAuthenticated
        self.isBusy = isBusy
        self.authError = authError
        self.onSaveCredentials = onSaveCredentials
        self.onDismissPrompt = onDismissPrompt
        _studentId = State(initialValue: prefillStudentId)
    }

    private var effectiveBusy: Bool {
        isBusy || isSubmitting
    }

    private var canClose: Bool {
        remainingSeconds == 0 && !isBusy
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: UjsSpacing.lg) {
                    if let actionError {
                        Text(actionError)
                            .font(.footnote)
                            .foregroundStyle(UjsSemanticColors.dangerTint)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(UjsSpacing.md)
                            .background(
                                UjsSemanticColors.dangerTint.opacity(0.12),
                                in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                            )
                    }

                    if !editingCredentials {
                        explanationContent
                    } else {
                        credentialFormContent
                    }
                }
                .padding(UjsSpacing.lg)
            }
            .navigationTitle(editingCredentials ? "保存自动登录密码" : "开启自动登录")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    if editingCredentials {
                        Button("返回") {
                            password = ""
                            showPassword = false
                            actionError = nil
                            isSubmitting = false
                            editingCredentials = false
                        }
                        .disabled(isBusy)
                    } else {
                        Button {
                            password = ""
                            showPassword = false
                            actionError = nil
                            onDismissPrompt()
                        } label: {
                            Text(remainingSeconds > 0 ? "关闭 (\(remainingSeconds)s)" : "关闭")
                                .monospacedDigit()
                        }
                        .disabled(!canClose)
                    }
                }
            }
        }
        .interactiveDismissDisabled(true)
        .task {
            while remainingSeconds > 0 && !Task.isCancelled {
                do {
                    try await Task.sleep(for: .seconds(1))
                } catch {
                    return
                }
                if remainingSeconds > 0 {
                    remainingSeconds -= 1
                }
            }
        }
        .task(id: saveAttemptId) {
            guard saveAttemptId > 0 else { return }
            do {
                try await Task.sleep(for: .milliseconds(350))
            } catch {
                return
            }
            if !isBusy && isSubmitting {
                isSubmitting = false
                if let authError {
                    actionError = domainErrorMessage(authError)
                }
            }
        }
        .onChange(of: authError.map(domainErrorMessage)) { _, nextMessage in
            if let nextMessage, saveAttemptId > 0 {
                isSubmitting = false
                actionError = nextMessage
            }
        }
        .onDisappear {
            password = ""
            showPassword = false
        }
    }

    private var explanationContent: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.lg) {
            VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                Label("避免被服务端踢下线", systemImage: "lock.shield")
                    .font(.headline)
                    .foregroundStyle(.tint)

                Text("江苏大学统一身份认证限制单端登录。在网页或其他设备登录后，本机会被服务端强制踢下线（本地课表与缓存数据不会丢失）。")
                    .font(.body)
                    .foregroundStyle(.primary)

                Text("你可以自动保存学号与密码，在账号下线时实现后台静默自动登录或一键重登，无需反复手动输入。")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(UjsSpacing.lg)
            .background(
                UjsSemanticColors.surfaceSecondary,
                in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
            )

            Label("凭据仅经系统 Keychain（仅限本机）加密存储，不上传、不进日志或备份，随时可关闭或删除。", systemImage: "key.fill")
                .font(.footnote)
                .foregroundStyle(.secondary)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(UjsSpacing.md)
                .background(
                    UjsSemanticColors.surfaceSecondary,
                    in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                )

            VStack(spacing: UjsSpacing.sm) {
                Button {
                    actionError = nil
                    editingCredentials = true
                } label: {
                    Text("保存密码并开启自动登录")
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton(prominent: true)
                .disabled(effectiveBusy)

                Button {
                    password = ""
                    showPassword = false
                    actionError = nil
                    onDismissPrompt()
                } label: {
                    Text(remainingSeconds > 0 ? "暂不开启 (\(remainingSeconds)s)" : "暂不开启")
                        .monospacedDigit()
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton(prominent: false)
                .disabled(!canClose)
            }
        }
    }

    private var credentialFormContent: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.lg) {
            CampusAutoLoginCredentialFields(
                studentId: $studentId,
                password: $password,
                showPassword: $showPassword,
                enableSilentAutoLogin: $enableSilentAutoLogin,
                disabled: effectiveBusy
            )

            let trimmedId = studentId.trimmingCharacters(in: .whitespacesAndNewlines)
            Button {
                let secret = password
                password = ""
                showPassword = false
                actionError = nil
                isSubmitting = true
                saveAttemptId += 1
                onSaveCredentials(trimmedId, secret, enableSilentAutoLogin, !isAuthenticated)
            } label: {
                Text(effectiveBusy ? "保存中…" : "保存并开启")
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
            }
            .ujsGlassButton(prominent: true)
            .disabled(trimmedId.isEmpty || password.isEmpty || effectiveBusy)
        }
    }
}

struct CampusAutoLoginCredentialSheet: View {
    @Environment(\.dismiss) private var dismiss

    let title: String
    let isAuthenticated: Bool
    let isBusy: Bool
    let onSaveCredentials: (String, String, Bool, Bool) -> Void

    @State private var studentId: String
    @State private var password = ""
    @State private var showPassword = false
    @State private var enableSilentAutoLogin: Bool

    init(
        title: String,
        prefillStudentId: String,
        initialEnableSilent: Bool,
        isAuthenticated: Bool,
        isBusy: Bool,
        onSaveCredentials: @escaping (String, String, Bool, Bool) -> Void
    ) {
        self.title = title
        self.isAuthenticated = isAuthenticated
        self.isBusy = isBusy
        self.onSaveCredentials = onSaveCredentials
        _studentId = State(initialValue: prefillStudentId)
        _enableSilentAutoLogin = State(initialValue: initialEnableSilent)
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: UjsSpacing.lg) {
                    CampusAutoLoginCredentialFields(
                        studentId: $studentId,
                        password: $password,
                        showPassword: $showPassword,
                        enableSilentAutoLogin: $enableSilentAutoLogin,
                        disabled: isBusy
                    )

                    let trimmedId = studentId.trimmingCharacters(in: .whitespacesAndNewlines)
                    Button {
                        let secret = password
                        password = ""
                        showPassword = false
                        onSaveCredentials(trimmedId, secret, enableSilentAutoLogin, !isAuthenticated)
                        dismiss()
                    } label: {
                        Text(isAuthenticated ? "保存密码" : "保存并登录")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .ujsGlassButton(prominent: true)
                    .disabled(trimmedId.isEmpty || password.isEmpty || isBusy)
                }
                .padding(UjsSpacing.lg)
            }
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") {
                        password = ""
                        showPassword = false
                        dismiss()
                    }
                    .disabled(isBusy)
                }
            }
        }
        .onDisappear {
            password = ""
            showPassword = false
        }
    }
}

private struct CampusAutoLoginCredentialFields: View {
    @Binding var studentId: String
    @Binding var password: String
    @Binding var showPassword: Bool
    @Binding var enableSilentAutoLogin: Bool
    let disabled: Bool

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
                    .disabled(disabled)
                    .padding(UjsSpacing.md)
                    .background(
                        UjsSemanticColors.surfaceSecondary,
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
                    .disabled(disabled)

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
                    UjsSemanticColors.surfaceSecondary,
                    in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                )
            }

            Toggle(isOn: $enableSilentAutoLogin) {
                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                    Text("下线时后台静默自动登录")
                        .font(.body)
                    Text("关闭后仍可点击按钮一键自动登录")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            }
            .disabled(disabled)
            .padding(UjsSpacing.md)
            .background(
                UjsSemanticColors.surfaceSecondary,
                in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
            )

            Label("凭据仅经系统 Keychain 加密存于本机，不上传、不进日志或备份。", systemImage: "lock")
                .font(.footnote)
                .foregroundStyle(.secondary)
        }
    }
}

struct CampusAutoLoginSettingsSection: View {
    let autoLogin: CampusAutoLoginStatus
    let showFailureBanner: Bool
    let onSetAutoLoginEnabled: (Bool) -> Void
    let onOpenCredentialEditor: () -> Void
    let onClearCredentials: () -> Void

    @State private var confirmClear = false

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.md) {
            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                Label("自动登录与密码管理", systemImage: "lock.shield")
                    .font(.headline)
                    .foregroundStyle(.tint)
                if autoLogin.hasSavedCredentials && !autoLogin.savedStudentIdHint.isEmpty {
                    Text("已加密保存账号：\(autoLogin.savedStudentIdHint)")
                        .font(.footnote)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                }
            }

            if autoLogin.hasSavedCredentials {
                Toggle(
                    isOn: Binding(
                        get: { autoLogin.autoLoginEnabled },
                        set: { onSetAutoLoginEnabled($0) }
                    )
                ) {
                    VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                        Text("会话失效时后台静默自动登录")
                            .font(.body)
                        Text(autoLogin.autoLoginEnabled ? "被其他端踢下线时自动恢复连接" : "已关闭静默登录，仍保留已存密码用于一键登录")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                }
                .disabled(autoLogin.isAutoLoggingIn)

                if autoLogin.isAutoLoginPaused {
                    VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                        Label("后台自动重试已暂停", systemImage: "pause.circle.fill")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(UjsSemanticColors.warningTint)
                        Text(
                            autoLogin.lastFailure?.userMessage
                                ?? "为避免校园账号被锁，自动登录已暂停。请更新密码或手动登录一次以恢复。"
                        )
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(UjsSpacing.md)
                    .background(
                        UjsSemanticColors.warningTint.opacity(0.14),
                        in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                    )
                } else if showFailureBanner, let failure = autoLogin.lastFailure {
                    Text(failure.userMessage)
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(UjsSpacing.md)
                        .background(
                            UjsSemanticColors.surfaceTertiary,
                            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                        )
                }

                HStack(spacing: UjsSpacing.sm) {
                    Button {
                        onOpenCredentialEditor()
                    } label: {
                        Text("更新密码")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .buttonStyle(.bordered)
                    .buttonBorderShape(.capsule)
                    .disabled(autoLogin.isAutoLoggingIn)

                    Button(role: .destructive) {
                        confirmClear = true
                    } label: {
                        Text("删除已存密码")
                            .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                    }
                    .buttonStyle(.bordered)
                    .tint(UjsSemanticColors.dangerTint)
                    .buttonBorderShape(.capsule)
                    .disabled(autoLogin.isAutoLoggingIn)
                }
            } else {
                Text("因学校限制单端登录，保存学号与密码后，在其他设备登录导致本机下线时可自动恢复连接。")
                    .font(.footnote)
                    .foregroundStyle(.secondary)

                Button {
                    onOpenCredentialEditor()
                } label: {
                    Text("保存密码并开启自动登录")
                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                }
                .buttonStyle(.bordered)
                .buttonBorderShape(.capsule)
                .disabled(autoLogin.isAutoLoggingIn)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(UjsSpacing.lg)
        .background(
            UjsSemanticColors.surfaceSecondary,
            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
        )
        .alert("删除已保存的密码？", isPresented: $confirmClear) {
            Button("取消", role: .cancel) {}
            Button("删除密码", role: .destructive) {
                onClearCredentials()
            }
        } message: {
            Text("将从系统 Keychain 中彻底清除已保存的学号与密码并关闭自动登录，不影响当前已登录会话与本地课表。")
        }
    }
}

struct TodayCampusSessionRecoveryCardView: View {
    let autoLogin: CampusAutoLoginStatus
    var signedOutNotice: String? = nil
    let onTriggerAutoLogin: () -> Void
    let onLogin: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.md) {
            Label(
                titleText,
                systemImage: autoLogin.isAutoLoggingIn
                    ? "arrow.triangle.2.circlepath"
                    : "exclamationmark.triangle"
            )
            .font(.headline)
            .foregroundStyle(autoLogin.isAutoLoginPaused ? UjsSemanticColors.warningTint : Color.accentColor)

            if autoLogin.isAutoLoggingIn {
                HStack(spacing: UjsSpacing.sm) {
                    ProgressView()
                    Text("本地课表与缓存数据已安全保留，正在尝试自动重新连接。")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            } else {
                Text(recoveryDescription)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)

                HStack(spacing: UjsSpacing.sm) {
                    if autoLogin.hasSavedCredentials {
                        Button(action: onTriggerAutoLogin) {
                            Text("一键自动登录")
                                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                        }
                        .ujsGlassButton(prominent: true)

                        Button(action: onLogin) {
                            Text("手动登录")
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .ujsGlassButton(prominent: false)
                    } else {
                        Button(action: onLogin) {
                            Text("重新连接")
                                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                        }
                        .ujsGlassButton(prominent: true)
                    }
                }
            }
        }
        .dashboardCard()
    }

    private var titleText: String {
        if autoLogin.isAutoLoggingIn { return "正在自动恢复校园连接…" }
        if autoLogin.isAutoLoginPaused { return "自动登录已暂停" }
        if autoLogin.sessionKickedOut { return "校园会话已下线" }
        return "当前线路未连接"
    }

    private var recoveryDescription: String {
        if let failure = autoLogin.lastFailure?.userMessage, !failure.isEmpty {
            if autoLogin.sessionKickedOut && !failure.contains("本地数据") {
                return "\(failure) 本地课表与缓存数据未丢失。"
            }
            return failure
        }
        if autoLogin.sessionKickedOut {
            return signedOutNotice ?? CampusAutoLoginPresentation.expiredNoticeFallback
        }
        return signedOutNotice ?? "当前网络线路尚未连接，可切换线路或重新连接。"
    }
}
