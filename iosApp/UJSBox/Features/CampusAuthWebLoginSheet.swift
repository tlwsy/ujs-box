import SwiftUI
import UIKit
import WebKit
@preconcurrency import UJSBoxShared

@MainActor
private final class CampusAuthWebViewBox {
    weak var webView: WKWebView?
}

struct CampusInteractiveWebLoginSheet: View {
    let challenge: CampusAuthUiStateWebLoginRequired
    let campusSessionClient: CampusSessionClient
    let diagnosticLogStore: DiagnosticLogStore?
    let onComplete: (String, [SyncedWebCookie]) -> Void
    let onCancel: () -> Void

    @State private var blockedNotice: String?
    @State private var blockedDetail: String?
    @State private var webViewBox = CampusAuthWebViewBox()
    @State private var isReadyForSync = false
    @State private var hasEnded = false
    @State private var submitGate = CampusAuthWebPolicy.SubmitGate()
    @State private var manualSyncTask: Task<Void, Never>?
    @State private var sessionInstanceId = UUID()

    init(
        challenge: CampusAuthUiStateWebLoginRequired,
        campusSessionClient: CampusSessionClient,
        diagnosticLogStore: DiagnosticLogStore? = nil,
        onComplete: @escaping (String, [SyncedWebCookie]) -> Void,
        onCancel: @escaping () -> Void
    ) {
        self.challenge = challenge
        self.campusSessionClient = campusSessionClient
        self.diagnosticLogStore = diagnosticLogStore
        self.onComplete = onComplete
        self.onCancel = onCancel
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
                    VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                        Text(blockedNotice)
                            .font(.footnote)
                            .foregroundStyle(UjsSemanticColors.warningTint)
                        if let blockedDetail {
                            Text(blockedDetail)
                                .font(.caption2)
                                .foregroundStyle(UjsSemanticColors.warningTint.opacity(0.85))
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, UjsSpacing.lg)
                    .padding(.vertical, UjsSpacing.sm)
                    .background(UjsSemanticColors.surfaceSecondary)
                }

                CampusInteractiveWebLoginRepresentable(
                    challenge: challenge,
                    sessionInstanceId: sessionInstanceId,
                    submitGate: submitGate,
                    campusSessionClient: campusSessionClient,
                    diagnosticLogStore: diagnosticLogStore,
                    webViewBox: webViewBox,
                    onSyncReadinessChange: { ready in
                        if isReadyForSync != ready {
                            isReadyForSync = ready
                        }
                    },
                    onBlockedChange: { notice, detail in
                        blockedNotice = notice
                        blockedDetail = detail
                    },
                    onComplete: { landing, cookies in
                        guard submitGate.tryBeginSubmit() else { return }
                        manualSyncTask?.cancel()
                        manualSyncTask = nil
                        hasEnded = true
                        onComplete(landing, cookies)
                    }
                )
                // A new login gate gets its own coordinator, WebView and nonpersistent store.
                // Late navigation callbacks stay bound to the previous, closed gate.
                .id(ObjectIdentifier(submitGate))
            }
            .navigationTitle("统一身份认证（滑动验证）")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button {
                        submitGate.closeForCancel()
                        hasEnded = true
                        isReadyForSync = false
                        sessionInstanceId = UUID()
                        manualSyncTask?.cancel()
                        manualSyncTask = nil
                        webViewBox.webView?.stopLoading()
                        onCancel()
                    } label: {
                        Text("取消")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button {
                        startManualSync()
                    } label: {
                        Text("完成同步")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                    .disabled(!isReadyForSync || hasEnded)
                }
            }
            .onChange(of: challenge.loginUrl) { _, _ in
                resetSessionState()
            }
            .onChange(of: challenge.viaWebVpn) { _, _ in
                resetSessionState()
            }
            .onDisappear {
                submitGate.closeForCancel()
                hasEnded = true
                manualSyncTask?.cancel()
                manualSyncTask = nil
            }
        }
    }

    @MainActor
    private func resetSessionState() {
        submitGate.closeForCancel()
        manualSyncTask?.cancel()
        manualSyncTask = nil
        submitGate = CampusAuthWebPolicy.SubmitGate()
        hasEnded = false
        isReadyForSync = false
        blockedNotice = nil
        blockedDetail = nil
        sessionInstanceId = UUID()
    }

    @MainActor
    private func startManualSync() {
        guard isReadyForSync, !submitGate.isClosed, let expectedWebView = webViewBox.webView else {
            blockedNotice = "当前认证页面尚未就绪或地址不受信任，暂不可同步"
            blockedDetail = nil
            return
        }
        guard let initialUrl = CampusAuthWebPolicy.validatedManualSyncUrl(
            expectedWebView.url?.absoluteString,
            viaWebVpn: challenge.viaWebVpn,
            campusSessionClient: campusSessionClient
        ) else {
            blockedNotice = "当前认证页面尚未就绪或地址不受信任，暂不可同步"
            blockedDetail = nil
            return
        }
        let expectedSessionId = sessionInstanceId
        let expectedLoginUrl = challenge.loginUrl
        let expectedViaWebVpn = challenge.viaWebVpn
        let expectedGate = submitGate
        let cookieStore = expectedWebView.configuration.websiteDataStore.httpCookieStore

        manualSyncTask?.cancel()
        manualSyncTask = Task { @MainActor in
            let nativeCookies = await cookieStore.allCookies()
            guard !Task.isCancelled,
                  !expectedGate.isClosed,
                  submitGate === expectedGate,
                  sessionInstanceId == expectedSessionId,
                  challenge.loginUrl == expectedLoginUrl,
                  challenge.viaWebVpn == expectedViaWebVpn,
                  webViewBox.webView === expectedWebView,
                  let liveUrl = CampusAuthWebPolicy.validatedManualSyncUrl(
                      expectedWebView.url?.absoluteString,
                      viaWebVpn: expectedViaWebVpn,
                      campusSessionClient: campusSessionClient
                  ),
                  liveUrl == initialUrl else {
                if !Task.isCancelled && !expectedGate.isClosed {
                    blockedNotice = "当前认证页面尚未就绪或地址不受信任，暂不可同步"
                }
                return
            }
            guard expectedGate.tryBeginSubmit() else { return }
            hasEnded = true
            let synced = CampusAuthWebPolicy.mapNativeCookies(nativeCookies)
            onComplete(liveUrl, synced)
        }
    }
}

private struct CampusInteractiveWebLoginRepresentable: UIViewRepresentable {
    let challenge: CampusAuthUiStateWebLoginRequired
    let sessionInstanceId: UUID
    let submitGate: CampusAuthWebPolicy.SubmitGate
    let campusSessionClient: CampusSessionClient
    let diagnosticLogStore: DiagnosticLogStore?
    let webViewBox: CampusAuthWebViewBox
    let onSyncReadinessChange: (Bool) -> Void
    let onBlockedChange: (String?, String?) -> Void
    let onComplete: (String, [SyncedWebCookie]) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(
            challenge: challenge,
            sessionInstanceId: sessionInstanceId,
            submitGate: submitGate,
            campusSessionClient: campusSessionClient,
            diagnosticLogStore: diagnosticLogStore,
            webViewBox: webViewBox,
            onSyncReadinessChange: onSyncReadinessChange,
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
        webView.uiDelegate = context.coordinator
        webViewBox.webView = webView
        context.coordinator.attachAndStartLoading(in: webView)
        return webView
    }

    func updateUIView(_ webView: WKWebView, context: Context) {
        if webViewBox.webView !== webView {
            webViewBox.webView = webView
        }
        context.coordinator.syncActiveState(
            challenge: challenge,
            sessionInstanceId: sessionInstanceId,
            submitGate: submitGate,
            webView: webView
        )
    }

    static func dismantleUIView(_ webView: WKWebView, coordinator: Coordinator) {
        coordinator.cleanup(webView: webView)
    }

    @MainActor
    final class Coordinator: NSObject, WKNavigationDelegate, WKUIDelegate {
        private var activeChallenge: CampusAuthUiStateWebLoginRequired
        private var activeSessionInstanceId: UUID
        private var activeSubmitGate: CampusAuthWebPolicy.SubmitGate
        private let campusSessionClient: CampusSessionClient
        private let diagnosticLogStore: DiagnosticLogStore?
        private let webViewBox: CampusAuthWebViewBox
        private let onSyncReadinessChange: (Bool) -> Void
        private let onBlockedChange: (String?, String?) -> Void
        private let onComplete: (String, [SyncedWebCookie]) -> Void
        private weak var attachedWebView: WKWebView?
        private var started = false
        private var isCleanedUp = false
        private var loadedNavigationSessionId: UUID?
        private var lastReportedReadinessSessionId: UUID?
        private var lastReportedReadiness: Bool?
        private var currentPhase: WebLoginNavigationPhase = .openPage
        private var loadTask: Task<Void, Never>?
        private var cookieCheckTask: Task<Void, Never>?

        init(
            challenge: CampusAuthUiStateWebLoginRequired,
            sessionInstanceId: UUID,
            submitGate: CampusAuthWebPolicy.SubmitGate,
            campusSessionClient: CampusSessionClient,
            diagnosticLogStore: DiagnosticLogStore?,
            webViewBox: CampusAuthWebViewBox,
            onSyncReadinessChange: @escaping (Bool) -> Void,
            onBlockedChange: @escaping (String?, String?) -> Void,
            onComplete: @escaping (String, [SyncedWebCookie]) -> Void
        ) {
            self.activeChallenge = challenge
            self.activeSessionInstanceId = sessionInstanceId
            self.activeSubmitGate = submitGate
            self.campusSessionClient = campusSessionClient
            self.diagnosticLogStore = diagnosticLogStore
            self.webViewBox = webViewBox
            self.onSyncReadinessChange = onSyncReadinessChange
            self.onBlockedChange = onBlockedChange
            self.onComplete = onComplete
        }

        private func emitSyncReadinessIfNeeded(
            _ ready: Bool,
            sessionId: UUID,
            gate: CampusAuthWebPolicy.SubmitGate
        ) {
            guard !isCleanedUp,
                  !gate.isClosed,
                  activeSubmitGate === gate,
                  activeSessionInstanceId == sessionId else {
                return
            }
            if lastReportedReadinessSessionId == sessionId && lastReportedReadiness == ready {
                return
            }
            lastReportedReadinessSessionId = sessionId
            lastReportedReadiness = ready
            onSyncReadinessChange(ready)
        }

        func syncActiveState(
            challenge: CampusAuthUiStateWebLoginRequired,
            sessionInstanceId: UUID,
            submitGate: CampusAuthWebPolicy.SubmitGate,
            webView: WKWebView
        ) {
            if submitGate.isClosed {
                loadedNavigationSessionId = nil
                loadTask?.cancel()
                loadTask = nil
                cookieCheckTask?.cancel()
                cookieCheckTask = nil
                webView.stopLoading()
                return
            }
            guard activeChallenge.loginUrl != challenge.loginUrl ||
                    activeChallenge.viaWebVpn != challenge.viaWebVpn ||
                    activeSessionInstanceId != sessionInstanceId ||
                    activeSubmitGate !== submitGate else {
                return
            }
            activeChallenge = challenge
            activeSessionInstanceId = sessionInstanceId
            activeSubmitGate = submitGate
            started = false
            loadedNavigationSessionId = nil
            currentPhase = .openPage
            loadTask?.cancel()
            loadTask = nil
            cookieCheckTask?.cancel()
            cookieCheckTask = nil
            webView.stopLoading()
            attachAndStartLoading(in: webView)
        }

        func attachAndStartLoading(in webView: WKWebView) {
            attachedWebView = webView
            guard !started, !isCleanedUp, !activeSubmitGate.isClosed else { return }
            started = true
            loadedNavigationSessionId = nil
            currentPhase = .openPage
            let expectedSessionId = activeSessionInstanceId
            let targetChallenge = activeChallenge
            let expectedGate = activeSubmitGate
            loadTask?.cancel()
            loadTask = Task { @MainActor [weak self, weak webView] in
                guard let self,
                      let webView,
                      !Task.isCancelled,
                      !self.isCleanedUp,
                      !expectedGate.isClosed,
                      self.activeSubmitGate === expectedGate,
                      self.attachedWebView === webView,
                      self.activeSessionInstanceId == expectedSessionId,
                      self.activeChallenge.loginUrl == targetChallenge.loginUrl,
                      self.activeChallenge.viaWebVpn == targetChallenge.viaWebVpn else {
                    return
                }
                self.emitSyncReadinessIfNeeded(false, sessionId: expectedSessionId, gate: expectedGate)
                let store = webView.configuration.websiteDataStore
                await store.removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast)
                guard !Task.isCancelled,
                      !self.isCleanedUp,
                      !expectedGate.isClosed,
                      self.activeSubmitGate === expectedGate,
                      self.attachedWebView === webView,
                      self.activeSessionInstanceId == expectedSessionId,
                      self.activeChallenge.loginUrl == targetChallenge.loginUrl,
                      self.activeChallenge.viaWebVpn == targetChallenge.viaWebVpn else {
                    return
                }
                guard self.campusSessionClient.isAllowedWebLoginUrl(
                    url: targetChallenge.loginUrl,
                    viaWebVpn: targetChallenge.viaWebVpn
                ), let url = URL(string: targetChallenge.loginUrl) else {
                    self.recordBlockedNavigation(
                        rawUrl: targetChallenge.loginUrl,
                        frameKind: .mainFrame,
                        method: "GET",
                        callbackSource: "initial_load"
                    )
                    self.onBlockedChange("无效的学校认证页面地址", nil)
                    return
                }
                self.loadedNavigationSessionId = expectedSessionId
                self.emitSyncReadinessIfNeeded(true, sessionId: expectedSessionId, gate: expectedGate)
                webView.load(URLRequest(url: url))
            }
        }

        func cleanup(webView: WKWebView) {
            isCleanedUp = true
            loadedNavigationSessionId = nil
            activeSubmitGate.closeForCancel()
            if webViewBox.webView === webView {
                webViewBox.webView = nil
            }
            attachedWebView = nil
            loadTask?.cancel()
            loadTask = nil
            cookieCheckTask?.cancel()
            cookieCheckTask = nil
            webView.stopLoading()
            webView.navigationDelegate = nil
            webView.uiDelegate = nil
            let store = webView.configuration.websiteDataStore
            Task { @MainActor in
                await store.removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast)
            }
        }

        private func recordBlockedNavigation(
            rawUrl: String?,
            frameKind: WebLoginFrameKind,
            method: String?,
            callbackSource: String
        ) {
            _ = CampusWebLoginDiagnostics.shared.recordBlockedNavigation(
                diagnostics: diagnosticLogStore,
                platform: "iOS",
                viaWebVpn: activeChallenge.viaWebVpn,
                frameKind: frameKind,
                method: method,
                phase: currentPhase,
                rawUrl: rawUrl,
                callbackSource: callbackSource
            )
        }

        private func publishBlockedBanner(
            rawUrl: String?,
            frameKind: WebLoginFrameKind,
            method: String?
        ) {
            let notice = CampusWebLoginDiagnostics.shared.blockedUserNotice(rawUrl: rawUrl)
            let detail = CampusWebLoginDiagnostics.shared.formatBlockedBannerDetail(
                frameKind: frameKind,
                method: method,
                phase: currentPhase,
                rawUrl: rawUrl
            )
            onBlockedChange(notice, detail)
        }

        func webView(
            _ webView: WKWebView,
            decidePolicyFor navigationAction: WKNavigationAction
        ) async -> WKNavigationActionPolicy {
            guard !isCleanedUp,
                  !activeSubmitGate.isClosed,
                  attachedWebView === webView,
                  loadedNavigationSessionId == activeSessionInstanceId else {
                return .cancel
            }
            let frameKind = CampusAuthWebPolicy.frameKind(for: navigationAction)
            let method = navigationAction.request.httpMethod
            guard let candidate = navigationAction.request.url?.absoluteString else {
                recordBlockedNavigation(
                    rawUrl: nil,
                    frameKind: frameKind,
                    method: method,
                    callbackSource: "action"
                )
                if frameKind != .subFrame {
                    publishBlockedBanner(rawUrl: nil, frameKind: frameKind, method: method)
                }
                return .cancel
            }
            if CampusAuthWebPolicy.isIgnorableNoopScriptUrl(candidate) {
                return .cancel
            }
            let lowerCandidate = candidate.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            if lowerCandidate == "about:blank" {
                recordBlockedNavigation(
                    rawUrl: candidate,
                    frameKind: frameKind,
                    method: method,
                    callbackSource: "action_blank"
                )
                return .cancel
            }
            currentPhase = CampusAuthWebPolicy.nextNavigationPhase(
                current: currentPhase,
                url: candidate,
                method: method,
                frameKind: frameKind,
                isFinishedLoad: false
            )
            let isGetOrHead = (method ?? "GET").trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
            if frameKind != .subFrame,
               (isGetOrHead == "GET" || isGetOrHead == "HEAD"),
               let unwrapped = campusSessionClient.unwrapWebVpnLoginCallbackUrl(
                   url: candidate,
                   viaWebVpn: activeChallenge.viaWebVpn
               ),
               let unwrappedUrl = URL(string: unwrapped) {
                onBlockedChange(nil, nil)
                webView.load(URLRequest(url: unwrappedUrl))
                return .cancel
            }
            if frameKind == .newWindow {
                if CampusAuthWebPolicy.shouldRedirectNewWindowToMainFrame(
                    url: candidate,
                    method: method,
                    viaWebVpn: activeChallenge.viaWebVpn,
                    campusSessionClient: campusSessionClient
                ) {
                    onBlockedChange(nil, nil)
                    webView.load(navigationAction.request)
                    return .cancel
                }
                recordBlockedNavigation(
                    rawUrl: candidate,
                    frameKind: .newWindow,
                    method: method,
                    callbackSource: "action"
                )
                publishBlockedBanner(rawUrl: candidate, frameKind: .newWindow, method: method)
                return .cancel
            }
            if campusSessionClient.isAllowedWebLoginUrl(url: candidate, viaWebVpn: activeChallenge.viaWebVpn) {
                if frameKind == .mainFrame {
                    onBlockedChange(nil, nil)
                }
                return .allow
            }
            recordBlockedNavigation(
                rawUrl: candidate,
                frameKind: frameKind,
                method: method,
                callbackSource: "action"
            )
            if frameKind == .mainFrame {
                publishBlockedBanner(rawUrl: candidate, frameKind: frameKind, method: method)
            }
            return .cancel
        }

        func webView(
            _ webView: WKWebView,
            createWebViewWith configuration: WKWebViewConfiguration,
            for navigationAction: WKNavigationAction,
            windowFeatures: WKWindowFeatures
        ) -> WKWebView? {
            guard !isCleanedUp,
                  !activeSubmitGate.isClosed,
                  attachedWebView === webView,
                  loadedNavigationSessionId == activeSessionInstanceId else {
                return nil
            }
            let method = navigationAction.request.httpMethod
            guard let candidate = navigationAction.request.url?.absoluteString else {
                recordBlockedNavigation(
                    rawUrl: nil,
                    frameKind: .newWindow,
                    method: method,
                    callbackSource: "create_webview"
                )
                publishBlockedBanner(rawUrl: nil, frameKind: .newWindow, method: method)
                return nil
            }
            let lowerCandidate = candidate.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            if CampusAuthWebPolicy.isIgnorableNoopScriptUrl(candidate) || lowerCandidate == "about:blank" {
                recordBlockedNavigation(
                    rawUrl: candidate,
                    frameKind: .newWindow,
                    method: method,
                    callbackSource: "create_webview_blank"
                )
                return nil
            }
            if CampusAuthWebPolicy.shouldRedirectNewWindowToMainFrame(
                url: candidate,
                method: method,
                viaWebVpn: activeChallenge.viaWebVpn,
                campusSessionClient: campusSessionClient
            ) {
                onBlockedChange(nil, nil)
                webView.load(navigationAction.request)
                return nil
            }
            recordBlockedNavigation(
                rawUrl: candidate,
                frameKind: .newWindow,
                method: method,
                callbackSource: "create_webview"
            )
            publishBlockedBanner(rawUrl: candidate, frameKind: .newWindow, method: method)
            return nil
        }

        func webView(
            _ webView: WKWebView,
            decidePolicyFor navigationResponse: WKNavigationResponse
        ) async -> WKNavigationResponsePolicy {
            guard !isCleanedUp,
                  !activeSubmitGate.isClosed,
                  attachedWebView === webView,
                  loadedNavigationSessionId == activeSessionInstanceId else {
                return .cancel
            }
            let isMainFrame = navigationResponse.isForMainFrame
            let frameKind: WebLoginFrameKind = isMainFrame ? .mainFrame : .subFrame
            let candidate = navigationResponse.response.url?.absoluteString
            guard let candidate,
                  campusSessionClient.isAllowedWebLoginUrl(url: candidate, viaWebVpn: activeChallenge.viaWebVpn) else {
                recordBlockedNavigation(
                    rawUrl: candidate,
                    frameKind: frameKind,
                    method: nil,
                    callbackSource: "response"
                )
                if isMainFrame {
                    publishBlockedBanner(rawUrl: candidate, frameKind: frameKind, method: nil)
                }
                return .cancel
            }
            return .allow
        }

        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
            guard !isCleanedUp,
                  !activeSubmitGate.isClosed,
                  attachedWebView === webView,
                  loadedNavigationSessionId == activeSessionInstanceId else {
                return
            }
            guard let landed = webView.url?.absoluteString,
                  !landed.isEmpty,
                  campusSessionClient.isAllowedWebLoginUrl(url: landed, viaWebVpn: activeChallenge.viaWebVpn) else {
                return
            }
            currentPhase = CampusAuthWebPolicy.nextNavigationPhase(
                current: currentPhase,
                url: landed,
                method: "GET",
                frameKind: .mainFrame,
                isFinishedLoad: true
            )

            let expectedSessionId = activeSessionInstanceId
            let expectedChallengeUrl = activeChallenge.loginUrl
            let expectedViaWebVpn = activeChallenge.viaWebVpn
            let expectedGate = activeSubmitGate
            let cookieStore = webView.configuration.websiteDataStore.httpCookieStore
            cookieCheckTask?.cancel()
            cookieCheckTask = Task { @MainActor [weak self, weak webView] in
                let nativeCookies = await cookieStore.allCookies()
                guard let self,
                      let webView,
                      !Task.isCancelled,
                      !self.isCleanedUp,
                      !expectedGate.isClosed,
                      self.activeSubmitGate === expectedGate,
                      self.attachedWebView === webView,
                      self.activeSessionInstanceId == expectedSessionId,
                      self.loadedNavigationSessionId == expectedSessionId,
                      self.activeChallenge.loginUrl == expectedChallengeUrl,
                      self.activeChallenge.viaWebVpn == expectedViaWebVpn,
                      webView.url?.absoluteString == landed,
                      self.campusSessionClient.isAllowedWebLoginUrl(url: landed, viaWebVpn: expectedViaWebVpn) else {
                    return
                }
                let synced = CampusAuthWebPolicy.mapNativeCookies(nativeCookies)
                let shouldSubmit = CampusAuthWebPolicy.shouldAutoSubmitWebLogin(
                    landedUrl: landed,
                    viaWebVpn: expectedViaWebVpn,
                    syncedCookies: synced,
                    campusSessionClient: self.campusSessionClient
                )
                if shouldSubmit && !expectedGate.isClosed {
                    self.onComplete(landed, synced)
                }
            }
        }
    }
}
