package com.ujsbox.app.ui.feedback

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.FeedbackWatchBridge
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsEmptyStateView
import com.ujsbox.app.design.UjsErrorStateView
import com.ujsbox.app.design.UjsLoadingSkeleton
import com.ujsbox.app.design.UjsMaintenanceStateView
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.feedback.FeedbackListUiState
import com.ujsbox.feature.feedback.FeedbackUiEvent
import com.ujsbox.feature.feedback.FeedbackViewModel

@Composable
internal fun FeedbackScreen(
    viewModel: FeedbackViewModel,
) {
    val context = LocalContext.current
    val listState by viewModel.listState.collectAsStateWithLifecycle()
    val composerState by viewModel.composerState.collectAsStateWithLifecycle()
    val detailState by viewModel.detailState.collectAsStateWithLifecycle()
    val relaySettings by viewModel.relaySettings.collectAsStateWithLifecycle()
    val summary by viewModel.summaryState.collectAsStateWithLifecycle()
    var showComposer by rememberSaveable { mutableStateOf(false) }
    var permissionRefreshTick by remember { mutableIntStateOf(0) }
    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        permissionRefreshTick += 1
    }
    val canNotify = remember(context, permissionRefreshTick) { FeedbackWatchBridge.canNotify(context) }

    LaunchedEffect(viewModel) {
        viewModel.onEvent(FeedbackUiEvent.SetDeviceInfo(currentAndroidDeviceInfo()))
        viewModel.onEvent(FeedbackUiEvent.LoadInitial)
        FeedbackWatchBridge.clearDeliveredNotifications(context)
    }

    val maintenanceState = listState as? FeedbackListUiState.Maintenance
    LaunchedEffect(maintenanceState != null) {
        if (maintenanceState != null) {
            showComposer = false
        }
    }
    if (maintenanceState != null) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
        ) {
            UjsMaintenanceStateView(notice = maintenanceState.notice)
        }
        return
    }

    val activeDetail = detailState
    if (activeDetail != null) {
        FeedbackDetailPane(
            state = activeDetail,
            loadLocalBytes = viewModel::localAttachmentBytes,
            onEvent = viewModel::onEvent,
        )
        return
    }

    Box(modifier = Modifier.fillMaxSize()) {
        when (val state = listState) {
            FeedbackListUiState.Loading -> UjsLoadingSkeleton()

            is FeedbackListUiState.Maintenance -> Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
            ) {
                UjsMaintenanceStateView(notice = state.notice)
            }

            is FeedbackListUiState.Error -> Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = UjsSpacing.lg),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                UjsErrorStateView(
                    error = state.error.toDomainError(),
                    messageOverride = state.error.message,
                    onRetry = { viewModel.onEvent(FeedbackUiEvent.Refresh) },
                )
                FilledTonalButton(
                    onClick = { showComposer = true },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_add),
                        contentDescription = null,
                        modifier = Modifier.size(UjsSpacing.lg),
                    )
                    Text("离线新建反馈", modifier = Modifier.padding(start = UjsSpacing.sm))
                }
            }

            FeedbackListUiState.Empty -> Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = UjsSpacing.lg),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                UjsEmptyStateView(
                    iconRes = R.drawable.ic_edit,
                    title = "暂无反馈记录",
                    description = if (relaySettings.relayConfigured) {
                        "离线也可填写，联网后自动同步。"
                    } else {
                        "可先离线暂存，或直接前往 GitHub 反馈。"
                    },
                    actionLabel = "新建反馈",
                    onAction = { showComposer = true },
                )
                if (!relaySettings.relayConfigured) {
                    OutlinedButton(
                        onClick = { openExternalUrl(context, relaySettings.fallbackGitHubUrl) },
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

            is FeedbackListUiState.Content -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(UjsSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                ) {
                    item(key = "actions") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                        ) {
                            Button(
                                onClick = { showComposer = true },
                                shape = UjsRadius.capsuleShape,
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_add),
                                    contentDescription = null,
                                    modifier = Modifier.size(UjsSpacing.lg),
                                )
                                Text("新建反馈", modifier = Modifier.padding(start = UjsSpacing.sm))
                            }
                            IconButton(
                                onClick = { viewModel.onEvent(FeedbackUiEvent.Refresh) },
                                enabled = !state.refreshing,
                                modifier = Modifier.size(UjsTouchTarget.minimum),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_refresh),
                                    contentDescription = "刷新反馈状态",
                                )
                            }
                        }
                    }

                    if (!relaySettings.relayConfigured) {
                        item(key = "unconfigured_banner") {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                shape = UjsRadius.cardShape,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(UjsSpacing.md),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                                ) {
                                    Text(
                                        text = "中继暂未配置，反馈已保存在本机。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f),
                                    )
                                    OutlinedButton(
                                        onClick = { openExternalUrl(context, relaySettings.fallbackGitHubUrl) },
                                        shape = UjsRadius.capsuleShape,
                                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                                    ) {
                                        Text("GitHub")
                                    }
                                }
                            }
                        }
                    }

                    state.error?.let { err ->
                        item(key = "sync_error") {
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer,
                                shape = UjsRadius.cardShape,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(UjsSpacing.md),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                                ) {
                                    Text(
                                        text = err.message,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.weight(1f),
                                    )
                                    OutlinedButton(
                                        onClick = { viewModel.onEvent(FeedbackUiEvent.Refresh) },
                                        shape = UjsRadius.capsuleShape,
                                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                                    ) {
                                        Text("重试")
                                    }
                                }
                            }
                        }
                    }

                    if (!canNotify) {
                        item(key = "notification_permission") {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                shape = UjsRadius.cardShape,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(UjsSpacing.md),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                                ) {
                                    Text(
                                        text = "开启通知以接收维护者回复提醒。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f),
                                    )
                                    OutlinedButton(
                                        onClick = {
                                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                                FeedbackWatchBridge.needsPermission(context)
                                            ) {
                                                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                            } else {
                                                runCatching {
                                                    context.startActivity(FeedbackWatchBridge.notificationSettingsIntent(context))
                                                }
                                            }
                                        },
                                        shape = UjsRadius.capsuleShape,
                                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                                    ) {
                                        Text("开启通知")
                                    }
                                }
                            }
                        }
                    }

                    if (summary.pendingOutboxCount > 0) {
                        item(key = "pending_summary") {
                            Text(
                                text = "待同步 ${summary.pendingOutboxCount} 项",
                                style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    items(state.tickets, key = { it.localId }) { ticket ->
                        FeedbackTicketCard(
                            ticket = ticket,
                            onOpen = { viewModel.onEvent(FeedbackUiEvent.OpenDetail(ticket.localId)) },
                            onRetry = { viewModel.onEvent(FeedbackUiEvent.RetrySubmission(ticket.localId)) },
                        )
                    }
                }
            }
        }
    }

    if (showComposer) {
        FeedbackComposerSheet(
            state = composerState,
            loadLocalBytes = viewModel::localAttachmentBytes,
            onEvent = viewModel::onEvent,
            onDismiss = { showComposer = false },
        )
    }
}
