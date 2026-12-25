package com.ujsbox.app.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.ujsbox.app.AlarmIssue
import com.ujsbox.app.BuildConfig
import com.ujsbox.app.UjsBoxApplication
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import com.ujsbox.feature.parcel.ParcelIdentityDisplayMode
import com.ujsbox.feature.parcel.ParcelNativeIdentityPhase
import com.ujsbox.feature.parcel.ParcelOfficialSyncPhase
import com.ujsbox.feature.parcel.ParcelOverdueLevel
import com.ujsbox.feature.parcel.ParcelRecord
import com.ujsbox.feature.parcel.ParcelRecordSource
import com.ujsbox.feature.parcel.ParcelTab
import com.ujsbox.feature.parcel.ParcelUiEvent
import com.ujsbox.feature.parcel.ParcelUiState
import com.ujsbox.feature.parcel.ParcelViewModel
import com.ujsbox.feature.parcel.ParcelWebPolicy
import com.ujsbox.feature.parcel.ParcelWebSessionPhase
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
    val parcelAlarms = remember(context) {
        (context.applicationContext as? UjsBoxApplication)?.parcelAlarms
    }
    val alarmIssue by (parcelAlarms?.issue ?: remember { kotlinx.coroutines.flow.MutableStateFlow<AlarmIssue?>(null) })
        .collectAsStateWithLifecycle()
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            parcelAlarms?.retry(viewModel.reminderPlan.value)
        }
    }

    var showSmsImportSheet by remember { mutableStateOf(false) }
    var editorTarget by remember { mutableStateOf<ParcelEditorMode?>(null) }
    var showLogoutDialog by remember { mutableStateOf(false) }
    var showClearPickedUpDialog by remember { mutableStateOf(false) }
    var authDialogTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var fallbackWebUrl by remember { mutableStateOf<String?>(null) }
    var isScreenResumed by remember { mutableStateOf(true) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { isScreenResumed = true }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { isScreenResumed = false }

    val contentState = state as? ParcelUiState.Content
    val isOnIdentityTab = contentState != null &&
        contentState.activeTab == ParcelTab.IDENTITY_CODE &&
        !contentState.isLoggingOutOfficialSession
    val isDisplayingIdentityCode = isOnIdentityTab && (
        (contentState.identityDisplayMode == ParcelIdentityDisplayMode.NATIVE &&
            (contentState.nativeIdentity.isRenderable || contentState.nativeIdentityPhase == ParcelNativeIdentityPhase.READY)) ||
            (contentState.identityDisplayMode == ParcelIdentityDisplayMode.H5_FALLBACK &&
                (contentState.identityWebPhase == ParcelWebSessionPhase.READY || contentState.scanCodeVisible))
        )
    val identityForegroundActive = isOnIdentityTab && isScreenResumed
    val shouldBoostBrightness = isDisplayingIdentityCode && contentState.scanCodeVisible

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
        secureEnabled = isDisplayingIdentityCode,
        boostBrightness = shouldBoostBrightness,
    )

    // Execute isolated WebView session cleanup via view-independent coordinator keyed by (viewModel, token).
    LaunchedEffect(viewModel, contentState?.isLoggingOutOfficialSession, contentState?.logoutRequestToken) {
        val current = contentState ?: return@LaunchedEffect
        if (!current.isLoggingOutOfficialSession || current.logoutRequestToken == 0L) return@LaunchedEffect
        fallbackWebUrl = null
        authDialogTarget = null
        ParcelWebSessionCoordinator.requestLogoutCleanup(viewModel, current.logoutRequestToken)
    }

    // Silent in-origin lib-mtop extraction fallback (never shows a webpage to the user).
    if (contentState != null && !contentState.isLoggingOutOfficialSession) {
        ParcelSilentExtractorEffect(
            identityToken = contentState.silentIdentityExtractionToken,
            parcelsToken = contentState.silentParcelsExtractionToken,
            waybillToken = contentState.silentWaybillExtractionToken,
            waybillQuery = contentState.silentWaybillQuery,
            onIdentityResult = { token, payload, failure ->
                viewModel.onEvent(ParcelUiEvent.ReportSilentIdentityResult(token, payload, failure))
            },
            onParcelsResult = { token, payload, failure ->
                viewModel.onEvent(ParcelUiEvent.ReportSilentParcelsResult(token, payload, failure))
            },
            onWaybillResult = { token, payload, failure ->
                viewModel.onEvent(ParcelUiEvent.ReportSilentWaybillResult(token, payload, failure))
            },
        )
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
                alarmIssue = alarmIssue,
                onEvent = viewModel::onEvent,
                onToggleOverdueReminder = { enabled ->
                    if (enabled && parcelAlarms?.needsPermission() == true &&
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    ) {
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    viewModel.onEvent(ParcelUiEvent.SetOverdueReminderEnabled(enabled))
                },
                onOpenNotificationSettings = {
                    val intent = parcelAlarms?.notificationSettings() ?: return@ParcelContentPane
                    runCatching { context.startActivity(intent) }
                },
                onRetryAlarms = {
                    parcelAlarms?.retry(viewModel.reminderPlan.value)
                },
                onOpenTaobaoAuth = { isChallenge ->
                    authDialogTarget = if (isChallenge) {
                        ParcelWebPolicy.TAOBAO_IDENTITY_URL to "淘宝安全验证"
                    } else {
                        ParcelWebPolicy.TAOBAO_LOGIN_URL to "淘宝账号授权登录"
                    }
                },
                onOpenSmsImport = { showSmsImportSheet = true },
                onOpenAddManual = { editorTarget = ParcelEditorMode.Add },
                onEditRecord = { editorTarget = ParcelEditorMode.Edit(it) },
                onConfirmLogout = { showLogoutDialog = true },
                onConfirmClearPickedUp = { showClearPickedUpDialog = true },
                onCopyCode = { code ->
                    copyPlainText(context, "UJSBoxPickupCode", code)
                    Toast.makeText(context, "已复制取件码", Toast.LENGTH_SHORT).show()
                },
                onCopyText = { text, toastMessage ->
                    copyPlainText(context, "UJSBoxParcelText", text)
                    Toast.makeText(context, toastMessage, Toast.LENGTH_SHORT).show()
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

    authDialogTarget?.let { (authUrl, authTitle) ->
        ParcelTaobaoAuthDialog(
            initialUrl = authUrl,
            title = authTitle,
            onAuthenticated = { cookies ->
                viewModel.onEvent(ParcelUiEvent.SyncOfficialSessionCookies(cookies))
            },
            onDismiss = { authDialogTarget = null },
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
    alarmIssue: AlarmIssue?,
    onEvent: (ParcelUiEvent) -> Unit,
    onToggleOverdueReminder: (Boolean) -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onRetryAlarms: () -> Unit,
    onOpenTaobaoAuth: (Boolean) -> Unit,
    onOpenSmsImport: () -> Unit,
    onOpenAddManual: () -> Unit,
    onEditRecord: (ParcelRecord) -> Unit,
    onConfirmLogout: () -> Unit,
    onConfirmClearPickedUp: () -> Unit,
    onCopyCode: (String) -> Unit,
    onCopyText: (String, String) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
        ) {
            SegmentedButton(
                selected = state.activeTab == ParcelTab.PICKUP_CODES,
                onClick = { onEvent(ParcelUiEvent.SelectTab(ParcelTab.PICKUP_CODES)) },
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                val totalActive = state.pendingCount + state.inTransitCount
                val label = if (totalActive > 0) "取件码 ($totalActive)" else "取件码"
                Text(label, style = MaterialTheme.typography.labelLarge.tabularNumbers(), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            SegmentedButton(
                selected = state.activeTab == ParcelTab.IDENTITY_CODE,
                onClick = { onEvent(ParcelUiEvent.SelectTab(ParcelTab.IDENTITY_CODE)) },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("身份码", maxLines = 1, overflow = TextOverflow.Ellipsis)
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
            ParcelTab.PICKUP_CODES -> ParcelPickupCodesTabPane(
                state = state,
                alarmIssue = alarmIssue,
                onEvent = onEvent,
                onToggleOverdueReminder = onToggleOverdueReminder,
                onOpenNotificationSettings = onOpenNotificationSettings,
                onRetryAlarms = onRetryAlarms,
                onOpenTaobaoAuth = onOpenTaobaoAuth,
                onOpenSmsImport = onOpenSmsImport,
                onOpenAddManual = onOpenAddManual,
                onEditRecord = onEditRecord,
                onConfirmClearPickedUp = onConfirmClearPickedUp,
                onCopyCode = onCopyCode,
                onCopyText = onCopyText,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
            ParcelTab.IDENTITY_CODE -> ParcelIdentityTabPane(
                state = state,
                onEvent = onEvent,
                onOpenTaobaoAuth = onOpenTaobaoAuth,
                onConfirmLogout = onConfirmLogout,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ParcelIdentityTabPane(
    state: ParcelUiState.Content,
    onEvent: (ParcelUiEvent) -> Unit,
    onOpenTaobaoAuth: (Boolean) -> Unit,
    onConfirmLogout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalUjsSemanticColors.current
    val isChallenge = state.nativeIdentityPhase == ParcelNativeIdentityPhase.RISK_CONTROL_FALLBACK

    Column(
        modifier = modifier.padding(horizontal = UjsSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Text(
                text = "淘宝身份码",
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.weight(1f))
            if (state.hasNativeSession) {
                IconButton(
                    onClick = { onEvent(ParcelUiEvent.RefreshNativeIdentity) },
                    enabled = !state.isLoggingOutOfficialSession,
                    modifier = Modifier.size(UjsTouchTarget.minimum),
                ) {
                    Icon(painterResource(R.drawable.ic_refresh), stringResource(R.string.cd_refresh))
                }
            }
            if (state.hasNativeSession || state.hasOfficialSessionHint ||
                state.nativeIdentityPhase == ParcelNativeIdentityPhase.READY
            ) {
                IconButton(
                    onClick = onConfirmLogout,
                    enabled = !state.isLoggingOutOfficialSession,
                    modifier = Modifier.size(UjsTouchTarget.minimum),
                ) {
                    Icon(painterResource(R.drawable.ic_logout), stringResource(R.string.cd_logout_official))
                }
            }
        }

        val showBanner = state.isLoggingOutOfficialSession ||
            state.nativeIdentityPhase == ParcelNativeIdentityPhase.EXPIRED ||
            state.nativeIdentityPhase == ParcelNativeIdentityPhase.RISK_CONTROL_FALLBACK ||
            state.nativeIdentityPhase == ParcelNativeIdentityPhase.ERROR_FALLBACK
        if (showBanner) {
            val bannerText = when {
                state.isLoggingOutOfficialSession -> "正在退出…"
                state.nativeIdentityPhase == ParcelNativeIdentityPhase.EXPIRED -> "已过期"
                state.nativeIdentityPhase == ParcelNativeIdentityPhase.RISK_CONTROL_FALLBACK -> "需安全验证"
                else -> "加载失败"
            }
            val bannerBg = when (state.nativeIdentityPhase) {
                ParcelNativeIdentityPhase.EXPIRED,
                ParcelNativeIdentityPhase.RISK_CONTROL_FALLBACK,
                -> semantic.warningContainer
                ParcelNativeIdentityPhase.ERROR_FALLBACK -> MaterialTheme.colorScheme.errorContainer
                else -> MaterialTheme.colorScheme.surfaceContainerHigh
            }
            val bannerFg = when (state.nativeIdentityPhase) {
                ParcelNativeIdentityPhase.EXPIRED,
                ParcelNativeIdentityPhase.RISK_CONTROL_FALLBACK,
                -> semantic.onWarningContainer
                ParcelNativeIdentityPhase.ERROR_FALLBACK -> MaterialTheme.colorScheme.onErrorContainer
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
                ParcelNativeIdentityCard(
                    phase = state.nativeIdentityPhase,
                    message = state.nativeIdentityMessage,
                    identity = state.nativeIdentity,
                    onRefresh = { onEvent(ParcelUiEvent.RefreshNativeIdentity) },
                    onExpandBarcode = { onEvent(ParcelUiEvent.ToggleNativeCodeExpanded) },
                    onOpenTaobaoAuth = { onOpenTaobaoAuth(isChallenge) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }

    if (state.nativeIdentity.isExpanded && state.nativeIdentity.isRenderable) {
        ParcelFullscreenBarcodeDialog(
            identity = state.nativeIdentity,
            onDismiss = { onEvent(ParcelUiEvent.ToggleNativeCodeExpanded) },
        )
    }
}

@Composable
private fun ParcelPickupCodesTabPane(
    state: ParcelUiState.Content,
    alarmIssue: AlarmIssue?,
    onEvent: (ParcelUiEvent) -> Unit,
    onToggleOverdueReminder: (Boolean) -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onRetryAlarms: () -> Unit,
    onOpenTaobaoAuth: (Boolean) -> Unit,
    onOpenSmsImport: () -> Unit,
    onOpenAddManual: () -> Unit,
    onEditRecord: (ParcelRecord) -> Unit,
    onConfirmClearPickedUp: () -> Unit,
    onCopyCode: (String) -> Unit,
    onCopyText: (String, String) -> Unit,
    modifier: Modifier = Modifier,
) {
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
        item(key = "waybill_inline_search") {
            ParcelInlineWaybillSearchCard(
                searchState = state.waybillSearch,
                hasNativeSession = state.hasNativeSession,
                isLoggingOut = state.isLoggingOutOfficialSession,
                onEvent = onEvent,
                onOpenTaobaoAuth = onOpenTaobaoAuth,
            )
        }

        item(key = "official_sync_bar") {
            var showMoreMenu by remember { mutableStateOf(false) }
            val statusLabel = officialParcelsStatusLabel(
                hasSession = state.hasNativeSession,
                syncPhase = state.officialSyncPhase,
            )
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = UjsSpacing.lg, end = UjsSpacing.xs, top = UjsSpacing.sm, bottom = UjsSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (state.officialSyncPhase == ParcelOfficialSyncPhase.ERROR) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier.weight(1f),
                    )
                    if (state.hasNativeSession) {
                        FilledTonalButton(
                            onClick = { onEvent(ParcelUiEvent.SyncOfficialParcels) },
                            enabled = state.officialSyncPhase != ParcelOfficialSyncPhase.SYNCING && !state.isLoggingOutOfficialSession,
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_refresh),
                                contentDescription = null,
                                modifier = Modifier.size(UjsSpacing.xl),
                            )
                            Text(
                                text = if (state.officialSyncPhase == ParcelOfficialSyncPhase.SYNCING) "同步中" else "同步",
                                modifier = Modifier.padding(start = UjsSpacing.xs),
                            )
                        }
                    } else {
                        FilledTonalButton(
                            onClick = { onOpenTaobaoAuth(false) },
                            enabled = !state.isLoggingOutOfficialSession,
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("登录")
                        }
                    }
                    Box {
                        IconButton(
                            onClick = { showMoreMenu = true },
                            modifier = Modifier.size(UjsTouchTarget.minimum),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_more_vert),
                                contentDescription = stringResource(R.string.cd_add_parcel),
                            )
                        }
                        DropdownMenu(
                            expanded = showMoreMenu,
                            onDismissRequest = { showMoreMenu = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("粘贴短信") },
                                leadingIcon = {
                                    Icon(painterResource(R.drawable.ic_content_paste), null, Modifier.size(UjsSpacing.xl))
                                },
                                onClick = {
                                    showMoreMenu = false
                                    onOpenSmsImport()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("手动添加") },
                                leadingIcon = {
                                    Icon(painterResource(R.drawable.ic_add), null, Modifier.size(UjsSpacing.xl))
                                },
                                onClick = {
                                    showMoreMenu = false
                                    onOpenAddManual()
                                },
                            )
                        }
                    }
                }
            }
        }

        if (state.stationGroups.isEmpty() && state.inTransitParcels.isEmpty()) {
            item(key = "local_empty") {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = UjsRadius.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = UjsSpacing.xxxl, horizontal = UjsSpacing.lg),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                    ) {
                        Surface(
                            shape = UjsRadius.capsuleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_inventory_2),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.padding(UjsSpacing.md).size(UjsSpacing.xxl),
                            )
                        }
                        Text(
                            text = "暂无待取件",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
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
                        onTrackWaybill = if (record.waybillNo.isNotBlank()) {
                            { onEvent(ParcelUiEvent.SearchWaybill(record.waybillNo)) }
                        } else null,
                        onToggleStatus = { onEvent(ParcelUiEvent.MarkPickedUp(record.id)) },
                        onEdit = { onEditRecord(record) },
                        onDelete = { onEvent(ParcelUiEvent.DeleteParcel(record.id)) },
                    )
                }
            }

            if (state.inTransitParcels.isNotEmpty()) {
                item(key = "in_transit_header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = UjsSpacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "在途快递",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "${state.inTransitParcels.size} 件",
                            style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(state.inTransitParcels, key = { "transit_${it.id}" }) { record ->
                    ParcelInTransitCard(
                        record = record,
                        onRefresh = { onEvent(ParcelUiEvent.SearchWaybill(record.waybillNo)) },
                        onCopyWaybill = { onCopyText(record.waybillNo, "已复制运单号") },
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
                        onTrackWaybill = if (record.waybillNo.isNotBlank()) {
                            { onEvent(ParcelUiEvent.SearchWaybill(record.waybillNo)) }
                        } else null,
                        onToggleStatus = { onEvent(ParcelUiEvent.RestorePending(record.id)) },
                        onEdit = { onEditRecord(record) },
                        onDelete = { onEvent(ParcelUiEvent.DeleteParcel(record.id)) },
                    )
                }
            }
        }

        item(key = "overdue_reminder_card") {
            val semantic = LocalUjsSemanticColors.current
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                            ) {
                                Text("超时提醒", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = "48h / 72h",
                                    style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = state.overdueReminderEnabled,
                                onCheckedChange = onToggleOverdueReminder,
                            )
                        }
                        if (state.overdueReminderEnabled && alarmIssue != null) {
                            Surface(
                                color = semantic.warningContainer,
                                contentColor = semantic.onWarningContainer,
                                shape = UjsRadius.smallShape,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = UjsSpacing.md, end = UjsSpacing.xs, top = UjsSpacing.xs, bottom = UjsSpacing.xs),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = if (alarmIssue == AlarmIssue.NotificationsOff) "通知未开启" else "排程失败",
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(
                                        onClick = if (alarmIssue == AlarmIssue.NotificationsOff) onOpenNotificationSettings else onRetryAlarms,
                                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                                    ) {
                                        Text(if (alarmIssue == AlarmIssue.NotificationsOff) "去设置" else "重试")
                                    }
                                }
                            }
                        }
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
    onTrackWaybill: (() -> Unit)? = null,
    onToggleStatus: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val semantic = LocalUjsSemanticColors.current
    var showTraces by remember(record.id) { mutableStateOf(false) }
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
                if (record.source == ParcelRecordSource.OFFICIAL_SYNC ||
                    record.source == ParcelRecordSource.WAYBILL_SEARCH
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        shape = UjsRadius.capsuleShape,
                    ) {
                        Text(
                            text = if (record.source == ParcelRecordSource.OFFICIAL_SYNC) "官方同步" else "运单查得",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
                        )
                    }
                }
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
                if (record.waybillNo.isNotBlank()) add(record.waybillNo)
            }
            if (metaParts.isNotEmpty()) {
                Text(
                    text = metaParts.joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                    color = if (!isPickedUp && record.overdueLevel == ParcelOverdueLevel.OVERDUE) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }

            val latestTrace = record.traces.firstOrNull()
            if (latestTrace != null) {
                Text(
                    text = if (latestTrace.formatTime.isNotBlank()) {
                        "${latestTrace.formatTime} · ${latestTrace.detail.ifBlank { latestTrace.actionDesc }}"
                    } else {
                        latestTrace.detail.ifBlank { latestTrace.actionDesc }
                    },
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    maxLines = if (showTraces) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis,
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

            if (showTraces && record.traces.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                ParcelWaybillTimelineBlock(traces = record.traces)
            }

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
                if (record.traces.isNotEmpty()) {
                    TextButton(
                        onClick = { showTraces = !showTraces },
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text(if (showTraces) "收起物流" else "物流 (${record.traces.size})")
                    }
                }
                Spacer(Modifier.weight(1f))
                if (onTrackWaybill != null) {
                    IconButton(
                        onClick = onTrackWaybill,
                        modifier = Modifier.size(UjsTouchTarget.minimum),
                    ) {
                        Icon(painterResource(R.drawable.ic_search), stringResource(R.string.cd_search))
                    }
                }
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

private fun officialParcelsStatusLabel(
    hasSession: Boolean,
    syncPhase: ParcelOfficialSyncPhase,
): String = when (syncPhase) {
    ParcelOfficialSyncPhase.SYNCING -> "同步中…"
    ParcelOfficialSyncPhase.READY -> "已同步"
    ParcelOfficialSyncPhase.LOGIN_REQUIRED -> "未登录淘宝"
    ParcelOfficialSyncPhase.FALLBACK_H5,
    ParcelOfficialSyncPhase.ERROR,
    -> "同步失败"
    ParcelOfficialSyncPhase.IDLE -> if (hasSession) "官方包裹" else "未登录淘宝"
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

    // Apply FLAG_SECURE only in release builds while a live identity code is shown so debug screen mirroring
    // (scrcpy / embedded emulator) stays visible. On Android 13+, still disable Recents snapshots.
    val enforceFlagSecure = secureEnabled && !BuildConfig.DEBUG
    val activeBright = boostBrightness && isResumed && windowInfo.isWindowFocused

    DisposableEffect(activity, enforceFlagSecure, secureEnabled) {
        val window = activity?.window
        if (window != null && enforceFlagSecure) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        if (activity != null && secureEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            activity.setRecentsScreenshotEnabled(false)
        }
        onDispose {
            if (window != null && enforceFlagSecure) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
            if (activity != null && secureEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                activity.setRecentsScreenshotEnabled(true)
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
