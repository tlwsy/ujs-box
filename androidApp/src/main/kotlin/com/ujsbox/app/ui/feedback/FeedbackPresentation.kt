package com.ujsbox.app.ui.feedback

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.ujsbox.app.BuildConfig
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.core.common.DomainError
import com.ujsbox.feature.feedback.FeedbackAttachmentStatus
import com.ujsbox.feature.feedback.FeedbackCategory
import com.ujsbox.feature.feedback.FeedbackCommentStatus
import com.ujsbox.feature.feedback.FeedbackDeviceInfo
import com.ujsbox.feature.feedback.FeedbackError
import com.ujsbox.feature.feedback.FeedbackOutboxState
import com.ujsbox.feature.feedback.FeedbackTicket
import com.ujsbox.feature.feedback.FeedbackTicketStatus
import java.text.DateFormat
import java.util.Date
import java.util.Locale

internal fun currentAndroidDeviceInfo(): FeedbackDeviceInfo {
    val manufacturer = Build.MANUFACTURER.orEmpty().trim()
    val model = Build.MODEL.orEmpty().trim()
    val productModel = when {
        model.isBlank() -> "Android"
        manufacturer.isBlank() || model.startsWith(manufacturer, ignoreCase = true) -> model
        else -> "$manufacturer $model"
    }
    return FeedbackDeviceInfo(
        appVersion = BuildConfig.VERSION_NAME,
        osVersion = "Android ${Build.VERSION.RELEASE.orEmpty().ifBlank { Build.VERSION.SDK_INT.toString() }}",
        deviceModel = productModel,
    )
}

internal fun FeedbackCategory.displayLabel(): String = when (this) {
    FeedbackCategory.BUG -> "问题反馈"
    FeedbackCategory.SUGGESTION -> "功能建议"
    FeedbackCategory.OTHER -> "其他"
}

internal fun FeedbackTicketStatus.displayLabel(): String = when (this) {
    FeedbackTicketStatus.PENDING_SEND -> "待发送"
    FeedbackTicketStatus.OPEN -> "待处理"
    FeedbackTicketStatus.REPLIED -> "已回复"
    FeedbackTicketStatus.CLOSED -> "已关闭"
}

internal fun FeedbackOutboxState.displayLabel(): String = when (this) {
    FeedbackOutboxState.PENDING -> "待发送"
    FeedbackOutboxState.UPLOADING_ATTACHMENTS -> "上传截图中"
    FeedbackOutboxState.SUBMITTING -> "提交中"
    FeedbackOutboxState.ATTACHMENT_FAILED -> "截图上传失败"
    FeedbackOutboxState.FAILED -> "发送失败"
    FeedbackOutboxState.SYNCED -> "已送达"
}

internal fun FeedbackAttachmentStatus.displayLabel(): String = when (this) {
    FeedbackAttachmentStatus.LOCAL_PENDING -> "待上传"
    FeedbackAttachmentStatus.UPLOADING -> "上传中"
    FeedbackAttachmentStatus.UPLOADED -> "已上传"
    FeedbackAttachmentStatus.FAILED -> "上传失败"
}

internal fun FeedbackCommentStatus.displayLabel(): String = when (this) {
    FeedbackCommentStatus.PENDING -> "待发送"
    FeedbackCommentStatus.SENDING -> "发送中"
    FeedbackCommentStatus.FAILED -> "发送失败"
}

@Composable
internal fun ticketStatusColors(ticket: FeedbackTicket): Pair<Color, Color> {
    val semantic = LocalUjsSemanticColors.current
    if (ticket.outboxState == FeedbackOutboxState.FAILED ||
        ticket.outboxState == FeedbackOutboxState.ATTACHMENT_FAILED
    ) {
        return MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
    }
    return when (ticket.ticketStatus) {
        FeedbackTicketStatus.PENDING_SEND -> semantic.warningContainer to semantic.onWarningContainer
        FeedbackTicketStatus.OPEN -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        FeedbackTicketStatus.REPLIED -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        FeedbackTicketStatus.CLOSED -> MaterialTheme.colorScheme.surfaceContainerHighest to MaterialTheme.colorScheme.onSurfaceVariant
    }
}

internal fun formatFeedbackTimestamp(epochMillis: Long): String = runCatching {
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Locale.getDefault())
        .format(Date(epochMillis))
}.getOrDefault("—")

internal fun formatByteSize(bytes: Int): String = when {
    bytes >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024 -> String.format(Locale.US, "%d KB", (bytes + 512) / 1024)
    else -> "$bytes B"
}

internal fun FeedbackError.toDomainError(): DomainError = when (this) {
    FeedbackError.NETWORK -> DomainError.NetworkUnavailable
    FeedbackError.TIMEOUT -> DomainError.Timeout
    FeedbackError.PARSE -> DomainError.ParseFailure(message)
    FeedbackError.SERVER, FeedbackError.RATE_LIMITED -> DomainError.HttpFailure(503, message)
    else -> DomainError.Unknown(message)
}

internal fun openExternalUrl(context: Context, url: String) {
    val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return
    if (uri.scheme?.lowercase(Locale.US) !in setOf("https", "http")) return
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "未找到可打开链接的浏览器", Toast.LENGTH_SHORT).show()
    } catch (_: SecurityException) {
        Toast.makeText(context, "无法打开外部链接", Toast.LENGTH_SHORT).show()
    }
}
