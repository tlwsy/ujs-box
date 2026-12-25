import SwiftUI
import UniformTypeIdentifiers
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
                        MailHeader(detail: detail, state: state, model: model)
                        if let file = state.download {
                            MailFileExport(file: file, model: model)
                        }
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
                    Button("回复", systemImage: "arrowshape.turn.up.left") { model.compose(reply: true) }
                        .disabled(!allowsWebmail || state.working)
                }
            }
        }
        .modifier(MailPresentation(model: model, allowsWebmail: allowsWebmail, state: state,
                                   deleting: $deleting))
        .task {
            for await next in model.state {
                guard !Task.isCancelled else { return }
                let hadDetail = state?.detail != nil
                state = next
                // Deletion first hides the envelope. Wait for acknowledgement or restoration.
                if !next.busy, !next.detailLoading, next.detail == nil,
                   hadDetail || !next.messages.contains(where: { $0.mailId == messageID }) {
                    deleting = nil
                    dismiss()
                    return
                }
            }
        }
        .onDisappear {
            if state?.draft == nil && state?.download == nil {
                model.closeMessage()
                state = nil
            }
        }
    }
}

private struct AttachmentDocument: FileDocument {
    static let readableContentTypes: [UTType] = [.data]
    let data: Data

    init(file: MailFile) { data = MailFileBridge.shared.contents(file: file) }

    init(configuration: ReadConfiguration) throws {
        guard let bytes = configuration.file.regularFileContents else { throw CocoaError(.fileReadCorruptFile) }
        data = bytes
    }

    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper {
        FileWrapper(regularFileWithContents: data)
    }
}

private struct MailFileExport: View {
    let file: MailFile
    let model: MailViewModel
    @State private var exporting = false
    @State private var document: AttachmentDocument?

    var body: some View {
        ProgressView("选择保存位置…")
            .onAppear {
                document = AttachmentDocument(file: file)
                exporting = true
            }
            .fileExporter(isPresented: $exporting, document: document, contentTypes: [.data],
                          defaultFilename: file.name) { result in
                switch result {
                case .success: model.finishDownload(file: file, saved: true)
                case .failure: model.finishDownload(file: file, saved: false)
                }
            } onCancellation: {
                model.cancelDownload(file: file)
            }
    }
}

private struct MailHeader: View {
    let detail: MailDetail
    let state: MailUiState
    let model: MailViewModel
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
                        if state.downloading === attachment {
                            ProgressView().accessibilityLabel("正在下载")
                        } else {
                            Button(attachment.downloadable ? "下载" : "暂不可用") {
                                model.downloadFile(attachment: attachment)
                            }
                            .disabled(!attachment.downloadable || state.working)
                            .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                            .accessibilityLabel("下载" + attachment.name)
                        }
                    }
                    .font(.subheadline)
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
