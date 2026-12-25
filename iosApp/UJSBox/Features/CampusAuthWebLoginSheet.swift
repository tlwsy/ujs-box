import SwiftUI
import UIKit
import WebKit
@preconcurrency import UJSBoxShared

struct CampusInteractiveWebLoginSheet: View {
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
        let synced = CampusAuthWebPolicy.mapNativeCookies(nativeCookies)
        let landing = CampusAuthWebPolicy.sanitizeLandingUrl(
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
        CampusAuthWebPolicy.applySafariCompatibleUserAgent(to: config)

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
                let synced = CampusAuthWebPolicy.mapNativeCookies(nativeCookies)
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
                    let sanitized = CampusAuthWebPolicy.sanitizeLandingUrl(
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
