import SwiftUI
import WebKit
@preconcurrency import UJSBoxShared

struct ParcelIsolatedFallbackSheet: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var scenePhase
    let url: String
    let title: String

    var body: some View {
        NavigationStack {
            ZStack {
                ParcelIsolatedWebView(
                    mode: .maintenanceFallback,
                    identitySource: .taobao,
                    overrideUrl: url,
                    active: scenePhase == .active
                )

                // Hide fallback official identity page from app-switcher snapshots and lock screen.
                if scenePhase != .active {
                    VStack(spacing: UjsSpacing.sm) {
                        Image(systemName: "lock.shield")
                            .font(.largeTitle)
                            .foregroundStyle(.secondary)
                        Text("已隐藏官方取件页面")
                            .font(.headline)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .background(.ultraThinMaterial)
                }
            }
            .privacySensitive()
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button {
                        dismiss()
                    } label: {
                        Text("关闭")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                }
            }
        }
    }
}

/// Isolated official Taobao Login / Security Challenge modal sheet.
/// Automatically extracts isolated cookies and dismisses back to native UI as soon as login completes.
struct ParcelTaobaoAuthSheet: View {
    @Environment(\.dismiss) private var dismiss
    let initialUrl: String
    let title: String
    let onAuthenticated: ([ParcelSessionCookie]) -> Void

    @State private var reloadNonce = 0
    @State private var statusCopy = "请在淘宝官方页面完成登录或安全验证，完成后将自动返回原生页面"
    @State private var blockedNotice: String?
    @State private var completed = false

    private var safeUrl: String {
        ParcelWebPolicy.shared.isAllowedNavigationUrl(raw: initialUrl)
            ? initialUrl
            : ParcelWebPolicy.shared.TAOBAO_LOGIN_URL
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                Text(blockedNotice ?? statusCopy)
                    .font(.footnote)
                    .foregroundStyle(blockedNotice == nil ? .secondary : UjsSemanticColors.warningTint)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, UjsSpacing.lg)
                    .padding(.vertical, UjsSpacing.sm)
                    .background(UjsSemanticColors.surfaceSecondary)

                ParcelTaobaoAuthWebView(
                    targetUrl: safeUrl,
                    onBlockedNotice: { blockedNotice = $0 },
                    onStatusChange: { statusCopy = $0 },
                    onAuthenticated: { cookies in
                        guard !completed else { return }
                        completed = true
                        onAuthenticated(cookies)
                        dismiss()
                    }
                )
                .id("\(safeUrl)-\(reloadNonce)")
            }
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button {
                        dismiss()
                    } label: {
                        Text("关闭")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                }
                ToolbarItem(placement: .primaryAction) {
                    Button {
                        blockedNotice = nil
                        reloadNonce += 1
                    } label: {
                        Image(systemName: "arrow.clockwise")
                            .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                    }
                    .accessibilityLabel("刷新登录页")
                }
            }
        }
    }
}

private struct ParcelTaobaoAuthWebView: UIViewRepresentable {
    let targetUrl: String
    let onBlockedNotice: (String?) -> Void
    let onStatusChange: (String) -> Void
    let onAuthenticated: ([ParcelSessionCookie]) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(
            targetUrl: targetUrl,
            onBlockedNotice: onBlockedNotice,
            onStatusChange: onStatusChange,
            onAuthenticated: onAuthenticated
        )
    }

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        config.websiteDataStore = ParcelWebSessionStore.shared.makeDataStore()
        config.defaultWebpagePreferences.allowsContentJavaScript = true
        let webView = WKWebView(frame: .zero, configuration: config)
        webView.navigationDelegate = context.coordinator
        webView.uiDelegate = context.coordinator
        ParcelWebSessionStore.shared.register(webView)
        context.coordinator.attach(webView)
        return webView
    }

    func updateUIView(_ webView: WKWebView, context: Context) {}

    static func dismantleUIView(_ webView: WKWebView, coordinator: Coordinator) {
        coordinator.detach(webView)
    }

    @MainActor
    final class Coordinator: NSObject, WKNavigationDelegate, WKUIDelegate {
        private let targetUrl: String
        private let onBlockedNotice: (String?) -> Void
        private let onStatusChange: (String) -> Void
        private let onAuthenticated: ([ParcelSessionCookie]) -> Void
        private weak var webView: WKWebView?
        private var pollTask: Task<Void, Never>?
        private var completed = false

        init(
            targetUrl: String,
            onBlockedNotice: @escaping (String?) -> Void,
            onStatusChange: @escaping (String) -> Void,
            onAuthenticated: @escaping ([ParcelSessionCookie]) -> Void
        ) {
            self.targetUrl = targetUrl
            self.onBlockedNotice = onBlockedNotice
            self.onStatusChange = onStatusChange
            self.onAuthenticated = onAuthenticated
        }

        func attach(_ webView: WKWebView) {
            self.webView = webView
            if let url = URL(string: targetUrl) {
                webView.load(URLRequest(url: url))
            }
            pollTask = Task { @MainActor [weak self] in
                while let self, !Task.isCancelled, !self.completed {
                    try? await Task.sleep(nanoseconds: 900_000_000)
                    guard !Task.isCancelled, !self.completed else { break }
                    await self.checkAuthenticated(currentUrl: self.webView?.url?.absoluteString)
                }
            }
        }

        func detach(_ webView: WKWebView) {
            pollTask?.cancel()
            pollTask = nil
            ParcelWebSessionStore.shared.unregister(webView)
            webView.stopLoading()
            webView.navigationDelegate = nil
            webView.uiDelegate = nil
            self.webView = nil
        }

        private func checkAuthenticated(currentUrl: String?) async {
            guard !completed, let currentUrl, !currentUrl.isEmpty,
                  !ParcelWebPolicy.shared.isAuthOrChallengeUrl(raw: currentUrl) else { return }
            let cookies = await ParcelWebSessionStore.shared.extractIsolatedTaobaoCookies()
            if ParcelWebPolicy.shared.hasAuthenticatedTaobaoCookie(cookieNames: cookies.map { $0.name }) {
                completed = true
                pollTask?.cancel()
                onAuthenticated(cookies)
            }
        }

        func webView(
            _ webView: WKWebView,
            decidePolicyFor navigationAction: WKNavigationAction
        ) async -> WKNavigationActionPolicy {
            guard let candidate = navigationAction.request.url?.absoluteString else { return .cancel }
            let isMainFrame = navigationAction.targetFrame?.isMainFrame ?? true
            let trimmedLower = candidate.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            if trimmedLower == "javascript:void(0)" || trimmedLower == "javascript:void(0);" ||
                trimmedLower == "javascript:;" || trimmedLower == "javascript:" {
                return .cancel
            }
            if !isMainFrame {
                if trimmedLower == "about:blank" { return .allow }
                return ParcelWebPolicy.shared.classifyNavigation(raw: candidate) == .blockExternal ? .cancel : .allow
            }
            if let upgraded = ParcelWebPolicy.shared.upgradeAllowedHttpUrl(raw: candidate),
               let upgradedUrl = URL(string: upgraded) {
                onBlockedNotice(nil)
                webView.load(URLRequest(url: upgradedUrl))
                return .cancel
            }
            if ParcelWebPolicy.shared.classifyNavigation(raw: candidate) == .blockExternal {
                onBlockedNotice(ParcelWebPolicy.shared.formatBlockedNotice(raw: candidate))
                return .cancel
            }
            let isGet = (navigationAction.request.httpMethod ?? "GET").uppercased() == "GET"
            if isMainFrame && navigationAction.navigationType == .linkActivated && isGet {
                webView.load(navigationAction.request)
                return .cancel
            }
            return .allow
        }

        func webView(_ webView: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
            onBlockedNotice(nil)
            let url = webView.url?.absoluteString ?? ""
            if ParcelWebPolicy.shared.isAuthOrChallengeUrl(raw: url) {
                onStatusChange("请完成淘宝官方登录或安全验证，完成后将自动返回")
            } else {
                onStatusChange("正在确认淘宝授权状态…")
            }
        }

        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
            let url = webView.url?.absoluteString
            guard let url, !ParcelWebPolicy.shared.isAuthOrChallengeUrl(raw: url) else { return }
            Task { @MainActor [weak self] in
                try? await Task.sleep(nanoseconds: 600_000_000)
                guard let self, !self.completed else { return }
                await self.checkAuthenticated(currentUrl: self.webView?.url?.absoluteString ?? url)
            }
        }

        func webView(
            _ webView: WKWebView,
            createWebViewWith configuration: WKWebViewConfiguration,
            for navigationAction: WKNavigationAction,
            windowFeatures: WKWindowFeatures
        ) -> WKWebView? {
            let isGet = (navigationAction.request.httpMethod ?? "GET").uppercased() == "GET"
            if isGet, let url = navigationAction.request.url {
                let raw = url.absoluteString
                let trimmedLower = raw.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
                if trimmedLower == "javascript:void(0)" || trimmedLower == "javascript:void(0);" ||
                    trimmedLower == "javascript:;" || trimmedLower == "javascript:" || trimmedLower == "about:blank" {
                    return nil
                }
                if let upgraded = ParcelWebPolicy.shared.upgradeAllowedHttpUrl(raw: raw),
                   let upgradedUrl = URL(string: upgraded) {
                    webView.load(URLRequest(url: upgradedUrl))
                } else if ParcelWebPolicy.shared.classifyNavigation(raw: raw) != .blockExternal {
                    webView.load(URLRequest(url: url))
                } else {
                    onBlockedNotice(ParcelWebPolicy.shared.formatBlockedNotice(raw: raw))
                }
            } else {
                onBlockedNotice("已拦截非淘宝官方弹窗跳转")
            }
            return nil
        }
    }
}
