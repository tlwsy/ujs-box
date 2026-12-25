package com.ujsbox.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsDynamicCodeDialog
import com.ujsbox.app.design.UjsDynamicCodeState
import com.ujsbox.app.design.UjsEmptyStateView
import com.ujsbox.app.design.UjsErrorStateView
import com.ujsbox.app.design.UjsLoadingSkeleton
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.UjsVpnConflictStateView
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.app.design.toReadableMessage
import com.ujsbox.core.common.DomainError
import com.ujsbox.feature.card.BillDirectionFilter
import com.ujsbox.feature.card.CardBill
import com.ujsbox.feature.card.CardRechargeKind
import com.ujsbox.feature.card.CardRechargeRules
import com.ujsbox.feature.card.CardSection
import com.ujsbox.feature.card.CardSummary
import com.ujsbox.feature.card.CardUiEvent
import com.ujsbox.feature.card.CardUiState
import com.ujsbox.feature.card.CardViewModel
import com.ujsbox.feature.card.DormPickerUiState
import com.ujsbox.feature.card.ElectricityUiState
import com.ujsbox.feature.card.PaymentCodeUiState
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

private val cardZone = ZoneId.of("Asia/Shanghai")
private val cardSyncFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.CHINA)
private val dormStepLabels = listOf("选择校区", "选择区域", "选择楼栋", "选择房间")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CardScreen(
    viewModel: CardViewModel,
    onLogin: () -> Unit,
    modifier: Modifier = Modifier,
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

    // Close modal state if the user leaves Content (sign-out, account switch, error, auth required).
    LaunchedEffect(state is CardUiState.Content) {
        if (state !is CardUiState.Content) {
            paymentCodeModalOpen = false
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
                )

                CardSection.ELECTRICITY -> ElectricityTabContent(
                    electricity = state.electricity,
                    isFromCache = state.isFromCache,
                    isRefreshing = state.isRefreshing,
                    rechargeNotice = state.rechargeNotice,
                    onEvent = onEvent,
                    onOpenAlertSettings = onOpenElectricityAlertSettings,
                )
            }
        }
    }
}

@Composable
private fun OverviewTabContent(
    state: CardUiState.Content,
    semantic: com.ujsbox.app.design.UjsSemanticColors,
    onEvent: (CardUiEvent) -> Unit,
    onOpenBalanceAlertSettings: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(UjsSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        state.rechargeNotice?.takeIf { it.isNotBlank() }?.let { notice ->
            item(key = "recharge-notice") {
                NoticeBannerCard(
                    message = notice,
                    onDismiss = { onEvent(CardUiEvent.DismissRechargeNotice) },
                )
            }
        }

        if (state.cards.size > 1) {
            item(key = "card-selector") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    state.cards.forEach { card ->
                        FilterChip(
                            selected = card.id == state.selectedCard.id,
                            onClick = { onEvent(CardUiEvent.SelectCard(card.id)) },
                            label = { Text(card.name) },
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        )
                    }
                }
            }
        }

        item(key = "hero-card") {
            BalanceHeroCard(
                card = state.selectedCard,
                displayBalanceFen = state.displayBalanceFen,
                electronicBalanceFen = state.electronicBalanceFen,
                physicalBalanceFen = state.physicalBalanceFen,
                unsettledFen = state.unsettledFen,
                isBlocked = state.isBlocked,
                isLowBalance = state.isLowBalance,
                lowBalanceThresholdFen = state.lowBalanceThresholdFen,
                isFromCache = state.isFromCache,
                isRefreshing = state.isRefreshing,
                lastSyncedEpochMillis = state.lastSyncedEpochMillis,
                inlineNotice = state.inlineNotice,
                rechargeRules = state.cardRechargeRules,
                onOpenPaymentCode = { onEvent(CardUiEvent.OpenPaymentCode) },
                onOpenRecharge = { onEvent(CardUiEvent.OpenRecharge(CardRechargeKind.CARD)) },
                onOpenAlertSettings = onOpenBalanceAlertSettings,
            )
        }

        item(key = "dorm-preview") {
            DormSummaryCard(
                electricity = state.electricity,
                onOpenElectricity = { onEvent(CardUiEvent.SelectSection(CardSection.ELECTRICITY)) },
                onBindDorm = {
                    onEvent(CardUiEvent.SelectSection(CardSection.ELECTRICITY))
                    onEvent(CardUiEvent.OpenDormPicker)
                },
            )
        }

        item(key = "recent-bills-header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("近期账单", style = MaterialTheme.typography.titleMedium)
                TextButton(
                    onClick = { onEvent(CardUiEvent.SelectSection(CardSection.BILLS)) },
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("查看全部")
                    Icon(
                        painter = painterResource(R.drawable.ic_chevron_right),
                        contentDescription = null,
                        modifier = Modifier.size(UjsSpacing.xl),
                    )
                }
            }
        }

        if (state.bills.isEmpty()) {
            item(key = "recent-bills-empty") {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = UjsRadius.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = if (state.billsLoading) "正在同步账单…" else "暂无近期交易记录",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(UjsSpacing.lg),
                    )
                }
            }
        } else {
            item(key = "recent-bills-list") {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = UjsRadius.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column {
                        state.bills.take(5).forEachIndexed { idx, bill ->
                            if (idx > 0) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = UjsSpacing.lg),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                )
                            }
                            BillRow(bill = bill, semantic = semantic)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BalanceHeroCard(
    card: CardSummary,
    displayBalanceFen: Long?,
    electronicBalanceFen: Long?,
    physicalBalanceFen: Long?,
    unsettledFen: Long?,
    isBlocked: Boolean,
    isLowBalance: Boolean,
    lowBalanceThresholdFen: Long,
    isFromCache: Boolean,
    isRefreshing: Boolean,
    lastSyncedEpochMillis: Long?,
    inlineNotice: String?,
    rechargeRules: CardRechargeRules?,
    onOpenPaymentCode: () -> Unit,
    onOpenRecharge: () -> Unit,
    onOpenAlertSettings: () -> Unit,
) {
    val semantic = LocalUjsSemanticColors.current
    val actionsBlockedByCache = isFromCache || isRefreshing

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                    Text(card.name.ifBlank { "校园卡" }, style = MaterialTheme.typography.titleMedium)
                    val identity = listOf(card.maskedOwner, card.maskedNumber)
                        .filter { it.isNotBlank() }
                        .joinToString(" · ")
                    if (identity.isNotEmpty()) {
                        Text(
                            text = identity,
                            style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                IconButton(
                    onClick = onOpenAlertSettings,
                    modifier = Modifier.size(UjsTouchTarget.minimum),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_tune),
                        contentDescription = "低余额提醒设置",
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                Text(
                    text = "当前可用余额",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = displayBalanceFen?.let { "¥ ${formatYuanFromFen(it)}" } ?: "—",
                    style = MaterialTheme.typography.displaySmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                electronicBalanceFen?.let { elec ->
                    BalanceSubChip("电子账户", "¥ ${formatYuanFromFen(elec)}", Modifier.weight(1f))
                }
                physicalBalanceFen?.let { phys ->
                    val label = if (unsettledFen != null && unsettledFen != 0L) {
                        "实体卡（含未结算 ¥${formatYuanFromFen(unsettledFen)}）"
                    } else {
                        "实体卡"
                    }
                    BalanceSubChip(label, "¥ ${formatYuanFromFen(phys)}", Modifier.weight(1f))
                }
            }

            if (isBlocked) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    shape = UjsRadius.smallShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "当前校园卡处于挂失或冻结状态，已禁用付款码。",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(UjsSpacing.md),
                    )
                }
            }

            if (isLowBalance) {
                Surface(
                    color = semantic.warningContainer,
                    contentColor = semantic.onWarningContainer,
                    shape = UjsRadius.smallShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "余额已低于预警阈值（¥ ${formatYuanFromFen(lowBalanceThresholdFen)}），建议及时充值。",
                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        modifier = Modifier.padding(UjsSpacing.md),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            ) {
                Button(
                    onClick = onOpenPaymentCode,
                    enabled = !actionsBlockedByCache && !isBlocked,
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_qr_code),
                        contentDescription = null,
                        modifier = Modifier.size(UjsSpacing.xl),
                    )
                    Spacer(modifier = Modifier.size(UjsSpacing.sm))
                    Text("出示付款码")
                }

                FilledTonalButton(
                    onClick = onOpenRecharge,
                    enabled = !actionsBlockedByCache,
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_open_in_new),
                        contentDescription = null,
                        modifier = Modifier.size(UjsSpacing.xl),
                    )
                    Spacer(modifier = Modifier.size(UjsSpacing.sm))
                    Text("官方充值")
                }
            }

            rechargeRules?.let { rules ->
                val rangeText = buildString {
                    rules.minFen?.let { append("单笔 ¥${formatYuanFromFen(it)}") }
                    rules.maxFen?.let {
                        if (isNotEmpty()) append(" – ")
                        append("¥${formatYuanFromFen(it)}")
                    }
                    if (rules.wholeYuanOnly) {
                        if (isNotEmpty()) append(" · ")
                        append("仅限整元")
                    }
                }
                if (rangeText.isNotEmpty()) {
                    Text(
                        text = "充值限额：$rangeText",
                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            val statusMeta = buildList {
                if (isFromCache) add("本机缓存")
                lastSyncedEpochMillis?.let { add("更新于 ${formatEpochTime(it)}") }
                inlineNotice?.takeIf { it.isNotBlank() }?.let { add(it) }
            }.joinToString(" · ")
            if (statusMeta.isNotEmpty()) {
                Text(
                    text = statusMeta,
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun BalanceSubChip(
    label: String,
    amount: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = UjsRadius.smallShape,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.md),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = amount,
                style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun DormSummaryCard(
    electricity: ElectricityUiState,
    onOpenElectricity: () -> Unit,
    onBindDorm: () -> Unit,
) {
    val semantic = LocalUjsSemanticColors.current
    val dorm = electricity.boundDorm

    Surface(
        onClick = if (dorm != null) onOpenElectricity else onBindDorm,
        color = if (electricity.isLowElectricity) semantic.warningContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = if (electricity.isLowElectricity) semantic.onWarningContainer else MaterialTheme.colorScheme.onSurface,
        shape = UjsRadius.cardShape,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = UjsTouchTarget.minimum),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(UjsSpacing.lg),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_bolt),
                contentDescription = null,
                tint = if (electricity.isLowElectricity) semantic.onWarningContainer else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(UjsSpacing.xxl),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
            ) {
                Text(
                    text = dorm?.title ?: "宿舍电费",
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val summaryLine = when {
                    dorm == null -> "点击绑定宿舍，查看剩余电量与低电量提醒"
                    electricity.remainingKwh != null -> buildString {
                        append("剩余 ${formatKwh(electricity.remainingKwh!!)} kWh")
                        electricity.estimatedDaysRemaining?.let { days ->
                            append(" · 预计可用约 ${formatDays(days)} 天")
                        }
                        if (electricity.isLowElectricity) append(" · 电量偏低")
                    }
                    electricity.isLoading -> "正在查询剩余电量…"
                    else -> "进入查看宿舍电费详情"
                }
                Text(
                    text = summaryLine,
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                )
            }
            Icon(
                painter = painterResource(R.drawable.ic_chevron_right),
                contentDescription = null,
                modifier = Modifier.size(UjsSpacing.xl),
            )
        }
    }
}

@Composable
private fun BillsTabContent(
    state: CardUiState.Content,
    onEvent: (CardUiEvent) -> Unit,
) {
    val semantic = LocalUjsSemanticColors.current
    val recentMonths = remember {
        val current = YearMonth.now(cardZone)
        (0..5).map { current.minusMonths(it.toLong()).toString() }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(UjsSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        item(key = "bill-direction-filters") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                BillDirectionFilter.entries.forEach { filter ->
                    FilterChip(
                        selected = state.billFilter == filter,
                        onClick = { onEvent(CardUiEvent.SetBillFilter(filter, state.billMonth)) },
                        label = { Text(filter.label()) },
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    )
                }
            }
        }

        item(key = "bill-month-filters") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                FilterChip(
                    selected = state.billMonth == null,
                    onClick = { onEvent(CardUiEvent.SetBillFilter(state.billFilter, null)) },
                    label = { Text("全部月份") },
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                )
                recentMonths.forEach { month ->
                    FilterChip(
                        selected = state.billMonth == month,
                        onClick = { onEvent(CardUiEvent.SetBillFilter(state.billFilter, month)) },
                        label = { Text(month, style = MaterialTheme.typography.labelLarge.tabularNumbers()) },
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    )
                }
            }
        }

        if (state.billsLoading && state.bills.isEmpty()) {
            item(key = "bills-loading") { UjsLoadingSkeleton(itemCount = 3) }
        } else if (state.billsError != null && state.bills.isEmpty()) {
            item(key = "bills-error") {
                UjsErrorStateView(
                    error = state.billsError!!,
                    onRetry = { onEvent(CardUiEvent.SetBillFilter(state.billFilter, state.billMonth)) },
                )
            }
        } else if (state.bills.isEmpty()) {
            item(key = "bills-empty") {
                UjsEmptyStateView(
                    iconRes = R.drawable.ic_view_list,
                    title = "当前筛选下暂无账单",
                    description = "可以切换收支方向或月份条件查看历史记录。",
                    actionLabel = "重置筛选",
                    onAction = { onEvent(CardUiEvent.SetBillFilter(BillDirectionFilter.ALL, null)) },
                )
            }
        } else {
            item(key = "bills-card-list") {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = UjsRadius.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column {
                        state.bills.forEachIndexed { idx, bill ->
                            if (idx > 0) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = UjsSpacing.lg),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                )
                            }
                            BillRow(bill = bill, semantic = semantic)
                        }
                    }
                }
            }

            state.billsError?.let { err ->
                item(key = "bills-inline-error") {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        shape = UjsRadius.cardShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(UjsSpacing.md),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = err.toReadableMessage(),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = {
                                    if (state.billsPage <= 0) {
                                        onEvent(CardUiEvent.SetBillFilter(state.billFilter, state.billMonth))
                                    } else {
                                        onEvent(CardUiEvent.LoadMoreBills)
                                    }
                                },
                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("重试")
                            }
                        }
                    }
                }
            }

            if (state.hasMoreBills) {
                item(key = "bills-load-more") {
                    OutlinedButton(
                        onClick = { onEvent(CardUiEvent.LoadMoreBills) },
                        enabled = !state.billsLoading,
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text(if (state.billsLoading) "正在加载更多…" else "加载更多账单")
                    }
                }
            }
        }
    }
}

@Composable
private fun BillRow(
    bill: CardBill,
    semantic: com.ujsbox.app.design.UjsSemanticColors,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
        ) {
            Text(
                text = bill.title.ifBlank { "校园卡交易" },
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = listOf(bill.time, bill.payment.ifBlank { bill.category })
                .filter { it.isNotBlank() }
                .joinToString(" · ")
            if (meta.isNotEmpty()) {
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
        ) {
            val amountColor = when (bill.direction) {
                BillDirectionFilter.INCOME -> semantic.onSuccessContainer
                BillDirectionFilter.EXPENSE -> MaterialTheme.colorScheme.onSurface
                BillDirectionFilter.ALL -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Text(
                text = formatBillAmount(bill.amountFen, bill.direction),
                style = MaterialTheme.typography.titleMedium.tabularNumbers(),
                color = amountColor,
            )
            bill.balanceFen?.let { bal ->
                Text(
                    text = "余额 ¥${formatYuanFromFen(bal)}",
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ElectricityTabContent(
    electricity: ElectricityUiState,
    isFromCache: Boolean,
    isRefreshing: Boolean,
    rechargeNotice: String?,
    onEvent: (CardUiEvent) -> Unit,
    onOpenAlertSettings: () -> Unit,
) {
    val semantic = LocalUjsSemanticColors.current
    val dorm = electricity.boundDorm

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(UjsSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        rechargeNotice?.takeIf { it.isNotBlank() }?.let { notice ->
            item(key = "elec-recharge-notice") {
                NoticeBannerCard(
                    message = notice,
                    onDismiss = { onEvent(CardUiEvent.DismissRechargeNotice) },
                )
            }
        }

        if (dorm == null) {
            item(key = "dorm-unbound") {
                UjsEmptyStateView(
                    iconRes = R.drawable.ic_bolt,
                    title = "尚未绑定宿舍",
                    description = "选择校区、区域、楼栋与房间后即可实时查询剩余电量、估算可用天数并开启低电量提醒。",
                    actionLabel = "选择并绑定宿舍",
                    onAction = { onEvent(CardUiEvent.OpenDormPicker) },
                )
            }
        } else {
            item(key = "dorm-hero") {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = UjsRadius.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(UjsSpacing.lg),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                            ) {
                                Text("已绑定宿舍", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(dorm.title, style = MaterialTheme.typography.titleMedium)
                            }
                            IconButton(
                                onClick = onOpenAlertSettings,
                                modifier = Modifier.size(UjsTouchTarget.minimum),
                            ) {
                                Icon(painterResource(R.drawable.ic_tune), contentDescription = "低电量提醒设置")
                            }
                        }

                        if (electricity.isLoading && electricity.remainingKwh == null) {
                            UjsLoadingSkeleton(itemCount = 1)
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                                Text(
                                    text = electricity.remainingKwh?.let { "${formatKwh(it)} kWh" } ?: "—",
                                    style = MaterialTheme.typography.displaySmall.tabularNumbers(),
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                val sub = buildList {
                                    electricity.estimatedDaysRemaining?.let { add("按近期用电速率预计可用约 ${formatDays(it)} 天") }
                                    electricity.lastCheckedEpochMillis?.let { add("更新于 ${formatEpochTime(it)}") }
                                }.joinToString(" · ")
                                if (sub.isNotEmpty()) {
                                    Text(
                                        text = sub,
                                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }

                        if (electricity.isLowElectricity) {
                            Surface(
                                color = semantic.warningContainer,
                                contentColor = semantic.onWarningContainer,
                                shape = UjsRadius.smallShape,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "当前电量已低于预警阈值（${formatKwh(electricity.lowElectricityThresholdKwh)} kWh），建议尽快购电避免断电。",
                                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                                    modifier = Modifier.padding(UjsSpacing.md),
                                )
                            }
                        }

                        electricity.tip?.takeIf { it.isNotBlank() }?.let { tip ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                shape = UjsRadius.smallShape,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = tip,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(UjsSpacing.md),
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                        ) {
                            if (!electricity.rechargeBlocked) {
                                Button(
                                    onClick = { onEvent(CardUiEvent.OpenRecharge(CardRechargeKind.ELECTRICITY)) },
                                    enabled = !isFromCache && !isRefreshing,
                                    shape = UjsRadius.capsuleShape,
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_open_in_new),
                                        contentDescription = null,
                                        modifier = Modifier.size(UjsSpacing.xl),
                                    )
                                    Spacer(modifier = Modifier.size(UjsSpacing.sm))
                                    Text("电费充值")
                                }
                            }
                            OutlinedButton(
                                onClick = { onEvent(CardUiEvent.RefreshElectricity) },
                                enabled = !electricity.isLoading,
                                shape = UjsRadius.capsuleShape,
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("刷新电量")
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                        ) {
                            TextButton(
                                onClick = { onEvent(CardUiEvent.OpenDormPicker) },
                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("切换宿舍")
                            }
                            TextButton(
                                onClick = { onEvent(CardUiEvent.UnbindDorm) },
                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("解除绑定")
                            }
                        }
                    }
                }
            }

            electricity.error?.let { err ->
                item(key = "elec-error") {
                    UjsErrorStateView(
                        error = err,
                        onRetry = { onEvent(CardUiEvent.RefreshElectricity) },
                    )
                }
            }

            if (electricity.showDetails.isNotEmpty()) {
                item(key = "elec-details") {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = UjsRadius.cardShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(UjsSpacing.lg),
                            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                        ) {
                            Text("学校电表信息", style = MaterialTheme.typography.titleSmall)
                            electricity.showDetails.forEach { detail ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = detail.label,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        text = detail.value,
                                        style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            electricity.rules?.let { rules ->
                item(key = "elec-rules") {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = UjsRadius.cardShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(UjsSpacing.lg),
                            verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                        ) {
                            Text("购电说明", style = MaterialTheme.typography.titleSmall)
                            val unitPrice = electricity.customPrice?.takeIf { it.isNotBlank() } ?: rules.price
                            if (unitPrice.isNotBlank()) {
                                Text(
                                    text = "电价参考：¥$unitPrice / kWh",
                                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (rules.remark.isNotBlank()) {
                                Text(
                                    text = rules.remark,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DormPickerBottomSheet(
    picker: DormPickerUiState,
    onSelectOption: (String) -> Unit,
    onPreviousLevel: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = UjsRadius.sheetShape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = UjsSpacing.lg)
                .padding(bottom = UjsSpacing.xxl),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (picker.level > 0) {
                        IconButton(
                            onClick = onPreviousLevel,
                            modifier = Modifier.size(UjsTouchTarget.minimum),
                        ) {
                            Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "返回上一级")
                        }
                    }
                    Text(
                        text = dormStepLabels.getOrElse(picker.level) { "选择宿舍" },
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(UjsTouchTarget.minimum),
                ) {
                    Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.cd_close))
                }
            }

            if (picker.selected.isNotEmpty()) {
                Text(
                    text = picker.selected.joinToString(" · ") { it.name },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            when {
                picker.isLoading -> UjsLoadingSkeleton(itemCount = 3)
                picker.error != null -> UjsErrorStateView(
                    error = picker.error!!,
                    onRetry = if (picker.level > 0) onPreviousLevel else onDismiss,
                    retryLabel = if (picker.level > 0) "返回上一级" else "关闭",
                )
                picker.options.isEmpty() -> UjsEmptyStateView(
                    iconRes = R.drawable.ic_bolt,
                    title = "暂无可选宿舍",
                    description = "当前层级未返回宿舍列表，请返回上一级重新选择。",
                    actionLabel = if (picker.level > 0) "返回上一级" else null,
                    onAction = if (picker.level > 0) onPreviousLevel else null,
                )
                else -> LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = UjsSpacing.xxxl * 12),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    items(picker.options, key = { it.id }) { option ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = UjsRadius.smallShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = UjsTouchTarget.minimum)
                                .clickable { onSelectOption(option.id) },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(option.name, style = MaterialTheme.typography.bodyLarge)
                                Icon(
                                    painter = painterResource(R.drawable.ic_chevron_right),
                                    contentDescription = null,
                                    modifier = Modifier.size(UjsSpacing.xl),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NoticeBannerCard(
    message: String,
    onDismiss: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = UjsSpacing.lg, top = UjsSpacing.md, bottom = UjsSpacing.md, end = UjsSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("知道了")
            }
        }
    }
}

@Composable
private fun BalanceAlertDialog(
    enabled: Boolean,
    thresholdFen: Long,
    onSave: (Boolean, Long) -> Unit,
    onDismiss: () -> Unit,
) {
    var checked by remember { mutableStateOf(enabled) }
    var text by remember { mutableStateOf(formatYuanFromFen(thresholdFen)) }
    val parsedFen = text.trim().toDoubleOrNull()?.takeIf { it > 0.0 && it <= 10000.0 }?.let { (it * 100.0).roundToLong() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("低余额提醒") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.md)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("开启低余额提醒", style = MaterialTheme.typography.bodyLarge)
                    Switch(checked = checked, onCheckedChange = { checked = it })
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    enabled = checked,
                    singleLine = true,
                    label = { Text("提醒阈值（元）") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(checked, parsedFen ?: thresholdFen) },
                enabled = !checked || parsedFen != null,
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@Composable
private fun ElectricityAlertDialog(
    enabled: Boolean,
    thresholdKwh: Double,
    onSave: (Boolean, Double) -> Unit,
    onDismiss: () -> Unit,
) {
    var checked by remember { mutableStateOf(enabled) }
    var text by remember { mutableStateOf(formatKwh(thresholdKwh)) }
    val parsedKwh = text.trim().toDoubleOrNull()?.takeIf { it > 0.0 && it <= 5000.0 }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("低电量提醒") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.md)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("开启低电量提醒", style = MaterialTheme.typography.bodyLarge)
                    Switch(checked = checked, onCheckedChange = { checked = it })
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    enabled = checked,
                    singleLine = true,
                    label = { Text("提醒阈值（kWh）") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(checked, parsedKwh ?: thresholdKwh) },
                enabled = !checked || parsedKwh != null,
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

private fun PaymentCodeUiState.toDynamicCodeState(): UjsDynamicCodeState = when (this) {
    PaymentCodeUiState.Hidden -> UjsDynamicCodeState.Hidden
    PaymentCodeUiState.Loading -> UjsDynamicCodeState.Loading("正在获取实时付款码…")
    is PaymentCodeUiState.Ready -> UjsDynamicCodeState.Ready(
        codeValue = codeValue,
        subtitle = methodName,
        remainingSeconds = remainingSeconds,
        totalSeconds = totalSeconds,
    )
    is PaymentCodeUiState.Expired -> UjsDynamicCodeState.Expired(reason)
    is PaymentCodeUiState.Error -> UjsDynamicCodeState.Error(error)
}

private fun CardSection.label(): String = when (this) {
    CardSection.OVERVIEW -> "概览"
    CardSection.BILLS -> "账单"
    CardSection.ELECTRICITY -> "电费"
}

private fun BillDirectionFilter.label(): String = when (this) {
    BillDirectionFilter.ALL -> "全部"
    BillDirectionFilter.EXPENSE -> "支出"
    BillDirectionFilter.INCOME -> "收入"
}

internal fun formatYuanFromFen(fen: Long): String {
    val negative = fen < 0
    val absFen = abs(fen)
    val yuan = absFen / 100
    val cents = (absFen % 100).toString().padStart(2, '0')
    return if (negative) "-$yuan.$cents" else "$yuan.$cents"
}

private fun formatBillAmount(amountFen: Long?, direction: BillDirectionFilter): String {
    if (amountFen == null) return "—"
    val prefix = when (direction) {
        BillDirectionFilter.INCOME -> "+"
        BillDirectionFilter.EXPENSE -> "−"
        BillDirectionFilter.ALL -> ""
    }
    return "$prefix¥${formatYuanFromFen(abs(amountFen))}"
}

internal fun formatKwh(kwh: Double): String {
    val rounded = (kwh * 10.0).roundToLong() / 10.0
    return if (rounded == rounded.toLong().toDouble()) "${rounded.toLong()}" else String.format(Locale.US, "%.1f", rounded)
}

private fun formatDays(days: Double): String {
    val rounded = (days * 10.0).roundToLong() / 10.0
    return if (rounded >= 10.0 || rounded == rounded.toLong().toDouble()) "${rounded.roundToLong()}" else String.format(Locale.US, "%.1f", rounded)
}

private fun formatEpochTime(epochMillis: Long): String = runCatching {
    Instant.ofEpochMilli(epochMillis).atZone(cardZone).format(cardSyncFormatter)
}.getOrDefault("")
