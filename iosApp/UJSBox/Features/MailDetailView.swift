import SwiftUI
import WebKit
@preconcurrency import UJSBoxShared

struct MailDetailView: View {
    let model: MailViewModel
    @Environment(\.dismiss) private var dismiss
    let messageID: String
    let onLogin: () -> Void
    let allowsWebmail: Bool

    @State private var state: MailUiState?
    @State private var deleting: String?
    @State private var writing = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: UjsSpacing.md) {
                if let state, !state.detailLoading, !state.busy || state.detail != nil {
                    if let error = state.error {
                        MailIssue(error: error, onLogin: onLogin) { ignore in
                            if case .vpnConflict = onEnum(of: error) {
                                model.refresh(ignore: ignore)
                            } else if state.detail == nil {
                                model.openMessage(id: messageID)
                            } else {
                                // Reconcile the inbox, never automatically repeat a mutation.
                                model.refresh(ignore: false)
                            }
                        }
                    }
                    if let detail = state.detail, detail.envelope.mailId == messageID {
                        MailHeader(detail: detail)
                        MailBody(detail: detail)
                    } else if state.error == nil {
                        UjsEmptyStateView(systemImage: "envelope.open", title: "暂时无法显示正文",
                                          description: "请重新加载这封邮件。", actionTitle: "重新加载") {
                            model.openMessage(id: messageID)
                        }
                    }
                } else {
                    UjsLoadingSkeletonView().accessibilityLabel("正在加载邮件")
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(UjsSpacing.lg)
        }
        .background(UjsSemanticColors.surfaceGrouped)
        .navigationTitle("读信")
        .toolbar(.hidden, for: .tabBar)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if let state, let message = state.detail?.envelope, message.mailId == messageID {
                ToolbarItemGroup(placement: .bottomBar) {
                    Button(message.readAction, systemImage: message.readSymbol) { model.toggleRead(id: messageID) }
                        .disabled(state.working)
                    Spacer()
                    Button(message.starAction, systemImage: message.starSymbol) { model.toggleStar(id: messageID) }
                        .tint(message.isStarred ? UjsSemanticColors.warningTint : Color.accentColor)
                        .disabled(state.working)
                    Spacer()
                    Button("删除", systemImage: "trash", role: .destructive) { deleting = messageID }
                        .disabled(state.working)
                    Spacer()
                    Button("网页回复", systemImage: "arrowshape.turn.up.left") { writing = true }
                        .disabled(!allowsWebmail || state.working)
                }
            }
        }
        .modifier(MailPresentation(model: model, allowsWebmail: allowsWebmail, state: state,
                                   deleting: $deleting, writing: $writing, reply: true, onLogin: onLogin))
        .task {
            for await next in model.state {
                guard !Task.isCancelled else { return }
                let hadDetail = state?.detail != nil
                state = next
                // Deletion first hides the envelope. Wait for acknowledgement or restoration.
                if !next.busy, !next.detailLoading, next.detail == nil,
                   hadDetail || !next.messages.contains(where: { $0.mailId == messageID }) {
                    deleting = nil
                    writing = false
                    dismiss()
                    return
                }
            }
        }
        .onDisappear {
            if !writing {
                model.closeMessage()
                state = nil
            }
        }
    }
}

private struct MailHeader: View {
    let detail: MailDetail
    @State private var expanded = false

    var body: some View {
        let message = detail.envelope
        VStack(alignment: .leading, spacing: UjsSpacing.md) {
            Text(message.subjectTitle).font(.title2.bold()).textSelection(.enabled).accessibilityAddTraits(.isHeader)
            HStack(alignment: .top, spacing: UjsSpacing.md) {
                Text(String(message.senderTitle.prefix(1))).font(.headline).foregroundStyle(.tint)
                    .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                    .background(UjsSemanticColors.surfaceSecondary, in: Circle()).accessibilityHidden(true)
                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                    Text(message.senderTitle).font(.headline)
                    if !message.senderAddress.isEmpty, message.senderAddress != message.senderTitle {
                        Text(message.senderAddress).font(.subheadline).foregroundStyle(.secondary)
                    }
                    Text([message.timeLabel(full: true), detail.sizeLabel].filter { !$0.isEmpty }.joined(separator: " · "))
                        .font(.caption).monospacedDigit().foregroundStyle(.secondary)
                }
                .textSelection(.enabled)
            }
            if !detail.recipients.isEmpty || !detail.ccRecipients.isEmpty {
                DisclosureGroup(isExpanded: $expanded) {
                    if !detail.recipients.isEmpty {
                        LabeledContent("收件人", value: detail.recipients.joined(separator: "、"))
                    }
                    if !detail.ccRecipients.isEmpty {
                        LabeledContent("抄送", value: detail.ccRecipients.joined(separator: "、"))
                    }
                } label: {
                    Text("收件人和抄送（\(detail.recipients.count + detail.ccRecipients.count)）")
                        .monospacedDigit().frame(minHeight: UjsTouchTarget.minimum)
                }
                .font(.subheadline)
            }
            if !detail.attachments.isEmpty {
                Divider()
                ForEach(detail.attachments.indices, id: \.self) { index in
                    let attachment = detail.attachments[index]
                    HStack {
                        Label(attachment.name, systemImage: "paperclip")
                        Spacer()
                        Text(attachment.sizeLabel).monospacedDigit().foregroundStyle(.secondary)
                    }
                    .font(.subheadline).accessibilityElement(children: .combine)
                }
            } else if message.hasAttachment {
                Label("此邮件有附件，暂未提供清单", systemImage: "paperclip").font(.subheadline)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(UjsSpacing.lg)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: UjsRadius.card))
    }
}

private struct MailBody: View {
    @ScaledMetric(relativeTo: .body) private var zoom: CGFloat = 1
    @State private var height = UjsTouchTarget.minimum
    @State private var failed = false
    let detail: MailDetail

    var body: some View {
        Group {
            if failed || detail.sanitizedHtmlBody.isEmpty {
                if detail.plainTextFallback.isEmpty {
                    Text("没有可显示的正文").foregroundStyle(.secondary)
                } else {
                    Text(detail.plainTextFallback).textSelection(.enabled)
                }
            } else {
                SandboxedMessage(html: detail.sanitizedHtmlBody, zoom: zoom, height: $height, failed: $failed)
                    .frame(height: height)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(UjsSpacing.md)
        .background(Color(.systemBackground), in: RoundedRectangle(cornerRadius: UjsRadius.card))
    }
}

/// Only the shared sanitizer's self-contained, CSP-restricted document enters this view.
/// No file read grant, base URL, script bridge, shared cookie jar or remote document loads.
private struct SandboxedMessage: UIViewRepresentable {
    let html: String
    let zoom: CGFloat
    @Binding var height: CGFloat
    @Binding var failed: Bool

    func makeCoordinator() -> Coordinator { Coordinator(height: $height, failed: $failed) }

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        config.websiteDataStore = .nonPersistent()
        config.defaultWebpagePreferences.allowsContentJavaScript = false
        config.preferences.javaScriptCanOpenWindowsAutomatically = false
        config.dataDetectorTypes = []
        let view = WKWebView(frame: .zero, configuration: config)
        view.allowsLinkPreview = false
        view.scrollView.isScrollEnabled = false
        view.navigationDelegate = context.coordinator
        context.coordinator.observeHeight(in: view)
        context.coordinator.load(html, in: view)
        return view
    }

    func updateUIView(_ view: WKWebView, context: Context) {
        if view.pageZoom != zoom { view.pageZoom = zoom }
    }

    static func dismantleUIView(_ view: WKWebView, coordinator: Coordinator) {
        coordinator.startup?.cancel()
        coordinator.observation?.invalidate()
        coordinator.observation = nil
        view.stopLoading()
        view.navigationDelegate = nil
    }

    @MainActor final class Coordinator: NSObject, WKNavigationDelegate {
        let height: Binding<CGFloat>
        let failed: Binding<Bool>
        var observation: NSKeyValueObservation?
        var startup: Task<Void, Never>?
        private var initialDocument = true

        init(height: Binding<CGFloat>, failed: Binding<Bool>) {
            self.height = height
            self.failed = failed
        }

        func load(_ html: String, in view: WKWebView) {
            // Block even subresources that are not reported to WKNavigationDelegate. The only
            // document is loadHTMLString's about:blank; a failed rule install falls back to text.
            startup = Task { @MainActor [weak self, weak view] in
                let rules = #"""
                [
                  {"trigger":{"url-filter":".*"},"action":{"type":"block"}},
                  {"trigger":{"url-filter":"^about:blank$"},"action":{"type":"ignore-previous-rules"}}
                ]
                """#
                do {
                    let blocker: WKContentRuleList? = try await WKContentRuleListStore.default().compileContentRuleList(
                        forIdentifier: "UJSBox.Mail.Read", encodedContentRuleList: rules
                    )
                    guard !Task.isCancelled, let view else { return }
                    guard let blocker else { throw URLError(.cannotDecodeContentData) }
                    view.configuration.userContentController.add(blocker)
                    view.loadHTMLString(html, baseURL: nil)
                } catch {
                    if !Task.isCancelled { self?.failed.wrappedValue = true }
                }
            }
        }

        func observeHeight(in view: WKWebView) {
            observation = view.scrollView.observe(\.contentSize, options: [.new]) { [weak self] _, change in
                guard let value = change.newValue?.height, value.isFinite, value > 0 else { return }
                Task { @MainActor [weak self] in
                    guard let self, observation != nil else { return }
                    let measured = max(UjsTouchTarget.minimum, value.rounded(.up))
                    if height.wrappedValue != measured { height.wrappedValue = measured }
                }
            }
        }

        func webView(_ webView: WKWebView, decidePolicyFor action: WKNavigationAction) async -> WKNavigationActionPolicy {
            guard let url = action.request.url else { return .cancel }
            if initialDocument, action.navigationType == .other, action.targetFrame?.isMainFrame == true,
               url.absoluteString == "about:blank" {
                initialDocument = false
                return .allow
            }
            if action.navigationType == .linkActivated, action.sourceFrame.isMainFrame,
               let scheme = url.scheme?.lowercased(), ["http", "https"].contains(scheme),
               url.host?.isEmpty == false, url.user == nil, url.password == nil {
                // Open only the tapped URL, never forward a request, cookies or referrer.
                UIApplication.shared.open(url, options: [:], completionHandler: nil)
            }
            return .cancel
        }

        func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
            if (error as? URLError)?.code != .cancelled { failed.wrappedValue = true }
        }

        func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
            if (error as? URLError)?.code != .cancelled { failed.wrappedValue = true }
        }

        func webViewWebContentProcessDidTerminate(_ webView: WKWebView) { failed.wrappedValue = true }
    }
}

/// The plan is consumed inside this sheet only. It is never a route, restoration key or external URL.
struct MailComposer: View {
    let model: MailViewModel
    @Environment(\.dismiss) private var dismiss
    let reply: Bool
    let onLogin: () -> Void
    @State private var plan: MailWebLaunchPlan?
    @State private var error: DomainError?
    @State private var failure: String?
    @State private var attempt = 0

    var body: some View {
        NavigationStack {
            Group {
                if let failure {
                    UjsEmptyStateView(systemImage: "lock.shield", title: "无法打开网页邮箱",
                                      description: failure, actionTitle: "重新打开") { restart() }
                } else if let plan {
                    ControlledWebmail(plan: plan) { reason in
                        failure = reason
                        self.plan = nil
                        model.dismissWebmail()
                    }
                } else if let error {
                    ScrollView {
                        MailIssue(error: error, onLogin: {
                            onLogin()
                            close()
                        }) { ignore in
                            if case .vpnConflict = onEnum(of: error) {
                                self.error = nil
                                model.refresh(ignore: ignore)
                            } else {
                                restart()
                            }
                        }
                    }
                } else {
                    UjsLoadingSkeletonView().accessibilityLabel("正在准备网页邮箱")
                        .task {
                            // A launch can be declined while the shared model finishes a previous operation.
                            do { try await Task.sleep(for: .seconds(30)) } catch { return }
                            guard !Task.isCancelled, plan == nil, error == nil else { return }
                            failure = "网页邮箱未能及时打开，请稍后重试。"
                        }
                }
            }
            .navigationTitle(reply ? "网页回复" : "网页写信")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("关闭", action: close) } }
        }
        .task(id: attempt) {
            model.dismissWebmail()
            model.openWebmail(reply: reply)
            for await next in model.webmailPlan {
                guard !Task.isCancelled else { return }
                if next == nil, plan != nil { close(); return }
                if failure != nil, next != nil { model.dismissWebmail(); continue }
                plan = next
            }
        }
        .task {
            for await next in model.state {
                guard !Task.isCancelled else { return }
                if next.folders.isEmpty || (reply && next.detail == nil) { close(); return }
                error = next.error
            }
        }
        .onDisappear {
            plan = nil
            model.dismissWebmail()
        }
    }

    private func restart() {
        plan = nil
        error = nil
        failure = nil
        attempt += 1
    }

    private func close() {
        plan = nil
        model.dismissWebmail()
        dismiss()
    }
}

/// A separate, short-lived store for the trusted compose page. No external handoff from this browser.
private struct ControlledWebmail: UIViewRepresentable {
    let plan: MailWebLaunchPlan
    let fail: (String) -> Void

    func makeCoordinator() -> Coordinator { Coordinator(plan: plan, fail: fail) }

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        config.websiteDataStore = .nonPersistent()
        config.preferences.javaScriptCanOpenWindowsAutomatically = false
        config.dataDetectorTypes = []
        let view = WKWebView(frame: .zero, configuration: config)
        view.allowsLinkPreview = false
        view.navigationDelegate = context.coordinator
        context.coordinator.start(view)
        return view
    }

    func updateUIView(_ view: WKWebView, context: Context) {}

    static func dismantleUIView(_ view: WKWebView, coordinator: Coordinator) {
        coordinator.stop(view)
    }

    @MainActor final class Coordinator: NSObject, WKNavigationDelegate {
        private var plan: MailWebLaunchPlan?
        private let fail: (String) -> Void
        private var startup: Task<Void, Never>?

        init(plan: MailWebLaunchPlan, fail: @escaping (String) -> Void) {
            self.plan = plan
            self.fail = fail
        }

        func start(_ view: WKWebView) {
            startup = Task { @MainActor [weak self, weak view] in
                guard let self, let view, let plan = self.plan, let url = URL(string: plan.url),
                      plan.permits(candidate: plan.url), self.permits(url) else {
                    self?.fail("网页邮箱地址未通过安全检查。")
                    return
                }
                do {
                    // NavigationDelegate does not see fetches, images or scripts. Restrict those too,
                    // including the upstream path when the mailbox is behind the VPN gateway.
                    let rules = try await resourceRules(for: url, plan: plan)
                    try Task.checkCancellation()
                    view.configuration.userContentController.add(rules)
                    let store = view.configuration.websiteDataStore.httpCookieStore
                    for source in plan.syncedCookies {
                        try Task.checkCancellation()
                        guard let cookie = hostCookie(source, for: url) else {
                            fail("无法安全同步邮箱登录状态。")
                            return
                        }
                        await store.setCookie(cookie)
                    }
                    try Task.checkCancellation()
                    guard self.plan === plan else { return }
                    view.load(URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData))
                } catch {
                    if !Task.isCancelled { fail("无法建立隔离的网页邮箱环境。") }
                }
            }
        }

        func stop(_ view: WKWebView) {
            startup?.cancel()
            startup = nil
            plan = nil
            view.stopLoading()
            view.navigationDelegate = nil
            let store = view.configuration.websiteDataStore
            store.removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast) {}
        }

        private func permits(_ url: URL) -> Bool {
            guard let plan, url.scheme == "https", url.host != nil, url.user == nil, url.password == nil else { return false }
            return plan.permitsDocument(candidate: url.absoluteString)
        }

        private func resourceRules(for destination: URL, plan: MailWebLaunchPlan) async throws -> WKContentRuleList {
            // Strip query, fragment and compose path before constructing a non-sensitive rule list.
            guard var parts = URLComponents(url: destination, resolvingAgainstBaseURL: false),
                  destination.user == nil, destination.password == nil else { throw URLError(.badURL) }
            parts.query = nil
            parts.fragment = nil
            // Find the shortest permitted directory. Do not infer the gateway scheme or mail protocol.
            let path = parts.percentEncodedPath
            var permittedDirectory: String?
            for index in path.indices where path[index] == "/" {
                parts.percentEncodedPath = String(path[...index])
                if let candidate = parts.string, plan.permits(candidate: candidate) {
                    permittedDirectory = candidate
                    break
                }
            }
            guard let prefix = permittedDirectory else { throw URLError(.badURL) }
            let allowed = "^" + NSRegularExpression.escapedPattern(for: prefix)
            let rules: [[String: Any]] = [
                ["trigger": ["url-filter": ".*"], "action": ["type": "block"]],
                ["trigger": ["url-filter": allowed, "url-filter-is-case-sensitive": true],
                 "action": ["type": "ignore-previous-rules"]],
                ["trigger": ["url-filter": allowed + "cgi-bin/readmail"], "action": ["type": "block"]]
            ]
            let encoded = String(decoding: try JSONSerialization.data(withJSONObject: rules), as: UTF8.self)
            let list: WKContentRuleList? = try await WKContentRuleListStore.default().compileContentRuleList(
                forIdentifier: "UJSBox.Mail.Compose", encodedContentRuleList: encoded
            )
            guard let list else { throw URLError(.cannotDecodeContentData) }
            return list
        }

        private func hostCookie(_ source: SyncedWebCookie, for url: URL) -> HTTPCookie? {
            guard let host = url.host, host.lowercased() == source.domain.lowercased(),
                  source.path.hasPrefix("/"), !source.name.isEmpty,
                  [source.name, source.value, source.path].allSatisfy({
                      !$0.contains(";") && $0.rangeOfCharacter(from: .controlCharacters) == nil
                  }) else { return nil }
            // Omit Domain to retain host-only scope; do not strip HttpOnly or broaden Path.
            var header = "\(source.name)=\(source.value); Path=\(source.path); Secure"
            if source.httpOnly { header += "; HttpOnly" }
            let parsed = HTTPCookie.cookies(withResponseHeaderFields: ["Set-Cookie": header], for: url)
            guard parsed.count == 1, let cookie = parsed.first, cookie.domain.lowercased() == host.lowercased(),
                  cookie.path == source.path, cookie.isSecure, !source.httpOnly || cookie.isHTTPOnly else { return nil }
            return cookie
        }

        func webView(_ webView: WKWebView, decidePolicyFor action: WKNavigationAction) async -> WKNavigationActionPolicy {
            guard action.targetFrame?.isMainFrame == true, !action.shouldPerformDownload,
                  let url = action.request.url, permits(url) else {
                if action.targetFrame?.isMainFrame == true, action.navigationType != .linkActivated {
                    fail("网页邮箱发生非授权跳转，请重新登录后再试。")
                }
                return .cancel
            }
            return .allow
        }

        func webView(_ webView: WKWebView, decidePolicyFor response: WKNavigationResponse) async -> WKNavigationResponsePolicy {
            guard response.isForMainFrame, let url = response.response.url, permits(url), response.canShowMIMEType else {
                if response.isForMainFrame { fail("已阻止打开不受信任的网页或下载。") }
                return .cancel
            }
            return .allow
        }

        func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
            loadFailed(error)
        }

        func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
            loadFailed(error)
        }

        private func loadFailed(_ error: Error) {
            guard plan != nil, (error as? URLError)?.code != .cancelled else { return }
            fail("网页加载失败，请检查网络后重试。")
        }

        func webViewWebContentProcessDidTerminate(_ webView: WKWebView) {
            fail("网页邮箱已停止运行，请重新打开。")
        }
    }
}
