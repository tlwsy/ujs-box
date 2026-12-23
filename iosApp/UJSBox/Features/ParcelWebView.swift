import Foundation
import SwiftUI
import WebKit
@preconcurrency import UJSBoxShared

/// Dedicated persistent WKWebsiteDataStore isolated from `.default()` and Campus Portal's `.nonPersistent()`.
/// Tracks live parcel WKWebViews and shares view-independent cleanup tasks per (ParcelViewModel, token).
@MainActor
final class ParcelWebSessionStore {
    static let shared = ParcelWebSessionStore()
    static let identifier = UUID(uuidString: "A91D4F0C-7B2E-4E19-8D42-5C8B3E6A10F4")!

    private final class ModelTokenTasks {
        var tasks: [Int64: Task<(Bool, String?), Never>] = [:]
    }

    private let liveWebViews = NSHashTable<WKWebView>.weakObjects()
    private let tasksByModel = NSMapTable<ParcelViewModel, ModelTokenTasks>.weakToStrongObjects()
    private var activeClearTask: Task<(Bool, String?), Never>?

    private init() {}

    func makeDataStore() -> WKWebsiteDataStore {
        WKWebsiteDataStore(forIdentifier: Self.identifier)
    }

    func register(_ webView: WKWebView) {
        liveWebViews.add(webView)
    }

    func unregister(_ webView: WKWebView) {
        liveWebViews.remove(webView)
    }

    /// Reads session cookies ONLY from the isolated named WKWebsiteDataStore for allowlisted
    /// Taobao/Cainiao domains. Never reads `.default()` or `HTTPCookieStorage.shared`, and never logs values.
    func extractIsolatedTaobaoCookies() async -> [ParcelSessionCookie] {
        let store = WKWebsiteDataStore(forIdentifier: Self.identifier)
        let cookies = await store.httpCookieStore.allCookies()
        var dedup: [String: ParcelSessionCookie] = [:]
        for cookie in cookies {
            let normalizedDomain = cookie.domain.trimmingCharacters(in: .whitespacesAndNewlines)
                .trimmingCharacters(in: CharacterSet(charactersIn: "."))
                .lowercased()
            let allowed = normalizedDomain == "taobao.com" || normalizedDomain.hasSuffix(".taobao.com") ||
                normalizedDomain == "cainiao.com" || normalizedDomain.hasSuffix(".cainiao.com")
            guard allowed, !cookie.name.isEmpty, !cookie.value.isEmpty else { continue }
            let expiresMillis: Int64 = cookie.expiresDate.flatMap { date in
                let ms = date.timeIntervalSince1970 * 1000.0
                guard ms.isFinite, ms > 0, ms < Double(Int64.max / 2) else { return nil }
                return Int64(ms)
            } ?? 0
            let mapped = ParcelSessionCookie(
                name: cookie.name,
                value: cookie.value,
                domain: cookie.domain,
                path: cookie.path.isEmpty ? "/" : cookie.path,
                secure: cookie.isSecure,
                httpOnly: cookie.isHTTPOnly,
                expiresEpochMillis: expiresMillis
            )
            dedup["\(normalizedDomain)|\(cookie.name)"] = mapped
        }
        return Array(dedup.values)
    }

    /// Starts or reuses the view-independent cleanup task for `(model, token)` and always completes
    /// the ViewModel even if the view disappears while cleanup is running.
    func requestLogoutCleanup(for model: ParcelViewModel, token: Int64) {
        guard token != 0 else { return }
        let bucket: ModelTokenTasks
        if let existing = tasksByModel.object(forKey: model) {
            bucket = existing
        } else {
            let created = ModelTokenTasks()
            tasksByModel.setObject(created, forKey: model)
            bucket = created
        }

        let sharedTask: Task<(Bool, String?), Never>
        if let existingTask = bucket.tasks[token] {
            sharedTask = existingTask
        } else {
            // Prune stale tokens for this model while preserving the current token's shared result.
            bucket.tasks = [:]
            let createdTask = Task { @MainActor [weak self] () -> (Bool, String?) in
                guard let self else { return (false, "清理官方网页会话失败，请重试") }
                return await self.runSerializedClear()
            }
            bucket.tasks[token] = createdTask
            sharedTask = createdTask
        }

        Task { @MainActor [weak model] in
            let (success, message) = await sharedTask.value
            model?.onEvent(event: ParcelUiEventCompleteLogoutOfficialSession(
                token: token,
                success: success,
                message: message
            ))
        }
    }

    private func runSerializedClear() async -> (Bool, String?) {
        if let existing = activeClearTask {
            _ = await existing.value
        }

        let task = Task { @MainActor [weak self] () -> (Bool, String?) in
            guard let self else { return (false, "清理官方网页会话失败，请重试") }
            for webView in self.liveWebViews.allObjects {
                webView.stopLoading()
                webView.navigationDelegate = nil
                webView.uiDelegate = nil
            }
            self.liveWebViews.removeAllObjects()

            // Allow SwiftUI unmount/deallocation of active WKWebViews before removing the persistent store.
            try? await Task.sleep(nanoseconds: 120_000_000)

            do {
                let store = WKWebsiteDataStore(forIdentifier: Self.identifier)
                await store.removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast)
            }

            // Retry removal once if WebKit is still finishing asynchronous WebView teardown.
            var lastError: Error?
            for attempt in 0..<2 {
                if attempt > 0 {
                    try? await Task.sleep(nanoseconds: 180_000_000)
                }
                do {
                    try await WKWebsiteDataStore.remove(forIdentifier: Self.identifier)
                    return (true, nil)
                } catch {
                    lastError = error
                }
            }
            _ = lastError
            return (false, "清理官方网页会话失败，请重试")
        }
        activeClearTask = task
        let result = await task.value
        activeClearTask = nil
        return result
    }
}

enum ParcelWebMode: Equatable {
    case identity
    case officialParcels
    case maintenanceFallback
}

struct ParcelIsolatedWebView: View {
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    let mode: ParcelWebMode
    let identitySource: ParcelIdentitySource
    var overrideUrl: String? = nil
    var refreshToken: Int = 0
    var active: Bool = true
    var onReportPhase: (ParcelWebSessionPhase, String?) -> Void = { _, _ in }
    var onReportScanVisibility: (Bool) -> Void = { _ in }
    var onSessionReadyCookies: ([ParcelSessionCookie]) -> Void = { _ in }

    @State private var blockedNotice: String?
    @State private var lastPhase: ParcelWebSessionPhase = .idle
    @State private var reloadNonce = 0

    private var targetUrl: String {
        switch mode {
        case .identity:
            switch identitySource {
            case .taobao: ParcelWebPolicy.shared.TAOBAO_IDENTITY_URL
            case .cainiao: ParcelWebPolicy.shared.CAINIAO_IDENTITY_URL
            }
        case .officialParcels:
            if let overrideUrl, ParcelWebPolicy.shared.isAllowedNavigationUrl(raw: overrideUrl) {
                overrideUrl
            } else {
                ParcelWebPolicy.shared.TAOBAO_PARCELS_URL
            }
        case .maintenanceFallback:
            if let overrideUrl, ParcelWebPolicy.shared.isAllowedNavigationUrl(raw: overrideUrl) {
                overrideUrl
            } else {
                ParcelWebPolicy.shared.TAOBAO_IDENTITY_URL
            }
        }
    }

    var body: some View {
        VStack(spacing: 0) {
            if let blockedNotice {
                HStack(spacing: UjsSpacing.sm) {
                    Text(blockedNotice)
                        .font(.footnote)
                        .foregroundStyle(UjsSemanticColors.warningTint)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    Button {
                        self.blockedNotice = nil
                    } label: {
                        Image(systemName: "xmark")
                            .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("关闭提示")
                }
                .padding(.leading, UjsSpacing.lg)
                .padding(.trailing, UjsSpacing.xs)
                .background(UjsSemanticColors.surfaceSecondary)
            }

            ZStack {
                ParcelWKWebViewRepresentable(
                    mode: mode,
                    identitySource: identitySource,
                    targetUrl: targetUrl,
                    isDark: colorScheme == .dark,
                    reducedMotion: reduceMotion,
                    refreshToken: refreshToken,
                    active: active,
                    onBlockedNotice: { blockedNotice = $0 },
                    onPhaseChange: { phase, message in
                        lastPhase = phase
                        onReportPhase(phase, message)
                    },
                    onScanVisibilityChange: onScanVisibilityChange,
                    onSessionReadyCookies: onSessionReadyCookies
                )
                .id("\(targetUrl)-\(reloadNonce)")

                if lastPhase == .error && mode != .maintenanceFallback {
                    UjsEmptyStateView(
                        systemImage: "exclamationmark.triangle",
                        title: "官方页面暂不可用",
                        description: "请检查网络连接后重试；若持续异常，可先查看或手动录入本机取件码。",
                        actionTitle: "重新加载"
                    ) {
                        blockedNotice = nil
                        lastPhase = .loading
                        reloadNonce += 1
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .background(Color(.systemBackground))
                }
            }
        }
    }
}

private struct ParcelWKWebViewRepresentable: UIViewRepresentable {
    let mode: ParcelWebMode
    let identitySource: ParcelIdentitySource
    let targetUrl: String
    let isDark: Bool
    let reducedMotion: Bool
    let refreshToken: Int
    let active: Bool
    let onBlockedNotice: (String?) -> Void
    let onPhaseChange: (ParcelWebSessionPhase, String?) -> Void
    let onScanVisibilityChange: (Bool) -> Void
    let onSessionReadyCookies: ([ParcelSessionCookie]) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(
            mode: mode,
            identitySource: identitySource,
            targetUrl: targetUrl,
            isDark: isDark,
            reducedMotion: reducedMotion,
            onBlockedNotice: onBlockedNotice,
            onPhaseChange: onPhaseChange,
            onScanVisibilityChange: onScanVisibilityChange,
            onSessionReadyCookies: onSessionReadyCookies
        )
    }

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        config.websiteDataStore = ParcelWebSessionStore.shared.makeDataStore()
        config.defaultWebpagePreferences.allowsContentJavaScript = true

        let webView = WKWebView(frame: .zero, configuration: config)
        webView.navigationDelegate = context.coordinator
        webView.uiDelegate = context.coordinator
        webView.isOpaque = false
        webView.backgroundColor = .clear
        ParcelWebSessionStore.shared.register(webView)
        context.coordinator.attach(webView: webView, active: active, refreshToken: refreshToken)
        return webView
    }

    func updateUIView(_ webView: WKWebView, context: Context) {
        context.coordinator.update(
            webView: webView,
            isDark: isDark,
            reducedMotion: reducedMotion,
            refreshToken: refreshToken,
            active: active
        )
    }

    static func dismantleUIView(_ webView: WKWebView, coordinator: Coordinator) {
        coordinator.detach(webView: webView)
    }

    @MainActor
    final class Coordinator: NSObject, WKNavigationDelegate, WKUIDelegate {
        private let mode: ParcelWebMode
        private let identitySource: ParcelIdentitySource
        private let targetUrl: String
        private var isDark: Bool
        private var reducedMotion: Bool
        private let onBlockedNotice: (String?) -> Void
        private let onPhaseChange: (ParcelWebSessionPhase, String?) -> Void
        private let onScanVisibilityChange: (Bool) -> Void
        private let onSessionReadyCookies: ([ParcelSessionCookie]) -> Void

        private weak var webView: WKWebView?
        private weak var activeNavigation: WKNavigation?
        private var generation: Int = 0
        private var lastAppliedRefresh: Int = 0
        private var lastPhase: ParcelWebSessionPhase = .idle
        private var active: Bool = false
        private var errorLocked: Bool = false
        private var renderTerminated: Bool = false
        private var cookiesDispatchedForSession: Bool = false
        private var loadingSince: Date?
        private var probeTask: Task<Void, Never>?

        init(
            mode: ParcelWebMode,
            identitySource: ParcelIdentitySource,
            targetUrl: String,
            isDark: Bool,
            reducedMotion: Bool,
            onBlockedNotice: @escaping (String?) -> Void,
            onPhaseChange: @escaping (ParcelWebSessionPhase, String?) -> Void,
            onScanVisibilityChange: @escaping (Bool) -> Void,
            onSessionReadyCookies: @escaping ([ParcelSessionCookie]) -> Void
        ) {
            self.mode = mode
            self.identitySource = identitySource
            self.targetUrl = targetUrl
            self.isDark = isDark
            self.reducedMotion = reducedMotion
            self.onBlockedNotice = onBlockedNotice
            self.onPhaseChange = onPhaseChange
            self.onScanVisibilityChange = onScanVisibilityChange
            self.onSessionReadyCookies = onSessionReadyCookies
        }

        func attach(webView: WKWebView, active: Bool, refreshToken: Int) {
            self.webView = webView
            self.active = active
            self.lastAppliedRefresh = refreshToken
            loadTarget(in: webView)
            syncProbeLoop()
        }

        func update(
            webView: WKWebView,
            isDark: Bool,
            reducedMotion: Bool,
            refreshToken: Int,
            active: Bool
        ) {
            guard self.webView === webView else { return }
            let wasActive = self.active
            let appearanceChanged = self.isDark != isDark || self.reducedMotion != reducedMotion
            self.isDark = isDark
            self.reducedMotion = reducedMotion
            self.active = active

            if wasActive && !active {
                // Invalidate in-flight callbacks and consecutive loading timer on background/inactive transition.
                generation += 1
                loadingSince = nil
                probeTask?.cancel()
                probeTask = nil
                if mode == .identity {
                    onScanVisibilityChange(false)
                }
                return
            }

            if !wasActive && active && renderTerminated {
                errorLocked = true
                lastPhase = .error
                onPhaseChange(.error, "网页组件已停止，请点击重新加载")
                if mode == .identity { onScanVisibilityChange(false) }
                return
            }

            if refreshToken != lastAppliedRefresh {
                lastAppliedRefresh = refreshToken
                onBlockedNotice(nil)
                if mode == .identity, lastPhase == .ready, !errorLocked, !renderTerminated,
                   matchesEntry(webView.url?.absoluteString) {
                    webView.evaluateJavaScript("window.__ujsboxParcelRefresh && window.__ujsboxParcelRefresh();")
                } else {
                    loadTarget(in: webView)
                }
            } else if appearanceChanged, active, !errorLocked, !renderTerminated {
                // Restart the probe loop immediately so appearance changes apply without untracked tasks.
                probeTask?.cancel()
                probeTask = nil
            }

            syncProbeLoop()
        }

        func detach(webView: WKWebView) {
            generation += 1
            active = false
            activeNavigation = nil
            loadingSince = nil
            probeTask?.cancel()
            probeTask = nil
            if mode == .identity {
                onScanVisibilityChange(false)
            }
            ParcelWebSessionStore.shared.unregister(webView)
            webView.stopLoading()
            webView.navigationDelegate = nil
            webView.uiDelegate = nil
            self.webView = nil
        }

        private func loadTarget(in webView: WKWebView) {
            generation += 1
            let token = generation
            errorLocked = false
            renderTerminated = false
            guard ParcelWebPolicy.shared.classifyNavigation(raw: targetUrl) != .blockExternal,
                  let url = URL(string: targetUrl) else {
                emitPhase(in: webView, token: token, .error, message: "官方页面地址校验失败，请重试", visible: false, lockError: true)
                return
            }
            if mode != .maintenanceFallback {
                loadingSince = .now
                emitPhase(in: webView, token: token, .loading, visible: false)
            }
            activeNavigation = webView.load(URLRequest(url: url))
        }

        private func syncProbeLoop() {
            if !active || errorLocked || renderTerminated || mode == .maintenanceFallback {
                probeTask?.cancel()
                probeTask = nil
                return
            }
            guard probeTask == nil else { return }
            probeTask = Task { @MainActor [weak self] in
                while let self, !Task.isCancelled, self.active, !self.errorLocked, !self.renderTerminated {
                    if let webView = self.webView {
                        await self.runProbeOnce(in: webView)
                        if self.mode == .identity, !self.errorLocked, !self.renderTerminated,
                           self.lastPhase == .ready, self.matchesEntry(webView.url?.absoluteString) {
                            await self.runVisibilityCheck(in: webView)
                        }
                    }
                    if self.errorLocked || self.renderTerminated { break }
                    let interval: UInt64 = self.lastPhase == .ready ? 600_000_000 : 700_000_000
                    try? await Task.sleep(nanoseconds: interval)
                }
                self?.probeTask = nil
            }
        }

        private func runProbeOnce(in webView: WKWebView) async {
            guard active, !errorLocked, !renderTerminated, self.webView === webView else { return }
            let token = generation
            let currentUrl = webView.url?.absoluteString
            if matchesEntry(currentUrl) {
                let script: String
                switch mode {
                case .identity:
                    script = ParcelProjectionScripts.shared.buildIdentityProbeAndProjectScript(
                        source: identitySource,
                        isDark: isDark,
                        reducedMotion: reducedMotion
                    )
                case .officialParcels:
                    script = ParcelProjectionScripts.shared.buildParcelsProbeAndProjectScript(isDark: isDark)
                case .maintenanceFallback:
                    return
                }
                do {
                    let raw = try await webView.evaluateJavaScript(script)
                    guard token == generation, self.webView === webView, active, !errorLocked else { return }
                    let now = Date()
                    if let parsed = parseProbe(raw) {
                        if parsed.phase == .loading {
                            let started = loadingSince ?? now
                            loadingSince = started
                            if now.timeIntervalSince(started) >= 25 {
                                emitPhase(in: webView, token: token, .error, message: "官方页面加载超时，请点击重试", visible: false, lockError: true)
                            } else {
                                emitPhase(in: webView, token: token, .loading, visible: false)
                            }
                        } else {
                            emitPhase(in: webView, token: token, parsed.phase, visible: parsed.scanCodeVisible)
                        }
                    } else if let started = loadingSince, now.timeIntervalSince(started) >= 25, lastPhase == .loading {
                        emitPhase(in: webView, token: token, .error, message: "官方页面响应超时，请点击重试", visible: false, lockError: true)
                    }
                } catch {
                    guard token == generation, self.webView === webView, active, !errorLocked else { return }
                    if let started = loadingSince, Date().timeIntervalSince(started) >= 25, lastPhase == .loading {
                        emitPhase(in: webView, token: token, .error, message: "官方页面加载超时，请点击重试", visible: false, lockError: true)
                    }
                }
            } else if let currentUrl, !currentUrl.isEmpty {
                switch ParcelWebPolicy.shared.classifyNavigation(raw: currentUrl) {
                case .allowAuthOrChallenge:
                    let phase: ParcelWebSessionPhase = isChallengeUrl(currentUrl) ? .challengeRequired : .loginRequired
                    if lastPhase != phase {
                        emitPhase(in: webView, token: token, phase, visible: false)
                    }
                case .allowContent:
                    loadingSince = nil
                    if mode == .identity { onScanVisibilityChange(false) }
                case .blockExternal:
                    emitPhase(in: webView, token: token, .error, message: "已拦截非官方页面地址，请点击重试", visible: false, lockError: true)
                }
            } else if let started = loadingSince, Date().timeIntervalSince(started) >= 25, lastPhase == .loading {
                emitPhase(in: webView, token: token, .error, message: "官方页面加载超时，请点击重试", visible: false, lockError: true)
            }
        }

        private func runVisibilityCheck(in webView: WKWebView) async {
            guard active, !errorLocked, !renderTerminated, self.webView === webView else { return }
            let token = generation
            if let raw = try? await webView.evaluateJavaScript(ParcelProjectionScripts.shared.SCAN_CODE_VISIBILITY_SCRIPT),
               token == generation, self.webView === webView, active, !errorLocked {
                let visible = (raw as? String)?.lowercased() == "true" || (raw as? Bool) == true
                onScanVisibilityChange(visible)
            }
        }

        private func emitPhase(
            in view: WKWebView,
            token: Int,
            _ phase: ParcelWebSessionPhase,
            message: String? = nil,
            visible: Bool? = nil,
            lockError: Bool = false
        ) {
            guard self.webView === view, token == generation else { return }
            guard active || phase == .idle else { return }
            if errorLocked && phase != .error { return }
            if phase == .error && lockError {
                errorLocked = true
                probeTask?.cancel()
                probeTask = nil
            }
            lastPhase = phase
            if phase == .loading {
                if loadingSince == nil { loadingSince = .now }
            } else {
                loadingSince = nil
            }
            let copy = message ?? defaultPhaseCopy(phase)
            onPhaseChange(phase, copy)
            if phase == .loginRequired || phase == .expired {
                cookiesDispatchedForSession = false
            } else if phase == .ready && !cookiesDispatchedForSession {
                cookiesDispatchedForSession = true
                let dispatchCookies = onSessionReadyCookies
                Task { @MainActor [weak self] in
                    let extracted = await ParcelWebSessionStore.shared.extractIsolatedTaobaoCookies()
                    guard let self, self.active, !extracted.isEmpty else { return }
                    dispatchCookies(extracted)
                }
            }
            if mode == .identity {
                let scan = phase == .ready ? (visible ?? false) : false
                onScanVisibilityChange(scan)
            }
        }

        private func defaultPhaseCopy(_ phase: ParcelWebSessionPhase) -> String? {
            switch phase {
            case .idle, .ready: return nil
            case .loading: return mode == .identity ? "正在加载官方身份码…" : "正在加载官方待取包裹…"
            case .loginRequired: return "请在官方页面完成淘宝登录后查看"
            case .challengeRequired: return "请完成官方安全验证后继续"
            case .expired: return "身份码已过期，请点击刷新获取新码"
            case .error: return "官方页面加载失败，请点击重试"
            }
        }

        private func matchesEntry(_ raw: String?) -> Bool {
            guard let raw else { return false }
            switch mode {
            case .identity:
                switch identitySource {
                case .taobao: return ParcelWebPolicy.shared.isTaobaoIdentityEntry(raw: raw)
                case .cainiao: return ParcelWebPolicy.shared.isCainiaoIdentityEntry(raw: raw)
                }
            case .officialParcels:
                return ParcelWebPolicy.shared.isTaobaoParcelsEntry(raw: raw)
            case .maintenanceFallback:
                return false
            }
        }

        private func isChallengeUrl(_ raw: String) -> Bool {
            let lower = raw.lowercased()
            return lower.contains("punish") || lower.contains("verify") || lower.contains("baxia")
        }

        private func parseProbe(_ raw: Any?) -> (phase: ParcelWebSessionPhase, scanCodeVisible: Bool)? {
            guard let text = raw as? String,
                  let data = text.data(using: .utf8),
                  let dict = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
                return nil
            }
            let phaseString = dict["phase"] as? String ?? "loading"
            let phase: ParcelWebSessionPhase
            switch phaseString {
            case "loading": phase = .loading
            case "login": phase = .loginRequired
            case "challenge": phase = .challengeRequired
            case "ready": phase = .ready
            case "expired": phase = mode == .identity ? .expired : .loading
            default: phase = .loading
            }
            let visible = mode == .identity && phase == .ready && ((dict["scanCodeVisible"] as? Bool) == true)
            return (phase, visible)
        }

        // MARK: - WKNavigationDelegate

        func webView(
            _ webView: WKWebView,
            decidePolicyFor navigationAction: WKNavigationAction
        ) async -> WKNavigationActionPolicy {
            guard self.webView === webView else { return .cancel }
            guard let candidate = navigationAction.request.url?.absoluteString else {
                onBlockedNotice("已拦截空目标链接")
                return .cancel
            }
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
                activeNavigation = webView.load(URLRequest(url: upgradedUrl))
                return .cancel
            }
            let decision = ParcelWebPolicy.shared.classifyNavigation(raw: candidate)
            if decision == .blockExternal {
                onBlockedNotice(ParcelWebPolicy.shared.formatBlockedNotice(raw: candidate))
                return .cancel
            }
            onBlockedNotice(nil)

            // Prevent iOS Universal Links from handing user-tapped links off to external Taobao/Cainiao apps:
            // programmatic `webView.load(...)` keeps navigation strictly inside WKWebView using public API only.
            let isGet = (navigationAction.request.httpMethod ?? "GET").uppercased() == "GET"
            if isMainFrame && isGet && navigationAction.navigationType == .linkActivated {
                activeNavigation = webView.load(navigationAction.request)
                return .cancel
            }
            return .allow
        }

        func webView(
            _ webView: WKWebView,
            decidePolicyFor navigationResponse: WKNavigationResponse
        ) async -> WKNavigationResponsePolicy {
            guard self.webView === webView else { return .cancel }
            guard navigationResponse.isForMainFrame else { return .allow }
            guard let finalUrl = navigationResponse.response.url?.absoluteString,
                  ParcelWebPolicy.shared.classifyNavigation(raw: finalUrl) != .blockExternal else {
                onBlockedNotice("已拦截非官方重定向响应")
                emitPhase(in: webView, token: generation, .error, message: "已拦截非官方页面地址，请重试", visible: false, lockError: true)
                return .cancel
            }
            return .allow
        }

        func webView(_ webView: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
            guard self.webView === webView else { return }
            generation += 1
            let token = generation
            activeNavigation = navigation
            errorLocked = false
            renderTerminated = false
            guard let current = webView.url?.absoluteString else { return }
            switch ParcelWebPolicy.shared.classifyNavigation(raw: current) {
            case .blockExternal:
                webView.stopLoading()
                onBlockedNotice("已拦截非淘宝/菜鸟官方页面跳转")
                emitPhase(in: webView, token: token, .error, message: "已拦截非官方地址，请重试", visible: false, lockError: true)
            case .allowAuthOrChallenge:
                emitPhase(in: webView, token: token, isChallengeUrl(current) ? .challengeRequired : .loginRequired, visible: false)
            case .allowContent:
                if mode != .maintenanceFallback {
                    loadingSince = .now
                    emitPhase(in: webView, token: token, .loading, visible: false)
                    syncProbeLoop()
                }
            }
        }

        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
            guard self.webView === webView, active, !errorLocked, navigation === activeNavigation,
                  mode != .maintenanceFallback else { return }
            let token = generation
            Task { @MainActor [weak self, weak webView] in
                guard let self, let webView, token == self.generation,
                      self.webView === webView, self.active, !self.errorLocked else { return }
                await self.runProbeOnce(in: webView)
            }
        }

        func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
            guard self.webView === webView, navigation === activeNavigation else { return }
            if (error as NSError).code == NSURLErrorCancelled { return }
            emitPhase(in: webView, token: generation, .error, message: "官方页面暂时无法连接，请检查网络后重试", visible: false, lockError: true)
        }

        func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
            guard self.webView === webView, navigation === activeNavigation else { return }
            if (error as NSError).code == NSURLErrorCancelled { return }
            emitPhase(in: webView, token: generation, .error, message: "官方页面暂时无法连接，请检查网络后重试", visible: false, lockError: true)
        }

        func webViewWebContentProcessDidTerminate(_ webView: WKWebView) {
            guard self.webView === webView else { return }
            generation += 1
            activeNavigation = nil
            loadingSince = nil
            renderTerminated = true
            errorLocked = true
            lastPhase = .error
            probeTask?.cancel()
            probeTask = nil
            if active {
                onPhaseChange(.error, "网页组件已停止，请点击重新加载")
                if mode == .identity { onScanVisibilityChange(false) }
            }
        }

        // MARK: - WKUIDelegate

        func webView(
            _ webView: WKWebView,
            createWebViewWith configuration: WKWebViewConfiguration,
            for navigationAction: WKNavigationAction,
            windowFeatures: WKWindowFeatures
        ) -> WKWebView? {
            guard self.webView === webView else { return nil }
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
                    activeNavigation = webView.load(URLRequest(url: upgradedUrl))
                } else if ParcelWebPolicy.shared.classifyNavigation(raw: raw) != .blockExternal {
                    activeNavigation = webView.load(URLRequest(url: url))
                } else {
                    onBlockedNotice(ParcelWebPolicy.shared.formatBlockedNotice(raw: raw))
                }
            } else {
                onBlockedNotice("已拦截非淘宝/菜鸟官方弹窗跳转")
            }
            return nil
        }
    }
}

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

/// Headless isolated WKWebView fallback that runs in-origin `lib-mtop` requests when direct HTTP hits
/// WAF/baxia checks. Never displays any webpage to the user.
@MainActor
enum ParcelSilentWebExtractor {
    static func extract(startScript: String, pollScript: String) async -> (String?, ParcelSilentExtractFailure?) {
        let runner = Runner()
        return await runner.run(startScript: startScript, pollScript: pollScript)
    }

    @MainActor
    private final class Runner: NSObject, WKNavigationDelegate {
        private var pageLoaded = false
        private var redirectFailure: ParcelSilentExtractFailure?
        private var loadFailed = false

        func run(startScript: String, pollScript: String) async -> (String?, ParcelSilentExtractFailure?) {
            let config = WKWebViewConfiguration()
            config.websiteDataStore = ParcelWebSessionStore.shared.makeDataStore()
            config.defaultWebpagePreferences.allowsContentJavaScript = true
            let webView = WKWebView(frame: .zero, configuration: config)
            webView.navigationDelegate = self
            ParcelWebSessionStore.shared.register(webView)
            defer {
                ParcelWebSessionStore.shared.unregister(webView)
                webView.stopLoading()
                webView.navigationDelegate = nil
            }

            guard let url = URL(string: ParcelWebPolicy.shared.TAOBAO_IDENTITY_URL) else {
                return (nil, .networkError)
            }
            webView.load(URLRequest(url: url))

            let loadDeadline = Date().addingTimeInterval(12)
            while !pageLoaded && redirectFailure == nil && !loadFailed && Date() < loadDeadline {
                if Task.isCancelled { return (nil, nil) }
                try? await Task.sleep(nanoseconds: 200_000_000)
            }
            if let failure = redirectFailure { return (nil, failure) }
            guard pageLoaded && !loadFailed else { return (nil, .networkError) }

            _ = try? await webView.evaluateJavaScript(startScript)
            let pollDeadline = Date().addingTimeInterval(12)
            while Date() < pollDeadline {
                if Task.isCancelled { return (nil, nil) }
                try? await Task.sleep(nanoseconds: 350_000_000)
                if let failure = redirectFailure { return (nil, failure) }
                if let raw = try? await webView.evaluateJavaScript(pollScript) as? String,
                   let data = raw.data(using: .utf8),
                   let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                   let status = obj["status"] as? String,
                   status != "pending" {
                    if status == "ok", let payloadObj = obj["payload"],
                       JSONSerialization.isValidJSONObject(payloadObj),
                       let payloadData = try? JSONSerialization.data(withJSONObject: payloadObj),
                       let payloadStr = String(data: payloadData, encoding: .utf8) {
                        return (payloadStr, nil)
                    }
                    return (nil, .networkError)
                }
            }
            return (nil, .networkError)
        }

        func webView(
            _ webView: WKWebView,
            decidePolicyFor navigationAction: WKNavigationAction
        ) async -> WKNavigationActionPolicy {
            guard let candidate = navigationAction.request.url?.absoluteString else { return .cancel }
            if ParcelWebPolicy.shared.classifyNavigation(raw: candidate) == .blockExternal {
                return .cancel
            }
            if ParcelWebPolicy.shared.isAuthOrChallengeUrl(raw: candidate) {
                let lower = candidate.lowercased()
                if lower.contains("punish") || lower.contains("verify") || lower.contains("baxia") {
                    redirectFailure = .riskControl
                } else {
                    redirectFailure = .loginRequired
                }
                return .cancel
            }
            return .allow
        }

        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
            if let current = webView.url?.absoluteString,
               !ParcelWebPolicy.shared.isAuthOrChallengeUrl(raw: current),
               ParcelWebPolicy.shared.isAllowedNavigationUrl(raw: current) {
                pageLoaded = true
            }
        }

        func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
            loadFailed = true
        }

        func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
            if redirectFailure == nil { loadFailed = true }
        }
    }
}
