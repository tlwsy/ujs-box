package com.ujsbox.app.ui.card

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsDynamicCodeDialog
import com.ujsbox.app.design.UjsEmptyStateView
import com.ujsbox.app.design.UjsErrorStateView
import com.ujsbox.app.design.UjsLoadingSkeleton
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.UjsVpnConflictStateView
import com.ujsbox.core.common.DomainError
import com.ujsbox.feature.card.CardSection
import com.ujsbox.feature.card.CardUiEvent
import com.ujsbox.feature.card.CardUiState
import com.ujsbox.feature.card.CardViewModel
import com.ujsbox.feature.card.PaymentCodeUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CardScreen(
    viewModel: CardViewModel,
    onLogin: () -> Unit,
    modifier: Modifier = Modifier,
    openPaymentCodeOnEntry: Boolean = false,
    onPaymentCodeEntryConsumed: () -> Unit = {},
    launchGuard: CardLaunchGuardViewModel = remember { CardLaunchGuardViewModel() },
    isolationEngine: CardWebIsolationEngine = AndroidXProfileWebIsolationEngine,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val webAuthPlan by viewModel.webAuthPlan.collectAsStateWithLifecycle()
    val rechargeLaunchPlan by viewModel.rechargeLaunchPlan.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current

    var paymentCodeModalOpen by rememberSaveable { mutableStateOf(false) }
    var showBalanceAlertDialog by remember { mutableStateOf(false) }
    var showElectricityAlertDialog by remember { mutableStateOf(false) }

    // Keep foreground/background lifecycle syncing on the persistent screen scope, never tied to the modal.
    DisposableEffect(lifecycleOwner, viewModel) {
        val initiallyResumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        viewModel.onEvent(CardUiEvent.SetPaymentCodeForeground(initiallyResumed))
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> viewModel.onEvent(CardUiEvent.SetPaymentCodeForeground(true))
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> viewModel.onEvent(CardUiEvent.SetPaymentCodeForeground(false))
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val contentState = state as? CardUiState.Content
    val paymentCodeReady = contentState != null &&
        !contentState.isRefreshing &&
        !contentState.isFromCache &&
        !contentState.isBlocked
    val paymentCodeUnavailable = contentState != null &&
        !contentState.isRefreshing &&
        (contentState.isFromCache || contentState.isBlocked)

    // Close modal state if the user leaves Content (sign-out, account switch, error, auth required).
    LaunchedEffect(state is CardUiState.Content, openPaymentCodeOnEntry, paymentCodeReady, paymentCodeUnavailable) {
        if (state !is CardUiState.Content) {
            paymentCodeModalOpen = false
        } else if (openPaymentCodeOnEntry && paymentCodeReady) {
            onPaymentCodeEntryConsumed()
            paymentCodeModalOpen = true
            viewModel.onEvent(CardUiEvent.OpenPaymentCode)
        } else if (openPaymentCodeOnEntry && paymentCodeUnavailable) {
            onPaymentCodeEntryConsumed()
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        when (val current = state) {
            CardUiState.Loading -> UjsLoadingSkeleton(itemCount = 3)

            CardUiState.SignedOut -> UjsEmptyStateView(
                iconRes = R.drawable.ic_credit_card,
                title = "请先登录统一身份认证",
                description = "登录后即可查看校园卡余额、账单、出示动态付款码并查询宿舍电费。",
                actionLabel = "去登录",
                onAction = onLogin,
            )

            is CardUiState.CardAuthRequired -> Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(UjsSpacing.lg),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                UjsEmptyStateView(
                    iconRes = R.drawable.ic_credit_card,
                    title = "连接校园一卡通",
                    description = current.reason.ifBlank { "需要通过学校官方认证页完成一卡通会话授权，凭据仅加密保存在本机。" },
                    actionLabel = if (current.canUseWebAuth) "授权连接校园卡" else "重试连接",
                    onAction = {
                        viewModel.onEvent(
                            if (current.canUseWebAuth) CardUiEvent.StartWebAuth else CardUiEvent.Refresh,
                        )
                    },
                )
                if (current.canUseWebAuth) {
                    OutlinedButton(
                        onClick = { viewModel.onEvent(CardUiEvent.Refresh) },
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("重试静默连接")
                    }
                }
            }

            is CardUiState.Empty -> UjsEmptyStateView(
                iconRes = R.drawable.ic_credit_card,
                title = "未查询到校园卡",
                description = current.message.ifBlank { "当前账号下暂无可用校园卡信息。" },
                actionLabel = "刷新",
                onAction = { viewModel.onEvent(CardUiEvent.Refresh) },
            )

            is CardUiState.Error -> {
                val isAuth = current.error is DomainError.AuthExpired
                UjsErrorStateView(
                    error = current.error,
                    retryLabel = if (isAuth) "重新认证" else "重试",
                    onRetry = {
                        if (isAuth) onLogin() else viewModel.onEvent(CardUiEvent.Refresh)
                    },
                )
            }

            is CardUiState.VpnConflict -> UjsVpnConflictStateView(
                error = current.error,
                onRetry = { viewModel.onEvent(CardUiEvent.RetryAfterVpnConflict) },
                onIgnoreAndContinue = { viewModel.onEvent(CardUiEvent.IgnoreVpnConflictAndRetry) },
            )

            is CardUiState.Content -> {
                CardContentBody(
                    state = current,
                    onEvent = { event ->
                        if (event is CardUiEvent.OpenPaymentCode) {
                            paymentCodeModalOpen = true
                        } else if (event is CardUiEvent.ClosePaymentCode || event is CardUiEvent.OpenRecharge) {
                            paymentCodeModalOpen = false
                        }
                        viewModel.onEvent(event)
                    },
                    onOpenBalanceAlertSettings = { showBalanceAlertDialog = true },
                    onOpenElectricityAlertSettings = { showElectricityAlertDialog = true },
                    onLogin = onLogin,
                )

                val showPaymentCodeModal = paymentCodeModalOpen || current.paymentCode !is PaymentCodeUiState.Hidden
                if (showPaymentCodeModal) {
                    val codeState = current.paymentCode
                    val readyState = codeState as? PaymentCodeUiState.Ready
                    UjsDynamicCodeDialog(
                        title = "校园卡付款码",
                        state = codeState.toDynamicCodeState(),
                        securityHint = "付款码仅限本人实时消费使用，不缓存、不记录日志；切到后台将立即隐藏并失效。",
                        onRefresh = { viewModel.onEvent(CardUiEvent.OpenPaymentCode) },
                        onDismiss = {
                            paymentCodeModalOpen = false
                            viewModel.onEvent(CardUiEvent.ClosePaymentCode)
                        },
                        headerContent = if (readyState != null && readyState.methods.size > 1) {
                            {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                                ) {
                                    readyState.methods.forEach { method ->
                                        FilterChip(
                                            selected = method.id == readyState.selectedMethodId,
                                            onClick = { viewModel.onEvent(CardUiEvent.SelectCodeMethod(method.id)) },
                                            label = { Text(method.name) },
                                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                                        )
                                    }
                                }
                            }
                        } else {
                            null
                        },
                    )
                }

                if (current.electricity.picker.isOpen) {
                    DormPickerBottomSheet(
                        picker = current.electricity.picker,
                        onSelectOption = { viewModel.onEvent(CardUiEvent.SelectDormOption(it)) },
                        onPreviousLevel = { viewModel.onEvent(CardUiEvent.PreviousDormLevel) },
                        onDismiss = { viewModel.onEvent(CardUiEvent.CloseDormPicker) },
                    )
                }

                if (showBalanceAlertDialog) {
                    BalanceAlertDialog(
                        enabled = current.alertsEnabled,
                        thresholdFen = current.lowBalanceThresholdFen,
                        onSave = { enabled, thresholdFen ->
                            showBalanceAlertDialog = false
                            viewModel.onEvent(CardUiEvent.SetBalanceAlert(enabled, thresholdFen))
                        },
                        onDismiss = { showBalanceAlertDialog = false },
                    )
                }

                if (showElectricityAlertDialog) {
                    ElectricityAlertDialog(
                        enabled = current.electricity.alertsEnabled,
                        thresholdKwh = current.electricity.lowElectricityThresholdKwh,
                        onSave = { enabled, thresholdKwh ->
                            showElectricityAlertDialog = false
                            viewModel.onEvent(CardUiEvent.SetElectricityAlert(enabled, thresholdKwh))
                        },
                        onDismiss = { showElectricityAlertDialog = false },
                    )
                }
            }
        }
    }

    // Prune settled plan records once ViewModel clears or replaces them.
    LaunchedEffect(webAuthPlan, rechargeLaunchPlan) {
        launchGuard.pruneStalePlans(webAuthPlan, rechargeLaunchPlan)
    }

    webAuthPlan?.let { plan ->
        if (!launchGuard.isAuthPlanSettled(plan)) {
            key(launchGuard.planIdentity(plan)) {
                CardWebAuthDialog(
                    plan = plan,
                    guard = launchGuard,
                    isPlanActive = { viewModel.webAuthPlan.value === plan },
                    onComplete = { token ->
                        if (viewModel.webAuthPlan.value === plan) {
                            viewModel.onEvent(CardUiEvent.CompleteWebAuth(token))
                        }
                    },
                    onCancel = {
                        if (viewModel.webAuthPlan.value === plan) {
                            viewModel.onEvent(CardUiEvent.CancelWebAuth)
                        }
                    },
                    isolationEngine = isolationEngine,
                )
            }
        }
    }

    rechargeLaunchPlan?.let { plan ->
        if (!launchGuard.rechargeState(plan).settled) {
            key(launchGuard.planIdentity(plan)) {
                CardRechargeWebDialog(
                    plan = plan,
                    guard = launchGuard,
                    isPlanActive = { viewModel.rechargeLaunchPlan.value === plan },
                    onFinished = { capturedOrderId ->
                        if (viewModel.rechargeLaunchPlan.value === plan) {
                            viewModel.onEvent(CardUiEvent.OnRechargeReturned(plan.kind, capturedOrderId))
                        }
                    },
                    isolationEngine = isolationEngine,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CardContentBody(
    state: CardUiState.Content,
    onEvent: (CardUiEvent) -> Unit,
    onOpenBalanceAlertSettings: () -> Unit,
    onOpenElectricityAlertSettings: () -> Unit,
    onLogin: () -> Unit,
) {
    val semantic = LocalUjsSemanticColors.current

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            val sections = CardSection.entries
            SingleChoiceSegmentedButtonRow(modifier = Modifier.weight(1f)) {
                sections.forEachIndexed { index, section ->
                    SegmentedButton(
                        selected = state.section == section,
                        onClick = { onEvent(CardUiEvent.SelectSection(section)) },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = sections.size),
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text(section.label())
                    }
                }
            }
            IconButton(
                onClick = {
                    if (state.section == CardSection.ELECTRICITY) {
                        onEvent(CardUiEvent.RefreshElectricity)
                    } else {
                        onEvent(CardUiEvent.Refresh)
                    }
                },
                enabled = !state.isRefreshing,
                modifier = Modifier.size(UjsTouchTarget.minimum),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_refresh),
                    contentDescription = stringResource(R.string.cd_refresh),
                )
            }
        }

        if (state.isRefreshing) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        PullToRefreshBox(
            isRefreshing = state.isRefreshing,
            onRefresh = {
                if (state.section == CardSection.ELECTRICITY) {
                    onEvent(CardUiEvent.RefreshElectricity)
                } else {
                    onEvent(CardUiEvent.Refresh)
                }
            },
            modifier = Modifier.weight(1f),
        ) {
            when (state.section) {
                CardSection.OVERVIEW -> OverviewTabContent(
                    state = state,
                    semantic = semantic,
                    onEvent = onEvent,
                    onOpenBalanceAlertSettings = onOpenBalanceAlertSettings,
                )

                CardSection.BILLS -> BillsTabContent(
                    state = state,
                    onEvent = onEvent,
                    onLogin = onLogin,
                )

                CardSection.ELECTRICITY -> ElectricityTabContent(
                    electricity = state.electricity,
                    isFromCache = state.isFromCache,
                    isRefreshing = state.isRefreshing,
                    rechargeNotice = state.rechargeNotice,
                    onEvent = onEvent,
                    onOpenAlertSettings = onOpenElectricityAlertSettings,
                    onLogin = onLogin,
                )
            }
        }
    }
}
