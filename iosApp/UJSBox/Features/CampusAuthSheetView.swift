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
                                UjsErrorStateView(error: err.error, retryLabel: "重新打开网页认证登录") {
                                    feedbackTrigger += 1
                                    session.campusAuthViewModel.onEvent(
                                        event: CampusAuthUiEventOpenWebLogin(
                                            studentId: "",
                                            rememberAccount: true
                                        )
                                    )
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
        .fullScreenCover(item: $activeWebLogin) { item in
            CampusInteractiveWebLoginSheet(
                challenge: item.challenge,
                campusSessionClient: session.container.campusSessionClient,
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

            Text("江苏大学统一身份认证采用滑动验证，请在官方网页中完成登录与滑块验证，成功后自动同步会话。")
                .font(.body)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(UjsSpacing.lg)
                .background(
                    UjsSemanticColors.surfaceSecondary,
                    in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                )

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
            .buttonStyle(.borderedProminent)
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
            Text(challenge.message.isEmpty ? "统一身份认证需要交互验证，请在官方认证页面完成登录。" : challenge.message)
                .font(.body)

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
            .buttonStyle(.borderedProminent)
            .buttonBorderShape(.capsule)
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

            Text("退出将清除校内凭据、Cookie 与本机课表绑定（切换校内账号前请先退出），不影响第三方生活服务。")
                .font(.footnote)
                .foregroundStyle(.secondary)
        }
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
                    hasVerifiedGrant = !onLoginPage &&
                        !landed.localizedCaseInsensitiveContains("/login") &&
                        synced.contains { $0.domain == "webvpn.ujs.edu.cn" && !$0.value.isEmpty }
                } else {
                    hasVerifiedGrant = !onLoginPage && synced.contains {
                        $0.name.caseInsensitiveCompare("CASTGC") == .orderedSame && !$0.value.isEmpty
                    }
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
