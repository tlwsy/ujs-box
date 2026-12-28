import SwiftUI
import WebKit
@preconcurrency import UJSBoxShared

private struct PortalLaunchItem: Identifiable {
    let id: String
    let plan: PortalLaunchPlan

    init(plan: PortalLaunchPlan) {
        self.id = "\(plan.serviceId)-\(plan.resolvedUrl)"
        self.plan = plan
    }
}

/// Portal failures belong to the web entries, never the native service directory.
struct PortalStatusView: View {
    @Environment(UjsSession.self) private var session
    var onLogin: (() -> Void)? = nil
    @State private var uiState: PortalUiState?

    var body: some View {
        VStack(spacing: 0) {
            if let current = uiState {
                switch onEnum(of: current) {
                case .loading:
                    UjsLoadingSkeletonView(count: 1)
                case .empty:
                    VStack(spacing: UjsSpacing.md) {
                        UjsEmptyStateView(
                            systemImage: "square.grid.2x2",
                            title: "校内门户入口未加载",
                            description: "请刷新后再打开校内网页。",
                            actionTitle: "刷新门户入口"
                        ) {
                            session.portalViewModel.onEvent(event: PortalUiEventRefresh.shared)
                        }
                        #if DEBUG
                        Button {
                            session.portalViewModel.onEvent(event: PortalUiEventDebugSetState(preset: .content))
                        } label: {
                            Text("预览门户服务")
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .ujsGlassButton(prominent: false)
                        #endif
                    }
                case .error(let err):
                    let isAuth: Bool = {
                        if case .authExpired = onEnum(of: err.error) { return onLogin != nil }
                        return false
                    }()
                    UjsErrorStateView(error: err.error, retryLabel: isAuth ? "重新登录" : "重试") {
                        if isAuth {
                            onLogin?()
                        } else {
                            session.portalViewModel.onEvent(event: PortalUiEventRefresh.shared)
                        }
                    }
                case .vpnConflict(let conflict):
                    UjsVpnConflictStateView(
                        error: conflict.error,
                        onRetry: {
                            session.portalViewModel.onEvent(event: PortalUiEventRetryAfterVpnConflict.shared)
                        },
                        onIgnoreAndContinue: {
                            session.portalViewModel.onEvent(event: PortalUiEventIgnoreVpnConflictAndRetry.shared)
                        }
                    )
                case .content:
                    EmptyView()
                }
            }
        }
        .task {
            for await next in session.portalViewModel.state {
                guard !Task.isCancelled else { return }
                uiState = next
            }
        }
    }
}

/// Both the Today shortcuts and the directory use one isolated browser presentation.
struct PortalPresenter: ViewModifier {
    @Environment(UjsSession.self) private var session
    @State private var activeLaunch: PortalLaunchItem?

    func body(content: Content) -> some View {
        content
            .task {
                for await pending in session.portalViewModel.activeLaunchPlan {
                    guard !Task.isCancelled else { return }
                    activeLaunch = pending.map(PortalLaunchItem.init)
                }
            }
            .fullScreenCover(item: $activeLaunch, onDismiss: {
                session.portalViewModel.onEvent(event: PortalUiEventDismissLaunchPlan.shared)
            }) { item in
                CampusPortalWebViewSheet(
                    plan: item.plan,
                    campusSessionClient: session.container.campusSessionClient
                ) {
                    session.portalViewModel.onEvent(event: PortalUiEventDismissLaunchPlan.shared)
                }
            }
    }
}

private struct CampusPortalWebViewSheet: View {
    @Environment(\.dismiss) private var dismiss
    let plan: PortalLaunchPlan
    let campusSessionClient: CampusSessionClient
    let onClose: () -> Void

    @State private var blockedNotice: String?

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                if let blockedNotice {
                    Text(blockedNotice)
                        .font(.footnote)
                        .foregroundStyle(UjsSemanticColors.warningTint)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.horizontal, UjsSpacing.lg)
                        .padding(.vertical, UjsSpacing.sm)
                        .background(UjsSemanticColors.surfaceSecondary)
                }

                CampusPortalWebViewRepresentable(
                    plan: plan,
                    campusSessionClient: campusSessionClient,
                    onBlockedChange: { blockedNotice = $0 }
                )
            }
            .navigationTitle(plan.title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Text(plan.viaWebVpn ? "WebVPN 网关" : "校内直连")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button {
                        onClose()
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

private struct CampusPortalWebViewRepresentable: UIViewRepresentable {
    let plan: PortalLaunchPlan
    let campusSessionClient: CampusSessionClient
    let onBlockedChange: (String?) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(campusSessionClient: campusSessionClient, onBlockedChange: onBlockedChange)
    }

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        config.websiteDataStore = .nonPersistent()
        config.defaultWebpagePreferences.allowsContentJavaScript = true
        CampusAuthWebPolicy.applySafariCompatibleUserAgent(to: config)

        let webView = WKWebView(frame: .zero, configuration: config)
        webView.navigationDelegate = context.coordinator
        context.coordinator.startLoading(plan: plan, in: webView)
        return webView
    }

    func updateUIView(_ webView: WKWebView, context: Context) {
        context.coordinator.startLoading(plan: plan, in: webView)
    }

    static func dismantleUIView(_ webView: WKWebView, coordinator: Coordinator) {
        coordinator.cleanup(webView: webView)
    }

    @MainActor
    final class Coordinator: NSObject, WKNavigationDelegate {
        private let campusSessionClient: CampusSessionClient
        private let onBlockedChange: (String?) -> Void
        private var loadedKey: String?
        private var loadTask: Task<Void, Never>?

        init(campusSessionClient: CampusSessionClient, onBlockedChange: @escaping (String?) -> Void) {
            self.campusSessionClient = campusSessionClient
            self.onBlockedChange = onBlockedChange
        }

        func cleanup(webView: WKWebView) {
            cancelLoad()
            webView.stopLoading()
            webView.navigationDelegate = nil
            let store = webView.configuration.websiteDataStore
            Task { @MainActor in
                await store.removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast)
            }
        }

        private func cancelLoad() {
            loadTask?.cancel()
            loadTask = nil
        }

        func startLoading(plan: PortalLaunchPlan, in webView: WKWebView) {
            let key = "\(plan.serviceId)|\(plan.resolvedUrl)"
            guard loadedKey != key else { return }
            loadedKey = key
            loadTask?.cancel()

            loadTask = Task { @MainActor in
                guard let url = URL(string: plan.resolvedUrl) else {
                    onBlockedChange("无效的校内门户目标地址")
                    return
                }
                let store = webView.configuration.websiteDataStore
                await store.removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast)

                for cookie in plan.syncedCookies {
                    let origin = cookieOriginURL(for: cookie, fallback: url)
                    let header = formatHostOnlySetCookieHeader(cookie)
                    let parsed = HTTPCookie.cookies(withResponseHeaderFields: ["Set-Cookie": header], for: origin)
                    for item in parsed {
                        await store.httpCookieStore.setCookie(item)
                    }
                }
                guard !Task.isCancelled else { return }
                webView.load(URLRequest(url: url))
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
            } else {
                onBlockedChange("已拦截非校内目标链接，仅允许校内 HTTPS 服务、直连 ehall/jwxt.ujs.edu.cn 或有效 WebVPN 网关地址")
                return .cancel
            }
        }

        private func cookieOriginURL(for cookie: SyncedWebCookie, fallback: URL) -> URL {
            let host = cookie.domain
                .trimmingCharacters(in: CharacterSet(charactersIn: "."))
                .trimmingCharacters(in: .whitespacesAndNewlines)
            guard !host.isEmpty else { return fallback }
            let scheme = cookie.secure ? "https" : "http"
            let rawPath = cookie.path.isEmpty ? "/" : cookie.path
            let path = rawPath.hasPrefix("/") ? rawPath : "/\(rawPath)"
            return URL(string: "\(scheme)://\(host)\(path)") ?? fallback
        }

        private func formatHostOnlySetCookieHeader(_ cookie: SyncedWebCookie) -> String {
            var parts = ["\(cookie.name)=\(cookie.value)", "Path=\(cookie.path.isEmpty ? "/" : cookie.path)"]
            if cookie.secure { parts.append("Secure") }
            if cookie.httpOnly { parts.append("HttpOnly") }
            return parts.joined(separator: "; ")
        }
    }
}
