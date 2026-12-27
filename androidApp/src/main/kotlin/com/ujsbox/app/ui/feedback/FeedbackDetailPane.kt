package com.ujsbox.app.ui.feedback

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsEmptyStateView
import com.ujsbox.app.design.UjsLoadingSkeleton
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.feedback.FeedbackAuthorRole
import com.ujsbox.feature.feedback.FeedbackComment
import com.ujsbox.feature.feedback.FeedbackCommentStatus
import com.ujsbox.feature.feedback.FeedbackDetailUiState
import com.ujsbox.feature.feedback.FeedbackOutboxState
import com.ujsbox.feature.feedback.FeedbackPendingComment
import com.ujsbox.feature.feedback.FeedbackTicket
import com.ujsbox.feature.feedback.FeedbackUiEvent

@Composable
internal fun FeedbackDetailPane(
    state: FeedbackDetailUiState,
    loadLocalBytes: suspend (String) -> ByteArray?,
    onEvent: (FeedbackUiEvent) -> Unit,
) {
    val context = LocalContext.current
    val ticket = state.ticket

    if (ticket == null) {
        if (state.loading) {
            UjsLoadingSkeleton()
        } else {
            UjsEmptyStateView(
                iconRes = R.drawable.ic_warning,
                title = "找不到这条反馈",
                description = state.error?.message ?: "反馈可能已被清除或尚未同步。",
                actionLabel = "返回列表",
                onAction = { onEvent(FeedbackUiEvent.CloseDetail) },
            )
        }
        return
    }

    Column(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            item(key = "header") {
                TicketHeaderCard(
                    ticket = ticket,
                    onOpenIssue = { url -> openExternalUrl(context, url) },
                    onRetrySubmission = { onEvent(FeedbackUiEvent.RetrySubmission(ticket.localId)) },
                    onSkipFailedAttachments = { onEvent(FeedbackUiEvent.SubmitWithoutFailedAttachments(ticket.localId)) },
                )
            }

            if (ticket.attachments.isNotEmpty()) {
                item(key = "attachments_title") {
                    Text(
                        text = "截图 (${ticket.attachments.size})",
                        style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                    )
                }
                items(ticket.attachments, key = { "att_${it.attachmentId}" }) { attachment ->
                    FeedbackAttachmentThumbnail(
                        attachment = attachment,
                        loadLocalBytes = loadLocalBytes,
                        onRetry = {
                            onEvent(FeedbackUiEvent.RetryAttachmentUpload(ticket.localId, attachment.attachmentId))
                        },
                        onOpenRemote = { url -> openExternalUrl(context, url) },
                    )
                }
            }

            if (ticket.comments.isNotEmpty() || ticket.pendingComments.isNotEmpty()) {
                item(key = "comments_title") {
                    Text(
                        text = "回复与追评 (${ticket.comments.size + ticket.pendingComments.size})",
                        style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                    )
                }
            }

            items(ticket.comments, key = { "c_${it.id}" }) { comment ->
                CommentBubbleCard(comment)
            }

            items(ticket.pendingComments, key = { "p_${it.clientCommentId}" }) { pending ->
                PendingCommentCard(
                    pending = pending,
                    onRetry = {
                        onEvent(FeedbackUiEvent.RetryFollowUpComment(ticket.localId, pending.clientCommentId))
                    },
                )
            }

            state.error?.let { err ->
                item(key = "detail_error") {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = UjsRadius.cardShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = err.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(UjsSpacing.md),
                        )
                    }
                }
            }
        }

        if (!ticket.isSpam) {
            FollowUpComposerBar(
                text = state.followUpText,
                isPendingTicket = ticket.remoteFeedbackId == null,
                onTextChange = { onEvent(FeedbackUiEvent.SetFollowUpText(it)) },
                onSend = { onEvent(FeedbackUiEvent.SendFollowUpComment) },
            )
        } else {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "此反馈已由维护者归档关闭，无法继续追评。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(UjsSpacing.lg),
                )
            }
        }
    }
}

@Composable
private fun TicketHeaderCard(
    ticket: FeedbackTicket,
    onOpenIssue: (String) -> Unit,
    onRetrySubmission: () -> Unit,
    onSkipFailedAttachments: () -> Unit,
) {
    val (badgeBg, badgeFg) = ticketStatusColors(ticket)
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
            ) {
                Surface(color = badgeBg, shape = UjsRadius.smallShape) {
                    Text(
                        text = ticket.ticketStatus.displayLabel(),
                        style = MaterialTheme.typography.labelMedium,
                        color = badgeFg,
                        modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
                    )
                }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = UjsRadius.smallShape,
                ) {
                    Text(
                        text = ticket.category.displayLabel(),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
                    )
                }
                if (ticket.outboxState != FeedbackOutboxState.SYNCED) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = UjsRadius.smallShape,
                    ) {
                        Text(
                            text = ticket.outboxState.displayLabel(),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
                        )
                    }
                }
            }

            Text(
                text = ticket.title.ifBlank { ticket.category.displayLabel() },
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )

            Text(
                text = ticket.bodyText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )

            ticket.deviceInfo?.let { info ->
                Text(
                    text = "${info.appVersion} · ${info.osVersion} · ${info.deviceModel}",
                    style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = formatFeedbackTimestamp(ticket.createdAtEpochMillis),
                    style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val issueUrl = ticket.issueUrl
                val issueNumber = ticket.issueNumber
                if (!issueUrl.isNullOrBlank() && issueNumber != null) {
                    FilledTonalButton(
                        onClick = { onOpenIssue(issueUrl) },
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_open_in_new),
                            contentDescription = null,
                            modifier = Modifier.size(UjsSpacing.lg),
                        )
                        Text(
                            text = "GitHub #$issueNumber",
                            style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                            modifier = Modifier.padding(start = UjsSpacing.sm),
                        )
                    }
                }
            }

            if (ticket.outboxState == FeedbackOutboxState.FAILED ||
                ticket.outboxState == FeedbackOutboxState.ATTACHMENT_FAILED
            ) {
                ticket.lastErrorMessage?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    Button(
                        onClick = onRetrySubmission,
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("重新发送")
                    }
                    if (ticket.outboxState == FeedbackOutboxState.ATTACHMENT_FAILED) {
                        OutlinedButton(
                            onClick = onSkipFailedAttachments,
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("跳过失败截图并发送")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CommentBubbleCard(comment: FeedbackComment) {
    val isMaintainer = comment.authorRole == FeedbackAuthorRole.MAINTAINER
    val containerColor = if (isMaintainer) {
        MaterialTheme.colorScheme.surfaceContainerHigh
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }
    Surface(
        color = containerColor,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(UjsSpacing.md),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = if (isMaintainer) {
                        comment.authorLabel.ifBlank { "维护者" }
                    } else {
                        "我"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isMaintainer) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = formatFeedbackTimestamp(comment.createdAtEpochMillis),
                    style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = comment.body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun PendingCommentCard(
    pending: FeedbackPendingComment,
    onRetry: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(UjsSpacing.md),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("我 · ${pending.status.displayLabel()}", style = MaterialTheme.typography.labelLarge)
                Text(
                    text = formatFeedbackTimestamp(pending.createdAtEpochMillis),
                    style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(text = pending.body, style = MaterialTheme.typography.bodyMedium)
            if (pending.status == FeedbackCommentStatus.FAILED) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    Text(
                        text = pending.lastErrorMessage ?: "发送失败",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(
                        onClick = onRetry,
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("重试")
                    }
                }
            }
        }
    }
}

@Composable
private fun FollowUpComposerBar(
    text: String,
    isPendingTicket: Boolean,
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
        ) {
            if (isPendingTicket) {
                Text(
                    text = "反馈送达后将自动发送追评。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                OutlinedTextField(
                    value = text,
                    onValueChange = onTextChange,
                    placeholder = { Text("补充说明或回复…") },
                    maxLines = 4,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = onSend,
                    enabled = text.trim().isNotEmpty(),
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("发送")
                }
            }
        }
    }
}
