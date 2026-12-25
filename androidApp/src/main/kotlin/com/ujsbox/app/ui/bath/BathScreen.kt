package com.ujsbox.app.ui.bath

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsEmptyStateView
import com.ujsbox.app.design.UjsErrorStateView
import com.ujsbox.app.design.UjsLoadingSkeleton
import com.ujsbox.app.design.UjsMaintenanceStateView
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.feature.quzhi.BathAccountStatus
import com.ujsbox.feature.quzhi.BathDashboard
import com.ujsbox.feature.quzhi.BathUiEvent
import com.ujsbox.feature.quzhi.BathUiState
import com.ujsbox.feature.quzhi.BathViewModel

private enum class FullScreenCodeKind { LOGISTICS, DRYER }

private data class FullScreenCodeRequest(
    val kind: FullScreenCodeKind,
    val projectId: String?,
)

private data class PrefixEditorRequest(
    val localOnly: Boolean,
    val projectId: String?,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BathScreen(
    viewModel: BathViewModel,
    onOpenQuzhiWater: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var showLoginSheet by remember { mutableStateOf(false) }
    var prefixEditorRequest by remember { mutableStateOf<PrefixEditorRequest?>(null) }
    var showDryerCandidateSheet by remember { mutableStateOf(false) }
    var showAlertSettingsSheet by remember { mutableStateOf(false) }
    var fullScreenRequest by remember { mutableStateOf<FullScreenCodeRequest?>(null) }

    LaunchedEffect(viewModel) {
        viewModel.onEvent(BathUiEvent.LoadInitial)
    }

    DisposableEffect(viewModel) {
        onDispose {
            fullScreenRequest = null
            prefixEditorRequest = null
            viewModel.onEvent(BathUiEvent.CancelDryerCode)
        }
    }

    val currentDashboard = when (val current = state) {
        is BathUiState.Content -> current.data
        is BathUiState.Empty -> current.data
        is BathUiState.Error -> current.data
        else -> null
    }
    val contentDashboard = (state as? BathUiState.Content)?.data

    // Derive the live full-screen code strictly from the latest Content state (never a stale snapshot).
    val liveFullScreenCode: Triple<String, String, String>? = remember(contentDashboard, fullScreenRequest) {
        val req = fullScreenRequest ?: return@remember null
        val dash = contentDashboard ?: return@remember null
        when (req.kind) {
            FullScreenCodeKind.LOGISTICS -> {
                if (dash.logistics.selectedProjectId != req.projectId) return@remember null
                if (!isFreshDisplayableBathCode(dash.logistics.account, dash.logistics.code, dash.logistics.busy)) {
                    return@remember null
                }
                val code = dash.logistics.code.fullCode ?: return@remember null
                val projectLabel = dash.logistics.projects
                    .firstOrNull { it.projectId == dash.logistics.selectedProjectId }?.label
                val subtitle = projectLabel?.let { "趣智后勤 · $it" } ?: "趣智后勤洗浴"
                Triple("洗浴使用码", subtitle, code)
            }
            FullScreenCodeKind.DRYER -> {
                if (!isFreshDisplayableBathCode(dash.dryer.account, dash.dryer.code, dash.dryer.busy)) {
                    return@remember null
                }
                val code = dash.dryer.code.fullCode ?: return@remember null
                Triple("吹风机使用码", "趣智校园吹风机", code)
            }
        }
    }

    // Reconcile all sensitive overlays on every state transition, including Loading and Maintenance.
    LaunchedEffect(state, liveFullScreenCode) {
        if (state is BathUiState.Maintenance || state is BathUiState.Loading) {
            showLoginSheet = false
            showAlertSettingsSheet = false
            prefixEditorRequest = null
            showDryerCandidateSheet = false
            fullScreenRequest = null
            return@LaunchedEffect
        }
        val dash = currentDashboard
        if (dash == null) {
            prefixEditorRequest = null
            showDryerCandidateSheet = false
            fullScreenRequest = null
            return@LaunchedEffect
        }
        if (dash.logistics.account == BathAccountStatus.SIGNED_IN) {
            showLoginSheet = false
        }
        val activePrefix = prefixEditorRequest
        if (activePrefix != null) {
            val content = contentDashboard
            val projectMatches = content != null &&
                content.logistics.account == BathAccountStatus.SIGNED_IN &&
                content.logistics.selectedProjectId == activePrefix.projectId
            val localValid = !activePrefix.localOnly || (
                content != null &&
                    !content.logistics.code.isFromCache &&
                    !content.logistics.code.suffix.isNullOrBlank()
                )
            if (!projectMatches || !localValid) {
                prefixEditorRequest = null
            }
        }
        if (contentDashboard?.dryer?.account != BathAccountStatus.SIGNED_IN) {
            showDryerCandidateSheet = false
        }
        if (fullScreenRequest != null && liveFullScreenCode == null) {
            fullScreenRequest = null
        }
    }

    fun copyLatestFreshCode(kind: FullScreenCodeKind, expectedProjectId: String? = null) {
        val dash = (viewModel.state.value as? BathUiState.Content)?.data ?: return
        val (code, label) = when (kind) {
            FullScreenCodeKind.LOGISTICS -> {
                if (expectedProjectId != null && dash.logistics.selectedProjectId != expectedProjectId) return
                if (!isFreshDisplayableBathCode(dash.logistics.account, dash.logistics.code, dash.logistics.busy)) return
                (dash.logistics.code.fullCode ?: return) to "洗浴使用码"
            }
            FullScreenCodeKind.DRYER -> {
                if (!isFreshDisplayableBathCode(dash.dryer.account, dash.dryer.code, dash.dryer.busy)) return
                (dash.dryer.code.fullCode ?: return) to "吹风机使用码"
            }
        }
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText(label, code))
        Toast.makeText(context, "已复制$label", Toast.LENGTH_SHORT).show()
    }

    when (val current = state) {
        BathUiState.Loading -> UjsLoadingSkeleton(itemCount = 3)

        is BathUiState.Maintenance -> UjsMaintenanceStateView(notice = current.notice)

        is BathUiState.Empty -> BathUnauthenticatedPane(
            dashboard = current.data,
            onOpenLogisticsLogin = { showLoginSheet = true },
            onOpenQuzhiWater = onOpenQuzhiWater,
        )

        is BathUiState.Error -> Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            UjsErrorStateView(
                error = current.error,
                onRetry = { viewModel.onEvent(BathUiEvent.Refresh) },
            )
            Button(
                onClick = { showLoginSheet = true },
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text(
                    if (current.data.logistics.account == BathAccountStatus.EXPIRED) {
                        "重新登录趣智后勤"
                    } else {
                        "登录趣智后勤热水"
                    },
                )
            }
            OutlinedButton(
                onClick = onOpenQuzhiWater,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("前往趣智饮水登录（吹风机）")
            }
        }

        is BathUiState.Content -> {
            val dash = current.data
            val refreshing = dash.logistics.busy || dash.dryer.busy
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    val tabs = listOf("使用码", "余额账单")
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.weight(1f)) {
                        tabs.forEachIndexed { index, label ->
                            SegmentedButton(
                                selected = selectedTab == index,
                                onClick = { selectedTab = index },
                                shape = SegmentedButtonDefaults.itemShape(index = index, count = tabs.size),
                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text(label)
                            }
                        }
                    }
                    IconButton(
                        onClick = { showAlertSettingsSheet = true },
                        modifier = Modifier.size(UjsTouchTarget.minimum),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_tune),
                            contentDescription = stringResource(R.string.cd_bath_alert_settings),
                        )
                    }
                    IconButton(
                        onClick = { viewModel.onEvent(BathUiEvent.Refresh) },
                        enabled = !refreshing,
                        modifier = Modifier.size(UjsTouchTarget.minimum),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_refresh),
                            contentDescription = stringResource(R.string.cd_refresh),
                        )
                    }
                }

                PullToRefreshBox(
                    isRefreshing = refreshing,
                    onRefresh = { viewModel.onEvent(BathUiEvent.Refresh) },
                    modifier = Modifier.weight(1f),
                ) {
                    if (selectedTab == 0) {
                        BathCodesPane(
                            dashboard = dash,
                            onLoginLogistics = { showLoginSheet = true },
                            onSignOutLogistics = { viewModel.onEvent(BathUiEvent.SignOutLogistics) },
                            onRefresh = { viewModel.onEvent(BathUiEvent.Refresh) },
                            onSelectProject = { viewModel.onEvent(BathUiEvent.SelectProject(it)) },
                            onToggleBathEnabled = { viewModel.onEvent(BathUiEvent.SetBathEnabled(it)) },
                            onSetPrefix = {
                                prefixEditorRequest = PrefixEditorRequest(false, dash.logistics.selectedProjectId)
                            },
                            onSaveLocalPrefix = {
                                prefixEditorRequest = PrefixEditorRequest(true, dash.logistics.selectedProjectId)
                            },
                            onOpenQuzhiWater = onOpenQuzhiWater,
                            onRefreshDryer = { viewModel.onEvent(BathUiEvent.RefreshDryer) },
                            onToggleDryerEnabled = { viewModel.onEvent(BathUiEvent.SetDryerEnabled(it)) },
                            onOpenDryerCandidate = { showDryerCandidateSheet = true },
                            onCopyLogisticsCode = {
                                copyLatestFreshCode(FullScreenCodeKind.LOGISTICS, dash.logistics.selectedProjectId)
                            },
                            onShowLogisticsFullScreen = {
                                fullScreenRequest = FullScreenCodeRequest(
                                    FullScreenCodeKind.LOGISTICS,
                                    dash.logistics.selectedProjectId,
                                )
                            },
                            onCopyDryerCode = { copyLatestFreshCode(FullScreenCodeKind.DRYER) },
                            onShowDryerFullScreen = {
                                fullScreenRequest = FullScreenCodeRequest(FullScreenCodeKind.DRYER, null)
                            },
                        )
                    } else {
                        BathLedgerPane(
                            dashboard = dash,
                            onOpenAlertSettings = { showAlertSettingsSheet = true },
                            onLoadMoreLogisticsBills = { viewModel.onEvent(BathUiEvent.LoadMoreBills) },
                            onRefresh = { viewModel.onEvent(BathUiEvent.Refresh) },
                        )
                    }
                }
            }
        }
    }

    if (showLoginSheet && currentDashboard != null) {
        ModalBottomSheet(
            onDismissRequest = { showLoginSheet = false },
            shape = UjsRadius.sheetShape,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            BathLogisticsLoginSheetContent(
                logistics = currentDashboard.logistics,
                onRequestSmsCode = { viewModel.onEvent(BathUiEvent.RequestSmsCode(it)) },
                onLoginWithSms = { phone, code -> viewModel.onEvent(BathUiEvent.LoginWithSms(phone, code)) },
                onLoginWithPassword = { phone, pwd -> viewModel.onEvent(BathUiEvent.LoginWithPassword(phone, pwd)) },
                onClose = { showLoginSheet = false },
            )
        }
    }

    val activePrefix = prefixEditorRequest
    if (activePrefix != null &&
        contentDashboard != null &&
        contentDashboard.logistics.account == BathAccountStatus.SIGNED_IN &&
        contentDashboard.logistics.selectedProjectId == activePrefix.projectId
    ) {
        val projectLabel = contentDashboard.logistics.projects
            .firstOrNull { it.projectId == activePrefix.projectId }
            ?.label
            .orEmpty()
        BathPrefixEditorDialog(
            localOnly = activePrefix.localOnly,
            projectLabel = projectLabel,
            suffix = contentDashboard.logistics.code.suffix,
            busy = contentDashboard.logistics.busy,
            onDismiss = { prefixEditorRequest = null },
            onSubmit = { prefix ->
                val latest = (viewModel.state.value as? BathUiState.Content)?.data?.logistics
                if (latest != null &&
                    latest.account == BathAccountStatus.SIGNED_IN &&
                    latest.selectedProjectId == activePrefix.projectId
                ) {
                    val localValid = !activePrefix.localOnly || (
                        !latest.code.isFromCache && !latest.code.suffix.isNullOrBlank()
                    )
                    if (localValid) {
                        if (activePrefix.localOnly) {
                            viewModel.onEvent(BathUiEvent.SaveLocalPrefix(prefix))
                        } else {
                            viewModel.onEvent(BathUiEvent.SetPrefix(prefix))
                        }
                    }
                }
                prefixEditorRequest = null
            },
        )
    }

    if (showDryerCandidateSheet && contentDashboard != null && contentDashboard.dryer.account == BathAccountStatus.SIGNED_IN) {
        ModalBottomSheet(
            onDismissRequest = {
                showDryerCandidateSheet = false
                viewModel.onEvent(BathUiEvent.CancelDryerCode)
            },
            shape = UjsRadius.sheetShape,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            BathDryerCandidateSheetContent(
                dryer = contentDashboard.dryer,
                onGenerate = { viewModel.onEvent(BathUiEvent.GenerateDryerCode) },
                onConfirm = {
                    viewModel.onEvent(BathUiEvent.ConfirmDryerCode)
                    showDryerCandidateSheet = false
                },
                onDismiss = {
                    showDryerCandidateSheet = false
                    viewModel.onEvent(BathUiEvent.CancelDryerCode)
                },
            )
        }
    }

    if (showAlertSettingsSheet && currentDashboard != null) {
        ModalBottomSheet(
            onDismissRequest = { showAlertSettingsSheet = false },
            shape = UjsRadius.sheetShape,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            BathAlertSettingsSheetContent(
                alerts = currentDashboard.alerts,
                onSave = { enabled, threshold ->
                    viewModel.onEvent(BathUiEvent.UpdateAlerts(enabled, threshold))
                },
                onClose = { showAlertSettingsSheet = false },
            )
        }
    }

    val activeFullScreen = fullScreenRequest
    if (activeFullScreen != null && liveFullScreenCode != null) {
        val (title, subtitle, code) = liveFullScreenCode
        BathFullScreenCodeDialog(
            title = title,
            subtitle = subtitle,
            codeValue = code,
            onCopy = { copyLatestFreshCode(activeFullScreen.kind, activeFullScreen.projectId) },
            onDismiss = { fullScreenRequest = null },
        )
    }
}

@Composable
private fun BathUnauthenticatedPane(
    dashboard: BathDashboard,
    onOpenLogisticsLogin: () -> Unit,
    onOpenQuzhiWater: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(UjsSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        item(key = "intro") {
            UjsEmptyStateView(
                iconRes = R.drawable.ic_shower,
                title = "洗浴与吹风使用码",
                description = "江大洗浴热水使用「趣智后勤」独立账号，吹风机使用「趣智校园」账号（与胖乖体系独立）。登录任意一端即可开始使用。",
                actionLabel = "登录趣智后勤热水",
                onAction = onOpenLogisticsLogin,
            )
        }
        item(key = "campus_dryer_hint") {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(UjsSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    Text("吹风机使用码（趣智校园）", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "需登录趣智校园账号（与后勤热水账号独立）。前往趣智饮水登录后，本页将自动同步吹风机使用码与当月记录。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(
                        onClick = onOpenQuzhiWater,
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("前往趣智饮水登录")
                    }
                }
            }
        }
        if (dashboard.logistics.smsSent) {
            item(key = "sms_hint") {
                Text(
                    text = "后勤短信验证码已发送，请点击「登录趣智后勤热水」输入验证码。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun BathCodesPane(
    dashboard: BathDashboard,
    onLoginLogistics: () -> Unit,
    onSignOutLogistics: () -> Unit,
    onRefresh: () -> Unit,
    onSelectProject: (String) -> Unit,
    onToggleBathEnabled: (Boolean) -> Unit,
    onSetPrefix: () -> Unit,
    onSaveLocalPrefix: () -> Unit,
    onOpenQuzhiWater: () -> Unit,
    onRefreshDryer: () -> Unit,
    onToggleDryerEnabled: (Boolean) -> Unit,
    onOpenDryerCandidate: () -> Unit,
    onCopyLogisticsCode: () -> Unit,
    onShowLogisticsFullScreen: () -> Unit,
    onCopyDryerCode: () -> Unit,
    onShowDryerFullScreen: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = UjsSpacing.lg, end = UjsSpacing.lg, top = UjsSpacing.xs, bottom = UjsSpacing.xxl),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        item(key = "logistics_code") {
            BathLogisticsCodeCard(
                logistics = dashboard.logistics,
                alerts = dashboard.alerts,
                onLogin = onLoginLogistics,
                onSignOut = onSignOutLogistics,
                onRefresh = onRefresh,
                onSelectProject = onSelectProject,
                onToggleEnabled = onToggleBathEnabled,
                onSetPrefix = onSetPrefix,
                onSaveLocalPrefix = onSaveLocalPrefix,
                onCopyCode = onCopyLogisticsCode,
                onShowFullScreenCode = onShowLogisticsFullScreen,
            )
        }
        item(key = "dryer_code") {
            BathDryerCodeCard(
                dryer = dashboard.dryer,
                alerts = dashboard.alerts,
                onOpenQuzhiWater = onOpenQuzhiWater,
                onRefresh = onRefreshDryer,
                onToggleEnabled = onToggleDryerEnabled,
                onOpenCandidateSheet = onOpenDryerCandidate,
                onCopyCode = onCopyDryerCode,
                onShowFullScreenCode = onShowDryerFullScreen,
            )
        }
    }
}

@Composable
private fun BathLedgerPane(
    dashboard: BathDashboard,
    onOpenAlertSettings: () -> Unit,
    onLoadMoreLogisticsBills: () -> Unit,
    onRefresh: () -> Unit,
) {
    val logisticsBills = dashboard.logistics.ledger.bills
    val campusBills = dashboard.dryer.ledger.bills

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = UjsSpacing.lg, end = UjsSpacing.lg, top = UjsSpacing.xs, bottom = UjsSpacing.xxl),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        item(key = "balance_summary") {
            BathBalanceSummaryCard(
                logistics = dashboard.logistics,
                dryer = dashboard.dryer,
                alerts = dashboard.alerts,
                onOpenAlertSettings = onOpenAlertSettings,
            )
        }

        if (dashboard.logistics.account == BathAccountStatus.SIGNED_IN) {
            item(key = "logistics_bills_header") {
                val synced = formatBathSyncedTime(dashboard.logistics.ledger.lastSyncedEpochMillis)
                val cacheNote = listOfNotNull(
                    if (dashboard.logistics.ledger.isFromCache) "离线缓存（仅第 1 页）" else null,
                    synced?.let { "同步于 $it" },
                ).joinToString(" · ")
                Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                    Text("趣智后勤洗浴账单", style = MaterialTheme.typography.titleMedium)
                    if (cacheNote.isNotEmpty()) {
                        Text(
                            text = cacheNote,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (logisticsBills.isEmpty()) {
                item(key = "logistics_bills_empty") {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = UjsRadius.cardShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "暂无后勤洗浴消费或充值记录。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(UjsSpacing.lg),
                        )
                    }
                }
            } else {
                item(key = "logistics_bills_card") {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = UjsRadius.cardShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm)) {
                            logisticsBills.forEachIndexed { index, bill ->
                                if (index > 0) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                                }
                                BathBillRow(bill)
                            }
                        }
                    }
                }

                if (dashboard.logistics.ledger.hasMore && !dashboard.logistics.ledger.isFromCache) {
                    item(key = "logistics_load_more") {
                        OutlinedButton(
                            onClick = onLoadMoreLogisticsBills,
                            enabled = !dashboard.logistics.busy,
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text(if (dashboard.logistics.busy) "正在加载…" else "加载更多后勤记录")
                        }
                    }
                }
            }
        }

        if (dashboard.dryer.account == BathAccountStatus.SIGNED_IN) {
            item(key = "campus_bills_header") {
                val synced = formatBathSyncedTime(dashboard.dryer.ledger.lastSyncedEpochMillis)
                Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                    Text("趣智校园本月吹风 / 热水记录", style = MaterialTheme.typography.titleMedium)
                    if (synced != null) {
                        Text(
                            text = "同步于 $synced · 仅含趣智校园设备（不含胖乖）",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (campusBills.isEmpty()) {
                item(key = "campus_bills_empty") {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = UjsRadius.cardShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "本月暂无趣智校园吹风机或热水器消费记录。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(UjsSpacing.lg),
                        )
                    }
                }
            } else {
                item(key = "campus_bills_card") {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = UjsRadius.cardShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm)) {
                            campusBills.forEachIndexed { index, bill ->
                                if (index > 0) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                                }
                                BathBillRow(bill)
                            }
                        }
                    }
                }
            }
        }

        if (logisticsBills.isEmpty() && campusBills.isEmpty() &&
            dashboard.logistics.account != BathAccountStatus.SIGNED_IN &&
            dashboard.dryer.account != BathAccountStatus.SIGNED_IN
        ) {
            item(key = "all_empty") {
                UjsEmptyStateView(
                    iconRes = R.drawable.ic_shower,
                    title = "暂无消费记录",
                    description = "登录趣智后勤或趣智校园后即可同步近期消费记录。",
                    actionLabel = "刷新",
                    onAction = onRefresh,
                )
            }
        }
    }
}
