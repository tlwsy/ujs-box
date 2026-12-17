import SwiftUI
@preconcurrency import UJSBoxShared

struct MailComposer: View {
    let model: MailViewModel
    @State private var state: MailUiState?
    @State private var confirm: MailDraft?
    @State private var ignoreConflict = false
    @State private var discard = false

    var body: some View {
        NavigationStack {
            if let state, let draft = state.draft {
                editor(draft, sending: state.busy)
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
            Text("收件人：\(draft.recipient)\n主题：\(draft.subject)")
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
            .disabled(sending || draft.unconfirmed)
            if let url = URL(string: "https://mail.ujs.edu.cn/") {
                Section {
                    Link("在浏览器打开校园邮箱", destination: url).disabled(sending)
                } footer: {
                    Text("仅发送填写的文字，不附原邮件。网页版需单独登录，不会带入草稿。")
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
                    .disabled(sending || draft.unconfirmed || !draft.validation.isEmpty)
            }
        }
    }

    private func review(_ draft: MailDraft, ignore: Bool = false) {
        ignoreConflict = ignore
        confirm = draft
    }
}
