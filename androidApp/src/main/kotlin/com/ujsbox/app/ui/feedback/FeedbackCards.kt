package com.ujsbox.app.ui.feedback

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.feedback.FeedbackAttachmentItem
import com.ujsbox.feature.feedback.FeedbackAttachmentStatus
import com.ujsbox.feature.feedback.FeedbackOutboxState
import com.ujsbox.feature.feedback.FeedbackTicket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun FeedbackTicketCard(
    ticket: FeedbackTicket,
    onOpen: () -> Unit,
    onRetry: () -> Unit,
) {
    val (badgeBg, badgeFg) = ticketStatusColors(ticket)
    val needsRetry = ticket.outboxState == FeedbackOutboxState.FAILED ||
        ticket.outboxState == FeedbackOutboxState.ATTACHMENT_FAILED
    val pendingReplies = ticket.pendingComments.size

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = UjsRadius.cardShape,
        modifier = Modifier
            .fillMaxWidth()
            .clip(UjsRadius.cardShape)
            .clickable(role = Role.Button, onClick = onOpen),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                Surface(color = badgeBg, shape = UjsRadius.smallShape) {
                    Text(
                        text = if (needsRetry) ticket.outboxState.displayLabel() else ticket.ticketStatus.displayLabel(),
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
                ticket.issueNumber?.let { number ->
                    Text(
                        text = "#$number",
                        style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Box(Modifier.weight(1f))
                if (ticket.hasUnreadUpdates && !ticket.isSpam) {
                    Surface(
                        color = MaterialTheme.colorScheme.primary,
                        shape = UjsRadius.capsuleShape,
                    ) {
                        val badgeLabel = if (ticket.unreadReplyCount > 0) "${ticket.unreadReplyCount} 条新回复" else "有更新"
                        Text(
                            text = badgeLabel,
                            style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
                        )
                    }
                }
            }

            Text(
                text = ticket.title.ifBlank { ticket.bodyText.lineSequence().firstOrNull().orEmpty() },
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            Text(
                text = ticket.bodyText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            ) {
                Text(
                    text = formatFeedbackTimestamp(ticket.updatedAtEpochMillis),
                    style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (ticket.attachments.isNotEmpty()) {
                    Text(
                        text = "截图 ${ticket.attachments.size}",
                        style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (ticket.comments.isNotEmpty() || pendingReplies > 0) {
                    val replySummary = if (pendingReplies > 0) {
                        "回复 ${ticket.comments.size} · 待发 $pendingReplies"
                    } else {
                        "回复 ${ticket.comments.size}"
                    }
                    Text(
                        text = replySummary,
                        style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (needsRetry) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    Text(
                        text = ticket.lastErrorMessage ?: ticket.outboxState.displayLabel(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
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
internal fun FeedbackAttachmentThumbnail(
    attachment: FeedbackAttachmentItem,
    loadLocalBytes: suspend (String) -> ByteArray?,
    onRemove: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
    onOpenRemote: ((String) -> Unit)? = null,
) {
    var preview by remember(attachment.attachmentId) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(attachment.attachmentId, attachment.status) {
        val raw = loadLocalBytes(attachment.attachmentId)
        if (raw != null) {
            preview = withContext(Dispatchers.Default) {
                runCatching { BitmapFactory.decodeByteArray(raw, 0, raw.size)?.asImageBitmap() }.getOrNull()
            }
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(UjsSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            Box(
                modifier = Modifier
                    .size(UjsTouchTarget.waterPrimary)
                    .clip(UjsRadius.smallShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                val bitmap = preview
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.matchParentSize(),
                    )
                } else {
                    Icon(
                        painter = painterResource(R.drawable.ic_photo_library),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    Text(
                        text = attachment.status.displayLabel(),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (attachment.status == FeedbackAttachmentStatus.FAILED) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    )
                    Text(
                        text = formatByteSize(attachment.byteSize),
                        style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                attachment.lastErrorMessage?.takeIf { it.isNotBlank() }?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }

            if (attachment.status == FeedbackAttachmentStatus.FAILED && onRetry != null) {
                OutlinedButton(
                    onClick = onRetry,
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("重试")
                }
            }

            val remoteUrl = attachment.url
            if (attachment.status == FeedbackAttachmentStatus.UPLOADED && !remoteUrl.isNullOrBlank() && onOpenRemote != null) {
                IconButton(
                    onClick = { onOpenRemote(remoteUrl) },
                    modifier = Modifier.size(UjsTouchTarget.minimum),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_open_in_new),
                        contentDescription = "查看原图",
                    )
                }
            }

            if (onRemove != null) {
                IconButton(
                    onClick = onRemove,
                    modifier = Modifier.size(UjsTouchTarget.minimum),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_delete),
                        contentDescription = "移除截图",
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}
