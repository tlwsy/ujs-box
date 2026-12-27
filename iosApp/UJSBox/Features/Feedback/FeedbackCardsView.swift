import SwiftUI
import UIKit
@preconcurrency import UJSBoxShared

struct FeedbackTicketCardView: View {
    let ticket: FeedbackTicket
    let onRetry: () -> Void

    private var needsRetry: Bool {
        ticket.outboxState == .failed || ticket.outboxState == .attachmentFailed
    }

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            HStack(spacing: UjsSpacing.sm) {
                Text(needsRetry
                     ? FeedbackPresentation.outboxStateLabel(ticket.outboxState)
                     : FeedbackPresentation.ticketStatusLabel(ticket.ticketStatus))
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
                    .padding(.horizontal, UjsSpacing.sm)
                    .padding(.vertical, UjsSpacing.xs)
                    .background(
                        UjsSemanticColors.surfaceTertiary,
                        in: RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous)
                    )

                if let number = ticket.issueNumber?.intValue {
                    Text("#\(number)")
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                }

                Spacer(minLength: 0)

                if ticket.hasUnreadUpdates && !ticket.isSpam {
                    Text(ticket.unreadReplyCount > 0 ? "\(ticket.unreadReplyCount) 条新回复" : "有更新")
                        .font(.caption2.weight(.semibold))
                        .monospacedDigit()
                        .foregroundStyle(.white)
                        .padding(.horizontal, UjsSpacing.sm)
                        .padding(.vertical, UjsSpacing.xs)
                        .background(Color.accentColor, in: Capsule())
                }
            }

            Text(ticket.title.isEmpty ? (ticket.bodyText.split(separator: "\n").first.map(String.init) ?? "") : ticket.title)
                .font(.headline)
                .foregroundStyle(.primary)
                .lineLimit(1)

            Text(ticket.bodyText)
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .lineLimit(2)

            HStack(spacing: UjsSpacing.md) {
                Text(FeedbackPresentation.formatTimestamp(ticket.updatedAtEpochMillis))
                    .font(.caption)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)

                Spacer(minLength: 0)

                if !ticket.attachments.isEmpty {
                    Label("\(ticket.attachments.count)", systemImage: "photo")
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                }

                if !ticket.comments.isEmpty || !ticket.pendingComments.isEmpty {
                    let countText = ticket.pendingComments.isEmpty
                        ? "\(ticket.comments.count)"
                        : "\(ticket.comments.count)+\(ticket.pendingComments.count)"
                    Label(countText, systemImage: "bubble.left")
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                }
            }

            if needsRetry {
                HStack(spacing: UjsSpacing.sm) {
                    Text(ticket.lastErrorMessage ?? FeedbackPresentation.outboxStateLabel(ticket.outboxState))
                        .font(.caption)
                        .foregroundStyle(UjsSemanticColors.dangerTint)
                        .lineLimit(2)
                    Spacer(minLength: 0)
                    Button("重试", action: onRetry)
                        .font(.caption.weight(.semibold))
                        .frame(minHeight: UjsTouchTarget.minimum)
                        .buttonStyle(.borderless)
                }
            }
        }
        .padding(.vertical, UjsSpacing.xs)
    }
}

struct FeedbackAttachmentRowView: View {
    @Environment(\.openURL) private var openURL
    let attachment: FeedbackAttachmentItem
    let loadLocalBytes: @MainActor (String) async -> KotlinByteArray?
    var onRemove: (() -> Void)? = nil
    var onRetry: (() -> Void)? = nil

    @State private var thumbnail: UIImage?

    var body: some View {
        HStack(spacing: UjsSpacing.md) {
            Group {
                if let thumbnail {
                    Image(uiImage: thumbnail)
                        .resizable()
                        .scaledToFill()
                } else {
                    Image(systemName: "photo")
                        .foregroundStyle(.secondary)
                }
            }
            .frame(width: UjsTouchTarget.waterPrimary, height: UjsTouchTarget.waterPrimary)
            .background(UjsSemanticColors.surfaceTertiary)
            .clipShape(RoundedRectangle(cornerRadius: UjsRadius.small, style: .continuous))

            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                HStack(spacing: UjsSpacing.sm) {
                    Text(FeedbackPresentation.attachmentStatusLabel(attachment.status))
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(attachment.status == .failed ? UjsSemanticColors.dangerTint : .primary)
                    Text(FeedbackPresentation.formatByteSize(attachment.byteSize))
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                }
                if let error = attachment.lastErrorMessage, !error.isEmpty {
                    Text(error)
                        .font(.caption)
                        .foregroundStyle(UjsSemanticColors.dangerTint)
                }
            }

            Spacer(minLength: 0)

            if attachment.status == .failed, let onRetry {
                Button("重试", action: onRetry)
                    .font(.subheadline.weight(.medium))
                    .frame(minHeight: UjsTouchTarget.minimum)
                    .buttonStyle(.borderless)
            }

            if attachment.status == .uploaded,
               let rawUrl = attachment.url,
               let url = URL(string: rawUrl) {
                Button {
                    openURL(url)
                } label: {
                    Image(systemName: "arrow.up.right.square")
                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                }
                .buttonStyle(.borderless)
                .accessibilityLabel("查看原图")
            }

            if let onRemove {
                Button(role: .destructive, action: onRemove) {
                    Image(systemName: "trash")
                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                }
                .buttonStyle(.borderless)
                .accessibilityLabel("移除截图")
            }
        }
        .task(id: "\(attachment.attachmentId)-\(attachment.status)") {
            guard let bytes = await loadLocalBytes(attachment.attachmentId) else { return }
            let data = FeedbackAttachmentBridge.data(from: bytes)
            thumbnail = UIImage(data: data)
        }
    }
}
