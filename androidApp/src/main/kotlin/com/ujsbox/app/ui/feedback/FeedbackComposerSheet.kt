package com.ujsbox.app.ui.feedback

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.feedback.FeedbackCategory
import com.ujsbox.feature.feedback.FeedbackComposerUiState
import com.ujsbox.feature.feedback.FeedbackUiEvent
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FeedbackComposerSheet(
    state: FeedbackComposerUiState,
    loadLocalBytes: suspend (String) -> ByteArray?,
    onEvent: (FeedbackUiEvent) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var baselineEnqueuedId by remember { mutableStateOf(state.lastEnqueuedLocalId) }
    var imageError by remember { mutableStateOf<String?>(null) }
    var processingImages by remember { mutableStateOf(false) }
    var imageBatchVersion by remember { mutableIntStateOf(0) }
    var imageJob by remember { mutableStateOf<Job?>(null) }

    fun cancelPendingImages() {
        imageBatchVersion += 1
        imageJob?.cancel()
        imageJob = null
        processingImages = false
    }

    DisposableEffect(Unit) {
        onDispose { cancelPendingImages() }
    }

    LaunchedEffect(state.lastEnqueuedLocalId) {
        if (state.lastEnqueuedLocalId != null && state.lastEnqueuedLocalId != baselineEnqueuedId) {
            baselineEnqueuedId = state.lastEnqueuedLocalId
            cancelPendingImages()
            onDismiss()
        }
    }

    val remainingSlots = (3 - state.attachments.size).coerceAtLeast(0)
    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 3),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        cancelPendingImages()
        val batch = imageBatchVersion
        val slots = (3 - state.attachments.size).coerceAtLeast(0)
        imageJob = scope.launch {
            processingImages = true
            imageError = null
            try {
                val allowed = uris.take(slots)
                for (uri in allowed) {
                    if (!isActive || batch != imageBatchVersion) break
                    val prepared = prepareFeedbackScreenshot(context, uri)
                    if (!isActive || batch != imageBatchVersion) break
                    prepared.onSuccess { attachment ->
                        if (isActive && batch == imageBatchVersion) {
                            onEvent(FeedbackUiEvent.AddAttachment(attachment.bytes, attachment.contentType))
                        }
                    }.onFailure { err ->
                        if (isActive && batch == imageBatchVersion) {
                            imageError = (err as? FeedbackAttachmentException)?.userMessage ?: "无法处理所选图片"
                        }
                    }
                }
            } finally {
                if (batch == imageBatchVersion) {
                    processingImages = false
                    imageJob = null
                }
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = {
            cancelPendingImages()
            onDismiss()
        },
        shape = UjsRadius.sheetShape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = UjsSpacing.lg)
                .padding(bottom = UjsSpacing.xxxl),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("新建反馈", style = MaterialTheme.typography.titleLarge)
                if (state.draft.title.isNotBlank() || state.draft.bodyText.isNotBlank() || state.attachments.isNotEmpty() || processingImages) {
                    TextButton(
                        onClick = {
                            cancelPendingImages()
                            imageError = null
                            onEvent(FeedbackUiEvent.ClearDraft)
                        },
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("清空草稿")
                    }
                }
            }

            if (!state.relayConfigured) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = UjsRadius.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(UjsSpacing.md),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    ) {
                        Text(
                            text = "反馈中继暂未配置，提交后将离线保存在本地发件箱，也可直接前往 GitHub 提交。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(
                            onClick = { openExternalUrl(context, state.fallbackGitHubUrl) },
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_open_in_new),
                                contentDescription = null,
                                modifier = Modifier.size(UjsSpacing.lg),
                            )
                            Text("前往 GitHub", modifier = Modifier.padding(start = UjsSpacing.sm))
                        }
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
            ) {
                FeedbackCategory.entries.forEach { category ->
                    FilterChip(
                        selected = state.draft.category == category,
                        onClick = { onEvent(FeedbackUiEvent.SetCategory(category)) },
                        label = { Text(category.displayLabel()) },
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    )
                }
            }

            OutlinedTextField(
                value = state.draft.title,
                onValueChange = { onEvent(FeedbackUiEvent.SetTitle(it)) },
                label = { Text("标题") },
                singleLine = true,
                supportingText = {
                    Text(
                        text = "${state.draft.title.length}/120",
                        style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = state.draft.bodyText,
                onValueChange = { onEvent(FeedbackUiEvent.SetDescription(it)) },
                label = { Text("问题描述或建议") },
                minLines = 4,
                maxLines = 8,
                supportingText = {
                    Text(
                        text = "${state.draft.bodyText.length}/5000",
                        style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            )

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(UjsSpacing.md),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "截图 (${state.attachments.size}/3)",
                            style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                        )
                        OutlinedButton(
                            onClick = {
                                photoPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                )
                            },
                            enabled = remainingSlots > 0 && !processingImages,
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_photo_library),
                                contentDescription = null,
                                modifier = Modifier.size(UjsSpacing.lg),
                            )
                            Text(
                                text = if (processingImages) "处理中…" else "添加截图",
                                modifier = Modifier.padding(start = UjsSpacing.sm),
                            )
                        }
                    }

                    Text(
                        text = state.screenshotReminder,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    imageError?.let { err ->
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }

                    state.attachments.forEach { attachment ->
                        FeedbackAttachmentThumbnail(
                            attachment = attachment,
                            loadLocalBytes = loadLocalBytes,
                            onRemove = { onEvent(FeedbackUiEvent.RemoveAttachment(attachment.attachmentId)) },
                        )
                    }
                }
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = state.draft.includeDeviceInfo,
                            role = Role.Switch,
                            onValueChange = { onEvent(FeedbackUiEvent.SetIncludeDeviceInfo(it)) },
                        )
                        .padding(UjsSpacing.md),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("附带设备与版本信息", style = MaterialTheme.typography.titleSmall)
                        Switch(checked = state.draft.includeDeviceInfo, onCheckedChange = null)
                    }
                    state.deviceInfo?.let { info ->
                        Text(
                            text = "${info.appVersion} · ${info.osVersion} · ${info.deviceModel}",
                            style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(UjsSpacing.md),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    Text(
                        text = state.publicDisclosure,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = state.clearDataWarning,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            (state.error?.message ?: state.validationMessage)?.let { notice ->
                Text(
                    text = notice,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Button(
                onClick = { onEvent(FeedbackUiEvent.Submit) },
                enabled = state.canSubmit && !processingImages,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                if (state.submitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(UjsSpacing.xl),
                        strokeWidth = UjsSpacing.xs / 2,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                } else {
                    Text(if (state.relayConfigured) "提交反馈" else "保存到离线发件箱")
                }
            }
        }
    }
}
