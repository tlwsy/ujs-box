import SwiftUI
import UIKit
import WebKit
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

    @State private var uiState: CampusAuthUiState?
    @State private var studentId = ""
    @State private var password = ""
    @State private var rememberAccount = true
    @State private var captchaCode = ""
    @State private var showCaptchaPasswordField = false
    @State private var captchaReloadNonce = 0
    @State private var captchaImage: UIImage?
    @State private var activeWebLogin: WebLoginPresentation?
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
                                UjsErrorStateView(error: err.error) {
                                    feedbackTrigger += 1
                                    session.campusAuthViewModel.onEvent(event: CampusAuthUiEventRefreshSession.shared)
                                }
                                Button {
                                    feedbackTrigger += 1
                                    session.campusAuthViewModel.onEvent(
                                        event: CampusAuthUiEventOpenWebLogin(
                                            studentId: studentId.trimmingCharacters(in: .whitespacesAndNewlines),
                                            rememberAccount: rememberAccount
                                        )
                                    )
                                } label: {
                                    Text("改用网页认证登录（滑动验证）")
                                        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
                                }
                                .buttonStyle(.bordered)
                                .buttonBorderShape(.capsule)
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
        .fullScreenCover(item: $activeWebLogin) { item in
            CampusInteractiveWebLoginSheet(
                challenge: item.challenge,
                campusSessionClient: session.container.campusSessionClient,
                onComplete: { landingUrl, capturedCookies in
                    activeWebLogin = nil
                    let activeId = item.challenge.studentId.isEmpty ? studentId : item.challenge.studentId
                    session.campusAuthViewModel.onEvent(
                        event: CampusAuthUiEventCompleteWebLogin(
                            studentId: activeId.trimmingCharacters(in: .whitespacesAndNewlines),
                            rememberAccount: rememberAccount,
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

            Button {
                feedbackTrigger += 1
                session.campusAuthViewModel.onEvent(
                    event: CampusAuthUiEventOpenWebLogin(
                        studentId: studentId.trimmingCharacters(in: .whitespacesAndNewlines),
                        rememberAccount: rememberAccount
                    )
                )
            } label: {
                Text("网页认证登录（支持滑动验证）")
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
            }
            .buttonStyle(.bordered)
            .buttonBorderShape(.capsule)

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
            .buttonStyle(.borderedProminent)
            .buttonBorderShape(.capsule)

            Button {
                feedbackTrigger += 1
                session.campusAuthViewModel.onEvent(event: CampusAuthUiEventCancelWebLogin.shared)
            } label: {
                Text("取消")
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
            }
            .buttonStyle(.bordered)
            .buttonBorderShape(.capsule)
        }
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
            activeWebLogin = nil
        case .authenticated:
            password = ""
            showCaptchaPasswordField = false
            captchaCode = ""
            activeWebLogin = nil
        case .captchaRequired(let challenge):
            if studentId.isEmpty && !challenge.studentId.isEmpty {
                studentId = challenge.studentId
            }
            showCaptchaPasswordField = password.isEmpty
            captchaCode = ""
            activeWebLogin = nil
        case .webLoginRequired(let page):
            if studentId.isEmpty && !page.studentId.isEmpty {
                studentId = page.studentId
            }
            password = ""
            captchaCode = ""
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

private struct CampusInteractiveWebLoginSheet: View {
    let challenge: CampusAuthUiStateWebLoginRequired
    let campusSessionClient: CampusSessionClient
    let onComplete: (String, [SyncedWebCookie]) -> Void
    let onCancel: () -> Void

    @State private var blockedNotice: String?
    @State private var webViewRef: WKWebView?
    @State private var currentUrl: String
    @State private var hasSubmitted = false

    init(
        challenge: CampusAuthUiStateWebLoginRequired,
        campusSessionClient: CampusSessionClient,
        onComplete: @escaping (String, [SyncedWebCookie]) -> Void,
        onCancel: @escaping () -> Void
    ) {
        self.challenge = challenge
        self.campusSessionClient = campusSessionClient
        self.onComplete = onComplete
        self.onCancel = onCancel
        _currentUrl = State(initialValue: challenge.loginUrl)
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                Text("请在官方页面输入账号密码并拖动滑块完成验证；验证通过后会自动同步会话，若未自动结束可点右上角「完成同步」。")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, UjsSpacing.lg)
                    .padding(.vertical, UjsSpacing.sm)
                    .background(UjsSemanticColors.surfaceSecondary)

                if let blockedNotice {
                    Text(blockedNotice)
                        .font(.footnote)
                        .foregroundStyle(UjsSemanticColors.warningTint)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.horizontal, UjsSpacing.lg)
                        .padding(.vertical, UjsSpacing.sm)
                        .background(UjsSemanticColors.surfaceSecondary)
                }

                CampusInteractiveWebLoginRepresentable(
                    challenge: challenge,
                    campusSessionClient: campusSessionClient,
                    onWebViewReady: { webViewRef = $0 },
                    onCurrentUrlChange: { currentUrl = $0 },
                    onBlockedChange: { blockedNotice = $0 },
                    onComplete: { landing, cookies in
                        guard !hasSubmitted else { return }
                        hasSubmitted = true
                        onComplete(landing, cookies)
                    }
                )
            }
            .navigationTitle("统一身份认证（滑动验证）")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button {
                        onCancel()
                    } label: {
                        Text("取消")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button {
                        Task { @MainActor in
                            await submitNativeCookies()
                        }
                    } label: {
                        Text("完成同步")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                    .disabled(hasSubmitted)
                }
            }
        }
    }

    @MainActor
    private func submitNativeCookies() async {
        guard !hasSubmitted else { return }
        hasSubmitted = true
        let store = webViewRef?.configuration.websiteDataStore.httpCookieStore
        let nativeCookies = await store?.allCookies() ?? []
        let synced = mapNativeCampusCookies(nativeCookies)
        let landing = sanitizeCampusLandingUrl(
            currentUrl,
            fallbackLoginUrl: challenge.loginUrl,
            campusSessionClient: campusSessionClient
        )
        onComplete(landing, synced)
    }
}

private struct CampusInteractiveWebLoginRepresentable: UIViewRepresentable {
    let challenge: CampusAuthUiStateWebLoginRequired
    let campusSessionClient: CampusSessionClient
    let onWebViewReady: (WKWebView) -> Void
    let onCurrentUrlChange: (String) -> Void
    let onBlockedChange: (String?) -> Void
    let onComplete: (String, [SyncedWebCookie]) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(
            challenge: challenge,
            campusSessionClient: campusSessionClient,
            onCurrentUrlChange: onCurrentUrlChange,
            onBlockedChange: onBlockedChange,
            onComplete: onComplete
        )
    }

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        config.websiteDataStore = .nonPersistent()
        config.defaultWebpagePreferences.allowsContentJavaScript = true

        let webView = WKWebView(frame: .zero, configuration: config)
        webView.navigationDelegate = context.coordinator
        onWebViewReady(webView)
        context.coordinator.startLoading(in: webView)
        return webView
    }

    func updateUIView(_ webView: WKWebView, context: Context) {
        onWebViewReady(webView)
    }

    static func dismantleUIView(_ webView: WKWebView, coordinator: Coordinator) {
        coordinator.cleanup(webView: webView)
    }

    @MainActor
    final class Coordinator: NSObject, WKNavigationDelegate {
        private let challenge: CampusAuthUiStateWebLoginRequired
        private let campusSessionClient: CampusSessionClient
        private let onCurrentUrlChange: (String) -> Void
        private let onBlockedChange: (String?) -> Void
        private let onComplete: (String, [SyncedWebCookie]) -> Void
        private var started = false
        private var autoSubmitted = false
        private var loadTask: Task<Void, Never>?
        private var cookieCheckTask: Task<Void, Never>?

        init(
            challenge: CampusAuthUiStateWebLoginRequired,
            campusSessionClient: CampusSessionClient,
            onCurrentUrlChange: @escaping (String) -> Void,
            onBlockedChange: @escaping (String?) -> Void,
            onComplete: @escaping (String, [SyncedWebCookie]) -> Void
        ) {
            self.challenge = challenge
            self.campusSessionClient = campusSessionClient
            self.onCurrentUrlChange = onCurrentUrlChange
            self.onBlockedChange = onBlockedChange
            self.onComplete = onComplete
        }

        func startLoading(in webView: WKWebView) {
            guard !started else { return }
            started = true
            loadTask?.cancel()
            loadTask = Task { @MainActor in
                let store = webView.configuration.websiteDataStore
                await store.removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast)
                guard !Task.isCancelled else { return }
                guard let url = URL(string: challenge.loginUrl) else {
                    onBlockedChange("无效的学校认证页面地址")
                    return
                }
                webView.load(URLRequest(url: url))
            }
        }

        func cleanup(webView: WKWebView) {
            loadTask?.cancel()
            loadTask = nil
            cookieCheckTask?.cancel()
            cookieCheckTask = nil
            webView.stopLoading()
            webView.navigationDelegate = nil
            let store = webView.configuration.websiteDataStore
            Task { @MainActor in
                await store.removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast)
            }
        }

        func webView(
            _ webView: WKWebView,
            decidePolicyFor navigationAction: WKNavigationAction
        ) async -> WKNavigationActionPolicy {
            guard let candidate = navigationAction.request.url?.absoluteString else {
                onBlockedChange("已拦截空目标链接")
                return .cancel
            }
            if (try? campusSessionClient.resolveTargetUrl(campusUrl: candidate)) != nil {
                onBlockedChange(nil)
                return .allow
            }
            onBlockedChange("已拦截非校内目标链接，仅允许校内 HTTPS 服务、直连 ehall.ujs.edu.cn 或有效 WebVPN 网关地址")
            return .cancel
        }

        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
            guard let landed = webView.url?.absoluteString, !landed.isEmpty else { return }
            onCurrentUrlChange(landed)
            guard !autoSubmitted else { return }

            let cookieStore = webView.configuration.websiteDataStore.httpCookieStore
            cookieCheckTask?.cancel()
            cookieCheckTask = Task { @MainActor in
                let nativeCookies = await cookieStore.allCookies()
                guard !Task.isCancelled else { return }
                let synced = mapNativeCampusCookies(nativeCookies)
                let onLoginPage = landed.localizedCaseInsensitiveContains("/cas/login")
                let hasVerifiedGrant: Bool
                if challenge.viaWebVpn {
                    hasVerifiedGrant = synced.contains { $0.domain == "webvpn.ujs.edu.cn" } && !onLoginPage
                } else {
                    hasVerifiedGrant = synced.contains {
                        $0.name.caseInsensitiveCompare("CASTGC") == .orderedSame && !$0.value.isEmpty
                    } || (!synced.isEmpty && !onLoginPage)
                }
                if hasVerifiedGrant && !autoSubmitted {
                    autoSubmitted = true
                    let sanitized = sanitizeCampusLandingUrl(
                        landed,
                        fallbackLoginUrl: challenge.loginUrl,
                        campusSessionClient: campusSessionClient
                    )
                    onComplete(sanitized, synced)
                }
            }
        }
    }
}

private func sanitizeCampusLandingUrl(
    _ currentUrl: String,
    fallbackLoginUrl: String,
    campusSessionClient: CampusSessionClient
) -> String {
    if (try? campusSessionClient.resolveTargetUrl(campusUrl: currentUrl)) != nil {
        return currentUrl
    }
    return fallbackLoginUrl
}

private func mapNativeCampusCookies(_ cookies: [HTTPCookie]) -> [SyncedWebCookie] {
    cookies.compactMap { cookie in
        let rawDomain = cookie.domain.lowercased()
        let domain = rawDomain.hasPrefix(".") ? String(rawDomain.dropFirst()) : rawDomain
        guard (domain == "ujs.edu.cn" || domain.hasSuffix(".ujs.edu.cn")),
              !cookie.value.isEmpty else {
            return nil
        }
        return SyncedWebCookie(
            name: cookie.name,
            value: cookie.value,
            domain: domain,
            path: cookie.path.isEmpty ? "/" : cookie.path,
            secure: cookie.isSecure,
            httpOnly: cookie.isHTTPOnly
        )
    }
}
