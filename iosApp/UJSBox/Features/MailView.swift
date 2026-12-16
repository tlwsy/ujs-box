import SwiftUI
@preconcurrency import UJSBoxShared

struct MailView: View {
    let model: MailViewModel
    let onLogin: () -> Void
    #if DEBUG
    var allowsWebmail = true
    #else
    private var allowsWebmail: Bool { true }
    #endif

    @State private var state: MailUiState?
    @State private var reading: String?
    @State private var deleting: String?
    @State private var writing = false

    var body: some View {
        List {
            if let state, !state.loading {
                let showingCache = state.fromCache && !state.folders.isEmpty
                if let error = campusErrorForDisplay(state.error, showingCache: showingCache) {
                    MailIssue(error: error, onLogin: onLogin) { model.refresh(ignore: $0) }
                }
                if !state.folders.isEmpty {
                    mailbox(state)
                } else if state.error == nil {
                    UjsEmptyStateView(systemImage: "tray", title: "还没有文件夹",
                                      description: "请刷新以同步校园邮箱。", actionTitle: "刷新") {
                        model.refresh(ignore: false)
                    }
                }
            } else {
                UjsLoadingSkeletonView().accessibilityLabel("正在同步邮箱")
            }
        }
        .listStyle(.plain)
        .navigationTitle("校园邮箱")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if let state, !state.folders.isEmpty {
                ToolbarItem(placement: .principal) {
                    MailFoldersMenu(state: state) { model.selectFolder(id: $0) }
                        .disabled(state.working || state.fromCache)
                }
                ToolbarItemGroup(placement: .topBarTrailing) {
                    if state.working {
                        ProgressView().accessibilityLabel("正在同步邮箱")
                    } else {
                        Button("刷新邮箱", systemImage: "arrow.clockwise") { model.refresh(ignore: false) }
                    }
                    Button("网页写信", systemImage: "square.and.pencil") { writing = true }
                        .disabled(!allowsWebmail || state.working || state.fromCache)
                }
            }
        }
        .searchable(text: Binding(get: { state?.query ?? "" }, set: { model.search(query: $0) }),
                    placement: .navigationBarDrawer(displayMode: .always), prompt: "搜索主题、发件人或摘要")
        .onSubmit(of: .search) {
            if let state, !state.working, !state.fromCache { model.submitSearch() }
        }
        .refreshable { await refresh() }
        .navigationDestination(item: $reading) { id in
            MailDetailView(model: model, messageID: id, onLogin: onLogin, allowsWebmail: allowsWebmail)
        }
        .modifier(MailPresentation(model: model, allowsWebmail: allowsWebmail, state: state,
                                   deleting: $deleting, writing: $writing, reply: false,
                                   onLogin: onLogin, active: reading == nil))
        .task {
            for await next in model.state {
                guard !Task.isCancelled else { return }
                state = next
                if next.folders.isEmpty { deleting = nil; writing = false }
            }
        }
    }

    private func refresh() async {
        guard let state, !state.working, !state.folders.isEmpty else { return }
        model.refresh(ignore: false)
        for await next in model.state {
            if Task.isCancelled || !next.refreshing { return }
        }
    }

    @ViewBuilder private func mailbox(_ state: MailUiState) -> some View {
        let messages = state.visibleMessages
        let searching = !state.query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        let locked = state.working || state.fromCache
        if state.fromCache {
            Label("离线信封 · 刷新后可读信和操作邮件", systemImage: "internaldrive")
                .font(.subheadline).foregroundStyle(.secondary)
        } else if searching || !state.remoteQuery.isEmpty {
            HStack {
                Text(state.remoteQuery.isEmpty ? "本地筛选" : "服务器结果：\(state.remoteQuery)")
                    .font(.subheadline).foregroundStyle(.secondary)
                Spacer()
                Button { model.submitSearch() } label: {
                    Text(state.query.isEmpty ? "返回文件夹" : "搜索服务器").frame(minHeight: UjsTouchTarget.minimum)
                }
                .buttonStyle(.borderless)
                .disabled(state.working)
            }
        }
        if messages.isEmpty {
            if state.refreshing {
                UjsLoadingSkeletonView(count: 2)
            } else if state.error == nil || state.fromCache {
                UjsEmptyStateView(systemImage: searching ? "magnifyingglass" : "tray",
                                  title: searching ? "没有匹配的邮件" : "暂无邮件",
                                  description: searching ? "试试其他关键词，或清除搜索条件。" : "此文件夹中没有可显示的邮件。")
            }
        }
        ForEach(messages, id: \.mailId) { message in
            MailRow(message: message, open: {
                guard !locked, reading == nil else { return }
                model.openMessage(id: message.mailId)
                reading = message.mailId
            }, star: { model.toggleStar(id: message.mailId) })
            .disabled(locked)
            .swipeActions(edge: .leading, allowsFullSwipe: false) {
                if !locked {
                    Button(message.readAction, systemImage: message.readSymbol) { model.toggleRead(id: message.mailId) }
                        .tint(.accentColor)
                }
            }
            .swipeActions(edge: .trailing, allowsFullSwipe: false) {
                if !locked {
                    Button("删除", systemImage: "trash") { deleting = message.mailId }
                        .tint(UjsSemanticColors.dangerTint)
                    Button(message.starAction, systemImage: message.starSymbol) { model.toggleStar(id: message.mailId) }
                        .tint(UjsSemanticColors.warningTint)
                }
            }
            .contextMenu {
                if !locked {
                    Button(message.readAction, systemImage: message.readSymbol) { model.toggleRead(id: message.mailId) }
                    Button(message.starAction, systemImage: message.starSymbol) { model.toggleStar(id: message.mailId) }
                    Button("删除", systemImage: "trash", role: .destructive) { deleting = message.mailId }
                }
            }
        }
        if state.nextPage >= 0, !state.fromCache {
            Button { model.nextPage() } label: {
                Text(state.refreshing ? "正在加载…" : "加载更多邮件")
                    .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum)
            }
            .disabled(state.working)
            .task(id: state.nextPage) {
                // Do not drain every page when a local search leaves the footer visible.
                guard !state.working, state.error == nil, !messages.isEmpty,
                      state.query.trimmingCharacters(in: .whitespacesAndNewlines) == state.remoteQuery else { return }
                model.nextPage()
            }
        }
    }
}

private struct MailFoldersMenu: View {
    let state: MailUiState
    let select: (String) -> Void

    var body: some View {
        let current = state.folders.first { $0.id == state.folderId }
        Menu {
            ForEach(state.folders, id: \.id) { folder in
                Button { select(folder.id) } label: {
                    Label("\(folder.name) · \(folder.unreadCount) 未读", systemImage: folder.id == state.folderId ? "checkmark" : "folder")
                }
            }
        } label: {
            HStack(spacing: UjsSpacing.xs) {
                Text(current?.name ?? "校园邮箱").lineLimit(1)
                if let current, current.unreadCount > 0 {
                    Text("\(current.unreadCount)").foregroundStyle(.tint).accessibilityLabel("\(current.unreadCount) 封未读")
                }
                Image(systemName: "chevron.down").font(.caption).accessibilityHidden(true)
            }
            .font(.headline).frame(minHeight: UjsTouchTarget.minimum)
        }
        .monospacedDigit().accessibilityHint("切换邮箱文件夹")
    }
}

extension MailEnvelope {
    var subjectTitle: String { subject.isEmpty ? "（无主题）" : subject }
    var senderTitle: String { senderName.isEmpty ? (senderAddress.isEmpty ? "未知发件人" : senderAddress) : senderName }
    var readAction: String { isUnread ? "标为已读" : "标为未读" }
    var readSymbol: String { isUnread ? "envelope.open" : "envelope.badge" }
    var starAction: String { isStarred ? "取消星标" : "添加星标" }
    var starSymbol: String { isStarred ? "star.fill" : "star" }

    func timeLabel(full: Bool) -> String {
        guard timestampEpochSec > 0 else { return displayTime }
        let date = Date(timeIntervalSince1970: TimeInterval(timestampEpochSec))
        if full { return date.formatted(date: .abbreviated, time: .standard) }
        if Calendar.current.isDateInToday(date) { return date.formatted(date: .omitted, time: .shortened) }
        if Calendar.current.isDateInYesterday(date) { return "昨天" }
        return date.formatted(.dateTime.month().day())
    }
}

private struct MailRow: View {
    @Environment(\.dynamicTypeSize) private var typeSize
    let message: MailEnvelope
    let open: () -> Void
    let star: () -> Void

    var body: some View {
        HStack(alignment: .top, spacing: UjsSpacing.xs) {
            Button(action: open) {
                HStack(alignment: .firstTextBaseline, spacing: UjsSpacing.sm) {
                    Image(systemName: "circle.fill").font(.caption2).foregroundStyle(.blue)
                        .opacity(message.isUnread ? 1 : 0).accessibilityHidden(true)
                    VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                        let layout = typeSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading)) : AnyLayout(HStackLayout())
                        layout {
                            Text(message.senderTitle).font(.body.weight(message.isUnread ? .bold : .regular))
                                .lineLimit(typeSize.isAccessibilitySize ? nil : 1).frame(maxWidth: .infinity, alignment: .leading)
                            HStack(spacing: UjsSpacing.xs) {
                                if message.hasAttachment { Image(systemName: "paperclip").accessibilityLabel("有附件") }
                                Text(message.timeLabel(full: false)).monospacedDigit()
                            }
                            .font(.caption).foregroundStyle(.secondary).fixedSize(horizontal: true, vertical: false)
                        }
                        Text(message.subjectTitle).font(.subheadline.weight(message.isUnread ? .semibold : .regular))
                            .lineLimit(typeSize.isAccessibilitySize ? nil : 1)
                        if !message.snippet.isEmpty {
                            Text(message.snippet).font(.subheadline).foregroundStyle(.secondary).lineLimit(2)
                        }
                    }
                }
                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain).accessibilityValue(message.isUnread ? "未读" : "已读")
            Button(action: star) {
                Image(systemName: message.starSymbol)
                    .foregroundStyle(message.isStarred ? UjsSemanticColors.warningTint : Color.secondary)
                    .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain).accessibilityLabel(message.starAction)
        }
        .padding(.vertical, UjsSpacing.xs)
    }
}

extension MailUiState {
    var working: Bool { loading || refreshing || busy || detailLoading }
}

struct MailIssue: View {
    let error: DomainError
    let onLogin: () -> Void
    let retry: (Bool) -> Void

    var body: some View {
        switch onEnum(of: error) {
        case .authExpired:
            UjsErrorStateView(error: error, retryLabel: "登录校园账号", onRetry: onLogin)
        case .vpnConflict(let conflict):
            UjsVpnConflictStateView(error: conflict, onRetry: { retry(false) }, onIgnoreAndContinue: { retry(true) })
        default:
            UjsErrorStateView(error: error) { retry(false) }
        }
    }
}

/// Only the pending confirmation is local. The shared model owns optimistic changes and rollback.
struct MailPresentation: ViewModifier {
    let model: MailViewModel
    let allowsWebmail: Bool
    let state: MailUiState?
    @Binding var deleting: String?
    @Binding var writing: Bool
    let reply: Bool
    let onLogin: () -> Void
    var active = true
    @State private var loginAfterDismiss = false

    func body(content: Content) -> some View {
        content
            .confirmationDialog("确认删除这封邮件？", isPresented: Binding(
                get: { deleting != nil }, set: { if !$0 { deleting = nil } }
            ), titleVisibility: .visible, presenting: deleting) { id in
                Button("删除邮件", role: .destructive) {
                    guard let state, !state.working, !state.fromCache,
                          state.detail?.envelope.mailId == id || state.messages.contains(where: { $0.mailId == id }) else { return }
                    model.deleteMessage(id: id)
                }
                Button("取消", role: .cancel) {}
            } message: { _ in
                #if DEBUG
                Text(allowsWebmail ? "删除会同步到校园邮箱。" : "仅删除示例邮件，不影响校园邮箱。")
                #else
                Text("删除会同步到校园邮箱。")
                #endif
            }
            .safeAreaInset(edge: .bottom) {
                if active, let feedback = state?.feedback, !feedback.isEmpty {
                    HStack(spacing: UjsSpacing.sm) {
                        Label(feedback, systemImage: "arrow.uturn.backward.circle").font(.subheadline)
                        Spacer()
                        Button { model.dismissFeedback() } label: {
                            Image(systemName: "xmark").frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                        }
                        .accessibilityLabel("关闭操作提示")
                    }
                    .padding(.horizontal, UjsSpacing.lg)
                    .background(UjsSemanticColors.surfaceSecondary)
                    .onAppear { AccessibilityNotification.Announcement(feedback).post() }
                }
            }
            .sheet(isPresented: allowsWebmail ? $writing : .constant(false), onDismiss: {
                model.dismissWebmail()
                if loginAfterDismiss {
                    loginAfterDismiss = false
                    onLogin()
                }
            }) {
                MailComposer(model: model, reply: reply) { loginAfterDismiss = true }
            }
            .task(id: active) {
                guard active, allowsWebmail else { return }
                // The shared launch may complete after the user closes a still-loading sheet.
                for await plan in model.webmailPlan {
                    guard !Task.isCancelled else { return }
                    if plan != nil, !writing { model.dismissWebmail() }
                }
            }
    }
}
