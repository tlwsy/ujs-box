import SwiftUI
@preconcurrency import UJSBoxShared

struct FeedbackDetailView: View {
    @Environment(\.openURL) private var openURL
    let model: FeedbackViewModel
    let state: FeedbackDetailUiState

    var body: some View {
        Group {
            if let ticket = state.ticket {
                List {
                    headerSection(ticket)

                    if !ticket.attachments.isEmpty {
                        Section("截图 (\(ticket.attachments.count))") {
                            ForEach(ticket.attachments, id: \.attachmentId) { attachment in
                                FeedbackAttachmentRowView(
                                    attachment: attachment,
                                    loadLocalBytes: { id in
                                        try? await model.localAttachmentBytes(attachmentId: id)
                                    },
                                    onRetry: {
                                        model.onEvent(event: FeedbackUiEventRetryAttachmentUpload(
                                            localId: ticket.localId,
                                            attachmentId: attachment.attachmentId
                                        ))
                                    }
                                )
                            }
                        }
                    }

                    if !ticket.comments.isEmpty || !ticket.pendingComments.isEmpty {
                        Section("回复与追评 (\(ticket.comments.count + ticket.pendingComments.count))") {
                            ForEach(ticket.comments, id: \.id) { comment in
                                commentRow(comment)
                            }
                            ForEach(ticket.pendingComments, id: \.clientCommentId) { pending in
                                pendingCommentRow(pending, localId: ticket.localId)
                            }
                        }
                    }

                    if let error = state.error {
                        Section {
                            Text(error.message)
                                .font(.footnote)
                                .foregroundStyle(UjsSemanticColors.dangerTint)
                        }
                    }
                }
                .listStyle(.insetGrouped)
                .refreshable {
                    model.onEvent(event: FeedbackUiEventRefresh.shared)
                }
                .ujsBottomBar {
                    if !ticket.isSpam {
                        followUpBar(isPendingTicket: ticket.remoteFeedbackId == nil)
                    } else {
                        Text("此反馈已由维护者归档关闭，无法继续追评。")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                            .frame(maxWidth: .infinity)
                            .padding(UjsSpacing.md)
                            .ujsGlassSurface(cornerRadius: UjsRadius.card)
                            .padding(.horizontal, UjsSpacing.lg)
                            .padding(.bottom, UjsSpacing.sm)
                    }
                }
            } else if state.loading {
                UjsLoadingSkeletonView()
            } else {
                UjsEmptyStateView(
                    systemImage: "exclamationmark.triangle",
                    title: "找不到这条反馈",
                    description: state.error?.message ?? "反馈可能已被清除或尚未同步。",
                    actionTitle: "返回列表",
                    onAction: { model.onEvent(event: FeedbackUiEventCloseDetail.shared) }
                )
            }
        }
        .navigationTitle("反馈详情")
        .navigationBarTitleDisplayMode(.inline)
    }

    @ViewBuilder
    private func headerSection(_ ticket: FeedbackTicket) -> some View {
        Section {
            VStack(alignment: .leading, spacing: UjsSpacing.md) {
                HStack(spacing: UjsSpacing.sm) {
                    Text(FeedbackPresentation.ticketStatusLabel(ticket.ticketStatus))
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(FeedbackPresentation.statusTint(ticket))
                        .padding(.horizontal, UjsSpacing.sm)
                        .padding(.vertical, UjsSpacing.xs)
                        .background(
                            FeedbackPresentation.statusTint(ticket).opacity(0.14),
                            in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                        )

                    Text(FeedbackPresentation.categoryLabel(ticket.category))
                        .font(.caption)
                        .foregroundStyle(.secondary)

                    if ticket.outboxState != .synced {
                        Text(FeedbackPresentation.outboxStateLabel(ticket.outboxState))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }

                Text(ticket.title.isEmpty ? FeedbackPresentation.categoryLabel(ticket.category) : ticket.title)
                    .font(.headline)

                Text(ticket.bodyText)
                    .font(.body)
                    .textSelection(.enabled)

                if let info = ticket.deviceInfo {
                    Text("\(info.appVersion) · \(info.osVersion) · \(info.deviceModel)")
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                }

                HStack {
                    Text(FeedbackPresentation.formatTimestamp(ticket.createdAtEpochMillis))
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)

                    Spacer(minLength: 0)

                    if let rawUrl = ticket.issueUrl,
                       let url = URL(string: rawUrl),
                       let number = ticket.issueNumber?.intValue {
                        Button {
                            openURL(url)
                        } label: {
                            Label("GitHub #\(number)", systemImage: "arrow.up.right.square")
                                .font(.caption.weight(.semibold))
                                .monospacedDigit()
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .buttonStyle(.borderless)
                    }
                }

                if ticket.outboxState == .failed || ticket.outboxState == .attachmentFailed {
                    if let error = ticket.lastErrorMessage {
                        Text(error)
                            .font(.footnote)
                            .foregroundStyle(UjsSemanticColors.dangerTint)
                    }
                    HStack(spacing: UjsSpacing.sm) {
                        Button("重新发送") {
                            model.onEvent(event: FeedbackUiEventRetrySubmission(localId: ticket.localId))
                        }
                        .frame(minHeight: UjsTouchTarget.minimum)
                        .ujsGlassButton(prominent: true)

                        if ticket.outboxState == .attachmentFailed {
                            Button("跳过失败截图") {
                                model.onEvent(event: FeedbackUiEventSubmitWithoutFailedAttachments(localId: ticket.localId))
                            }
                            .frame(minHeight: UjsTouchTarget.minimum)
                            .ujsGlassButton()
                        }
                    }
                }
            }
            .padding(.vertical, UjsSpacing.xs)
        }
    }

    private func commentRow(_ comment: FeedbackComment) -> some View {
        let isMaintainer = comment.authorRole == .maintainer
        return VStack(alignment: .leading, spacing: UjsSpacing.xs) {
            HStack {
                Text(isMaintainer ? (comment.authorLabel.isEmpty ? "维护者" : comment.authorLabel) : "我")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(isMaintainer ? Color.accentColor : .primary)
                Spacer(minLength: 0)
                Text(FeedbackPresentation.formatTimestamp(comment.createdAtEpochMillis))
                    .font(.caption)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
            }
            Text(comment.body)
                .font(.body)
                .textSelection(.enabled)
        }
        .padding(.vertical, UjsSpacing.xs)
    }

    private func pendingCommentRow(_ pending: FeedbackPendingComment, localId: String) -> some View {
        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
            HStack {
                Text("我 · \(FeedbackPresentation.commentStatusLabel(pending.status))")
                    .font(.subheadline.weight(.semibold))
                Spacer(minLength: 0)
                Text(FeedbackPresentation.formatTimestamp(pending.createdAtEpochMillis))
                    .font(.caption)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
            }
            Text(pending.body)
                .font(.body)
            if pending.status == .failed {
                HStack {
                    Text(pending.lastErrorMessage ?? "发送失败")
                        .font(.caption)
                        .foregroundStyle(UjsSemanticColors.dangerTint)
                    Spacer(minLength: 0)
                    Button("重试") {
                        model.onEvent(event: FeedbackUiEventRetryFollowUpComment(
                            localId: localId,
                            clientCommentId: pending.clientCommentId
                        ))
                    }
                    .font(.caption.weight(.semibold))
                    .frame(minHeight: UjsTouchTarget.minimum)
                    .buttonStyle(.borderless)
                }
            }
        }
        .padding(.vertical, UjsSpacing.xs)
    }

    private func followUpBar(isPendingTicket: Bool) -> some View {
        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
            if isPendingTicket {
                Text("反馈送达后将自动发送追评。")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            HStack(spacing: UjsSpacing.sm) {
                TextField("补充说明或回复…", text: Binding(
                    get: { state.followUpText },
                    set: { model.onEvent(event: FeedbackUiEventSetFollowUpText(text: $0)) }
                ), axis: .vertical)
                .lineLimit(1...4)
                .padding(.horizontal, UjsSpacing.md)
                .padding(.vertical, UjsSpacing.sm)
                .background(
                    UjsSemanticColors.surfaceSecondary,
                    in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
                )

                Button {
                    model.onEvent(event: FeedbackUiEventSendFollowUpComment.shared)
                } label: {
                    Text("发送")
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton(prominent: true)
                .disabled(state.followUpText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            }
        }
        .padding(.horizontal, UjsSpacing.lg)
        .padding(.vertical, UjsSpacing.sm)
        .ujsGlassSurface(cornerRadius: UjsRadius.sheet)
        .padding(.horizontal, UjsSpacing.md)
        .padding(.bottom, UjsSpacing.sm)
    }
}
