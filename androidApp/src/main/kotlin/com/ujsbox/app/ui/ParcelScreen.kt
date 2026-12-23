package com.ujsbox.app.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsEmptyStateView
import com.ujsbox.app.design.UjsErrorStateView
import com.ujsbox.app.design.UjsLoadingSkeleton
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.core.common.MaintenanceNotice
import com.ujsbox.feature.parcel.ParcelIdentitySource
import com.ujsbox.feature.parcel.ParcelOverdueLevel
import com.ujsbox.feature.parcel.ParcelRecord
import com.ujsbox.feature.parcel.ParcelTab
import com.ujsbox.feature.parcel.ParcelUiEvent
import com.ujsbox.feature.parcel.ParcelUiState
import com.ujsbox.feature.parcel.ParcelViewModel
import com.ujsbox.feature.parcel.ParcelWebPolicy
import com.ujsbox.feature.parcel.ParcelWebSessionPhase
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ParcelScreen(
    viewModel: ParcelViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var showSmsImportSheet by remember { mutableStateOf(false) }
    var editorTarget by remember { mutableStateOf<ParcelEditorMode?>(null) }
    var showLogoutDialog by remember { mutableStateOf(false) }
    var showClearPickedUpDialog by remember { mutableStateOf(false) }
    var fallbackWebUrl by remember { mutableStateOf<String?>(null) }
    var isScreenResumed by remember { mutableStateOf(true) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { isScreenResumed = true }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { isScreenResumed = false }

    val contentState = state as? ParcelUiState.Content
    val shouldProtectIdentityWindow = contentState != null &&
        contentState.activeTab == ParcelTab.IDENTITY_CODE &&
        !contentState.isLoggingOutOfficialSession
    val identityForegroundActive = shouldProtectIdentityWindow && isScreenResumed
    val shouldBoostBrightness = shouldProtectIdentityWindow && contentState.scanCodeVisible

    // Keep shared ViewModel synchronized with identity foreground lifecycle per docs/parcel-m2-contracts.md.
    LaunchedEffect(viewModel, identityForegroundActive) {
        viewModel.onEvent(ParcelUiEvent.SetIdentityForegroundActive(identityForegroundActive))
    }
    DisposableEffect(viewModel) {
        onDispose {
            viewModel.onEvent(ParcelUiEvent.SetIdentityForegroundActive(false))
        }
    }

    ParcelWindowProtectionEffect(
        secureEnabled = shouldProtectIdentityWindow,
        boostBrightness = shouldBoostBrightness,
    )

    // Execute isolated WebView session cleanup via view-independent coordinator keyed by (viewModel, token).
    LaunchedEffect(viewModel, contentState?.isLoggingOutOfficialSession, contentState?.logoutRequestToken) {
        val current = contentState ?: return@LaunchedEffect
        if (!current.isLoggingOutOfficialSession || current.logoutRequestToken == 0L) return@LaunchedEffect
        fallbackWebUrl = null
        ParcelWebSessionCoordinator.requestLogoutCleanup(viewModel, current.logoutRequestToken)
    }

    Box(modifier = modifier.fillMaxSize()) {
        when (val current = state) {
            ParcelUiState.Loading -> UjsLoadingSkeleton()

            is ParcelUiState.Error -> UjsErrorStateView(
                error = current.error,
                onRetry = { viewModel.onEvent(ParcelUiEvent.Refresh) },
            )

            is ParcelUiState.Maintenance -> ParcelMaintenancePane(
                notice = current.notice,
                onOpenIsolatedFallback = { safeUrl -> fallbackWebUrl = safeUrl },
            )

            is ParcelUiState.Content -> ParcelContentPane(
                state = current,
                isScreenResumed = isScreenResumed,
                onEvent = viewModel::onEvent,
                onOpenSmsImport = { showSmsImportSheet = true },
                onOpenAddManual = { editorTarget = ParcelEditorMode.Add },
                onEditRecord = { editorTarget = ParcelEditorMode.Edit(it) },
                onConfirmLogout = { showLogoutDialog = true },
                onConfirmClearPickedUp = { showClearPickedUpDialog = true },
                onCopyCode = { code ->
                    copyPlainText(context, "UJSBoxPickupCode", code)
                    Toast.makeText(context, "已复制取件码", Toast.LENGTH_SHORT).show()
                },
            )
        }
    }

    if (showSmsImportSheet && state is ParcelUiState.Content) {
        ModalBottomSheet(
            onDismissRequest = { showSmsImportSheet = false },
            shape = UjsRadius.sheetShape,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            ParcelSmsImportSheetContent(
                previewParser = viewModel::previewSmsImport,
                onConfirmImport = { raw ->
                    viewModel.onEvent(ParcelUiEvent.ImportFromText(raw))
                    showSmsImportSheet = false
                },
                onDismiss = { showSmsImportSheet = false },
            )
        }
    }

    val activeEditor = editorTarget
    if (activeEditor != null && state is ParcelUiState.Content) {
        ModalBottomSheet(
            onDismissRequest = { editorTarget = null },
            shape = UjsRadius.sheetShape,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            ParcelManualEditorSheetContent(
                editing = (activeEditor as? ParcelEditorMode.Edit)?.record,
                onSave = { code, station, courier, shelf, note ->
                    when (activeEditor) {
                        ParcelEditorMode.Add -> viewModel.onEvent(
                            ParcelUiEvent.AddManualParcel(code, station, courier, shelf, note),
                        )
                        is ParcelEditorMode.Edit -> viewModel.onEvent(
                            ParcelUiEvent.UpdateParcel(activeEditor.record.id, code, station, courier, shelf, note),
                        )
                    }
                    editorTarget = null
                },
                onDismiss = { editorTarget = null },
            )
        }
    }

    if (showLogoutDialog) {
        AlertDialog(
            onDismissRequest = { showLogoutDialog = false },
            title = { Text("退出淘宝官方登录？") },
            text = { Text("将清除驿站取件专属网页的登录会话与缓存，不会删除本机已保存的取件码记录，也不会影响校内服务。") },
            confirmButton = {
                Button(
                    onClick = {
                        showLogoutDialog = false
                        viewModel.onEvent(ParcelUiEvent.RequestLogoutOfficialSession)
                    },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("确认退出")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showLogoutDialog = false },
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("取消")
                }
            },
        )
    }

    if (showClearPickedUpDialog) {
        AlertDialog(
            onDismissRequest = { showClearPickedUpDialog = false },
            title = { Text("清空已取记录？") },
            text = { Text("仅删除“已取历史”中的记录，待取包裹不会被影响。") },
            confirmButton = {
                Button(
                    onClick = {
                        showClearPickedUpDialog = false
                        viewModel.onEvent(ParcelUiEvent.ClearPickedUp)
                    },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("清空")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showClearPickedUpDialog = false },
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("取消")
                }
            },
        )
    }

    fallbackWebUrl?.let { url ->
        ParcelIsolatedFallbackDialog(
            url = url,
            title = "官方取件页面",
            onDismiss = { fallbackWebUrl = null },
        )
    }
}

private sealed interface ParcelEditorMode {
    data object Add : ParcelEditorMode
    data class Edit(val record: ParcelRecord) : ParcelEditorMode
}

@Composable
private fun ParcelMaintenancePane(
    notice: MaintenanceNotice,
    onOpenIsolatedFallback: (String) -> Unit,
) {
    val fallbackUrl = notice.originalServiceUrl?.takeIf(ParcelWebPolicy::isAllowedNavigationUrl)
        ?: ParcelWebPolicy.TAOBAO_IDENTITY_URL
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(UjsSpacing.lg),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = UjsRadius.cardShape,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(UjsSpacing.lg),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            ) {
                Surface(shape = UjsRadius.capsuleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Icon(
                        painter = painterResource(R.drawable.ic_build),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.padding(UjsSpacing.md).size(UjsSpacing.xxl),
                    )
                }
                Text(
                    text = notice.title.ifBlank { "驿站取件维护中" },
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    text = notice.message.ifBlank { "请稍后重试，或点击下方在隔离网页中打开官方取件页面。" },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = { onOpenIsolatedFallback(fallbackUrl) },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_open_in_new),
                        contentDescription = null,
                        modifier = Modifier.size(UjsSpacing.xl),
                    )
                    Text("在隔离网页中打开官方页面", modifier = Modifier.padding(start = UjsSpacing.sm))
                }
            }
        }
    }
}

@Composable
private fun ParcelContentPane(
    state: ParcelUiState.Content,
    isScreenResumed: Boolean,
    onEvent: (ParcelUiEvent) -> Unit,
    onOpenSmsImport: () -> Unit,
    onOpenAddManual: () -> Unit,
    onEditRecord: (ParcelRecord) -> Unit,
    onConfirmLogout: () -> Unit,
    onConfirmClearPickedUp: () -> Unit,
    onCopyCode: (String) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
        ) {
            SegmentedButton(
                selected = state.activeTab == ParcelTab.IDENTITY_CODE,
                onClick = { onEvent(ParcelUiEvent.SelectTab(ParcelTab.IDENTITY_CODE)) },
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("身份码")
            }
            SegmentedButton(
                selected = state.activeTab == ParcelTab.PICKUP_CODES,
                onClick = { onEvent(ParcelUiEvent.SelectTab(ParcelTab.PICKUP_CODES)) },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                val label = if (state.pendingCount > 0) "取件码 (${state.pendingCount})" else "取件码"
                Text(label, style = MaterialTheme.typography.labelLarge.tabularNumbers())
            }
        }

        if (state.inlineError != null || state.inlineNotice != null) {
            val isError = state.inlineError != null
            val message = state.inlineError ?: state.inlineNotice.orEmpty()
            Surface(
                color = if (isError) MaterialTheme.colorScheme.errorContainer
                else MaterialTheme.colorScheme.secondaryContainer,
                contentColor = if (isError) MaterialTheme.colorScheme.onErrorContainer
                else MaterialTheme.colorScheme.onSecondaryContainer,
                shape = UjsRadius.smallShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.xs),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = UjsSpacing.md, end = UjsSpacing.xs, top = UjsSpacing.xs, bottom = UjsSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = { onEvent(ParcelUiEvent.DismissNotice) },
                        modifier = Modifier.size(UjsTouchTarget.minimum),
                    ) {
                        Icon(painterResource(R.drawable.ic_close), stringResource(R.string.cd_close))
                    }
                }
            }
        }

        when (state.activeTab) {
            ParcelTab.IDENTITY_CODE -> ParcelIdentityTabPane(
                state = state,
                isScreenResumed = isScreenResumed,
                onEvent = onEvent,
                onConfirmLogout = onConfirmLogout,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
            ParcelTab.PICKUP_CODES -> ParcelPickupCodesTabPane(
                state = state,
                onEvent = onEvent,
                onOpenSmsImport = onOpenSmsImport,
                onOpenAddManual = onOpenAddManual,
                onEditRecord = onEditRecord,
                onConfirmClearPickedUp = onConfirmClearPickedUp,
                onCopyCode = onCopyCode,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        }
    }
}

private const val IDENTITY_AUTO_REFRESH_SECONDS = 60

@Composable
private fun ParcelIdentityTabPane(
    state: ParcelUiState.Content,
    isScreenResumed: Boolean,
    onEvent: (ParcelUiEvent) -> Unit,
    onConfirmLogout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var refreshToken by remember { mutableIntStateOf(0) }
    var autoRefreshCountdown by remember { mutableIntStateOf(IDENTITY_AUTO_REFRESH_SECONDS) }
    val semantic = LocalUjsSemanticColors.current

    // Trigger official in-page refresh button periodically while foregrounded & READY (never runs in background).
    val autoRefreshEnabled = isScreenResumed &&
        state.activeTab == ParcelTab.IDENTITY_CODE &&
        state.identityWebPhase == ParcelWebSessionPhase.READY &&
        !state.isLoggingOutOfficialSession
    LaunchedEffect(autoRefreshEnabled, state.identitySource, refreshToken) {
        autoRefreshCountdown = IDENTITY_AUTO_REFRESH_SECONDS
        if (!autoRefreshEnabled) return@LaunchedEffect
        while (autoRefreshCountdown > 0) {
            delay(1_000L)
            autoRefreshCountdown -= 1
        }
        refreshToken += 1
    }

    Column(
        modifier = modifier.padding(horizontal = UjsSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            FilterChip(
                selected = state.identitySource == ParcelIdentitySource.TAOBAO,
                onClick = { onEvent(ParcelUiEvent.SelectIdentitySource(ParcelIdentitySource.TAOBAO)) },
                label = { Text("淘宝身份码") },
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            )
            FilterChip(
                selected = state.identitySource == ParcelIdentitySource.CAINIAO,
                onClick = { onEvent(ParcelUiEvent.SelectIdentitySource(ParcelIdentitySource.CAINIAO)) },
                label = { Text("菜鸟身份码") },
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            )
            Spacer(Modifier.weight(1f))
            IconButton(
                onClick = { refreshToken += 1 },
                enabled = !state.isLoggingOutOfficialSession,
                modifier = Modifier.size(UjsTouchTarget.minimum),
            ) {
                Icon(painterResource(R.drawable.ic_refresh), stringResource(R.string.cd_refresh))
            }
            if (state.hasOfficialSessionHint || state.identityWebPhase == ParcelWebSessionPhase.READY) {
                IconButton(
                    onClick = onConfirmLogout,
                    enabled = !state.isLoggingOutOfficialSession,
                    modifier = Modifier.size(UjsTouchTarget.minimum),
                ) {
                    Icon(painterResource(R.drawable.ic_logout), stringResource(R.string.cd_logout_official))
                }
            }
        }

        val bannerText = when {
            state.isLoggingOutOfficialSession -> "正在清除官方网页会话…"
            state.identityWebPhase == ParcelWebSessionPhase.READY && state.scanCodeVisible ->
                "动态身份码已就绪 · 约 ${autoRefreshCountdown}s 后自动换码 · 已提亮，点击条码横屏放大"
            state.identityWebPhase == ParcelWebSessionPhase.READY ->
                "动态身份码已加载 · 约 ${autoRefreshCountdown}s 后自动换码 · 点击条码可横屏放大"
            state.identityWebPhase == ParcelWebSessionPhase.EXPIRED ->
                state.identityWebMessage ?: "身份码已过期，请点击右上角刷新"
            state.identityWebPhase == ParcelWebSessionPhase.LOGIN_REQUIRED ->
                state.identityWebMessage ?: "请在下方官方登录页完成淘宝授权（凭据不经由本应用保存）"
            state.identityWebPhase == ParcelWebSessionPhase.CHALLENGE_REQUIRED ->
                state.identityWebMessage ?: "触发官方安全验证，请在下方完成后自动恢复"
            state.identityWebPhase == ParcelWebSessionPhase.ERROR ->
                state.identityWebMessage ?: "官方页面暂不可用，请重试或切换至取件码"
            else -> "正在连接官方身份码页面…"
        }
        val bannerBg = when (state.identityWebPhase) {
            ParcelWebSessionPhase.EXPIRED, ParcelWebSessionPhase.CHALLENGE_REQUIRED -> semantic.warningContainer
            ParcelWebSessionPhase.ERROR -> MaterialTheme.colorScheme.errorContainer
            ParcelWebSessionPhase.READY -> MaterialTheme.colorScheme.primaryContainer
            else -> MaterialTheme.colorScheme.surfaceContainerHigh
        }
        val bannerFg = when (state.identityWebPhase) {
            ParcelWebSessionPhase.EXPIRED, ParcelWebSessionPhase.CHALLENGE_REQUIRED -> semantic.onWarningContainer
            ParcelWebSessionPhase.ERROR -> MaterialTheme.colorScheme.onErrorContainer
            ParcelWebSessionPhase.READY -> MaterialTheme.colorScheme.onPrimaryContainer
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        }
        Surface(
            color = bannerBg,
            contentColor = bannerFg,
            shape = UjsRadius.smallShape,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = bannerText,
                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                modifier = Modifier.padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.sm),
            )
        }

        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = UjsRadius.cardShape,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(bottom = UjsSpacing.md),
        ) {
            if (state.isLoggingOutOfficialSession) {
                UjsLoadingSkeleton(itemCount = 2)
            } else {
                ParcelIsolatedWebView(
                    mode = ParcelWebMode.IDENTITY,
                    identitySource = state.identitySource,
                    refreshToken = refreshToken,
                    active = state.activeTab == ParcelTab.IDENTITY_CODE,
                    onReportPhase = { phase, message ->
                        onEvent(ParcelUiEvent.ReportIdentityWebPhase(phase, message))
                    },
                    onReportScanVisibility = { visible ->
                        onEvent(ParcelUiEvent.ReportScanCodeVisibility(visible))
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

@Composable
private fun ParcelPickupCodesTabPane(
    state: ParcelUiState.Content,
    onEvent: (ParcelUiEvent) -> Unit,
    onOpenSmsImport: () -> Unit,
    onOpenAddManual: () -> Unit,
    onEditRecord: (ParcelRecord) -> Unit,
    onConfirmClearPickedUp: () -> Unit,
    onCopyCode: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var officialExpanded by remember { mutableStateOf(false) }
    var officialRefreshToken by remember { mutableIntStateOf(0) }
    var officialOverrideUrl by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(
            start = UjsSpacing.lg,
            end = UjsSpacing.lg,
            top = UjsSpacing.xs,
            bottom = UjsSpacing.xxl,
        ),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        item(key = "actions") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                FilledTonalButton(
                    onClick = onOpenSmsImport,
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = UjsTouchTarget.minimum),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_content_paste),
                        contentDescription = null,
                        modifier = Modifier.size(UjsSpacing.xl),
                    )
                    Text("粘贴短信", modifier = Modifier.padding(start = UjsSpacing.sm))
                }
                OutlinedButton(
                    onClick = onOpenAddManual,
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = UjsTouchTarget.minimum),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_add),
                        contentDescription = null,
                        modifier = Modifier.size(UjsSpacing.xl),
                    )
                    Text("手动添加", modifier = Modifier.padding(start = UjsSpacing.sm))
                }
            }
        }

        item(key = "official_parcels") {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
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
                        Column(modifier = Modifier.weight(1f)) {
                            Text("官方待取包裹", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = officialParcelsSubtitle(state.officialParcelsPhase, state.officialParcelsMessage),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (officialExpanded) {
                            IconButton(
                                onClick = { officialRefreshToken += 1 },
                                modifier = Modifier.size(UjsTouchTarget.minimum),
                            ) {
                                Icon(painterResource(R.drawable.ic_refresh), stringResource(R.string.cd_refresh))
                            }
                        }
                        FilledTonalButton(
                            onClick = { officialExpanded = !officialExpanded },
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text(if (officialExpanded) "收起" else "展开查看")
                        }
                    }

                    if (officialExpanded && !state.isLoggingOutOfficialSession) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                            verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                        ) {
                            FilterChip(
                                selected = officialOverrideUrl == null,
                                onClick = { officialOverrideUrl = null },
                                label = { Text("全部待取（含京东入站）") },
                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            )
                            FilterChip(
                                selected = officialOverrideUrl == ParcelWebPolicy.TAOBAO_ADD_PACKAGE_URL,
                                onClick = { officialOverrideUrl = ParcelWebPolicy.TAOBAO_ADD_PACKAGE_URL },
                                label = { Text("运单号查包裹") },
                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            )
                        }

                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = UjsRadius.smallShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(UjsSpacing.xxxl * 12),
                        ) {
                            ParcelIsolatedWebView(
                                mode = ParcelWebMode.OFFICIAL_PARCELS,
                                identitySource = state.identitySource,
                                overrideUrl = officialOverrideUrl,
                                refreshToken = officialRefreshToken,
                                active = officialExpanded && state.activeTab == ParcelTab.PICKUP_CODES,
                                onReportPhase = { phase, message ->
                                    onEvent(ParcelUiEvent.ReportOfficialParcelsPhase(phase, message))
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }
        }

        if (state.stationGroups.isEmpty()) {
            item(key = "local_empty") {
                UjsEmptyStateView(
                    iconRes = R.drawable.ic_inventory_2,
                    title = "暂无本机待取件",
                    description = "粘贴快递短信即可自动提取取件码与驿站位置，断网或账号受限时也能随时查看。",
                    actionLabel = "粘贴短信导入",
                    onAction = onOpenSmsImport,
                )
            }
        } else {
            state.stationGroups.forEach { group ->
                item(key = "group_header_${group.stationName}") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = UjsSpacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = group.stationName.ifBlank { "未分类驿站" },
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "${group.parcels.size} 件",
                            style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(group.parcels, key = { it.id }) { record ->
                    ParcelRecordCard(
                        record = record,
                        isPickedUp = false,
                        onCopyCode = { onCopyCode(record.pickupCode) },
                        onToggleStatus = { onEvent(ParcelUiEvent.MarkPickedUp(record.id)) },
                        onEdit = { onEditRecord(record) },
                        onDelete = { onEvent(ParcelUiEvent.DeleteParcel(record.id)) },
                    )
                }
            }
        }

        if (state.pickedUpParcels.isNotEmpty()) {
            item(key = "picked_up_header") {
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = UjsSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = { onEvent(ParcelUiEvent.ToggleShowPickedUp) },
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text(
                            text = "已取历史 (${state.pickedUpParcels.size})",
                            style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                        )
                        Icon(
                            painter = painterResource(
                                if (state.showPickedUp) R.drawable.ic_expand_less else R.drawable.ic_expand_more,
                            ),
                            contentDescription = null,
                            modifier = Modifier.size(UjsSpacing.xl),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    if (state.showPickedUp) {
                        TextButton(
                            onClick = onConfirmClearPickedUp,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("清空已取", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
            if (state.showPickedUp) {
                items(state.pickedUpParcels, key = { "picked_${it.id}" }) { record ->
                    ParcelRecordCard(
                        record = record,
                        isPickedUp = true,
                        onCopyCode = { onCopyCode(record.pickupCode) },
                        onToggleStatus = { onEvent(ParcelUiEvent.RestorePending(record.id)) },
                        onEdit = { onEditRecord(record) },
                        onDelete = { onEvent(ParcelUiEvent.DeleteParcel(record.id)) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ParcelRecordCard(
    record: ParcelRecord,
    isPickedUp: Boolean,
    onCopyCode: () -> Unit,
    onToggleStatus: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val semantic = LocalUjsSemanticColors.current
    val containerColor = when {
        isPickedUp -> MaterialTheme.colorScheme.surfaceContainer
        record.overdueLevel == ParcelOverdueLevel.OVERDUE -> MaterialTheme.colorScheme.errorContainer
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    val contentColor = when {
        !isPickedUp && record.overdueLevel == ParcelOverdueLevel.OVERDUE -> MaterialTheme.colorScheme.onErrorContainer
        else -> MaterialTheme.colorScheme.onSurface
    }

    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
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
                Text(
                    text = record.pickupCode,
                    style = MaterialTheme.typography.headlineSmall.tabularNumbers(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (!isPickedUp && record.overdueLevel != ParcelOverdueLevel.NORMAL) {
                    val isOverdue = record.overdueLevel == ParcelOverdueLevel.OVERDUE
                    Surface(
                        color = if (isOverdue) MaterialTheme.colorScheme.error else semantic.warningContainer,
                        contentColor = if (isOverdue) MaterialTheme.colorScheme.onError else semantic.onWarningContainer,
                        shape = UjsRadius.capsuleShape,
                    ) {
                        Text(
                            text = if (isOverdue) "滞留预警 · 避免退回" else "已入库超 48 小时",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
                        )
                    }
                }
            }

            val metaParts = buildList {
                if (record.stationName.isNotBlank()) add(record.stationName)
                if (record.courier.isNotBlank()) add(record.courier)
                if (record.shelfOrLocker.isNotBlank()) add(record.shelfOrLocker)
            }
            if (metaParts.isNotEmpty()) {
                Text(
                    text = metaParts.joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (!isPickedUp && record.overdueLevel == ParcelOverdueLevel.OVERDUE) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }

            val timeLabel = if (isPickedUp && record.pickedUpAtEpochMillis != null) {
                "已取于 ${formatParcelTimestamp(record.pickedUpAtEpochMillis!!)}"
            } else {
                "登记于 ${formatParcelTimestamp(record.arrivedAtEpochMillis)}"
            }
            Text(
                text = if (record.note.isNotBlank()) "$timeLabel · ${record.note}" else timeLabel,
                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                color = if (!isPickedUp && record.overdueLevel == ParcelOverdueLevel.OVERDUE) {
                    MaterialTheme.colorScheme.onErrorContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
            ) {
                FilledTonalButton(
                    onClick = onToggleStatus,
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Icon(
                        painter = painterResource(
                            if (isPickedUp) R.drawable.ic_radio_button_unchecked else R.drawable.ic_check_circle,
                        ),
                        contentDescription = null,
                        modifier = Modifier.size(UjsSpacing.xl),
                    )
                    Text(
                        text = if (isPickedUp) "恢复待取" else "标记已取",
                        modifier = Modifier.padding(start = UjsSpacing.xs),
                    )
                }
                Spacer(Modifier.weight(1f))
                IconButton(
                    onClick = onCopyCode,
                    modifier = Modifier.size(UjsTouchTarget.minimum),
                ) {
                    Icon(painterResource(R.drawable.ic_content_copy), stringResource(R.string.cd_copy_pickup_code))
                }
                IconButton(
                    onClick = onEdit,
                    modifier = Modifier.size(UjsTouchTarget.minimum),
                ) {
                    Icon(painterResource(R.drawable.ic_edit), stringResource(R.string.cd_edit_parcel))
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(UjsTouchTarget.minimum),
                ) {
                    Icon(painterResource(R.drawable.ic_delete), stringResource(R.string.cd_delete_parcel))
                }
            }
        }
    }
}

private fun officialParcelsSubtitle(phase: ParcelWebSessionPhase, message: String?): String = when (phase) {
    ParcelWebSessionPhase.READY -> "已同步官方菜鸟/淘宝待取列表（含京东入站包裹）"
    ParcelWebSessionPhase.LOGIN_REQUIRED -> message ?: "展开后登录淘宝即可同步官方待取列表"
    ParcelWebSessionPhase.CHALLENGE_REQUIRED -> message ?: "需要完成官方安全验证"
    ParcelWebSessionPhase.ERROR -> message ?: "官方列表暂不可用，可先使用下方本机取件码"
    ParcelWebSessionPhase.LOADING -> "正在加载官方包裹列表…"
    else -> "内嵌淘宝官方待取包裹，含京东等已入菜鸟驿站包裹"
}

private fun formatParcelTimestamp(epochMillis: Long): String = runCatching {
    SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(Date(epochMillis))
}.getOrDefault("--")

@Composable
internal fun ParcelWindowProtectionEffect(
    secureEnabled: Boolean,
    boostBrightness: Boolean,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val windowInfo = LocalWindowInfo.current
    var isResumed by remember { mutableStateOf(true) }
    var savedBrightness by remember(activity) { mutableStateOf<Float?>(null) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { isResumed = true }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { isResumed = false }

    // Keep FLAG_SECURE enabled across ON_PAUSE/ON_STOP so Android Recents snapshots never capture identity codes.
    val activeBright = boostBrightness && isResumed && windowInfo.isWindowFocused

    DisposableEffect(activity, secureEnabled) {
        val window = activity?.window
        if (window != null && secureEnabled) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        onDispose {
            if (window != null && secureEnabled) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }

    DisposableEffect(activity, activeBright) {
        val window = activity?.window
        if (window != null && activeBright) {
            val attrs = window.attributes
            if (savedBrightness == null) {
                savedBrightness = attrs.screenBrightness
            }
            attrs.screenBrightness = 1.0f
            window.attributes = attrs
        } else if (window != null && savedBrightness != null) {
            val attrs = window.attributes
            attrs.screenBrightness = savedBrightness!!
            window.attributes = attrs
            savedBrightness = null
        }
        onDispose {
            val currentWindow = activity?.window
            val restore = savedBrightness
            if (currentWindow != null && restore != null) {
                val attrs = currentWindow.attributes
                attrs.screenBrightness = restore
                currentWindow.attributes = attrs
                savedBrightness = null
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
