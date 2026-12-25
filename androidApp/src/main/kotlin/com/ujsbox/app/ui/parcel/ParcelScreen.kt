package com.ujsbox.app.ui.parcel

import android.Manifest
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.AlarmIssue
import com.ujsbox.app.R
import com.ujsbox.app.UjsBoxApplication
import com.ujsbox.app.design.UjsErrorStateView
import com.ujsbox.app.design.UjsLoadingSkeleton
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.app.ui.copyPlainText
import com.ujsbox.core.common.MaintenanceNotice
import com.ujsbox.feature.parcel.ParcelIdentityDisplayMode
import com.ujsbox.feature.parcel.ParcelNativeIdentityPhase
import com.ujsbox.feature.parcel.ParcelRecord
import com.ujsbox.feature.parcel.ParcelTab
import com.ujsbox.feature.parcel.ParcelUiEvent
import com.ujsbox.feature.parcel.ParcelUiState
import com.ujsbox.feature.parcel.ParcelViewModel
import com.ujsbox.feature.parcel.ParcelWebPolicy
import com.ujsbox.feature.parcel.ParcelWebSessionPhase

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
