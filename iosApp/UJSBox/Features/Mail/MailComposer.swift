import SwiftUI
import UniformTypeIdentifiers
@preconcurrency import UJSBoxShared

struct MailComposer: View {
    let model: MailViewModel
    @State private var state: MailUiState?
    @State private var confirm: MailDraft?
    @State private var ignoreConflict = false
    @State private var discard = false
    @State private var selecting = false
    @State private var importing = false

    var body: some View {
        NavigationStack {
            if let state, let draft = state.draft {
                editor(draft, sending: state.busy)
                    .fileImporter(isPresented: $selecting, allowedContentTypes: [.data]) { result in
                        switch result {
                        case .success(let url): importFile(url, into: draft)
                        case .failure(let error):
                            if (error as? CocoaError)?.code != .userCancelled {
                                model.fileIssue(draft: draft, message: "无法读取文件，请重新选择")
                            }
                        }
                    }
            } else {
                UjsLoadingSkeletonView().accessibilityLabel("正在准备邮件")
            }
        }
        .interactiveDismissDisabled(state?.busy == true || state?.draft?.dirty == true)
        .task {
            for await next in model.state {
                guard !Task.isCancelled else { return }
                state = next
            }
        }
        .alert("确认发送？", isPresented: Binding(
            get: { confirm != nil }, set: { if !$0 { confirm = nil } }
        ), presenting: confirm) { draft in
            Button("确认发送") { model.send(confirmed: draft, ignore: ignoreConflict) }
            Button("取消", role: .cancel) {}
        } message: { draft in
            Text(draft.confirmation)
        }
        .confirmationDialog("放弃这封邮件？", isPresented: $discard, titleVisibility: .visible) {
            Button("放弃", role: .destructive) { model.discardDraft() }
            Button("继续编辑", role: .cancel) {}
        } message: { Text("关闭后不会保留草稿。") }
    }

    private func editor(_ draft: MailDraft, sending: Bool) -> some View {
        Form {
            if sending {
                ProgressView("正在发送…")
            } else if draft.unconfirmed {
                Label("发送结果未确认，请先到「已发送」核对，避免重复发送。", systemImage: "exclamationmark.triangle")
            } else if let error = draft.error {
                if case .vpnConflict(let conflict) = onEnum(of: error) {
                    UjsVpnConflictStateView(error: conflict, onRetry: { review(draft) },
                                            onIgnoreAndContinue: { review(draft, ignore: true) })
                } else {
                    UjsErrorStateView(error: error, retryLabel: "重新确认") { review(draft) }
                }
            }
            Section {
                LabeledContent("收件人") {
                    TextField("邮箱地址", text: Binding(get: { draft.recipient }, set: { model.editRecipient(value: $0) }))
                        .keyboardType(.emailAddress).textInputAutocapitalization(.never).autocorrectionDisabled()
                        .multilineTextAlignment(.trailing)
                }
                TextField("主题", text: Binding(get: { draft.subject }, set: { model.editSubject(value: $0) }))
                TextField("正文", text: Binding(get: { draft.body }, set: { model.editBody(value: $0) }), axis: .vertical)
                    .lineLimit(8...)
            } footer: {
                if draft.dirty && !draft.validation.isEmpty { Text(draft.validation) }
            }
            .disabled(sending || draft.unconfirmed || importing)
            Section("附件") {
                ForEach(draft.files, id: \.name) { file in
                    HStack {
                        Label(file.name, systemImage: "paperclip")
                        Spacer()
                        Text(file.sizeLabel).foregroundStyle(.secondary).monospacedDigit()
                        Button("移除", role: .destructive) { model.removeFile(file: file) }
                            .buttonStyle(.borderless).frame(minHeight: UjsTouchTarget.minimum)
                    }
                }
                if !draft.fileIssue.isEmpty {
                    Text(draft.fileIssue).foregroundStyle(.red)
                    Button("忽略并继续") { model.fileIssue(draft: draft, message: "") }
                }
                if importing {
                    ProgressView("正在读取附件…")
                } else {
                    Button("添加附件", systemImage: "paperclip") { selecting = true }
                        .disabled(draft.files.count >= 5 || draft.remainingBytes == 0)
                }
            }
            .disabled(sending || draft.unconfirmed || importing)
            if let url = URL(string: "https://mail.ujs.edu.cn/") {
                Section {
                    Link("在浏览器打开校园邮箱", destination: url).disabled(sending)
                } footer: {
                    Text("最多 5 个附件，合计 10 MB。确认发送后才上传，不附原信及其附件。网页版需单独登录。")
                }
            }
        }
        .privacySensitive()
        .navigationTitle(draft.reply ? "回复" : "写信")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) {
                Button("关闭") {
                    if draft.dirty { discard = true } else { model.discardDraft() }
                }.disabled(sending)
            }
            ToolbarItem(placement: .confirmationAction) {
                Button("发送") { review(draft) }
                    .disabled(sending || importing || draft.unconfirmed || !draft.validation.isEmpty)
            }
        }
    }

    private func importFile(_ url: URL, into draft: MailDraft) {
        importing = true
        let limit = Int(draft.remainingBytes)
        Task { @MainActor in
            defer { importing = false }
            do {
                let data = try await Task.detached(priority: .userInitiated) {
                    let granted = url.startAccessingSecurityScopedResource()
                    defer { if granted { url.stopAccessingSecurityScopedResource() } }
                    let handle = try FileHandle(forReadingFrom: url)
                    defer { handle.closeFile() }
                    var bytes = Data()
                    while bytes.count <= limit {
                        guard let chunk = try handle.read(upToCount: min(65536, limit + 1 - bytes.count)),
                              !chunk.isEmpty else { break }
                        bytes.append(chunk)
                    }
                    return bytes
                }.value
                MailFileBridge.shared.add(model: model, draft: draft, name: url.lastPathComponent, data: data)
            } catch {
                model.fileIssue(draft: draft, message: "无法读取文件，请重新选择")
            }
        }
    }

    private func review(_ draft: MailDraft, ignore: Bool = false) {
        ignoreConflict = ignore
        confirm = draft
    }
}
