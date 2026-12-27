package com.ujsbox.app.ui.pangguai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.BuildConfig
import com.ujsbox.app.PangguaiAlarms
import com.ujsbox.app.R
import com.ujsbox.app.UjsBoxApplication
import com.ujsbox.app.design.UjsEmptyStateView
import com.ujsbox.app.design.UjsErrorStateView
import com.ujsbox.app.design.UjsLoadingSkeleton
import com.ujsbox.app.design.UjsMaintenanceStateView
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.ui.QrScannerDialog
import com.ujsbox.feature.pangguai.PangguaiAuthState
import com.ujsbox.feature.pangguai.PangguaiPreset
import com.ujsbox.feature.pangguai.PangguaiUiEvent
import com.ujsbox.feature.pangguai.PangguaiUiState
import com.ujsbox.feature.pangguai.PangguaiViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PangguaiLaundryPane(
    viewModel: PangguaiViewModel,
    scanOnEntry: Boolean,
    reminderAlarms: PangguaiAlarms? = null,
    promptLoginOnEntry: Boolean = false,
    onLoginPromptConsumed: () -> Unit = {},
    onScanConsumed: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val authState by viewModel.authState.collectAsStateWithLifecycle()
    var showSmsLoginSheet by remember { mutableStateOf(false) }
    var showQrScanner by remember { mutableStateOf(false) }
    val canScan = state is PangguaiUiState.Content && authState is PangguaiAuthState.SignedIn
    LaunchedEffect(scanOnEntry, canScan) {
        if (!canScan) showQrScanner = false
        if (scanOnEntry) {
            onScanConsumed()
            showQrScanner = canScan
            if (state is PangguaiUiState.Content && !canScan) showSmsLoginSheet = true
        }
    }
    LaunchedEffect(promptLoginOnEntry, authState, state) {
        if (promptLoginOnEntry && state !is PangguaiUiState.Maintenance) {
            onLoginPromptConsumed()
            if (authState !is PangguaiAuthState.SignedIn) {
                showSmsLoginSheet = true
            }
        }
    }


    if (!showQrScanner && !showSmsLoginSheet && state !is PangguaiUiState.Maintenance) {
        LifecycleResumeEffect(viewModel) {
            viewModel.setMonitoring(true)
            onPauseOrDispose { viewModel.setMonitoring(false) }
        }
    }

    LaunchedEffect(authState) {
        if (authState is PangguaiAuthState.SignedIn) {
            showSmsLoginSheet = false
        }
    }

    when (val current = state) {
        PangguaiUiState.Loading -> UjsLoadingSkeleton()

        PangguaiUiState.Empty -> Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            UjsEmptyStateView(
                iconRes = R.drawable.ic_local_laundry_service,
                title = "还没有胖乖设备",
                description = "短信登录后，扫描洗衣机、吹风机等设备的机身码，查看状态或设置排队、取衣提醒。",
                actionLabel = "短信登录胖乖账号",
                onAction = { showSmsLoginSheet = true },
            )
            OutlinedButton(
                onClick = { viewModel.onEvent(PangguaiUiEvent.Refresh) },
                shape = UjsRadius.capsuleShape,
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("刷新设备列表")
            }
            if (BuildConfig.DEBUG) {
                TextButton(
                    onClick = { viewModel.onEvent(PangguaiUiEvent.DebugSetState(PangguaiPreset.CONTENT)) },
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("加载示例设备")
                }
            }
        }

        is PangguaiUiState.Error -> Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            UjsErrorStateView(
                error = current.error,
                onRetry = { viewModel.onEvent(PangguaiUiEvent.Refresh) },
            )
            OutlinedButton(
                onClick = { showSmsLoginSheet = true },
                shape = UjsRadius.capsuleShape,
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("短信登录胖乖")
            }
        }

        is PangguaiUiState.Maintenance -> UjsMaintenanceStateView(notice = current.notice)

        is PangguaiUiState.Content -> Column {
            val alarms = reminderAlarms ?: (LocalContext.current.applicationContext as UjsBoxApplication).pangguaiAlarms
            PangguaiAlertStatus(alarms, hasReminder = current.devices.any { it.reminder != null }) {
                alarms.retry(viewModel.reminderPlan.value)
            }
            PangguaiDeviceList(
                content = current,
                signedIn = authState is PangguaiAuthState.SignedIn,
                onLogin = { showSmsLoginSheet = true },
                onScan = { showQrScanner = true },
                onEvent = viewModel::onEvent,
                alarms = alarms,
            )
        }
    }

    if (showSmsLoginSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSmsLoginSheet = false },
            shape = UjsRadius.sheetShape,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            PangguaiSmsLoginSheetContent(
                authState = authState,
                onSendCode = { phone -> viewModel.onEvent(PangguaiUiEvent.SendSmsCode(phone)) },
                onVerifyLogin = { phone, code -> viewModel.onEvent(PangguaiUiEvent.VerifySmsLogin(phone, code)) },
                onClose = { showSmsLoginSheet = false },
            )
        }
    }

    if (showQrScanner && canScan) {
        QrScannerDialog(
            title = "扫一扫",
            onScanned = { rawContent ->
                showQrScanner = false
                viewModel.onEvent(PangguaiUiEvent.BindDeviceByQr(rawContent))
            },
            onDismiss = { showQrScanner = false },
        )
    }
}
